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
import androidx.lifecycle.Lifecycle
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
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
import ai.ava.livevoice.llm.QwenLlmModelStore
import ai.ava.livevoice.llm.LlamaCppRuntime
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
        var llmReady by remember { mutableStateOf(false) }
        var llmEngineReady by remember { mutableStateOf(false) }
        var llmTesting by remember { mutableStateOf(false) }
        var llmReply by remember { mutableStateOf("") }
        var llmDownloading by remember { mutableStateOf(false) }
        var llmProgress by remember { mutableFloatStateOf(0f) }
        var llmProgressKnown by remember { mutableStateOf(false) }
        var pendingTranscript by remember { mutableStateOf("") }
        var showSettings by remember { mutableStateOf(false) }
        val mainHandler = remember { Handler(Looper.getMainLooper()) }
        val scope = rememberCoroutineScope()

        fun onTranscript(text: String) {
            lastTranscript = if (lastTranscript.isBlank()) text else "$lastTranscript\n$text"
            if (!llmReady) {
                status = "گفتارت تشخیص داده شد؛ برای دریافت پاسخ، مدل Qwen را از تنظیمات نصب کن."
                return
            }
            if (llmTesting) {
                // Keep the newest recognized utterance while the previous reply is being cancelled.
                pendingTranscript = text
                status = "گفتارت دریافت شد؛ آوا پاسخ قبلی را قطع می‌کند…"
                return
            }
            scope.launch {
                llmTesting = true
                try {
                    status = "آوا در حال آماده‌سازی مغز آفلاین است…"
                    LlamaCppRuntime.loadModel(QwenLlmModelStore.modelFile(this@MainActivity))
                    llmEngineReady = true
                    status = "آوا در حال فکرکردن به پاسخ است…"
                    val answer = LlamaCppRuntime.generate(text, 128)
                    check(answer.isNotBlank()) { "مدل پاسخی تولید نکرد." }
                    llmReply = answer
                    if (ttsReady) {
                        speaking = true
                        status = "آوا در حال پاسخ‌دادن است…"
                        PersianSpeechSynthesizer.speak(this@MainActivity, answer)
                        status = "پاسخ آوا تمام شد."
                    } else {
                        status = "پاسخ متنی آماده شد؛ برای شنیدن صدای آوا، مدل صدای فارسی را نصب کن."
                    }
                } catch (error: Exception) {
                    val wasCancelled = error.localizedMessage?.contains("توسط کاربر متوقف شد") == true
                    if (wasCancelled) {
                        status = "پاسخ آوا متوقف شد؛ گفتار جدید در صف بررسی است."
                    } else {
                        llmEngineReady = false
                        status = "ساخت پاسخ آوا ناموفق بود: ${error.localizedMessage ?: "خطای ناشناخته"}"
                    }
                } finally {
                    speaking = false
                    llmTesting = false
                    val nextUtterance = pendingTranscript
                    pendingTranscript = ""
                    if (nextUtterance.isNotBlank()) onTranscript(nextUtterance)
                }
            }
        }

        LaunchedEffect(Unit) {
            modelReady = runCatching { isModelReady() }.getOrDefault(false)
            ttsReady = runCatching {
                PersianTtsModelStore.isInstalledAndValid(this@MainActivity)
            }.getOrDefault(false)
            llmReady = runCatching {
                QwenLlmModelStore.isInstalledAndValid(this@MainActivity)
            }.getOrDefault(false)
            status = if (modelReady) "آوا آمادهٔ شنیدن است." else
                "برای شروع گفتگو، مدل گفتار فارسی را از تنظیمات دریافت کن."
            if (modelReady) createWorker(createAsrListener(mainHandler, ::onTranscript))
        }

        val capture = remember {
            ContinuousAudioCapture(
                listener = object : ContinuousAudioCapture.Listener {
                    override fun onSpeechStarted() {
                        mainHandler.post {
                            if (llmTesting || speaking) {
                                status = "صدای تو تشخیص داده شد؛ آوا پاسخ خودش را قطع می‌کند…"
                                LlamaCppRuntime.cancelGeneration()
                                PersianSpeechSynthesizer.stop()
                            } else {
                                status = "🎙 دارم گوش می‌دهم؛ صحبت کن…"
                            }
                        }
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

                Text(
                    "مغز هوش مصنوعی آفلاین",
                    modifier = Modifier.padding(top = 22.dp),
                    style = MaterialTheme.typography.titleMedium
                )
                Text(
                    if (llmReady) "مدل Qwen3 1.7B نصب شده است."
                    else "مدل Qwen3 1.7B حدود ۱٫۲۸ گیگابایت است؛ برای دریافت، اینترنت و فضای خالی کافی لازم است.",
                    modifier = Modifier.padding(vertical = 6.dp),
                    textAlign = TextAlign.Center
                )
                if (llmDownloading) {
                    if (llmProgressKnown) {
                        LinearProgressIndicator(
                            progress = { llmProgress },
                            modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp)
                        )
                        Text("دریافت مغز آوا: ${(llmProgress * 100).toInt()}٪")
                    } else {
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                        Text("در حال آماده‌سازی دریافت مدل بزرگ…")
                    }
                }
                Button(
                    enabled = !llmReady && !llmDownloading,
                    onClick = {
                        scope.launch {
                            llmDownloading = true
                            llmProgress = 0f
                            llmProgressKnown = false
                            status = "دریافت مدل هوش مصنوعی آفلاین آغاز شد؛ ممکن است زمان‌بر باشد."
                            try {
                                QwenLlmModelStore.download(this@MainActivity) { received, total ->
                                    if (total > 0L) {
                                        llmProgressKnown = true
                                        llmProgress = (received.toFloat() / total).coerceIn(0f, 1f)
                                    }
                                }
                                llmReady = true
                                status = "مدل Qwen3 نصب شد؛ حالا می‌توانی اجرای محلی را آزمایش کنی."
                            } catch (error: Exception) {
                                status = "دریافت مدل هوش مصنوعی ناموفق بود: ${error.localizedMessage ?: "خطای ناشناخته"}"
                            } finally {
                                llmDownloading = false
                            }
                        }
                    },
                    modifier = Modifier.fillMaxWidth().padding(bottom = 10.dp)
                ) { Text(if (llmReady) "مدل هوش مصنوعی نصب شده" else "دریافت مغز آفلاین Qwen3") }

                OutlinedButton(
                    enabled = llmReady && !llmTesting && !llmDownloading && !listening && !speaking,
                    onClick = {
                        scope.launch {
                            llmTesting = true
                            llmReply = ""
                            status = "در حال بارگذاری Qwen روی پردازندهٔ گوشی…"
                            try {
                                LlamaCppRuntime.loadModel(QwenLlmModelStore.modelFile(this@MainActivity))
                                llmEngineReady = true
                                status = "مدل بارگذاری شد؛ آوا در حال ساخت پاسخ آزمایشی است…"
                                val answer = LlamaCppRuntime.generate(
                                    "سلام آوا! خودت را کوتاه معرفی کن و بگو چه کارهایی می‌توانی انجام بدهی.",
                                    112
                                )
                                llmReply = answer
                                if (ttsReady && answer.isNotBlank()) {
                                    status = "پاسخ ساخته شد؛ آوا در حال صحبت است…"
                                    speaking = true
                                    PersianSpeechSynthesizer.speak(this@MainActivity, answer)
                                    status = "آزمایش استنتاج محلی و صدای آوا انجام شد."
                                } else {
                                    status = "آزمایش استنتاج محلی موفق بود؛ برای شنیدن پاسخ، صدای فارسی را نصب کن."
                                }
                            } catch (error: Exception) {
                                llmEngineReady = false
                                status = "اجرای محلی Qwen ناموفق بود: ${error.localizedMessage ?: "خطای ناشناخته"}"
                            } finally {
                                speaking = false
                                llmTesting = false
                            }
                        }
                    },
                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp)
                ) { Text(if (llmTesting) "در حال اجرای مدل…" else "آزمایش اجرای محلی Qwen") }

                if (llmTesting || speaking) {
                    OutlinedButton(
                        onClick = {
                            status = "درخواست توقف پاسخ ارسال شد…"
                            LlamaCppRuntime.cancelGeneration()
                            PersianSpeechSynthesizer.stop()
                        },
                        modifier = Modifier.fillMaxWidth().padding(top = 16.dp)
                    ) { Text("⏹ قطع فوری پاسخ آوا") }
                }

                if (llmReply.isNotBlank()) {
                    Text(
                        "پاسخ آزمایشی آوا",
                        modifier = Modifier.padding(top = 12.dp),
                        style = MaterialTheme.typography.titleSmall
                    )
                    Text(
                        llmReply,
                        modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                        textAlign = TextAlign.Start
                    )
                }

                Spacer(modifier = Modifier.weight(1f))
                Text(
                    "موتور llama.cpp اکنون داخل APK است. با نصب مدل، اجرای آزمایشی محلی Qwen را از همین بخش انجام بده.",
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

                if (llmReply.isNotBlank()) {
                    Text(
                        "پاسخ آوا",
                        modifier = Modifier.padding(top = 20.dp),
                        style = MaterialTheme.typography.titleMedium
                    )
                    Text(
                        llmReply,
                        modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                        textAlign = TextAlign.Center
                    )
                }
                if (llmTesting || speaking) {
                    OutlinedButton(
                        onClick = {
                            status = "درخواست توقف پاسخ ارسال شد…"
                            LlamaCppRuntime.cancelGeneration()
                            PersianSpeechSynthesizer.stop()
                        },
                        modifier = Modifier.fillMaxWidth().padding(top = 16.dp)
                    ) { Text("⏹ قطع فوری پاسخ آوا") }
                }
                Spacer(modifier = Modifier.weight(1f))
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    FloatingActionButton(
                        onClick = {
                            if (listening) {
                                capture.stop()
                                listening = false
                                status = "شنیدن متوقف شد."
                            } else if (modelReady && !downloading && !llmDownloading && !llmTesting && !speaking) {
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
                        modifier = Modifier.padding(top = 10.dp).size(width = 64.dp, height = 48.dp)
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
