# JARVIS CONTENT FARM

Personal Android video-production app for the owner's phone.

## Target
- Android phone: 8 GB RAM / 256 GB storage
- Runs while the app is open
- No Termux and no mandatory paid APIs
- Daily target: 10 finished vertical videos
- Final export: Android Gallery, Movies/JARVIS Content Farm

## Current milestone
The first native Android foundation includes:
- Kotlin + Jetpack Compose dashboard
- Source-video picker
- Advertising video/image picker
- Android MediaStore gallery export path
- GitHub Actions debug APK build

The current gallery action copies the selected source video as a storage-path test. It does **not** yet produce an edited video. AI scene selection, cutting, subtitles, ad composition, and final rendering remain to be implemented and tested.

## Build
Open in Android Studio with JDK 17 and Android SDK 35, or run:

```bash
gradle assembleDebug
```

APK output: `app/build/outputs/apk/debug/app-debug.apk`.

## Integrated production pipeline (planned)
1. Import user-provided or otherwise authorized footage.
2. Analyze scenes and rank moments with locally runnable open models.
3. Transcribe speech and generate timed subtitles.
4. Compose the supplied ad asset into a vertical 9:16 edit.
5. Render MP4 on-device and save it to Android MediaStore.
6. Measure thermal, memory, battery, and throughput on the target phone.

Model weights are not bundled yet. Model licenses, memory requirements, and measured performance will be checked before selecting the local model stack.
