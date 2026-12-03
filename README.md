# JARVIS CONTENT FARM

Personal Android video-production app for the owner's phone.

## Target
- Android phone: 8 GB RAM / 256 GB storage
- Runs while the app is open
- No Termux and no mandatory paid APIs
- Daily target: 10 finished vertical videos
- Final export: Android Gallery, Movies/JARVIS Content Farm

## Implemented foundation
- Kotlin + Jetpack Compose dashboard
- Source-video picker and ad-asset picker (video or image)
- Persistent URI permission attempt, when supported by the document provider
- Source-video duration and resolution metadata
- Manual trim range in seconds
- Media3 Transformer MP4 export
- Portrait 9:16 output with center crop (1080 × 1920)
- Optional ad appended to the end of each export:
  - image ad: 5-second still
  - video ad: full selected video, audio removed
- Batch action creates up to 5 evenly distributed clips, each no longer than 30 seconds
- SRT subtitle file import and timed subtitle rendering burned into the main video segment
- Exports saved through Android MediaStore to Movies/JARVIS Content Farm
- GitHub Actions debug APK build

## Current limitations
- Batch clips are evenly sampled by time; this is not AI scene detection or highlight ranking.
- The ad is appended as an ending segment, not an overlay/watermark on top of the main footage.
- Local ASR currently supports Russian speech using the small Zipformer model; other languages and AI scene/highlight ranking are not implemented yet.
- The first ASR model download requires Internet access. After the model is stored in app-private files, speech recognition itself runs offline.
- Rendering has not yet been device-tested on the target phone. GitHub Actions verifies compilation, not real-world media compatibility or performance.
- Use footage and ad assets you own or are authorized to edit and publish.

## Build
Minimum Android API: 28. Open in Android Studio with JDK 17 and Android SDK 35, or run:

```bash
gradle assembleDebug
```

APK output: `app/build/outputs/apk/debug/app-debug.apk`.

## Next engineering stages
1. Test ad composition and batch exports with varied source formats.
2. Add subtitle transcription and timed text rendering.
3. Evaluate local AI models for scene selection against phone memory and thermal limits.
4. Add production queue, retry/resume, and measured throughput controls.
