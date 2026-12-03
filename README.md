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
- Optional ad appended to the end of an export:
  - image ad: 5-second still
  - video ad: full selected video, audio removed
- SRT subtitle file import and timed subtitle rendering burned into the main video segment
- Local speech recognition:
  - compact Russian Zipformer model (~26 MB download)
  - multilingual Whisper Tiny model (~100 MB download) for Russian, Tajik, English, Ukrainian and other Whisper languages
  - first model download requires Internet; recognition itself runs offline afterwards
- Visual highlight proposal: samples low-resolution frames, scores visual change/detail, and selects up to 5 non-overlapping short clips
- Film catalog search for 1980–2026 using public Wikidata metadata
- Internet Archive video-copy discovery for records whose uploader metadata declares Public Domain Mark, CC0, CC BY or CC BY-SA; uploader claims are not independent proof of rights
- Rights-review gate: user must open/review the source and confirm they have permission to download, edit and use the footage before download starts
- Automatic film-to-short pipeline: after a confirmed download, JARVIS reads duration, optionally generates local subtitles if the chosen ASR model is already installed, analyzes scenes, chooses the highest-scoring valid scene, renders one vertical 9:16 clip, and saves it to Gallery
- A film is marked as used only after its clip successfully exports; failed production does not consume the no-repeat entry
- Persistent no-repeat film ledger keyed by Wikidata ID; after a clip is successfully exported for a selected film, that film is marked as used and hidden from future selection
- Ad relevance filter: compares a user-entered ad description with recognized/subtitle text in each proposed clip; weak matches are skipped
- Exports saved through Android MediaStore to Movies/JARVIS Content Farm
- GitHub Actions debug APK build, arm64-v8a native libraries

## Current limitations
- Scene ranking is currently a lightweight visual heuristic, not a semantic video-understanding neural network. It can prefer visually active/high-detail moments but cannot reliably understand plot, jokes, faces, or emotional context.
- Ad matching is text-based: it needs an ad description and transcript/SRT. It does not yet inspect the visual contents of an ad image/video.
- Internet Archive search is limited to uploader-declared reusable licenses. This is not independent rights verification; the user must inspect the source and confirm their permission before download and processing. A matching metadata license alone is not enough.
- The no-repeat ledger marks a film after a successful export when the user selected that film in the catalog. The app cannot automatically identify a movie from an arbitrary video file yet.
- Whisper Tiny is a multilingual model, but transcription quality varies by language, microphone/audio quality, accents, and noise. Tajik support is provided by Whisper's language code; it still needs testing with real Tajik samples.
- The multilingual Whisper download is much larger than the Russian-only model and may take time/storage. Models are stored in app-private storage and are not bundled in the APK.
- Rendering and ASR have not yet been device-tested on the target phone. GitHub Actions verifies compilation, not real-world media compatibility, accuracy, speed, or thermal behavior.
- Use footage and ad assets you own or are authorized to edit and publish.

## Build
Minimum Android API: 28. Open in Android Studio with JDK 17 and Android SDK 35, or run:

```bash
gradle assembleDebug
```

APK output: `app/build/outputs/apk/debug/app-debug.apk`.

## Next engineering stages
1. Build and test the new APK.
2. Test Russian and multilingual transcription on real sample videos, especially Tajik speech.
3. Measure scene-selection quality and phone temperature/performance.
4. Upgrade visual heuristics to a compact semantic model if memory and speed permit.
5. Add ad visual understanding, production queue, retry/resume, and measured throughput controls.


## Поиск и получение разрешённых видеокопий

JARVIS может искать видеоматериалы в Internet Archive по названию фильма и годам 1980–2026. В выдачу допускаются только записи с явной лицензией Public Domain Mark, CC0, CC BY или CC BY-SA. Лицензии NC (некоммерческое использование), ND (запрет производных работ) и неизвестные лицензии не допускаются к загрузке.

Перед загрузкой приложение показывает страницу источника и лицензию. Поля прав и лицензии в Internet Archive заполняются загрузившим материал пользователем и сами по себе не доказывают правообладание. Пользователь обязан проверить первоисточник и условия лицензии. Поиск/загрузка не обходят DRM и не получают копии из платных стриминговых сервисов.

После ручного подтверждения проверки прав копия скачивается в приватную папку приложения `files/licensed_films`. Затем JARVIS автоматически анализирует кадры, выбирает один лучший фрагмент, при наличии уже установленной ASR-модели создаёт субтитры, монтирует вертикальный MP4 и сохраняет его в галерею. Фильм отмечается использованным только после успешного экспорта. Если модель распознавания ещё не установлена, ролик создаётся без автоматически распознанных субтитров. Отсутствие подходящей записи означает, что JARVIS не должен подменять её нелицензированным фильмом.
