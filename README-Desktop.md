# Playit Desktop 1.2.0 • Glass preview

A lightweight, native Rust/Tauri Windows music player maintained by Rajdeep Mandal. A stand-alone portable release, no installer required. Extract the archive and open Playit.exe. Windows x64 and Microsoft Edge WebView2 are required. The preview is unsigned.

## Improvements

- Polished glossy interface, accessible controls, and responsive library layout.
- Local and user-authorized HTTPS music sources, source-quality disclosure for supported lossless formats, and no forced equalization or artificial upsampling.
- Local listening history and statistics; explicit opt-in to authenticated phone/PC history sync, account-isolated metadata, deduplicated uploads and history removal.
- Optional self-hosted Playit Sync server with SQLite; server source and HTTPS deployment instructions included. A live hosted endpoint and updated Android client are required for actual cross-device synchronization.

The player is not associated with Spotify and does not include any music catalog or media files. The built-in platform audio stack may resample or process audio; the app does not promise bit-perfect or greater-than-source quality. The existing Android APK remains the latest stable release.

## Source and license

Matching desktop and server sources, lockfiles, tests and build documentation are in the release source ZIP (GPL-3.0). Android original source: https://github.com/YO-its-raj/playit/releases/tag/android-source-2026-12-27. Upstream acknowledgment: Mochy Music by realidkroo and contributors.

This is a preview, not a native-device or audio-hardware certification. The Windows workflow builds and tests the code before release.
