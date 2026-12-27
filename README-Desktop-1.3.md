# Playit Desktop 1.3.0 — Discovery Preview

Portable Rust/Tauri Windows x64 player maintained by Rajdeep Mandal. Use direct Playit.exe or extract the ZIP. Requires WebView2; unsigned.

- New cross-provider discovery for Spotify, Apple Music and YouTube Music: search from Playit and open official results in the registered system browser.
- Save and reopen direct provider share links as local metadata-only bookmarks; tracking parameters are removed and native destinations are allowlisted.
- Retains glossy 1.2 interface, source quality diagnostics, local authorized audio, history, stats and optional account sync.
- No provider audio is downloaded, extracted, bundled, or played inside this app. Official provider playback may require a subscription/sign-in, and availability depends on service and region. Do not enter provider credentials into Playit.
- Secure Playit account history sync requires a separately deployed trusted HTTPS server; source and SQLite deployment guides included.

The native CI build and checksum must pass before publication. Browser preview and regression tests do not substitute for physical Windows launch/codec or live hosted sync testing.

Source GPL-3.0, including matching desktop and server code, lockfiles, tests and build documentation. Android source and credit: https://github.com/YO-its-raj/playit/releases/tag/android-source-2026-12-27. Existing Android APK remains Latest. No music catalog is hosted by Playit.
