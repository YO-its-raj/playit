# Playit Desktop Preview 1.1.0

Made by Rajdeep Mandal. An independent, local-first desktop music player with a translucent dark UI, using Rust and the system WebView2 runtime instead of a bundled Chromium engine.

This is the first Windows development preview. The existing Android v1.0.0 release remains untouched. It does not impersonate Spotify, provide Spotify Premium, contain a streaming catalogue, or ship music. Use local files you own or authorized direct audio URLs. No third-party credentials or protected audio are bundled.

## Source and Windows build

Extract `Playit-Desktop-Source.zip` into an empty folder. Read `desktop/README.md`, install the official Tauri prerequisites (Windows MSVC C++ build tools, Rust, Node LTS, WebView2 runtime), then:

```powershell
cd desktop
npm ci
npm test
cargo test --manifest-path src-tauri/Cargo.toml
npm run tauri -- build --no-bundle
```

The Windows package produced by the workflow is portable and unsigned. The user may need the official Microsoft WebView2 runtime; do not bypass security warnings or disable Windows security. Performance varies with media codecs and hardware. No phone or Windows device benchmark is claimed.

## Playit accounts and sync

Accounts belong to your own instance of the included metadata-only server. Read `sync/README.md` to create a unique account and configure a shared trusted HTTPS endpoint. The service is not pre-hosted or globally available. The desktop and Android integration use the same v1 API. Sync transfers library metadata, likes, playlists and playback state, not music, private local paths or third-party login cookies. Local-only playback is available without an account.

## Android status

The Android integration overlay is a development artifact targeting the pinned upstream Mochy code and must be reviewed against Rajdeep's exact customized Playit source and signing key before an APK is built. No new APK is released or installed. Keep the existing Android version and data intact until an in-place update is verified. See `android/README.md` for details. The original Playit Android project credits and existing repo contents are preserved. 

The new components are distributed under GPL-3.0; see the included LICENSE. Playit's Android project builds on [Mochy Music by realidkroo](https://github.com/realidkroo/mochy-music), and the original project's attribution and license are retained.
