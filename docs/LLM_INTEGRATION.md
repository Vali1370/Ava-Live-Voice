# Local LLM integration decision

Status: researched; implementation not yet merged.

## Target

- Device: Poco F4 (Snapdragon 870, 6 GB RAM).
- Runtime: fully on-device inference in offline mode.
- First model candidate: Qwen3 1.7B GGUF, Q4_K_M quantization (approximately 1.28 GB).
- Model files must be downloaded to app-private storage, validated, and excluded from Git.

## Runtime selected for evaluation

Use the official Android binding shipped in the `ggml-org/llama.cpp` repository:

- Upstream: https://github.com/ggml-org/llama.cpp
- Android example: `examples/llama.android`
- Investigated upstream revision: `7f5d6806daf908a21f9ce87afc5ef23eb6e5086e`
- Kotlin API: `com.arm.aichat.AiChat` and `InferenceEngine`
- `InferenceEngine.sendUserPrompt()` emits response tokens as a Kotlin Flow.
- The example also exposes model loading, system prompts, state reporting, cleanup, and GGUF metadata parsing.

This is native llama.cpp integration, not a remote API and not a speculative Maven dependency.

## Compatibility checks before integration

The current Ava Live Voice app uses minSdk 28 and CI installs Android SDK 35 only. The upstream Android binding currently declares:

- minSdk 33
- compileSdk 36
- NDK 29.0.13113456
- CMake 3.31.6
- ABIs arm64-v8a and x86_64

The Poco F4 target runs Android 14, so API 33 is compatible with the target phone. Raising the app minSdk to 33 would, however, drop support for Android 12 and older. This must be an explicit project decision rather than an accidental manifest merge.

CI must install SDK platform 36, NDK 29.0.13113456, and CMake 3.31.6 before the native module is enabled. Keep arm64-v8a as the required ABI for the Poco F4; x86_64 is optional for emulator testing.

## Integration sequence

1. Pin the upstream llama.cpp revision as a Git submodule; do not track a floating `master`.
2. Add a small Android library module that compiles the upstream Android binding sources against the pinned submodule.
3. Update CI with the required SDK, NDK, CMake, and submodule checkout settings.
4. Add a model store that downloads the selected GGUF to app-private storage and verifies its SHA-256 before marking it ready.
5. Wrap `InferenceEngine` behind an app-owned interface so the conversation controller is not tied to llama.cpp.
6. Connect Persian ASR transcripts to the local engine, collect streamed tokens, then pass the final response to Persian TTS.
7. Add cancellation and barge-in only after the inference engine lifecycle and audio playback have been tested on the physical phone.

## Runtime safety and memory

- Start with a conservative context length and generation limit; do not assume the upstream sample defaults are appropriate for a 6 GB phone.
- Load the model off the UI thread and expose explicit loading, ready, generating, error, and unloading states.
- Ensure model unload and native engine cleanup run when the service/app is closed.
- Do not silently upload prompts, transcripts, or audio. Online mode, if added later, must be opt-in and separate from offline mode.
- CI compilation does not prove that native inference works or performs acceptably on the Poco F4. Physical-device testing is required.

## References

- https://github.com/ggml-org/llama.cpp/tree/master/examples/llama.android
- https://github.com/ggml-org/llama.cpp/blob/master/docs/android.md
- https://github.com/ggml-org/llama.cpp/blob/7f5d6806daf908a21f9ce87afc5ef23eb6e5086e/examples/llama.android/lib/src/main/java/com/arm/aichat/InferenceEngine.kt
