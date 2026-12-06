# JARVIS MOVIE FACTORY — Integrated Product Specification

## Product rule

Build the complete command-driven movie/series-to-Reels workflow in the existing FERMA Android application. Do not split the required engines into optional future phases or ship a UI-only demo. Existing working FERMA functionality must be preserved and extended.

The owner types one command, for example: **«Найди фильм или сериал»**. The application then runs the connected pipeline and saves a finished, clean MP4 plus its cover image.

## Owner defaults

- One-time ad-library setup: the owner imports an image or video advertisement once; it remains the default for subsequent jobs until replaced.
- Target duration: 30–60 seconds.
- Output: vertical 9:16 MP4, H.264/AAC where supported, saved to Android MediaStore / Movies/JARVIS Content Farm.
- Cover: a separate 9:16 or platform-ready cover image, saved beside the MP4.
- Branding: no JARVIS/FERMA logo, watermark, editor mark, or third-party promotional overlay on the exported video. Only the owner's selected advertisement and deliberately generated editorial text may appear.
- Default processing is on-device wherever practical; no mandatory paid API and no Termux.
- The app works while open and must expose progress, cancellation, retry and failure reasons.

## End-to-end command pipeline

1. **Command and intent parser** — accept a natural-language film or series search request; extract optional title, genre, year, language and content type.
2. **Film/series discovery** — search catalog metadata and discover playable video copies. A metadata hit is not a video source; report the difference honestly.
3. **Rights and source gate** — show source, uploader, license and evidence. Only allow automatic download/edit/export when the owner has verified permission or a clearly applicable public-domain/open license. Do not bypass DRM, paywalls, streaming restrictions or access controls. Unknown, NC, ND or otherwise incompatible terms are blocked from derivative promotional editing.
4. **Duplicate protection** — persistent local ledger with normalized title, release year, external catalog IDs (e.g. Wikidata/IMDb when available), content type, season, episode, source identifier and file fingerprint. For a film, reject an already-exported title/source. For a series, track each episode independently while also preventing accidental re-import of the same episode under a different filename. Mark an item used only after final export succeeds. Failed/cancelled jobs remain retryable.
5. **Source acquisition** — download only a verified permitted copy, or use a user-selected local/Dropbox source when an authorized connector and user permission are available. Resume interrupted downloads and verify file integrity.
6. **Media preparation** — probe duration, resolution, frame rate, audio tracks, orientation and corruption; normalize media for analysis without modifying the original.
7. **Speech and subtitle engine** — local multilingual ASR with timestamps; prioritize Russian, Tajik and English. Support imported SRT/VTT. Never invent dialogue. Show model download size, language coverage and on-device storage use.
8. **Scene and multimodal analysis** — detect scene boundaries, sample frames, analyze dialogue/audio and visual events, and associate recurring character candidates with confidence. Do not claim identity or plot understanding when the installed model only performs visual heuristics.
9. **Story intelligence engine** — build a time-ordered event map: participants, actions, conflict, stakes, relationships, cause/effect, uncertainty and evidence timestamps. Distinguish genuine semantic analysis from heuristic fallback in UI and export logs.
10. **Dramatic teaser planner** — select a coherent 30–60 second sequence with hook, minimum setup, escalation and cliffhanger. Avoid random highlight compilations, misleading cuts and major ending spoilers. Preserve dialogue context and causal continuity.
11. **Clip editor** — assemble selected moments, vertical 9:16 crop/reframe, pace cuts, normalize audio, add readable timed subtitles and optional transitions. Maintain source audio unless the owner chooses otherwise.
12. **Ad understanding and insertion** — persist the owner's one-time default ad. For image ads, create a timed still/overlay or end-card; for video ads, insert/overlay according to the owner's chosen placement and preserve intended ad audio only when enabled. Do not cover essential faces, dialogue subtitles or critical action. Ad relevance can use owner description plus available image/video understanding; if no reliable visual model is present, say so and use the configured safe placement.
13. **Cover generator** — create a distinct attractive cover from an authorized source frame or owner-provided artwork, with concise title text and legible contrast. Do not falsely depict scenes or add unlicensed external artwork.
14. **Quality-control engine** — verify output duration, aspect ratio, decodeability, audio, subtitle timing, black/frozen frames, accidental duplicate segments, ad presence, cover existence and absence of unwanted watermark/logo layers.
15. **Export and history** — save MP4 and cover to Gallery; record source, rights evidence, film/episode IDs, scene timecodes, model versions, ad asset hash, export status and output URI. Provide retry without consuming the no-repeat record on failure.

## Required engines in the same integrated release

- Command / intent parser
- Film catalog search
- Series / season / episode discovery
- Authorized source discovery and rights review
- Persistent duplicate-protection database
- Download manager with resume and integrity checks
- Media metadata / scene-boundary analyzer
- Multilingual ASR and subtitle synchronization
- Visual/audio feature extraction
- Story event-map and character-candidate analysis
- Dramatic teaser planner and spoiler guard
- Vertical video editor / renderer
- Owner advertisement library and insertion engine
- AI cover generator
- Export quality-control engine
- Gallery exporter
- Job queue, progress, cancellation, retry and history
- Settings and local model manager

All engines must be connected in one pipeline and represented in the same FERMA app. Do not mark a module complete merely because a placeholder class or button exists.

## Device and performance constraints

Target phone profile: Android, 8 GB RAM, 256 GB storage. Avoid loading multiple large models simultaneously. Use model profiles, lazy loading, memory checks, progress reporting and a clearly labeled lightweight fallback. Large model downloads are optional and user-visible; core editing/export must not require them. Do not promise a daily throughput until measured on the target phone.

## Honest capability labels

- **Metadata search**: found a catalog record, not necessarily a downloadable video.
- **Rights reviewed**: owner has checked and confirmed permission; metadata license alone is not proof.
- **Heuristic highlight**: technical visual/audio scoring only.
- **Story analysis**: only when semantic/multimodal analysis actually ran.
- **Cover generated**: a real image file exists.
- **Export complete**: MP4 and cover have been written and validated.

## Acceptance tests

1. Entering «Найди фильм или сериал» starts a job without requiring the owner to manually perform the editing steps.
2. The search result distinguishes film/series metadata from a real available source.
3. An already-exported film is not selected again; a series episode is not repeated, including when filenames differ.
4. Failed jobs do not poison the duplicate ledger.
5. An unauthorized or unclear source is blocked before download/edit/export.
6. A successful job creates a 30–60 second vertical MP4 and a separate cover image.
7. The persistent owner advertisement is included according to settings; replacing it changes subsequent jobs only.
8. The exported MP4 contains no app watermark, app logo or unrelated third-party ad.
9. Russian/Tajik/English subtitle behavior is tested with real samples; unavailable language/model capability is reported honestly.
10. The app validates the output and stores a complete history entry.
11. GitHub Actions builds the debug APK; a build passing is not represented as proof of device-level quality.
12. Real-device tests measure memory, heat, time, crashes and scene-selection quality on the owner's Android phone.

## Current FERMA baseline (from repository inspection)

FERMA already contains a Kotlin/Compose Android app, Media3 export, local ASR/model support, catalog search, Internet Archive reusable-license discovery with a manual rights-review gate, visual highlight heuristics, a preliminary narrative map, an ad picker, and a persistent no-repeat film ledger for successfully exported catalog films.

Known gaps that must be closed for this product: robust series/episode catalog and duplicate identity; true semantic/multimodal story understanding (current narrative/visual code is explicitly heuristic); persistent default ad-library behavior; ad visual understanding and placement controls; AI cover file generation; integrated job queue/resume/retry; stronger output validation; and real-device verification. Preserve existing working code while implementing these capabilities.
