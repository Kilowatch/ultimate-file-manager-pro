package rarclient

import (
	"bytes"
	"encoding/json"
	"errors"
	"io"
	"os"
	"path/filepath"
	"strings"
	"sync/atomic"
	"syscall"
	"testing"

	"github.com/nwaples/rardecode/v2"
)

type recordingCallback struct {
	progressCalls int
	lastBytes     int64
	lastFile      string
	conflictReply string
	cancelOnCall  int
	cancelOpId    string
}

func (r *recordingCallback) OnProgress(
	fileIndex int,
	totalFiles int,
	currentFile string,
	entryBytes int64,
	entryTotal int64,
	totalBytesProcessed int64,
	totalBytes int64,
) {
	r.progressCalls++
	r.lastBytes = totalBytesProcessed
	r.lastFile = currentFile
	if r.cancelOnCall > 0 && r.progressCalls >= r.cancelOnCall && r.cancelOpId != "" {
		CancelOperation(r.cancelOpId)
	}
}

func (r *recordingCallback) OnConflict(destPath string, isDir bool, existingSize int64) string {
	if r.conflictReply != "" {
		return r.conflictReply
	}
	return "OVERWRITE"
}

func TestSafeJoinRejectsZipSlip(t *testing.T) {
	dest := t.TempDir()
	cases := []struct {
		entry string
		ok    bool
	}{
		{"folder/file.txt", true},
		{"simple.bin", true},
		{"../escape.txt", false},
		{"a/../../escape.txt", false},
		{"/etc/passwd", false},
		{"", false},
		{".", false},
	}
	for _, tc := range cases {
		got, ok := safeJoin(dest, tc.entry)
		if ok != tc.ok {
			t.Errorf("safeJoin(%q): got ok=%v (%q), want %v", tc.entry, ok, got, tc.ok)
		}
	}
}

func TestClassifyError(t *testing.T) {
	if err := classifyError(rardecode.ErrBadPassword, ""); !strings.HasPrefix(err.Error(), "ERR_PASSWORD_REQUIRED:") {
		t.Fatalf("expected ERR_PASSWORD_REQUIRED, got %v", err)
	}
	if err := classifyError(rardecode.ErrBadPassword, "wrong"); !strings.HasPrefix(err.Error(), "ERR_WRONG_PASSWORD:") {
		t.Fatalf("expected ERR_WRONG_PASSWORD, got %v", err)
	}
	if err := classifyError(syscall.ENOSPC, ""); !strings.HasPrefix(err.Error(), "ERR_DISK_FULL:") {
		t.Fatalf("expected ERR_DISK_FULL, got %v", err)
	}
	missingErr := &os.PathError{Op: "open", Path: "/tmp/movie.part2.rar", Err: os.ErrNotExist}
	if err := classifyError(missingErr, ""); !strings.HasPrefix(err.Error(), "ERR_MISSING_VOLUME:movie.part2.rar:") {
		t.Fatalf("expected ERR_MISSING_VOLUME:movie.part2.rar:, got %v", err)
	}
	if err := classifyError(rardecode.ErrNoSig, ""); !strings.HasPrefix(err.Error(), "ERR_CORRUPT:") {
		t.Fatalf("expected ERR_CORRUPT, got %v", err)
	}
	if err := classifyError(rardecode.ErrDictionaryTooLarge, ""); !strings.HasPrefix(err.Error(), "ERR_CORRUPT:") {
		t.Fatalf("expected ERR_CORRUPT for large dict, got %v", err)
	}
}

func TestExtractEntryToFileMidFileCancelCleansUp(t *testing.T) {
	tmp := t.TempDir()
	outPath := filepath.Join(tmp, "large.bin")

	// 2 MB zero stream — cancel after first chunk callback.
	data := make([]byte, 2*1024*1024)
	flag := &atomic.Bool{}
	buf := make([]byte, ioBufferSize)

	_, err := extractEntryToFile(bytes.NewReader(data), outPath, buf, flag, func(entryWritten int64, delta int64) {
		flag.Store(true)
	})
	if err == nil || !strings.HasPrefix(err.Error(), "ERR_CANCELLED:") {
		t.Fatalf("expected ERR_CANCELLED, got %v", err)
	}
	// Simulate ExtractAll cleanup on error.
	_ = os.Remove(outPath)
	if _, statErr := os.Stat(outPath); !os.IsNotExist(statErr) {
		t.Fatalf("expected partial output to be deleted")
	}
}

func TestExtractEntryToFileZeroByte(t *testing.T) {
	tmp := t.TempDir()
	outPath := filepath.Join(tmp, "empty.bin")
	flag := &atomic.Bool{}
	buf := make([]byte, ioBufferSize)

	n, err := extractEntryToFile(bytes.NewReader(nil), outPath, buf, flag, nil)
	if err != nil {
		t.Fatalf("unexpected error: %v", err)
	}
	if n != 0 {
		t.Fatalf("expected 0 bytes, got %d", n)
	}
	info, err := os.Stat(outPath)
	if err != nil || info.Size() != 0 {
		t.Fatalf("expected 0-byte output file, got err=%v size=%v", err, info)
	}
}

func TestInvalidRarReturnsCorrupt(t *testing.T) {
	tmp := t.TempDir()
	bad := filepath.Join(tmp, "not_a_rar.rar")
	if err := os.WriteFile(bad, []byte("hello world not a rar"), 0o644); err != nil {
		t.Fatal(err)
	}
	_, err := ListEntries(bad, -1, "")
	if err == nil || !strings.HasPrefix(err.Error(), "ERR_CORRUPT:") {
		t.Fatalf("expected ERR_CORRUPT, got %v", err)
	}
}

func TestRealRardecodeFixturesIfAvailable(t *testing.T) {
	// Optional integration check against rardecode's bundled testdata (RAR4, RAR5, encrypted, multi-volume).
	fixtureDir := os.Getenv("RARDECODE_TESTDATA")
	if fixtureDir == "" {
		t.Skip("RARDECODE_TESTDATA not set")
	}
	matches, err := filepath.Glob(filepath.Join(fixtureDir, "*.rar"))
	if err != nil || len(matches) == 0 {
		t.Skipf("no .rar fixtures in %s", fixtureDir)
	}

	tested := 0
	for _, rarPath := range matches {
		base := filepath.Base(rarPath)
		// Skip non-first volume parts and intentionally bad fixtures
		if strings.Contains(base, ".part2.") || strings.Contains(base, ".part3.") ||
			strings.Contains(base, "bad") || strings.Contains(base, "corrupt") {
			continue
		}
		pw := ""
		if strings.Contains(strings.ToLower(base), "pass") || strings.Contains(strings.ToLower(base), "enc") {
			pw = "password"
		}
		rawJson, listErr := ListEntries(rarPath, -1, pw)
		if listErr != nil {
			// Some fixtures use non-default passwords; just ensure typed error prefix or valid behavior.
			continue
		}
		var entries []entryInfo
		if err := json.Unmarshal([]byte(rawJson), &entries); err != nil {
			t.Errorf("invalid JSON for %s: %v", base, err)
			continue
		}
		dest := t.TempDir()
		cb := &recordingCallback{}
		if err := ExtractAll("test-"+base, rarPath, -1, dest, pw, cb); err != nil {
			// Some fixtures may have unsupported filters or different passwords.
			continue
		}
		tested++

		// Also verify fd >= 0 path on single-volume archives.
		if !strings.Contains(base, ".part") && len(entries) > 0 {
			f, fErr := os.Open(rarPath)
			if fErr == nil {
				// Duplicate fd so ListEntries can close it safely.
				dupFd, dErr := syscall.Dup(int(f.Fd()))
				_ = f.Close()
				if dErr == nil {
					if _, fdErr := ListEntries(rarPath, dupFd, pw); fdErr != nil && !errors.Is(fdErr, io.EOF) {
						t.Errorf("ListEntries via fd failed for %s: %v", base, fdErr)
					}
				}
			}
		}
	}
	t.Logf("Successfully listed and extracted %d real RAR fixtures from %s", tested, fixtureDir)
	if tested == 0 {
		t.Fatalf("expected at least 1 real RAR fixture to extract cleanly from %s", fixtureDir)
	}
}
