# Playit Desktop 1.4.0 — Native Preview

A Windows x64 portable preview with an original black and electric-green glass interface. Download Playit.exe or extract Playit-Windows-x64.zip. Requires Microsoft Edge WebView2. The preview is unsigned; verify the published SHA-256 checksums before running it. The stable Android release is unchanged.

- Native local audio playback using Rust, Rodio, CPAL and Symphonia. WAV, FLAC and AAC decoding and seeking were verified with generated silent fixtures, including 24-bit/96 kHz FLAC. Output depends on the actual Windows device and resampling configuration; bit-perfect output is not guaranteed.
- Import owned audio and add authorized HTTPS audio streams inside Playit. Compatibility playback uses the web audio engine. Official provider discovery opens the provider separately; their commercial catalogs and subscriptions are not included.
- Optional Playit-specific sign-in, library/history synchronization, history privacy controls, export and SQLite backups. A compatible HTTPS sync server must be configured and accounts provisioned by its operator. This package includes server source and deployment documentation; no hosted service or indefinite uptime is promised.
- Database passwords use salted scrypt verifiers, token digests, HTTPS and per-account access controls. Metadata is not end-to-end encrypted; the server operator can access it. See sync/PRIVACY.md and sync/DATA-OWNERSHIP.md.
- Source includes the desktop and sync implementation, dependency locks, tests, and license. Original Android upstream credits remain unchanged.

This is a prerelease, not an in-place Android update. Physical Windows audio output and GUI behavior still need device testing.
