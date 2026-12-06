# JARVIS local AI engines — implementation contract

This document is the engineering contract for the three requested engines. It is not a claim that the engines are already complete.

## Device and product constraints

- Android app in this repository: Kotlin / Jetpack Compose, package `com.shohin.ferma`.
- Target device class: Android phone with 8 GB RAM and 256 GB storage.
- No Termux and no mandatory paid APIs.
- Inference runs on-device after model files have been downloaded.
- Model weights are separate, versioned downloads; do not bundle multi-gigabyte weights into the APK.
- Run one heavy model at a time, use bounded frame sampling, release native contexts after each stage, and expose model download/storage status in the UI.
- The pipeline creates promotional edits of 30–60 seconds from source footage the user is authorized to use. A rating threshold above 5.0 is a catalog filter, not a rights signal.

## Engine A — Copyright Risk Analyzer

### Real responsibilities
1. Compute video frame perceptual hashes from sampled frames and an audio fingerprint from the source audio.
2. Compare those fingerprints against a local, user-imported reference fingerprint library.
3. Inspect source metadata and declared license/source information when available.
4. Produce an explainable risk report: matched local references, unknown source, license evidence, and unresolved rights questions.
5. Block automatic publishing when the source has no confirmed permission status; allow the owner to review the source and record the permission basis.

### Important limit
There is no public universal Content ID database that this app can query offline. This engine must never claim that it can predict or defeat YouTube/TikTok/Instagram matching systems. Mirroring, cropping, pitch/speed changes, or narration are not anti-detection features and must not be implemented as a bypass. A clean local comparison is not proof of permission or platform clearance.

## Engine B — Story Understanding + Russian Narration

### Inference pipeline
1. Reuse the existing local ASR path to produce timestamped speech evidence.
2. Sample frames at scene boundaries and at a bounded rate; derive visual descriptions/embeddings with a local vision model.
3. Feed timestamped transcript segments, visual observations, and film metadata into a local instruction model.
4. Ask the model for a structured event graph: characters/entities (as candidates, not verified identities), goals, obstacles, actions, consequences, escalation, turning points, spoiler risk, and evidence timestamps.
5. Select connected scenes that tell a coherent teaser story without inventing events.
6. Generate an original Russian voice-over script for a 30–60 second edit. Keep it distinct from copied dialogue and do not claim that narration makes third-party footage copyright-safe.
7. Synthesize speech with a downloadable local Russian TTS voice; align subtitles to generated speech and mix it with ducked source audio or licensed music.

### Model/runtime target
- Text reasoning: a quantized 3B-class instruction model through an Android-compatible llama.cpp JNI runtime (GGUF Q4_K_M or equivalent), loaded on demand.
- Visual semantics: a compact on-device image encoder (MobileCLIP-class ONNX model) for frame descriptions/semantic similarity. Do not describe simple brightness/scene-change scoring as semantic understanding.
- Russian speech synthesis: sherpa-onnx offline TTS model/voice, downloaded separately and tested on-device.
- Keep the existing sherpa-onnx ASR integration; it is recognition, not text generation or speech synthesis.

## Engine C — AI Hook Engine

Use the same local text model as Engine B; do not create a second heavyweight model.
- Generate 3–5 distinct opening hooks for the selected story.
- Each hook must be supported by an actual event/frame/transcript timestamp.
- Score hooks for curiosity, clarity, emotional stakes, spoiler risk, and factual support.
- Choose a hook that can be shown in the first 0–3 seconds, then connect it to the 30–60 second narrative.
- Generate a matching Russian voice line and subtitle; do not fabricate cliffhangers that are absent from the source.

## Required UI states

Each engine must show: model not downloaded, downloading with progress, ready, processing, completed with evidence, and recoverable error. Disable actions that require a missing model and offer its model-download action. Never show a fake 100% result or placeholder analysis.

## Acceptance tests before calling the engines functional

- Model files have verified SHA-256 checksums and survive app restart.
- Text generation runs with network disabled after model download.
- ASR and TTS run offline with network disabled.
- Story output includes source timestamps and evidence; a test with no dialogue must return an explicit low-confidence result rather than invent a plot.
- Hook output is reproducible for a fixed input/model seed and every hook points to source evidence.
- Copyright report distinguishes local fingerprint match from permission/clearance and never labels an unknown source “safe”.
- A 30–60 second export passes MP4 decode/QC and includes generated Russian narration and synchronized subtitles.
- Instrument peak memory, inference time, battery/thermal behavior on the target 8 GB phone. If the selected model exceeds safe memory, reduce context/frame count or provide a smaller quantization; do not silently fall back to keyword-only fake AI.

## Existing code that must be upgraded, not relabeled

- `NarrativeAnalysisEngine.kt` currently builds a conservative event graph from subtitle/ASR cues and keyword signals. It is useful as evidence preprocessing/fallback, but it is not an LLM.
- `SceneHighlightAnalyzer.kt` currently uses lightweight visual heuristics. It is not a semantic video model.
- `LocalRussianAsr.kt` provides local speech recognition. ASR is not TTS.
- Preserve existing film catalog, ad asset, export, and no-repeat behavior while integrating the engines.
