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
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.weight
import androidx.compose.material3.Button
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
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
                                this, Manifest.permission.RECORD_AUDIO
                            ) == PackageManager.PERMISSION_GRANTED
                        },
                        registerCapture = { activeCapture = it },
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
        var lastTranscript by remember { mutableStateOf("") }
        var ttsReady by remember { mutableStateOf(false) }
        var ttsDownloading by remember { mutableStateOf(false) }
        var ttsProgress by remember { mutableFloatStateOf(0f) }
        var ttsProgressKnown by remember { mutableStateOf(false) }
        var speaking by remember { mutableStateOf(false) }
        var showSettings by remember { mutableStateOf(false) }
        val mainHandler = remember { Handler(Looper.getMainLooper()) }
        val scope = rememberCoroutineScope()

        fun onTranscript(text: String) {
            lastTranscript = if (lastTranscript.isBlank()) text else "$lastTranscript\n$text"
            status = "صدایت به متن تبدیل شد. موتور پاسخ‌گوی هوش مصنوعی هنوز به برنامه متصل نشده است."
        }

        LaunchedEffect(Unit) {
            modelReady = runCatching { isModelReady() }.getOrDefault(false)
            ttsReady = runCatching {
                PersianTtsModelStore.isInstalledAndValid(this@MainActivity)
            }.getOrDefault(false)
            status = if (modelReady) "آوا آمادهٔ شنیدن است." else
                "برای شروع گفتگو، مدل گفتار فارسی را از تنظیمات دریافت کن."
            if (modelReady) createWorker(createAsrListener(mainHandler, ::onTranscript))
        }

        val capture = remember {
            ContinuousAudioCapture(
                listener = object : ContinuousAudioCapture.Listener {
                    override fun onSpeechStarted() {
                        mainHandler.post { status = "🎙 دارم گوش می‌دهم؛ صحبت کن…" }
                    }
                    override fun onSpeechSegment(pcm16: ShortArray, sampleRate: Int) {
                        val accepted = submitSpeech(pcm16)
                        mainHandler.post {
                            status = if (accepted) "گفتارت دریافت شد؛ در حال تشخیص متن…" else
                                "موتور تشخیص آماده نیست؛ مدل گفتار را بررسی کن."
                        }
                    }
                    override fun onSpeechEnded() {
                        mainHandler.post {
                            if (listening) status = "مکث کوتاه؛ اگر ادامه بدهی گوش می‌دهم."
                        }
                    }
                    override fun onStopped() {
                        mainHandler.post {
                            listening = false
                            if (status.contains("گوش می‌دهم")) status = "شنیدن متوقف شد."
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
            if (granted) startListening(capture) { started ->
                listening = started
                status = if (started) "🎙 دارم گوش می‌دهم؛ صحبت کن…" else
                    "ضبط شروع نشد؛ دوباره تلاش کن."
            } else {
                status = "برای گفتگو، اجازهٔ دسترسی به میکروفون لازم است."
            }
        }

        if (showSettings) {
            Column(
                modifier = Modifier.fillMaxSize().padding(20.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    OutlinedButton(onClick = { showSettings = false }) { Text("بازگشت") }
                    Text(
                        "تنظیمات آوا",
                        modifier = Modifier.weight(1f).padding(end = 12.dp),
                        style = MaterialTheme.typography.headlineSmall,
                        textAlign = TextAlign.End
                    )
                }
                Text(
                    "مدیریت مدل‌ها و امکانات صوتی",
                    modifier = Modifier.padding(top = 8.dp, bottom = 16.dp),
                    style = MaterialTheme.typography.bodyMedium
                )

                Text("مدل تشخیص گفتار فارسی", style = MaterialTheme.typography.titleMedium)
                Text(
                    if (modelReady) "نصب و آمادهٔ استفاده" else "برای تشخیص آفلاین گفتار لازم است.",
                    modifier = Modifier.padding(vertical = 6.dp)
                )
                if (downloading) {
                    if (downloadProgressKnown) {
                        LinearProgressIndicator(
                            progress = { downloadProgress },
                            modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp)
                        )
                        Text("دریافت مدل: ${(downloadProgress * 100).toInt()}٪")
                    } else {
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                        Text("در حال آماده‌سازی دریافت مدل…")
                    }
                }
                Button(
                    enabled = !modelReady && !downloading,
                    onClick = {
                        scope.launch {
                            downloading = true
                            downloadProgress = 0f
                            downloadProgressKnown = false
                            status = "دریافت مدل گفتار فارسی حدود ۱۱۷ مگابایت آغاز شد."
                            try {
                                installModel { _, received, total ->
                                    if (total > 0L) {
                                        downloadProgressKnown = true
                                        downloadProgress = (received.toFloat() / total).coerceIn(0f, 1f)
                                    }
                                }
                                modelReady = true
                                createWorker(createAsrListener(mainHandler, ::onTranscript))
                                status = "مدل گفتار نصب شد؛ به صفحهٔ اصلی برگرد."
                            } catch (error: Exception) {
                                status = "دریافت مدل ناموفق بود: ${error.localizedMessage ?: "خطای ناشناخته"}"
                            } finally {
                                downloading = false
                            }
                        }
                    },
                    modifier = Modifier.fillMaxWidth().padding(bottom = 20.dp)
                ) { Text(if (modelReady) "مدل گفتار نصب شده" else "دریافت مدل گفتار فارسی") }

                Text("صدای پاسخ آوا", style = MaterialTheme.typography.titleMedium)
                Text(
                    if (ttsReady) "صدای مردانهٔ فارسی (ژیرو) نصب شده است."
                    else "برای پخش صدای آفلاین، مدل صدا را دریافت کن.",
                    modifier = Modifier.padding(vertical = 6.dp)
                )
                if (ttsDownloading) {
                    if (ttsProgressKnown) {
                        LinearProgressIndicator(
                            progress = { ttsProgress },
                            modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp)
                        )
                        Text("دریافت صدا: ${(ttsProgress * 100).toInt()}٪")
                    } else {
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                        Text("در حال آماده‌سازی دریافت صدا…")
                    }
                }
                Button(
                    enabled = !ttsReady && !ttsDownloading && !speaking,
                    onClick = {
                        scope.launch {
                            ttsDownloading = true
                            ttsProgress = 0f
                            ttsProgressKnown = false
                            status = "دریافت صدای فارسی حدود ۶۴ مگابایت آغاز شد."
                            try {
                                PersianTtsModelStore.download(this@MainActivity) { _, received, total ->
                                    if (total > 0L) {
                                        ttsProgressKnown = true
                                        ttsProgress = (received.toFloat() / total).coerceIn(0f, 1f)
                                    }
                                }
                                ttsReady = true
                                status = "صدای فارسی نصب شد."
                            } catch (error: Exception) {
                                status = "دریافت صدا ناموفق بود: ${error.localizedMessage ?: "خطای ناشناخته"}"
                            } finally {
                                ttsDownloading = false
                            }
                        }
                    },
                    modifier = Modifier.fillMaxWidth()
                ) { Text(if (ttsReady) "صدای فارسی نصب شده" else "دریافت صدای مردانهٔ فارسی") }

                OutlinedButton(
                    enabled = ttsReady && !speaking && !listening && !ttsDownloading,
                    onClick = {
                        scope.launch {
                            speaking = true
                            status = "آوا در حال آزمایش صداست…"
                            try {
                                PersianSpeechSynthesizer.speak(
                                    this@MainActivity,
                                    "سلام! من آوا هستم. حالا می‌توانم با صدای فارسی با تو صحبت کنم."
                                )
                                status = "آزمایش صدای آوا تمام شد."
                            } catch (error: Exception) {
                                status = "خطای تولید صدا: ${error.localizedMessage ?: "خطای ناشناخته"}"
                            } finally {
                                speaking = false
                            }
                        }
                    },
                    modifier = Modifier.fillMaxWidth().padding(top = 10.dp)
                ) { Text(if (speaking) "در حال پخش…" else "آزمایش صدای آوا") }

                Spacer(modifier = Modifier.weight(1f))
                Text(
                    "گزینه‌های انتخاب صدای زنانه و موتور پاسخ‌گوی هوش مصنوعی در به‌روزرسانی‌های بعدی اضافه می‌شوند.",
                    style = MaterialTheme.typography.bodySmall,
                    textAlign = TextAlign.Center
                )
            }
        } else {
            Column(
                modifier = Modifier.fillMaxSize().padding(horizontal = 24.dp, vertical = 28.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Spacer(modifier = Modifier.weight(1f))
                Text("آوا", style = MaterialTheme.typography.headlineLarge)
                Text(
                    "دستیار صوتی فارسی",
                    modifier = Modifier.padding(top = 6.dp),
                    style = MaterialTheme.typography.titleMedium
                )
                Text(
                    status,
                    modifier = Modifier.fillMaxWidth().padding(top = 28.dp),
                    style = MaterialTheme.typography.bodyLarge,
                    textAlign = TextAlign.Center
                )
                if (lastTranscript.isNotBlank()) {
                    Text(
                        "آخرین گفتار تو",
                        modifier = Modifier.padding(top = 24.dp),
                        style = MaterialTheme.typography.titleMedium
                    )
                    Text(
                        lastTranscript,
                        modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                        textAlign = TextAlign.Center
                    )
                }
                Spacer(modifier = Modifier.weight(1f))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    FloatingActionButton(
                        onClick = {
                            if (listening) {
                                capture.stop()
                                listening = false
                                status = "شنیدن متوقف شد."
                            } else if (modelReady && !downloading && !speaking) {
                                if (hasPermission()) {
                                    val started = capture.start()
                                    listening = started
                                    status = if (started) "🎙 دارم گوش می‌دهم؛ صحبت کن…" else
                                        "ضبط شروع نشد؛ دوباره تلاش کن."
                                } else {
                                    permissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                                }
                            } else {
                                status = "ابتدا از بخش تنظیمات، مدل گفتار فارسی را دریافت کن."
                            }
                        },
                        modifier = Modifier.size(76.dp)
                    ) {
                        Text(if (listening) "■" else "🎙", fontSize = 30.sp)
                    }
                    Button(
                        onClick = { showSettings = true },
                        modifier = Modifier.padding(start = 22.dp).size(width = 64.dp, height = 52.dp)
                    ) { Text("☰", fontSize = 25.sp) }
                }
                Text(
                    if (listening) "برای توقف، دوباره بلندگو را لمس کن"
                    else "برای صحبت، دکمهٔ بلندگو را لمس کن",
                    modifier = Modifier.padding(top = 12.dp, bottom = 8.dp),
                    style = MaterialTheme.typography.bodySmall
                )
            }
        }
    }

    private fun startListening(
        capture: ContinuousAudioCapture,
        onResult: (Boolean) -> Unit
    ) {
        onResult(capture.start())
    }

    private fun createAsrListener(
        handler: Handler,
        onTranscript: (String) -> Unit
    ) = object : PersianAsrWorker.Listener {
        override fun onTranscript(text: String) {
            handler.post { onTranscript(text) }
        }
        override fun onChunkDropped() {
            handler.post { /* The bounded queue drops the oldest pending chunk. */ }
        }
        override fun onError(message: String) {
            handler.post { /* Recognition errors are shown in the status area. */ }
        }
    }
}
