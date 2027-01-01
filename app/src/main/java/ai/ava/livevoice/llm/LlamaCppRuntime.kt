package ai.ava.livevoice.llm

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

/**
 * JNI bridge to the pinned llama.cpp CPU runtime.
 * Loading and generation must run off the main thread.
 */
object LlamaCppRuntime {
    @Volatile
    private var loadError: String? = null

    @Volatile
    private var loadedModelPath: String? = null

    private val cancellationRequested = AtomicBoolean(false)
    private val cancellationLock = Any()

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

    suspend fun loadModel(modelFile: File) = withContext(Dispatchers.IO) {
        require(modelFile.isFile) { "فایل مدل Qwen پیدا نشد." }
        ensureLoaded()
        if (loadedModelPath != modelFile.absolutePath) {
            nativeLoadModel(modelFile.absolutePath)
            loadedModelPath = modelFile.absolutePath
        }
    }

    fun cancelGeneration() {
        synchronized(cancellationLock) {
            cancellationRequested.set(true)
            runCatching {
                ensureLoaded()
                nativeCancelGeneration()
            }
        }
    }

    suspend fun generate(prompt: String, maxTokens: Int = 128): String =
        withContext(Dispatchers.IO) {
            require(prompt.isNotBlank()) { "متن ورودی خالی است." }
            check(loadedModelPath != null) { "ابتدا مدل Qwen را بارگذاری کن." }
            synchronized(cancellationLock) {
                check(!cancellationRequested.get()) { "پاسخ آوا توسط کاربر متوقف شد." }
                cancellationRequested.set(false)
                nativeResetCancellation()
            }
            try {
                nativeGenerate(prompt, maxTokens).trim()
            } finally {
                cancellationRequested.set(false)
            }
        }

    private fun ensureLoaded() {
        System.loadLibrary("ava-llama")
    }

    private external fun nativeVersion(): String
    private external fun nativeLoadModel(modelPath: String)
    private external fun nativeGenerate(prompt: String, maxTokens: Int): String
    private external fun nativeCancelGeneration()
    private external fun nativeResetCancellation()
}
