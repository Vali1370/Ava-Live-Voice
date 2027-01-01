package ai.ava.livevoice.llm

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/**
 * Pinned Qwen3 1.7B Q4_K_M GGUF model.
 *
 * The download is opt-in and large (~1.28 GB). Once installed, inference is
 * intended to run locally; this class only manages the model file.
 */
object QwenLlmModelStore {
    const val MODEL_SIZE_HINT_BYTES = 1_280_000_000L
    const val MODEL_SHA256 =
        "d2387ca2dbfee2ffabce7120d3770dadca0b293052bc2f0e138fdc940d9bc7b5"

    private const val MODEL_URL =
        "https://huggingface.co/ggml-org/Qwen3-1.7B-GGUF/resolve/main/Qwen3-1.7B-Q4_K_M.gguf"
    private const val MODEL_NAME = "Qwen3-1.7B-Q4_K_M.gguf"

    fun directory(context: Context) = File(context.filesDir, "models/qwen3-1.7b")
    fun modelFile(context: Context) = File(directory(context), MODEL_NAME)

    suspend fun isInstalledAndValid(context: Context): Boolean = withContext(Dispatchers.IO) {
        val model = modelFile(context)
        model.isFile && model.length() in 1_200_000_000L..1_350_000_000L &&
            sha256(model) == MODEL_SHA256
    }

    suspend fun download(
        context: Context,
        onProgress: (received: Long, total: Long) -> Unit = { _, _ -> }
    ) = withContext(Dispatchers.IO) {
        val dir = directory(context)
        check(dir.exists() || dir.mkdirs()) { "Could not create local LLM model directory." }

        val destination = modelFile(context)
        if (destination.isFile && sha256(destination) == MODEL_SHA256) return@withContext

        val part = File(dir, "$MODEL_NAME.part")
        if (part.exists()) check(part.delete()) { "Could not clear an incomplete model download." }

        val connection = (URL(MODEL_URL).openConnection() as HttpURLConnection).apply {
            connectTimeout = 30_000
            readTimeout = 120_000
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", "Ava-Live-Voice-Android")
        }

        try {
            check(connection.responseCode == HttpURLConnection.HTTP_OK) {
                "LLM model download failed: HTTP ${connection.responseCode}"
            }
            val total = connection.contentLengthLong
            check(total <= 0L || total in 1_200_000_000L..1_350_000_000L) {
                "Unexpected LLM model size: $total bytes"
            }

            var received = 0L
            connection.inputStream.buffered().use { input ->
                part.outputStream().buffered().use { output ->
                    val buffer = ByteArray(1024 * 1024)
                    var lastReport = 0L
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        output.write(buffer, 0, count)
                        received += count
                        if (received - lastReport >= 2L * 1024L * 1024L) {
                            lastReport = received
                            withContext(Dispatchers.Main.immediate) {
                                onProgress(received, total)
                            }
                        }
                    }
                }
            }

            check(total <= 0L || received == total) { "LLM model download is incomplete." }
            check(part.length() in 1_200_000_000L..1_350_000_000L) {
                "Downloaded LLM model has an unexpected size."
            }
            check(sha256(part) == MODEL_SHA256) {
                "LLM model SHA-256 verification failed."
            }
            if (destination.exists()) check(destination.delete())
            check(part.renameTo(destination)) { "Could not install the LLM model." }
            withContext(Dispatchers.Main.immediate) { onProgress(received, total) }
        } catch (error: Exception) {
            if (part.exists()) part.delete()
            throw error
        } finally {
            connection.disconnect()
        }
    }

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().buffered().use { input ->
            val buffer = ByteArray(1024 * 1024)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                digest.update(buffer, 0, count)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }
}
