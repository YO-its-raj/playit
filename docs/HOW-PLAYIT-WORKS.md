# How Playit works

[Android code](../app/src/main/kotlin/com/mochyy/mochymusic/) · [Windows code](../desktop/native/src/) · [Download builds](https://github.com/YO-its-raj/playit/releases)

Playit has two native players. Each owns its playback engine and library. They exchange music data and playback commands when you pair them over Wi-Fi.

## Follow a song from tap to speakers

| Step | Android · Kotlin | Windows · Rust |
| --- | --- | --- |
| Choose a song | [Home screen](../app/src/main/kotlin/com/mochyy/mochymusic/ui/screens/HomeScreen.kt) and [Playit shortcuts](../app/src/main/kotlin/com/mochyy/mochymusic/ui/screens/PlayitHub.kt) | [Home](../desktop/native/src/pages/home.rs) and [player controls](../desktop/native/src/shell/playback.rs) |
| Prepare playback | [MusicService](../app/src/main/kotlin/com/mochyy/mochymusic/playback/MusicService.kt) manages Media3 playback, buffering and prefetching. [Quality rules](../app/src/main/kotlin/com/mochyy/mochymusic/playback/StreamCacheQuality.kt) check cached formats. | [Backend](../desktop/native/src/backend.rs) handles requests. [Stream selection](../desktop/core/src/youtube/innertube.rs) ranks supported formats and checks availability. |
| Decode and mix | [Crossmix](../app/src/main/kotlin/com/mochyy/mochymusic/playback/CrossmixDirector.kt) coordinates transitions. [Peak guard](../app/src/main/kotlin/com/mochyy/mochymusic/eq/audio/StereoPeakGuard.kt) reduces gain on both channels together. | [Decoder](../desktop/native/src/audio/decode.rs), [equalizer](../desktop/native/src/audio/eq.rs) and [output](../desktop/native/src/audio/output.rs) prepare the device audio. |
| Update the screen | [Player controls and queue](../app/src/main/kotlin/com/mochyy/mochymusic/ui/player/) and [kinetic lyrics](../app/src/main/kotlin/com/mochyy/mochymusic/ui/player/kinetic/) | [Native UI](../desktop/native/src/ui/) and [renderer](../desktop/native/src/gfx/) |

Preloading retrieves a small part of upcoming songs before you select them. That can shorten the delay after a tap and use extra bandwidth. The available recording, network and output device still determine quality and delay.

## Change a feature

- **Discovery and DJ mode.** Start with [SmartPanel](../app/src/main/kotlin/com/mochyy/mochymusic/smart/SmartPanel.kt) and [LibraryAssistant](../app/src/main/kotlin/com/mochyy/mochymusic/smart/LibraryAssistant.kt). Android uses library history and tags, with optional [audio similarity](../app/src/main/kotlin/com/mochyy/mochymusic/smart/VibeIndex.kt) for indexed tracks. Windows uses [listening history and genre recommendations](../desktop/core/src/recommend/) and adjusts transitions in the player controls.
- **Pairing and sync.** The [Android link code](../app/src/main/kotlin/com/mochyy/mochymusic/link/) and [Windows link code](../desktop/core/src/link/) handle pairing, permissions and library changes. See [what is shared](../desktop/NOTICE-PLAYIT.md#playit-wi-fi-sync) before testing with personal data.
- **Discord Rich Presence.** The [Windows toggle](../desktop/native/src/shell/settings_integrations.rs) starts off. When enabled, [the player](../desktop/native/src/shell/integrations.rs) builds a status and [the Discord worker](../desktop/core/src/integrations/discord.rs) sends it to the local Discord desktop client. It uses Playit’s public Application ID. For a paired phone, select **Control** on Windows. The phone's song appears on the PC user's Discord profile. Turning off sharing stops the updates.
- **Service integrations.** Browse [Android modules](../modules/) and [providers](../providers/). Some integrations need their own credentials. Keep personal settings, signing keys and tokens out of commits.

## Build from source

Clone the repository with a recent Git version that supports SHA-256 repositories, or use **Code → Download ZIP** on GitHub and extract it. Start at the folder containing `settings.gradle.kts` and `desktop/`.

```sh
git clone https://github.com/YO-its-raj/playit.git
cd playit
```

### Android ARM64

Open the root folder in Android Studio. The [cloud workflow](../.github/workflows/playit-sync.yml) uses JDK 21, Android platform 37.0, Build Tools 36.0.0, NDK 27.0.12077973 and CMake 3.22.1. Install those SDK components and configure the SDK path. Run the following from the project root. On Windows use `.\gradlew.bat` in place of `./gradlew`.

```sh
./gradlew -PplayitSyncPreview=true -I sdk37.gradle :app:assembleArm64FossDebug
./gradlew -PplayitSyncPreview=true -I sdk37.gradle :app:testArm64FossDebugUnitTest --tests 'com.mochyy.mochymusic.playback.StreamCacheQualityTest'
```

The APK appears in `app/build/outputs/apk/arm64Foss/debug/`. Local builds use your own signing key. To update a published Playit Sync installation in place, use the signed APK from Releases.

### Windows x64

Install Rust and a matching Windows compiler and linker. Follow the [Windows toolchain notes](../desktop/README.md#playit-build-and-checks). Run these commands from the repository root.

```powershell
cd desktop
cargo build --locked --release --manifest-path native/Cargo.toml --bin mochy-native
cargo test --locked --release --manifest-path native/Cargo.toml --lib
cargo test --locked --release --manifest-path core/Cargo.toml --lib -- integrations::discord link:: recommend:: stream_format_tests youtube::hls
```

With the default target directory, the executable is `desktop/native/target/release/mochy-native.exe`. The Playit release uses a different file name. A fork can set `DISCORD_CLIENT_ID` to its own public application ID before building. Never put a client secret or user token there.

## Check your change

1. Start a track, pause, seek and skip. Test a local file as well as a stream.
2. Open Discord Desktop and play a song. In Playit for Windows, enable **Settings → Integrations → Discord → Show on my profile**. Check that the status follows a track change. Turn the toggle off and confirm the activity clears.
3. For phone playback, pair both devices on trusted private Wi-Fi and enable remote control. Select **Control** on Windows and repeat the test with the phone playing.

Made by Rajdeep with love in India. Based on [Mochy Music by realidkroo](https://github.com/realidkroo/Mochy-Music) and [Mochy Desktop by ryukeicii](https://github.com/ryukeicii/Mochy-Desktop) and their contributors. See the [license](../LICENSE) and [notices](../NOTICE).
