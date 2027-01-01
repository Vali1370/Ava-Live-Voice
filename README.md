# Ava Live Voice

A standalone Android app for a Persian-first, offline live voice assistant.

## Product goal

A natural Persian conversation on Android: the app listens, recognizes speech locally, generates a response with a local language model, and speaks it aloud. The user must be able to interrupt spoken output (barge-in).

## Target device

Poco F4 · Snapdragon 870 · 6 GB RAM · Android 14.

## Planned audio pipeline

Microphone capture → Voice Activity Detection → Persian ASR → local LLM → Persian TTS → audio playback.

The pipeline is being developed incrementally. A successful CI build proves compilation and unit tests only; it does not prove model inference or real-time performance on the phone.

## Current implementation status

- [x] Standalone Compose Android app and GitHub Actions debug-APK build.
- [x] Microphone permission and continuous PCM capture.
- [x] Energy-based VAD and bounded speech segmentation/queue.
- [x] Offline Persian ASR integration and pinned model download with SHA-256 verification.
- [x] Persian male TTS integration, pinned model download and a local speech smoke test.
- [x] Qwen3 1.7B Q4_K_M model download with size and SHA-256 validation.
- [ ] Native llama.cpp runtime and Kotlin inference bridge.
- [ ] Connect ASR → LLM → TTS for actual two-way conversation.
- [ ] Female Persian voice and voice selection.
- [ ] Conversation controller, cancellation and barge-in.
- [ ] Optional online mode with explicit user choice.
- [ ] Physical-device performance, thermal and stability tests.

## LLM integration decision

The Qwen GGUF file is only a downloaded model; it cannot generate text until a native inference runtime is packaged and connected. The current integration investigation uses the official llama.cpp Android example as the reference implementation. The selected upstream source revision and build constraints are recorded in [the integration note](docs/LLAMA_CPP_INTEGRATION.md).

The initial target is arm64-v8a on the Poco F4. The first on-device configuration should use a conservative context window and thread count, then be benchmarked before increasing them.

## Engineering rules

- Keep the main Ava-AI-Android repository unchanged.
- All work for this app stays on `live-voice-dev`; do not commit to `main`.
- Keep model binaries out of Git; download pinned revisions and verify SHA-256.
- Keep offline mode strictly local; never silently send audio or text to a cloud service.
- Isolate native runtimes and inspect packaged ABI libraries before combining engines.
- CI success means the project compiles and its unit tests pass; it does not prove model inference on the phone.
- Log audio pipeline stages and handle audio focus, permissions, cancellation and Android lifecycle safely.
