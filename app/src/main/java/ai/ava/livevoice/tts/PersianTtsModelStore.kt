package ai.ava.livevoice.tts

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/** Pinned Persian Gyro VITS voice model. Download once; synthesis runs locally. */
object PersianTtsModelStore {
    const val MODEL_SIZE_HINT_BYTES = 64L * 1024L * 1024L
    private const val REVISION = "1ebba162a6721b2b497ed2d80b6b498b0087a79e"
    private const val BASE_URL = "https://huggingface.co/csukuangfj/vits-piper-fa_IR-gyro-medium/resolve/$REVISION/"
    private const val MODEL_NAME = "fa_IR-gyro-medium.onnx"
    private const val TOKENS_NAME = "tokens.txt"
    private const val MODEL_SHA256 = "79646f0a1942d8be05562f4103da6470bcf69337e65bd8a1ec95afe1c6a89e6b"

    fun directory(context: Context) = File(context.filesDir, "models/piper-fa-gyro")
    fun modelFile(context: Context) = File(directory(context), MODEL_NAME)
    fun tokensFile(context: Context) = File(directory(context), TOKENS_NAME)

    suspend fun isInstalledAndValid(context: Context): Boolean = withContext(Dispatchers.IO) {
        val model = modelFile(context)
        val tokens = tokensFile(context)
        model.isFile && model.length() in 60L * 1024L * 1024L..70L * 1024L * 1024L &&
            sha256(model) == MODEL_SHA256 && validTokens(tokens)
    }

    suspend fun download(
        context: Context,
        onProgress: (String, Long, Long) -> Unit = { _, _, _ -> }
    ) = withContext(Dispatchers.IO) {
        val dir = directory(context)
        check(dir.exists() || dir.mkdirs()) { "Could not create Persian TTS model directory." }
        downloadAsset(BASE_URL + MODEL_NAME, modelFile(context), MODEL_SHA256, onProgress)
        downloadAsset(BASE_URL + TOKENS_NAME, tokensFile(context), null, onProgress)
        check(isInstalledAndValid(context)) { "Persian TTS model validation failed." }
    }

    private suspend fun downloadAsset(
        url: String, destination: File, expectedSha256: String?,
        onProgress: (String, Long, Long) -> Unit
    ) {
        if (destination.isFile &&
            (expectedSha256 == null && validTokens(destination) ||
                expectedSha256 != null && sha256(destination) == expectedSha256)
        ) return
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
                "TTS download failed: HTTP ${connection.responseCode}"
            }
            val total = connection.contentLengthLong
            var received = 0L
            connection.inputStream.buffered().use { input ->
                part.outputStream().buffered().use { output ->
                    val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                    var lastReport = 0L
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        output.write(buffer, 0, count)
                        received += count
                        if (received - lastReport >= 512L * 1024L) {
                            lastReport = received
                            withContext(Dispatchers.Main.immediate) {
                                onProgress(destination.name, received, total)
                            }
                        }
                    }
                }
            }
            check(total <= 0L || received == total) { "TTS download is incomplete." }
            if (expectedSha256 != null) check(sha256(part) == expectedSha256) {
                "TTS model SHA-256 verification failed."
            }
            if (expectedSha256 == null) check(validTokens(part)) { "TTS tokens file is invalid." }
            if (destination.exists()) check(destination.delete())
            check(part.renameTo(destination)) { "Could not install TTS asset." }
        } finally {
            connection.disconnect()
            if (part.exists()) part.delete()
        }
    }

    private fun validTokens(file: File): Boolean {
        if (!file.isFile || file.length() !in 500L..2_000L) return false
        return runCatching { file.useLines { it.count() >= 100 } }.getOrDefault(false)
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
