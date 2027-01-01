package ai.ava.livevoice

import android.Manifest
import android.content.pm.PackageManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import ai.ava.livevoice.asr.PersianAsrModelStore
import ai.ava.livevoice.asr.PersianAsrWorker
import ai.ava.livevoice.audio.ContinuousAudioCapture
import ai.ava.livevoice.tts.PersianSpeechSynthesizer
import ai.ava.livevoice.tts.PersianTtsModelStore
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private var activeCapture: ContinuousAudioCapture? = null
    private var activeWorker: PersianAsrWorker? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme {
                Surface(modifier = Modifier.fillMaxSize()) {
                    LiveVoiceScreen(
                        hasPermission = {
                            ContextCompat.checkSelfPermission(
                                this,
                                Manifest.permission.RECORD_AUDIO
                            ) == PackageManager.PERMISSION_GRANTED
                        },
                        registerCapture = { capture -> activeCapture = capture },
                        isModelReady = { PersianAsrModelStore.isInstalledAndValid(this) },
                        installModel = { onProgress -> PersianAsrModelStore.download(this, onProgress) },
                        createWorker = { listener ->
                            activeWorker?.close()
                            PersianAsrWorker(applicationContext, listener).also { activeWorker = it }
                        },
                        submitSpeech = { pcm -> activeWorker?.submit(pcm) == true }
                    )
                }
            }
        }
    }

    override fun onStop() {
        activeCapture?.stop()
        super.onStop()
    }

    override fun onDestroy() {
        activeCapture?.stop()
        activeCapture = null
        activeWorker?.close()
        activeWorker = null
        super.onDestroy()
    }

    @Composable
    private fun LiveVoiceScreen(
        hasPermission: () -> Boolean,
        registerCapture: (ContinuousAudioCapture) -> Unit,
        isModelReady: suspend () -> Boolean,
        installModel: suspend ((String, Long, Long) -> Unit) -> Unit,
        createWorker: (PersianAsrWorker.Listener) -> PersianAsrWorker,
        submitSpeech: (ShortArray) -> Boolean
    ) {
        var status by remember { mutableStateOf("در حال بررسی مدل گفتار فارسی…") }
        var modelReady by remember { mutableStateOf(false) }
        var downloading by remember { mutableStateOf(false) }
        var downloadProgress by remember { mutableFloatStateOf(0f) }
        var downloadProgressKnown by remember { mutableStateOf(false) }
        var listening by remember { mutableStateOf(false) }
        var lastSegmentDurationMs by remember { mutableIntStateOf(0) }
        var lastTranscript by remember { mutableStateOf("") }
        var ttsReady by remember { mutableStateOf(false) }
        var ttsDownloading by remember { mutableStateOf(false) }
        var ttsProgress by remember { mutableFloatStateOf(0f) }
        var ttsProgressKnown by remember { mutableStateOf(false) }
        var speaking by remember { mutableStateOf(false) }
        val mainHandler = remember { Handler(Looper.getMainLooper()) }
        val scope = rememberCoroutineScope()

        LaunchedEffect(Unit) {
            modelReady = runCatching { isModelReady() }.getOrDefault(false)
            ttsReady = runCatching { PersianTtsModelStore.isInstalledAndValid(this@MainActivity) }.getOrDefault(false)
            status = if (modelReady) "مدل فارسی آماده است؛ می‌توانی شروع کنی."
                else "برای تشخیص آفلاین گفتار، ابتدا مدل فارسی را دریافت کن."
            if (modelReady) {
                createWorker(createAsrListener(mainHandler) { text ->
                    lastTranscript = if (lastTranscript.isBlank()) text else "$lastTranscript\n$text"
                    status = "متن فارسی با موفقیت تشخیص داده شد."
                } )
            }
        }

        val capture = remember {
            ContinuousAudioCapture(
                listener = object : ContinuousAudioCapture.Listener {
                    override fun onSpeechStarted() {
                        mainHandler.post {
                            lastSegmentDurationMs = 0
                            status = "صدایت را شنیدم؛ در حال گوش‌دادن…"
                        }
                    }

                    override fun onSpeechSegment(pcm16: ShortArray, sampleRate: Int) {
                        val durationMs = pcm16.size * 1000 / sampleRate
                        val accepted = submitSpeech(pcm16)
                        mainHandler.post {
                            lastSegmentDurationMs = durationMs
                            status = if (accepted) "گفتار دریافت شد؛ در حال تبدیل به متن فارسی…"
                                else "موتور تشخیص آماده نیست؛ مدل را دوباره بررسی کن."
                        }
                    }

                    override fun onSpeechEnded() {
                        mainHandler.post {
                            if (listening) status = "پایان گفتار؛ منتظر جملهٔ بعدی هستم."
                        }
                    }

                    override fun onStopped() {
                        mainHandler.post {
                            listening = false
                            if (status.contains("گوش‌دادن")) status = "شنیدن متوقف شد."
                        }
                    }

                    override fun onError(message: String) {
                        mainHandler.post {
                            listening = false
                            status = "خطای میکروفون: $message"
                        }
                    }
                }
            )
        }

        DisposableEffect(capture) {
            registerCapture(capture)
            onDispose { capture.stop() }
        }

        val permissionLauncher = rememberLauncherForActivityResult(
            ActivityResultContracts.RequestPermission()
        ) { granted ->
            if (granted) {
                val started = capture.start()
                listening = started
                status = if (started) "در حال گوش‌دادن…" else
                    "ضبط شروع نشد؛ کمی صبر کن و دوباره تلاش کن."
            } else {
                status = "برای استفاده از چت صوتی، مجوز میکروفون لازم است."
            }
        }

        Column(
            modifier = Modifier.fillMaxSize().padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Text("آوا · چت صوتی زنده", style = MaterialTheme.typography.headlineMedium)
            Text("شنود پیوسته و تشخیص آفلاین گفتار فارسی", modifier = Modifier.padding(top = 8.dp))
            Text(status, modifier = Modifier.padding(top = 24.dp, bottom = 12.dp),
                style = MaterialTheme.typography.titleMedium)

            if (downloading) {
                if (downloadProgressKnown) {
                    LinearProgressIndicator(progress = { downloadProgress },
                        modifier = Modifier.padding(vertical = 8.dp))
                    Text("دریافت مدل: ${(downloadProgress * 100).toInt()}٪")
                } else {
                    LinearProgressIndicator(modifier = Modifier.padding(vertical = 8.dp))
                    Text("در حال آماده‌سازی دریافت مدل…")
                }
            }

            if (modelReady) Text("مدل تشخیص فارسی نصب و بررسی شده است.")
            if (ttsReady) Text("صدای مردانهٔ فارسی (ژیرو) نصب شده است.")
            if (ttsDownloading) {
                if (ttsProgressKnown) {
                    LinearProgressIndicator(progress = { ttsProgress }, modifier = Modifier.padding(vertical = 8.dp))
                    Text("دریافت صدای آوا: ${(ttsProgress * 100).toInt()}٪")
                } else {
                    LinearProgressIndicator(modifier = Modifier.padding(vertical = 8.dp))
                    Text("در حال دریافت مدل صدای آوا…")
                }
            }
            if (lastSegmentDurationMs > 0) Text("مدت آخرین بخش گفتار: $lastSegmentDurationMs میلی‌ثانیه")
            if (lastTranscript.isNotBlank()) {
                Text("متن تشخیص‌داده‌شده:", modifier = Modifier.padding(top = 16.dp),
                    style = MaterialTheme.typography.titleMedium)
                Text(lastTranscript, modifier = Modifier.padding(top = 6.dp))
            }

            Button(
                enabled = !modelReady && !downloading,
                onClick = {
                    scope.launch {
                        downloading = true
                        downloadProgress = 0f
                        downloadProgressKnown = false
                        status = "دریافت مدل فارسی حدود ۱۱۷ مگابایت آغاز شد؛ اینترنت لازم است."
                        try {
                            installModel { _, received, total ->
                                if (total > 0L) {
                                    downloadProgressKnown = true
                                    downloadProgress = (received.toFloat() / total).coerceIn(0f, 1f)
                                }
                            }
                            modelReady = true
                            createWorker(createAsrListener(mainHandler) { text ->
                                lastTranscript = if (lastTranscript.isBlank()) text else "$lastTranscript\n$text"
                                status = "متن فارسی با موفقیت تشخیص داده شد."
                            })
                            status = "مدل فارسی آماده است؛ اکنون می‌توانی صحبت کنی."
                        } catch (error: Exception) {
                            status = "دریافت یا بررسی مدل ناموفق بود: ${error.localizedMessage ?: "خطای ناشناخته"}"
                        } finally {
                            downloading = false
                        }
                    }
                },
                modifier = Modifier.padding(top = 12.dp)
            ) { Text("دریافت مدل گفتار فارسی") }

            Button(
                enabled = !ttsReady && !ttsDownloading && !speaking,
                onClick = {
                    scope.launch {
                        ttsDownloading = true
                        ttsProgress = 0f
                        ttsProgressKnown = false
                        status = "دریافت صدای مردانهٔ فارسی حدود ۶۴ مگابایت آغاز شد؛ اینترنت لازم است."
                        try {
                            PersianTtsModelStore.download(this@MainActivity) { _, received, total ->
                                if (total > 0L) {
                                    ttsProgressKnown = true
                                    ttsProgress = (received.toFloat() / total).coerceIn(0f, 1f)
                                }
                            }
                            ttsReady = true
                            status = "صدای فارسی آماده است؛ دکمهٔ آزمایش صدا را بزن."
                        } catch (error: Exception) {
                            status = "دریافت صدای فارسی ناموفق بود: ${error.localizedMessage ?: "خطای ناشناخته"}"
                        } finally {
                            ttsDownloading = false
                        }
                    }
                },
                modifier = Modifier.padding(top = 12.dp)
            ) { Text("دریافت صدای مردانهٔ فارسی") }

            Button(
                enabled = ttsReady && !speaking && !listening && !ttsDownloading,
                onClick = {
                    scope.launch {
                        speaking = true
                        status = "آوا در حال صحبت‌کردن است…"
                        try {
                            PersianSpeechSynthesizer.speak(
                                this@MainActivity,
                                "سلام! من آوا هستم. حالا می‌توانم با صدای فارسی با تو صحبت کنم."
                            )
                            status = "آزمایش صدای آوا با موفقیت تمام شد."
                        } catch (error: Exception) {
                            status = "خطای تولید یا پخش صدا: ${error.localizedMessage ?: "خطای ناشناخته"}"
                        } finally {
                            speaking = false
                        }
                    }
                },
                modifier = Modifier.padding(top = 8.dp)
            ) { Text(if (speaking) "آوا در حال صحبت…" else "آزمایش صدای آوا") }

            Button(
                enabled = modelReady && !listening && !downloading && !speaking,
                onClick = {
                    if (hasPermission()) {
                        val started = capture.start()
                        listening = started
                        status = if (started) "در حال گوش‌دادن…" else
                            "ضبط شروع نشد؛ اگر تازه متوقفش کردی کمی صبر کن."
                    } else permissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                },
                modifier = Modifier.padding(top = 8.dp)
            ) { Text("شروع شنیدن") }

            Button(
                enabled = listening && !speaking,
                onClick = {
                    capture.stop()
                    listening = false
                    status = "شنیدن متوقف شد."
                },
                modifier = Modifier.padding(top = 8.dp)
            ) { Text("توقف") }

            Text(
                "تشخیص گفتار و آزمایش صدای مردانهٔ فارسی به‌صورت آفلاین؛ موتور پاسخ‌گوی هوش مصنوعی در مرحلهٔ بعد اضافه می‌شود.",
                modifier = Modifier.padding(top = 24.dp),
                style = MaterialTheme.typography.bodySmall
            )
        }
    }

    private fun createAsrListener(
        handler: Handler,
        onTranscript: (String) -> Unit
    ) = object : PersianAsrWorker.Listener {
        override fun onTranscript(text: String) {
            handler.post { onTranscript(text) }
        }
        override fun onChunkDropped() {
            handler.post { /* Queue remains bounded; no disruptive UI alert. */ }
        }
        override fun onError(message: String) {
            handler.post { /* Recognition errors are surfaced in the next UI refinement. */ }
        }
    }
}
