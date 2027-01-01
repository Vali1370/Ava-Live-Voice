package ai.ava.livevoice.asr

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/**
 * Downloads and validates the pinned Shenava Rizeh Persian CTC model.
 * Downloading requires internet once; inference is fully on-device.
 */
object PersianAsrModelStore {
    const val MODEL_SIZE_HINT_BYTES = 117L * 1024L * 1024L
    const val MODEL_SHA256 = "ec66d191f1eee10a1cc4b58ce5d2d328e160193975e118139e4600102550255b"

    private const val REVISION = "c542ce3"
    private const val BASE_URL =
        "https://huggingface.co/Reza2kn/Shenava-Rizeh-v1.0-sherpa-onnx/resolve/$REVISION/"
    private const val MODEL_NAME = "model.onnx"
    private const val TOKENS_NAME = "tokens.txt"

    fun directory(context: Context) = File(context.filesDir, "models/shenava-rizeh-v1")
    fun modelFile(context: Context) = File(directory(context), MODEL_NAME)
    fun tokensFile(context: Context) = File(directory(context), TOKENS_NAME)

    suspend fun isInstalledAndValid(context: Context): Boolean = withContext(Dispatchers.IO) {
        val model = modelFile(context)
        model.isFile && model.length() > 100L * 1024L * 1024L &&
            sha256(model) == MODEL_SHA256 && validTokens(tokensFile(context))
    }

    suspend fun download(
        context: Context,
        onProgress: (stage: String, received: Long, total: Long) -> Unit = { _, _, _ -> }
    ) = withContext(Dispatchers.IO) {
        val dir = directory(context)
        check(dir.exists() || dir.mkdirs()) { "Could not create Persian ASR model directory." }
        downloadVerified(BASE_URL + MODEL_NAME, modelFile(context), MODEL_SHA256) { received, total ->
            withContext(Dispatchers.Main.immediate) { onProgress("Persian ASR model", received, total) }
        }
        val tokens = tokensFile(context)
        if (!validTokens(tokens)) {
            downloadPlain(BASE_URL + TOKENS_NAME, tokens)
            check(validTokens(tokens)) { "Persian ASR token file validation failed." }
        }
        check(isInstalledAndValid(context)) { "Persian ASR model integrity check failed." }
    }

    private suspend fun downloadVerified(
        url: String,
        destination: File,
        expectedSha256: String,
        progress: suspend (Long, Long) -> Unit
    ) {
        if (destination.isFile && sha256(destination) == expectedSha256) return
        val part = File(destination.parentFile, destination.name + ".part")
        part.delete()
        val connection = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 20_000
            readTimeout = 60_000
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", "Ava-Live-Voice-Android")
        }
        try {
            check(connection.responseCode == HttpURLConnection.HTTP_OK) {
                "ASR model download failed: HTTP ${connection.responseCode}"
            }
            val total = connection.contentLengthLong
            var received = 0L
            connection.inputStream.buffered().use { input ->
                part.outputStream().buffered().use { output ->
                    val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        output.write(buffer, 0, count)
                        received += count
                        if (received % (1024L * 1024L) < buffer.size) progress(received, total)
                    }
                }
            }
            check(total <= 0L || received == total) { "ASR model download is incomplete." }
            check(sha256(part) == expectedSha256) {
                part.delete()
                "ASR model SHA-256 verification failed."
            }
            if (destination.exists()) check(destination.delete())
            check(part.renameTo(destination)) { "Could not install downloaded ASR model." }
            progress(received, total)
        } finally {
            connection.disconnect()
        }
    }

    private fun downloadPlain(url: String, destination: File) {
        val part = File(destination.parentFile, destination.name + ".part")
        part.delete()
        val connection = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 20_000
            readTimeout = 30_000
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", "Ava-Live-Voice-Android")
        }
        try {
            check(connection.responseCode == HttpURLConnection.HTTP_OK) {
                "ASR token download failed: HTTP ${connection.responseCode}"
            }
            connection.inputStream.use { input -> part.outputStream().use { output -> input.copyTo(output) } }
            check(validTokens(part)) { "Downloaded ASR token file is invalid." }
            if (destination.exists()) check(destination.delete())
            check(part.renameTo(destination))
        } finally {
            connection.disconnect()
        }
    }

    private fun validTokens(file: File): Boolean {
        if (!file.isFile || file.length() !in 10_000L..20_000L) return false
        return runCatching {
            file.useLines { lines ->
                val all = lines.toList()
                all.firstOrNull()?.trim() == "<unk> 0" && all.any { it.trim() == "<blk> 1024" }
            }
        }.getOrDefault(false)
    }

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().buffered().use { input ->
            val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                digest.update(buffer, 0, count)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }
}
