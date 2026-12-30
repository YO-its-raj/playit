# Playit for Android ARM64

**Made by Rajdeep**  
Made with love in India

## Try it

- **Settings → Customize → Music style → YT Music** selects a dark, red-accented layout. Home and player presets can be mixed. In the Playit portrait player, the bottom dock opens Lyrics or Queue. The top controls let you change pages again.
- **YouTube → Share → Playit** or **Home → YouTube link** opens a video from a watch, short, live, music or embed link. A timestamp like `?t=1m30s` starts at 90 seconds. A link with a video and a playlist selects the video. Catalog access, region, account and provider limits still apply. A share link doesn't grant access to a private or restricted video.
- **Settings → Customize → Music style → Kinetic Lyrics** keeps the other players available. Tap the pills below the lyrics to switch to scrolling, rotate layouts, change camera, set Beat intensity or adjust timing. Swipe the pill row horizontally on smaller screens. A positive offset advances the words. Tap an adjacent line to seek. Battery saving can disable motion.
- **Home → Smart Music** lets you find tracks with chips or a prompt. Try “Make a 30-minute rainy study mix”, “Queue next 5 rock songs” or **Like this song**. Review the results before applying them. The length is an upper bound. A small library can produce a shorter mix.
- **Vocal remover** needs a local song of known duration up to 20 minutes. Pause, open Smart Music, tap Separate and stay on that panel. After separation, use Karaoke, Solo vocals, the two sliders or Original. Changes apply when a slider is released. Repreparing the track can cause a brief pause. Local WAV cache can use about 21 MB per minute for both tracks, plus temporary decode space. Android can evict cached stems.
- Automatic upstream APK updates are disabled. Install future Playit APKs manually. The original app ID and signing identity were retained for upgrades. Project credits and licenses remain in the source and About screen.

## Architecture and integration order

1. **Navigation and input**. `MainActivity.kt`, `playback/VideoLink.kt` and `playback/OpenVideo.kt` route supported links to the existing player. A failed lookup leaves the queue alone. `ui/player/BottomSheetPlayer.kt` opens pages in the existing sheet. `ui/screens/PlayitHub.kt` hosts the search and paste panels.
2. **Lyrics**. `lyrics/` supplies existing LRC and word timing parsers. `ui/player/kinetic/KineticPanel.kt` prefers synced user edits and provider cache, requests LRCLIB when enabled and needed, and falls back to animated track text. `KineticClock.kt` binary searches the current position plus the track offset, then integrates a damped camera spring. A seek resets velocity. The camera presets are Follow, Stream, Subtle and Off.
3. **Rendering**. `KineticAudio.kt` reads PCM from the existing audio tap on a worker coroutine and estimates RMS, low-band peaks and beat intervals. No microphone is needed. Hardware offload or unavailable PCM can suppress beat response. `KineticView.kt` uses Android Canvas and text bounds prepared off the frame loop. Auto cycles Slam, Arc, Typewriter, Echo and Split. Display timing follows Android frame callbacks. A device trace is needed to measure sustained frame rate.
4. **Indexing**. `smart/LocalPcm.kt` decodes a local 10-second sample. `smart/Spectral.kt` and `smart/ClapEncoder.kt` compute Slaney log-mel features and matching text/audio embeddings. `smart/VibeIndex.kt` schedules charging, idle and space constraints through WorkManager. It defers jobs during playback. The index refreshes periodically and can be requested after a model download. Streamed songs use saved library metadata and recent history. Playit never downloads a stream for embedding or separation.
5. **Retrieval and commands**. `smart/LibraryAssistant.kt` ranks available songs using cosine similarity, matching tags and metadata. Local rules handle common prompts. Optional Ollama receives only the prompt via the loopback address `127.0.0.1:11434`. It requires an already running server with `qwen2.5:3b`. The switch does not install this model. Invalid results and connection failures fall back to local rules. `smart/SmartPanel.kt` applies the confirmed result to the existing queue or library.
6. **Separation**. `smart/Stems.kt` runs a stereo STFT at 44.1 kHz, predicts vocal magnitudes, applies a bounded ratio mask and reconstructs two aligned PCM files. `smart/StemReader.kt` and `playback/LocalBypassDataSource.kt` mix the two sample streams as Media3 reads them. The original recording is preserved. This is a two-part vocal/backing separator.

## Model choices

The APK includes the ARM64 ONNX runtime. Model files stay outside the installer. `smart/ModelPacks.kt` pins model revisions, byte lengths and SHA-256 hashes. Downloads start on request and report progress. A cancelled or corrupt file is discarded. Inference uses a background dispatcher and a mutex with one intra-op and inter-op thread each.

| Feature | Optional download | Fallback |
| --- | --- | --- |
| Vibe and similar songs | [Quantized CLAP HTSAT unfused](https://huggingface.co/Xenova/clap-htsat-unfused/tree/main/onnx), about 162 MB including the text model and tokenizer | Search metadata, library genres and local signal estimates |
| Mood, genre and voice chips | Same CLAP pack for zero-shot labels. Tempo and energy use the existing signal analyzer | No separate DistilHuBERT or Essentia package. Predictions from a short excerpt can be inaccurate |
| Prompt interpretation | [Ollama structured output](https://docs.ollama.com/capabilities/structured-outputs) on an optional local service | Local parsing, no cloud key |
| Karaoke | [Open-Unmix vocals](https://huggingface.co/MixDirective/open-unmix-umxhq-vocals-onnx), about 36 MB | Original audio if storage, RAM or local access is insufficient |

CLAP preprocessing follows the [checkpoint configuration](https://huggingface.co/Xenova/clap-htsat-unfused/blob/main/preprocessor_config.json) and [feature extractor](https://github.com/huggingface/transformers/blob/main/src/transformers/models/clap/feature_extraction_clap.py). The selected quantized model is the unfused HTSAT export. Test model accuracy with representative recordings before using labels as ground truth.

## Data contracts

The rebuildable SQLite file `playit-vibes-1.db` is separate from the song library. A song's stamp includes its source, modification time, duration, title, genre and both encoder hashes. Missing songs and mismatched stamps are removed when indexing runs. Normalized float32 values are little endian. The 512 dimensions occupy 2,048 bytes per vector plus database overhead. Search uses a linear dot-product scan on a worker.

```sql
CREATE TABLE features(
  id TEXT PRIMARY KEY, stamp TEXT NOT NULL, bpm INTEGER,
  energy REAL, vocal REAL, tags TEXT,
  embedding BLOB CHECK(embedding IS NULL OR length(embedding)=2048)
);
```

The assistant accepts exactly these fields. Allowed actions are `CREATE_PLAYLIST`, `QUEUE_NEXT` and `FILTER_LIBRARY`. Limit is an integer from 1 to 100. Maximum BPM is 0 through 300, with 0 meaning no cap. Playit reads a duration from the original prompt, then chooses real song IDs locally. Generated song IDs, paths, commands and unexpected keys are rejected.

```json
{"action":"CREATE_PLAYLIST","vibe_query":"rainy study","filters":{"max_bpm":105,"mood":["chill","focus"]},"limit":30}
```

## Verification

The JVM checks in `tools/playit/EngineChecks.kt` cover YouTube URL and timestamp parsing, invalid hosts and IDs, backwards seeks, camera reset, layout rotation, FFT inversion, mel dimensions and normalized vectors. Host checks also ran the downloaded ONNX models on synthetic audio, tested strict prompt parsing, checked odd-byte WAV reads and verified that reconstructed vocals plus backing were within one PCM16 unit of the source test signal.

An Android handset was unavailable. Test both cold and warm Android shares, tap the bottom dock with gesture and button navigation, seek and change tracks with synced lyrics, and confirm that per-track offsets survive restarting. Check idle jobs, local model installation, Ollama, real recordings, storage pressure, interrupted separation and battery saver. Measure frame times and audio underruns before claiming sustained 60 FPS or zero playback impact.

See `MUSIC-STYLES.md` in the source archive for local build instructions, APK identity, third-party credits and the previous Playit features.
