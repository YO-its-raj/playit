# Playit Android 1.2 — Studio Preview
**Separate test install only.** Maintained by Rajdeep Mandal, based on Mochy Music by realidkroo and contributors (GPL-3.0). Package: com.mochy.mochymusic.playitpreview. Label: Playit Preview. ARM64 FOSS Fast (preview-only installer permission removed), debug-signed for testing, no stable update signature. Do not uninstall your existing Playit.

- Studio glass Home hub, quality readout from observed source format/bit depth/rate, and existing audio output controls. Lossless depends on source and hardware, not artificial upsampling.
- Optional trusted HTTPS Playit sign-in, library sync, opt-in listening history, retained history stats and account-scoped cloud clear.
- Retains original application code/credit. No production signing secrets or music assets included; 3 optional incidental sounds are silent in this preview.
- Full native compile, badging and APK signature verification are required before publication by this workflow. Real device UI, audio hardware, Keystore, and live network end-to-end tests remain outstanding.

Source ZIP includes exact original recovered overlay, pinned base reconstruction, integration source and regression tests. Server and Windows source: https://github.com/YO-its-raj/playit/tree/playit-desktop-v12. Android and desktop require a separately deployed trusted HTTPS sync server configured with your own Playit account. No hosted server or unauthorized music catalog is bundled. Stable Android APK remains Latest.
