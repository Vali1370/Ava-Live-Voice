package ai.ava.livevoice.llm

/**
 * Minimal JNI smoke-test for the pinned llama.cpp native runtime.
 *
 * This verifies that the Android APK packages and can load the native library.
 * It does not load a GGUF model or perform inference yet.
 */
object LlamaCppRuntime {
    @Volatile
    private var loadError: String? = null

    val isAvailable: Boolean
        get() = runCatching {
            ensureLoaded()
            true
        }.getOrElse {
            loadError = it.message ?: it.javaClass.simpleName
            false
        }

    val errorMessage: String?
        get() = loadError

    fun version(): String {
        ensureLoaded()
        return nativeVersion()
    }

    private fun ensureLoaded() {
        System.loadLibrary("ava-llama")
    }

    private external fun nativeVersion(): String
}
