# Playit for Android

**Made by Rajdeep**  
Made with love in India

This Android fork is based on [Mochy Music by realidkroo](https://github.com/realidkroo/Mochy-Music/tree/2961b853b937c99aef86232406f4e6ec9fb68255). UI modifications dated 17 December 2026. See the [original project credits](README.md) and [GPL-3.0 license](LICENSE).

## Choose a look

Open **Settings → Customize → Music style**. On the Green home screen the Playit mark in the top left opens Customize directly.

| Style | Home and navigation | Now playing |
| --- | --- | --- |
| Green | Black background, compact shortcuts, filter chips and labeled tabs | Square cover, artwork gradient, shuffle, previous, play, next and repeat |
| Rose | Listen now layout, rose accents and rounded artwork | Apple Music style background and a volume slider |
| Playit | Original carousel and floating navigation | Flagship controls and stacked cards |

Tap a style preview to change the app. The **Now playing style** buttons let you mix the player from one look with the home screen from another. Tap the color code to enter your own six-digit hex color. **Reset** restores the active style's initial settings.

Green shows up to four rows of shortcuts. The rows fill as you build your library and listen. Home filters appear as matching sections become available. When a look module controls the theme, turn it off under Modules to see the built-in styles.

Cover rounding, playlist layouts, Home styles, fonts, blur, gestures and animation controls are further down the Customize page. To use the full player editor, start a track and open Player styles.

Search, streams, library, downloads, queue, background audio and synced lyrics use Mochy’s own services and the bundled Essentials pack. No Spotify account is needed for the Green style. Online results depend on the configured providers.

## Playit controls

- Choose **Kinetic Lyrics** in Music style for timed lines, adjustable type, a local image or looping video, and the waveform. Tap a line to seek. **+ Mark** saves a position privately on this phone. Full scans run for local tracks or on unmetered networks. The scrubber stays usable without analysis. Battery saver disables scans and background video. Photo icons are pinned home shortcuts.
- Use **Lyrics** and **Queue** at the top of the portrait player. Tap the selected page again to close it.
- On Home, use **Moods** for a mix, **AI picks** for on-device preference ranking, **Queues** to save and switch local playback snapshots, or **Sound** for transitions, Audio Lab and sleep. Flow alternates saved favorites and history picks and requests further tracks through the existing recommendation providers. Sound radio uses available analyses and estimated attributes. Recommendations depend on library size, network availability and the selected providers.
- **Jam** works on the same Wi-Fi. Share the link or six-digit code. Members can vote and move suggestions before the host queues them. **Connect** opens existing paired-device controls. This build does not include a new desktop client or an account relay.
- **Accounts** opens supported music imports and sync. The upstream social server requires official signing. Its accounts and official module store remain unavailable to forks. Existing provider checks are unchanged.
- Search groups matching versions in song results. Early skips count from this build onwards. MP3 edits support saving a separate ID3v2.3 or v2.4 copy with title, artist, album, genre and a local cover. The original file remains intact.
- The player warms up to three upcoming streams and three eligible Home shortcuts. Data saver and network conditions can restrict this. The byte budget targets 12 seconds where bitrate is known. Settings control LRU cache size.

## Build the Android app

Use JDK 21, Android platform 37.0, build-tools 36.0.0, platform-tools, NDK 27.0.12077973 and CMake 3.22.1. Keep the checkout path short on Windows. Set ANDROID_HOME or point sdk.dir in local.properties to your SDK. The accompanying Gradle init script selects minor version zero for SDK 37.

```powershell
.\gradlew.bat -I sdk37.gradle --no-configuration-cache :app:compileArm64FossDebugKotlin :app:assembleArm64FossDebug
```

The APK is under `app/build/outputs/apk/arm64Foss/debug/`. This variant uses Mochy's existing debug application ID `com.mochy.mochymusic.debug` and displays as **Playit**. It can coexist with the regular release. A locally rebuilt APK is signed by your own debug key, which may differ from the key used for a previous debug install. No signing keys or local build caches are included in the source archive.
