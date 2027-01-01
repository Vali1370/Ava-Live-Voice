# Ava Live Voice

A standalone Android app for a Persian-first, fully offline live voice assistant.

## Product goal
A natural, hands-free Persian conversation on Android: the app listens, recognizes speech locally, generates a response with a local language model, and speaks it aloud. The user must be able to interrupt spoken output (barge-in).

## Target device
Poco F4 · Snapdragon 870 · 6 GB RAM · Android.

## Planned audio pipeline
Microphone capture → Voice Activity Detection → Persian ASR → local LLM → Persian TTS → audio playback.

The first release focuses on reliable turn-taking and explicit audio states. Streaming/low-latency chunks and barge-in will be introduced incrementally after each engine is independently stable.

## Milestones
- [x] Repository connected and development branch created.
- [ ] Minimal Android app and CI build.
- [ ] Microphone capture and playback diagnostic.
- [ ] Voice Activity Detection.
- [ ] Persian ASR integration.
- [ ] Local LLM integration.
- [ ] Male and female Persian TTS integration.
- [ ] Conversation controller and barge-in.
- [ ] Physical-device performance and stability tests.

## Engineering rules
- Keep the main Ava-AI-Android repository unchanged.
- Keep model binaries out of Git; download pinned revisions and verify SHA-256.
- Keep offline mode strictly local; never silently send audio or text to a cloud service.
- Isolate native runtimes and inspect packaged ABI libraries before combining engines.
- CI success means the project compiles; it does not prove model inference on the phone.
- Log audio pipeline stages and handle Android audio focus, permissions, and lifecycle safely.

## Current status
The `live-voice-dev` branch is the experimental development line. Model/runtime versions are not finalized until isolated compatibility tests pass.
