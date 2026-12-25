package rarclient

import (
	"bufio"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"os"
	"path/filepath"
	"strings"
	"sync"
	"sync/atomic"
	"syscall"
	"time"

	"github.com/nwaples/rardecode/v2"
)

const (
	// 256 KB streaming buffer balances throughput and low heap footprint on Android/TV.
	ioBufferSize = 256 * 1024
	// 256 MB dictionary cap prevents dictionary-bomb OOMs (CVE-2025-11579).
	maxDictionarySize int64 = 256 * 1024 * 1024
	// Progress callback throttle thresholds.
	progressByteStep int64 = 256 * 1024
	progressTimeStep       = 100 * time.Millisecond
)

// ExtractCallback is implemented on the Kotlin/Java side via gomobile.
type ExtractCallback interface {
	OnProgress(
		fileIndex int,
		totalFiles int,
		currentFile string,
		entryBytes int64,
		entryTotal int64,
		totalBytesProcessed int64,
		totalBytes int64,
	)
	// OnConflict is invoked when destPath already exists.
	// Return values: "OVERWRITE", "SKIP", "CANCEL", or "KEEP_BOTH:<alternateAbsolutePath>".
	OnConflict(destPath string, isDir bool, existingSize int64) string
}

type entryInfo struct {
	Name            string `json:"name"`
	IsDir           bool   `json:"isDir"`
	Size            int64  `json:"size"`
	MtimeMs         int64  `json:"mtimeMs"`
	IsEncrypted     bool   `json:"isEncrypted"`
	HeaderEncrypted bool   `json:"headerEncrypted"`
	IsSolid         bool   `json:"isSolid"`
}

var (
	cancelMapMu sync.Mutex
	cancelMap   = make(map[string]*atomic.Bool)
)

func registerCancelFlag(opId string) (*atomic.Bool, func()) {
	if opId == "" {
		return &atomic.Bool{}, func() {}
	}
	cancelMapMu.Lock()
	flag, exists := cancelMap[opId]
	if !exists {
		flag = &atomic.Bool{}
		cancelMap[opId] = flag
	}
	cancelMapMu.Unlock()
	return flag, func() {
		cancelMapMu.Lock()
		delete(cancelMap, opId)
		cancelMapMu.Unlock()
	}
}

// CancelOperation signals an in-flight or about-to-start ExtractAll / ExtractSingleEntry operation to abort immediately.
func CancelOperation(opId string) {
	if opId == "" {
		return
	}
	cancelMapMu.Lock()
	flag, ok := cancelMap[opId]
	if !ok {
		flag = &atomic.Bool{}
		cancelMap[opId] = flag
	}
	flag.Store(true)
	cancelMapMu.Unlock()
}

func buildOptions(password string) []rardecode.Option {
	opts := []rardecode.Option{
		rardecode.MaxDictionarySize(maxDictionarySize),
		rardecode.BufferSize(ioBufferSize),
	}
	if password != "" {
		opts = append(opts, rardecode.Password(password))
	}
	return opts
}

// rarHandle abstracts opening either a local file path (supports multi-volume)
// or a detached Android file descriptor (single-volume SAF zero-copy).
type rarHandle struct {
	reader *rardecode.Reader
	rc     *rardecode.ReadCloser
	file   *os.File
}

func (h *rarHandle) Close() {
	if h.rc != nil {
		_ = h.rc.Close()
		h.rc = nil
	}
	if h.file != nil {
		_ = h.file.Close()
		h.file = nil
	}
}

func openRar(archivePath string, fd int, password string) (*rarHandle, error) {
	opts := buildOptions(password)
	if fd >= 0 {
		f := os.NewFile(uintptr(fd), archivePath)
		if f == nil {
			return nil, fmt.Errorf("ERR_CORRUPT: invalid file descriptor %d", fd)
		}
		if _, err := f.Seek(0, io.SeekStart); err != nil {
			// Non-seekable stream: still try reading from current offset.
		}
		r, err := rardecode.NewReader(f, opts...)
		if err != nil {
			_ = f.Close()
			return nil, classifyError(err, password)
		}
		return &rarHandle{reader: r, file: f}, nil
	}
	rc, err := rardecode.OpenReader(archivePath, opts...)
	if err != nil {
		return nil, classifyError(err, password)
	}
	return &rarHandle{reader: &rc.Reader, rc: rc}, nil
}

// ListEntries returns a JSON array of archive entries.
// Pass fd >= 0 to read directly from a detached file descriptor (closes fd before returning),
// or fd = -1 to open archivePath from the filesystem (supports multi-volume sets).
func ListEntries(archivePath string, fd int, password string) (string, error) {
	handle, err := openRar(archivePath, fd, password)
	if err != nil {
		return "", err
	}
	defer handle.Close()

	entries := make([]entryInfo, 0, 64)
	for {
		hdr, err := handle.reader.Next()
		if err == io.EOF {
			break
		}
		if err != nil {
			return "", classifyError(err, password)
		}
		mtimeMs := int64(0)
		if !hdr.ModificationTime.IsZero() {
			mtimeMs = hdr.ModificationTime.UnixMilli()
		}
		size := hdr.UnPackedSize
		if size < 0 || hdr.UnKnownSize {
			size = 0
		}
		entries = append(entries, entryInfo{
			Name:            normalizeEntryName(hdr.Name),
			IsDir:           hdr.IsDir,
			Size:            size,
			MtimeMs:         mtimeMs,
			IsEncrypted:     hdr.Encrypted || hdr.HeaderEncrypted,
			HeaderEncrypted: hdr.HeaderEncrypted,
			IsSolid:         hdr.Solid,
		})
	}

	raw, err := json.Marshal(entries)
	if err != nil {
		return "", err
	}
	return string(raw), nil
}

// ExtractAll extracts all entries in the RAR archive to destDir.
// Pass fd >= 0 to read directly from a detached file descriptor (closes fd before returning),
// or fd = -1 to open archivePath from the filesystem (supports multi-volume sets).
func ExtractAll(
	opId string,
	archivePath string,
	fd int,
	destDir string,
	password string,
	cb ExtractCallback,
) error {
	cancelFlag, cleanup := registerCancelFlag(opId)
	defer cleanup()

	// Take ownership of detached fd immediately so early errors never leak it.
	var fdFile *os.File
	if fd >= 0 {
		fdFile = os.NewFile(uintptr(fd), archivePath)
		if fdFile == nil {
			return fmt.Errorf("ERR_CORRUPT: invalid file descriptor %d", fd)
		}
		defer fdFile.Close()
	}

	absDest, err := filepath.Abs(destDir)
	if err != nil {
		return fmt.Errorf("invalid destination directory: %w", err)
	}
	if err := os.MkdirAll(absDest, 0o755); err != nil {
		return classifyError(err, password)
	}
	// Resolve symlinks on destDir for canonical Zip Slip validation.
	canonicalDest, err := filepath.EvalSymlinks(absDest)
	if err != nil {
		canonicalDest = filepath.Clean(absDest)
	}

	// Optional fast header pre-scan to compute accurate 64-bit totalFiles and totalBytes.
	var totalFiles int
	var totalBytes int64

	if fdFile != nil {
		if _, seekErr := fdFile.Seek(0, io.SeekStart); seekErr == nil {
			if scanR, err := rardecode.NewReader(fdFile, buildOptions(password)...); err == nil {
				for {
					if cancelFlag.Load() {
						return errors.New("ERR_CANCELLED: Extraction cancelled")
					}
					hdr, nErr := scanR.Next()
					if nErr == io.EOF {
						break
					}
					if nErr != nil {
						return classifyError(nErr, password)
					}
					totalFiles++
					if !hdr.IsDir && !hdr.UnKnownSize && hdr.UnPackedSize > 0 {
						totalBytes += hdr.UnPackedSize
					}
				}
			}
			if _, rewindErr := fdFile.Seek(0, io.SeekStart); rewindErr != nil {
				return fmt.Errorf("ERR_CORRUPT: failed to rewind RAR stream: %w", rewindErr)
			}
		}
	} else {
		if scanRc, err := rardecode.OpenReader(archivePath, buildOptions(password)...); err == nil {
			for {
				if cancelFlag.Load() {
					_ = scanRc.Close()
					return errors.New("ERR_CANCELLED: Extraction cancelled")
				}
				hdr, nErr := scanRc.Next()
				if nErr == io.EOF {
					break
				}
				if nErr != nil {
					_ = scanRc.Close()
					return classifyError(nErr, password)
				}
				totalFiles++
				if !hdr.IsDir && !hdr.UnKnownSize && hdr.UnPackedSize > 0 {
					totalBytes += hdr.UnPackedSize
				}
			}
			_ = scanRc.Close()
		} else {
			return classifyError(err, password)
		}
	}

	// Open extraction reader.
	var reader *rardecode.Reader
	if fdFile != nil {
		r, err := rardecode.NewReader(fdFile, buildOptions(password)...)
		if err != nil {
			return classifyError(err, password)
		}
		reader = r
	} else {
		rc, err := rardecode.OpenReader(archivePath, buildOptions(password)...)
		if err != nil {
			return classifyError(err, password)
		}
		defer rc.Close()
		reader = &rc.Reader
	}

	copyBuf := make([]byte, ioBufferSize)
	var totalBytesProcessed int64
	fileIndex := 0
	lastProgressTime := time.Now()

	for {
		if cancelFlag.Load() {
			return errors.New("ERR_CANCELLED: Extraction cancelled")
		}
		hdr, err := reader.Next()
		if err == io.EOF {
			break
		}
		if err != nil {
			return classifyError(err, password)
		}
		fileIndex++

		// Skip symlinks/hardlinks for safety (prevent symlink escape attacks).
		if hdr.LinkType != 0 {
			continue
		}

		entryName := normalizeEntryName(hdr.Name)
		if entryName == "" {
			continue
		}

		targetPath, ok := safeJoin(canonicalDest, entryName)
		if !ok {
			// Zip Slip attempt — skip safely.
			continue
		}

		if hdr.IsDir {
			if err := os.MkdirAll(targetPath, 0o755); err != nil {
				return classifyError(err, password)
			}
			emitProgress(cb, fileIndex, totalFiles, entryName, 0, 0, totalBytesProcessed, totalBytes)
			continue
		}

		// Conflict check for existing files.
		if stat, statErr := os.Stat(targetPath); statErr == nil && !stat.IsDir() {
			if cb != nil {
				action := cb.OnConflict(targetPath, false, stat.Size())
				switch {
				case action == "SKIP":
					skipSize := hdr.UnPackedSize
					if skipSize < 0 || hdr.UnKnownSize {
						skipSize = 0
					}
					totalBytesProcessed += skipSize
					emitProgress(cb, fileIndex, totalFiles, entryName, skipSize, skipSize, totalBytesProcessed, totalBytes)
					continue
				case action == "CANCEL":
					return errors.New("ERR_CANCELLED: Extraction cancelled by user")
				case strings.HasPrefix(action, "KEEP_BOTH:"):
					altPath := strings.TrimPrefix(action, "KEEP_BOTH:")
					cleanAlt := filepath.Clean(altPath)
					if altPath == "" || !isWithinDir(canonicalDest, cleanAlt) {
						continue
					}
					targetPath = cleanAlt
				case action == "OVERWRITE":
					// proceed
				}
			}
		}

		if err := os.MkdirAll(filepath.Dir(targetPath), 0o755); err != nil {
			return classifyError(err, password)
		}

		entryTotal := hdr.UnPackedSize
		if entryTotal < 0 || hdr.UnKnownSize {
			entryTotal = 0
		}

		// Emit entry start so large single files immediately show filename & 0% instead of blank.
		emitProgress(cb, fileIndex, totalFiles, entryName, 0, entryTotal, totalBytesProcessed, totalBytes)

		written, copyErr := extractEntryToFile(
			reader,
			targetPath,
			copyBuf,
			cancelFlag,
			func(entryWritten int64, delta int64) {
				totalBytesProcessed += delta
				now := time.Now()
				if now.Sub(lastProgressTime) >= progressTimeStep {
					lastProgressTime = now
					emitProgress(cb, fileIndex, totalFiles, entryName, entryWritten, entryTotal, totalBytesProcessed, totalBytes)
				}
			},
		)
		if copyErr != nil {
			_ = os.Remove(targetPath)
			return classifyError(copyErr, password)
		}

		// Preserve modification time when present.
		if !hdr.ModificationTime.IsZero() {
			_ = os.Chtimes(targetPath, hdr.ModificationTime, hdr.ModificationTime)
		}

		// Emit entry completion.
		lastProgressTime = time.Now()
		emitProgress(cb, fileIndex, totalFiles, entryName, written, entryTotal, totalBytesProcessed, totalBytes)
	}

	return nil
}

// ExtractSingleEntry extracts a single matching entry from the RAR archive to outputPath.
func ExtractSingleEntry(
	opId string,
	archivePath string,
	fd int,
	entryPath string,
	outputPath string,
	password string,
	cb ExtractCallback,
) error {
	cancelFlag, cleanup := registerCancelFlag(opId)
	defer cleanup()

	handle, err := openRar(archivePath, fd, password)
	if err != nil {
		return err
	}
	defer handle.Close()

	want := normalizeEntryName(entryPath)
	copyBuf := make([]byte, ioBufferSize)
	lastProgressTime := time.Now()

	for {
		if cancelFlag.Load() {
			return errors.New("ERR_CANCELLED: Extraction cancelled")
		}
		hdr, err := handle.reader.Next()
		if err == io.EOF {
			return fmt.Errorf("ERR_CORRUPT: Entry not found in RAR archive: %s", entryPath)
		}
		if err != nil {
			return classifyError(err, password)
		}

		cur := normalizeEntryName(hdr.Name)
		if cur != want {
			continue
		}
		if hdr.IsDir {
			return os.MkdirAll(outputPath, 0o755)
		}
		if hdr.LinkType != 0 {
			return fmt.Errorf("ERR_CORRUPT: Refusing to extract symbolic link entry: %s", entryPath)
		}

		if err := os.MkdirAll(filepath.Dir(outputPath), 0o755); err != nil {
			return classifyError(err, password)
		}

		entryTotal := hdr.UnPackedSize
		if entryTotal < 0 || hdr.UnKnownSize {
			entryTotal = 0
		}

		emitProgress(cb, 1, 1, cur, 0, entryTotal, 0, entryTotal)

		written, copyErr := extractEntryToFile(
			handle.reader,
			outputPath,
			copyBuf,
			cancelFlag,
			func(entryWritten int64, _ int64) {
				now := time.Now()
				if now.Sub(lastProgressTime) >= progressTimeStep {
					lastProgressTime = now
					emitProgress(cb, 1, 1, cur, entryWritten, entryTotal, entryWritten, entryTotal)
				}
			},
		)
		if copyErr != nil {
			_ = os.Remove(outputPath)
			return classifyError(copyErr, password)
		}

		if !hdr.ModificationTime.IsZero() {
			_ = os.Chtimes(outputPath, hdr.ModificationTime, hdr.ModificationTime)
		}
		emitProgress(cb, 1, 1, cur, written, entryTotal, written, entryTotal)
		return nil
	}
}

func extractEntryToFile(
	src io.Reader,
	targetPath string,
	buf []byte,
	cancelFlag *atomic.Bool,
	onChunk func(entryWritten int64, delta int64),
) (int64, error) {
	outFile, err := os.OpenFile(targetPath, os.O_CREATE|os.O_WRONLY|os.O_TRUNC, 0o644)
	if err != nil {
		return 0, err
	}
	bw := bufio.NewWriterSize(outFile, ioBufferSize)

	var written int64
	var sinceReport int64

	for {
		if cancelFlag.Load() {
			_ = outFile.Close()
			return written, errors.New("ERR_CANCELLED: Extraction cancelled")
		}
		n, readErr := src.Read(buf)
		if n > 0 {
			nw, writeErr := bw.Write(buf[:n])
			written += int64(nw)
			sinceReport += int64(nw)
			if writeErr != nil {
				_ = outFile.Close()
				return written, writeErr
			}
			if nw != n {
				_ = outFile.Close()
				return written, io.ErrShortWrite
			}
			if sinceReport >= progressByteStep && onChunk != nil {
				onChunk(written, sinceReport)
				sinceReport = 0
			}
		}
		if readErr == io.EOF {
			break
		}
		if readErr != nil {
			_ = outFile.Close()
			return written, readErr
		}
	}

	if sinceReport > 0 && onChunk != nil {
		onChunk(written, sinceReport)
	}
	if err := bw.Flush(); err != nil {
		_ = outFile.Close()
		return written, err
	}
	if err := outFile.Close(); err != nil {
		return written, err
	}
	return written, nil
}

func emitProgress(
	cb ExtractCallback,
	fileIndex int,
	totalFiles int,
	currentFile string,
	entryBytes int64,
	entryTotal int64,
	totalBytesProcessed int64,
	totalBytes int64,
) {
	if cb == nil {
		return
	}
	cb.OnProgress(fileIndex, totalFiles, currentFile, entryBytes, entryTotal, totalBytesProcessed, totalBytes)
}

func normalizeEntryName(name string) string {
	s := strings.ReplaceAll(name, "\\", "/")
	s = strings.TrimLeft(s, "/")
	return s
}

func safeJoin(canonicalDest string, entryName string) (string, bool) {
	cleaned := filepath.Clean(filepath.FromSlash(entryName))
	if cleaned == "." || cleaned == "" || cleaned == ".." || filepath.IsAbs(cleaned) ||
		strings.HasPrefix(cleaned, ".."+string(filepath.Separator)) {
		return "", false
	}
	joined := filepath.Join(canonicalDest, cleaned)
	if !isWithinDir(canonicalDest, joined) {
		return "", false
	}
	return joined, true
}

func isWithinDir(canonicalDest string, candidate string) bool {
	cleanDest := filepath.Clean(canonicalDest)
	cleanCand := filepath.Clean(candidate)
	if cleanCand == cleanDest {
		return true
	}
	prefix := cleanDest + string(filepath.Separator)
	return strings.HasPrefix(cleanCand, prefix)
}

func classifyError(err error, password string) error {
	if err == nil {
		return nil
	}
	msg := err.Error()
	if strings.HasPrefix(msg, "ERR_") {
		return err
	}
	lower := strings.ToLower(msg)
	if errors.Is(err, syscall.ENOSPC) || strings.Contains(lower, "no space left on device") {
		return fmt.Errorf("ERR_DISK_FULL: %s", msg)
	}
	if errors.Is(err, rardecode.ErrBadPassword) || errors.Is(err, rardecode.ErrCorruptEncryptData) {
		if password == "" {
			return fmt.Errorf("ERR_PASSWORD_REQUIRED: %s", msg)
		}
		return fmt.Errorf("ERR_WRONG_PASSWORD: %s", msg)
	}
	if errors.Is(err, rardecode.ErrBadVolumeNumber) {
		return fmt.Errorf("ERR_MISSING_VOLUME:: %s", msg)
	}
	var pathErr *os.PathError
	if errors.As(err, &pathErr) && errors.Is(err, os.ErrNotExist) && strings.HasPrefix(lower, "rardecode:") {
		volName := filepath.Base(pathErr.Path)
		return fmt.Errorf("ERR_MISSING_VOLUME:%s: %s", volName, msg)
	}
	if errors.As(err, &pathErr) && errors.Is(err, os.ErrNotExist) {
		base := strings.ToLower(filepath.Base(pathErr.Path))
		if strings.HasSuffix(base, ".rar") || (len(base) >= 4 && base[len(base)-4] == '.' && base[len(base)-3] == 'r') {
			return fmt.Errorf("ERR_MISSING_VOLUME:%s: %s", filepath.Base(pathErr.Path), msg)
		}
	}
	if errors.Is(err, rardecode.ErrDictionaryTooLarge) {
		return fmt.Errorf("ERR_CORRUPT: Archive dictionary exceeds 256 MB safety limit (%s)", msg)
	}
	if errors.Is(err, rardecode.ErrNoSig) ||
		errors.Is(err, rardecode.ErrCorruptBlockHeader) ||
		errors.Is(err, rardecode.ErrBadBlockHeader) ||
		errors.Is(err, rardecode.ErrShortFile) ||
		errors.Is(err, rardecode.ErrNoArchiveBlock) ||
		errors.Is(err, io.ErrUnexpectedEOF) {
		return fmt.Errorf("ERR_CORRUPT: %s", msg)
	}
	if strings.Contains(lower, "rardecode:") && (strings.Contains(lower, "password") || strings.Contains(lower, "encrypt")) {
		if password == "" {
			return fmt.Errorf("ERR_PASSWORD_REQUIRED: %s", msg)
		}
		return fmt.Errorf("ERR_WRONG_PASSWORD: %s", msg)
	}
	return err
}
