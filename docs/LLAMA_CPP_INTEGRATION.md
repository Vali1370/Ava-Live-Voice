# llama.cpp Android integration note

## Purpose

This note records the implementation decision for connecting the already-downloaded Qwen3 1.7B Q4_K_M GGUF model to Ava Live Voice. It is an engineering plan, not a claim that inference is integrated.

## Upstream reference

- Project: https://github.com/ggml-org/llama.cpp
- Source revision inspected: `1eaa3059aaa0c7d61c950bf6a35657cec2582816`
- Android example: `examples/llama.android`
- Reference files inspected: the Android library Gradle file, its CMake configuration, `InferenceEngine.kt`, `InferenceEngineImpl.kt` and `ai_chat.cpp`.

Use a pinned revision rather than tracking upstream `master`. Before importing the native source, review the exact pinned revision's license, submodule requirements and Android build instructions.

## Compatibility findings

The inspected upstream Android sample currently specifies:
- NDK `29.0.13113456`
- CMake `3.31.6`
- Android library compile SDK 36 and min SDK 33
- ABIs `arm64-v8a` and `x86_64`

Ava's existing app currently compiles against SDK 35 and supports min SDK 28. The Poco F4 target runs Android 14 (API 34), so it satisfies the sample's API 33 minimum. Do not silently raise the whole app's minimum SDK merely to match the sample: first determine whether the native library can be built with a lower Android API level, or isolate any higher-minimum requirement in a separately gated feature.

## Proposed first target

- ABI: `arm64-v8a` only for the first Poco F4 build.
- Backend: CPU first; do not assume Snapdragon acceleration works until verified on-device.
- Model: the existing pinned Qwen3 1.7B Q4_K_M GGUF.
- Initial context: start conservatively (for example 2048 tokens), then benchmark memory and latency before raising it.
- Threading: begin with a small bounded thread count and measure thermal behavior.
- Model loading: perform off the main thread, expose progress/state, and allow cancellation where the native API supports it.
- Generation: stream tokens to Kotlin, support cancellation, and never block the UI thread.

## Conversation contract

The native wrapper should expose a small Kotlin-facing API:
1. Initialize the runtime.
2. Load a validated local GGUF path.
3. Set a Persian system prompt.
4. Stream generated text tokens for a user message.
5. Cancel generation immediately when the user starts speaking.
6. Release context/model/native resources on shutdown.

The conversation controller should serialize model access and coordinate the pipeline:
- completed ASR segment → LLM request
- streamed response → text accumulator
- completed response (or safe sentence chunk) → Persian TTS
- new speech / stop request → cancel LLM generation and stop TTS playback

Keep chat history bounded and trim old turns before context overflow. The first version should use conservative response limits for latency and memory.

## Build and verification gates

Do not mark LLM integration complete until all of these pass:
- CI installs the pinned NDK and CMake versions and builds the arm64 native library.
- The APK contains the expected arm64 shared libraries.
- Unit tests cover prompt construction, cancellation state and conversation serialization.
- A real Poco F4 loads the local Qwen GGUF without network access after download.
- A Persian prompt produces coherent text; measure tokens/second, peak memory, load time and device temperature.
- Airplane-mode test confirms inference does not send audio or text off-device.

## Current status

The app currently downloads and verifies the Qwen GGUF file. No llama.cpp shared library or Kotlin inference bridge is integrated yet, so the model cannot answer prompts in the current APK.
