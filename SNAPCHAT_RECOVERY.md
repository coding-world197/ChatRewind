# Snapchat Memories Recovery (ChatRewind 4.9.7)

Where: **Download tab -> "Snapchat Memories recovery" card -> Open**. Everything runs on the phone. Nothing is uploaded.

## What the user does
1. On accounts.snapchat.com open **My Data**. Turn on **Export your Memories** and **Export JSON files**, then request the export.
2. Download **every** ZIP Snapchat provides (mydata~...zip, -2, -3 ...). Only the first one (no number) holds `json/memories_history.json`.
3. In ChatRewind: select all ZIP files, select an output folder, tap **Start recovery**.
4. Read the results card, tap a file to open it. Everything is in `ChatRewind-Snapchat/` inside the chosen folder.

## Output folder
- `Originals/` : photos and overlay files exactly as exported (never changed).
- `Recovered/` : photos with date + GPS written into the file (EXIF), `<name>-merged.jpg` when a caption/sticker overlay was merged, and videos (unchanged copies).
- `recovery_report.csv` : one row per file: date (UTC), latitude, longitude, whether it was matched, whether metadata is inside the file, overlay status.

## How it works (what the export really contains)
- Files are in `memories/` named `YYYY-MM-DD_<uuid>-main.<ext>` and `...-overlay.png`. The overlay is a separate transparent image (caption/stickers).
- `memories_history.json` has, per memory: Date (UTC), Media Type, Location (and empty download links). It has **no ID** that links a row to a file.
- The only link is time: the ZIP keeps each file's time of day. ChatRewind matches ZIP timestamps with the JSON dates (tolerance 3 s, learns a constant offset if the ZIP clock is shifted, one row per file, photo/video type must agree, file-name day must agree within 1 day). Files that cannot be matched safely are still recovered, without date/GPS. Dates are never guessed.
- Location `0.0, 0.0` is treated as "no location".
- ZIPs are read directly (no extraction to disk), file names are only labels (no path traversal possible), the JSON is size-limited, and large ZIPs are read through a file descriptor, or copied to cache only if the phone does not allow that.

## Implemented
ZIP import (Storage Access Framework, several ZIPs), output folder (SAF, no storage permission), progress + cancel, date matching, EXIF date/offset and GPS for JPEG, overlay merge for JPEG/PNG/WebP photos, videos kept unchanged, results with counts, notes and a list to open files, CSV report, resume (files already in `Recovered/` are skipped), per-file error handling (one bad file never stops the rest).

## Known limitations
- Date/GPS are written **inside** photos only for JPEG. For PNG/WebP/GIF/HEIC and for videos they are in `recovery_report.csv` only (Android's ExifInterface cannot write them, and videos are not re-encoded).
- Overlays are **not merged into videos** (would need re-encoding). They are kept separately in `Originals/`.
- Snapchat does not export the overlay's position, size or rotation. The overlay is scaled to cover the photo. If its shape differs by more than 1% the result is marked **approximate**. If it differs by more than 10% it is not merged.
- Some overlays are in a Snapchat-internal format that Android cannot decode; those are listed in Notes and kept in `Originals/`.
- Times inside photos are written in the phone's current time zone (the offset is stored too). File-name dates are UTC and can differ by a day.
- JSON rows without a file (deleted memories) cannot be recovered. Files without a row get no date.
- Processing runs while the app is alive. If Android stops the app in the background, start again: finished files are skipped.

## Files
New: `SnapRecovery.kt` (state + engine), `SnapMatcher.kt` (time matching, pure Kotlin), `SnapRecoveryScreen.kt` (screen), `snap-recovery-tests/`, this file.
Changed: `DownloaderScreen.kt` (entry card + opens the screen), `app/build.gradle.kts` (version 4.9.7 / 42 only). No new dependencies, no new permissions.

## Build
Push to GitHub as before (Actions builds the APK) or run `./gradlew assembleDebug` in Android Studio.
