# Reddit Post: Full Audit and Fixes Across All 40 Offline Tools

## Title
Bug Fixed - Full Audit and Fixes Across All 40 Offline Tools

## Platform
TV and Mobile

## Post

Good Day Community,

### What changed
I went through every single tool in the offline Tools section and fixed a wide set of bugs across PDF, Image, Video, Audio, and built-in utilities.
This update is available on both the mobile and TV versions of the app across Google Play, Amazon, and FOSS builds.

### Video tools fixes
* I fixed a bug in Change Video Speed where sped-up or slowed-down videos still played back at normal speed.
* Video speed changes now scale playback timing properly from 0.25x ultra slow up to 4.0x timelapse.
* When audio is left unmuted during a speed change, the audio now adjusts to stay in sync with the video.
* I fixed Crop Video and Rotate Video so portrait phone videos keep their proper upright orientation instead of saving sideways.
* I corrected the 270 degree rotation label so it matches the actual rotation direction.
* I fixed Trim Video so clips start cleanly without green or frozen frames and keep audio in sync.
* I improved Join Videos so clips with different resolutions, orientations, or missing audio tracks combine smoothly without corruption.
* I fixed Video to GIF so it stops immediately at the chosen end time instead of decoding the rest of the video and now uses an adaptive color palette for much cleaner colors and accurate playback speed.
* Video and audio tools now also show the file duration before processing and validate start and end times cleanly.

### PDF tools fixes
* I fixed Watermark PDF so watermarks actually appear clearly on every page, including large image-based PDFs and rotated pages.
* I added options for watermark opacity, color, and layout style including centered diagonal, tiled, and corners.
* All PDF tools now prompt for a password when you open an encrypted PDF instead of failing silently.
* I fixed Markdown to PDF so bullet points render cleanly and tables are no longer dropped.
* I fixed PDF to Word so exported documents open cleanly without formatting errors and warn you if a scanned PDF has no selectable text.
* I improved Word to PDF so line breaks, tabs, tables, and punctuation carry over cleanly without text running off the page.
* I fixed Extract Images from PDF so nested images inside documents are found without creating duplicate copies.
* I fixed Searchable OCR PDF and PDF to Images so tall or rotated pages keep their proper aspect ratio and text alignment.
* I improved Images to PDF, Merge PDF, Split PDF, Lock and Unlock PDF, Crop Margins, Remove Blank Pages, and Edit and Sign PDF with clearer error messages, page counts, cancellation, and safer page sizing.

### Image tools and privacy fixes
* I fixed a serious bug in Remove Location from Photos where choosing to save cleaned copies could overwrite the original photo in place.
* Choosing cleaned copies now always leaves the original photo untouched and saves a separate cleaned copy.
* Location removal now strips additional GPS tags and embedded XMP location metadata as well.
* I added a dedicated Android TV layout for the EXIF and location removal screen.
* I fixed Compress to Exact Size so choosing PNG converts cleanly to JPEG with a clear notice instead of saving mismatched file data.
* I fixed Resize Image so blank or zero dimensions are rejected safely and entering only width or height scales the other side proportionally.
* I fixed portrait photo orientation across Remove Background, Copy Text from Image, and Photo Collage so vertical photos no longer process sideways.
* I improved Scan QR Codes in Photos to handle transparent PNG QR codes, inverted dark-mode QR codes, and vertical barcodes.
* I fixed Photo Collage spacing so outer margins and inner borders match evenly, and added extra layout options for 5, 7, and 9 photos.
* I also fixed cloud and network folder saving for image compression and GIF creation.

### Audio tools fixes
* I fixed Voice Cleaner so partial noise reduction settings including the default 85 percent strength no longer introduce a metallic echo.
* I fixed Speed and Pitch so standard 48 kHz phone recordings and voice memos keep the exact pitch and speed you choose across the full range.
* I fixed Remove Silence so it trims leading silence as well and no longer cuts off the last half second of speech at the end of a recording.
* I fixed Cut Audio so tracks with embedded album cover art trim cleanly at the exact timestamps you enter.
* I improved Video to MP3, Convert Audio, and Join Audio to preserve audio endings cleanly across MP3, M4A, WAV, FLAC, and OGG, and added bitrate selection on Android TV.

### General reliability and offline privacy
* I removed a background telemetry component bundled by one of the offline image libraries so the entire suite remains strictly offline across all builds.
* I hardened release optimization rules so offline OCR and background removal work reliably in production builds.
* The completion dialog now lets you open a created file directly, open its local folder without locking navigation inside that subfolder, and open remote network folders when saved over the network.
* I also improved keyboard handling, temporary file cleanup, and Android TV D-pad focus across the Tools Hub and tool screens.

Thank you and kind regards
