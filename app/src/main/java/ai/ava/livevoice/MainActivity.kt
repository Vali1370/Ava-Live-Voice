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
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import ai.ava.livevoice.audio.ContinuousAudioCapture
import java.util.concurrent.atomic.AtomicLong

class MainActivity : ComponentActivity() {
    private var activeCapture: ContinuousAudioCapture? = null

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
                        registerCapture = { capture -> activeCapture = capture }
                    )
                }
            }
        }
    }

    override fun onStop() {
        // Never leave the microphone running when the app is no longer visible.
        activeCapture?.stop()
        super.onStop()
    }

    override fun onDestroy() {
        activeCapture?.stop()
        activeCapture = null
        super.onDestroy()
    }

    @Composable
    private fun LiveVoiceScreen(
        hasPermission: () -> Boolean,
        registerCapture: (ContinuousAudioCapture) -> Unit
    ) {
        var status by remember { mutableStateOf("آمادهٔ شروع شنیدن") }
        var listening by remember { mutableStateOf(false) }
        var detectedFrames by remember { mutableIntStateOf(0) }
        val mainHandler = remember { Handler(Looper.getMainLooper()) }
        val frameCounter = remember { AtomicLong(0L) }

        val capture = remember {
            ContinuousAudioCapture(
                listener = object : ContinuousAudioCapture.Listener {
                    override fun onSpeechStarted() {
                        mainHandler.post {
                            detectedFrames = 0
                            frameCounter.set(0L)
                            status = "صدایت را شنیدم…"
                        }
                    }

                    override fun onSpeechFrame(pcm16: ShortArray, sampleCount: Int) {
                        // Count frames without flooding the UI thread. The audio
                        // frames will be routed to the ASR queue in the next stage.
                        frameCounter.incrementAndGet()
                    }

                    override fun onSpeechEnded() {
                        mainHandler.post {
                            detectedFrames = frameCounter.get().toInt()
                            status = "پایان گفتار تشخیص داده شد؛ آمادهٔ پردازش صوت"
                        }
                    }

                    override fun onStopped() {
                        mainHandler.post {
                            listening = false
                            if (status == "در حال گوش‌دادن…" || status == "صدایت را شنیدم…") {
                                status = "شنیدن متوقف شد."
                            }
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
            onDispose {
                capture.stop()
            }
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
            Text(
                "نمونهٔ اولیهٔ شنود پیوسته و تشخیص فعالیت گفتار",
                modifier = Modifier.padding(top = 8.dp)
            )
            Text(
                status,
                modifier = Modifier.padding(top = 28.dp, bottom = 12.dp),
                style = MaterialTheme.typography.titleMedium
            )
            if (detectedFrames > 0) {
                Text("فریم‌های گفتاری تشخیص‌داده‌شده: $detectedFrames")
            }

            Button(
                enabled = !listening,
                onClick = {
                    if (hasPermission()) {
                        val started = capture.start()
                        listening = started
                        status = if (started) "در حال گوش‌دادن…" else
                            "ضبط شروع نشد؛ اگر تازه متوقفش کردی کمی صبر کن."
                    } else {
                        permissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                    }
                },
                modifier = Modifier.padding(top = 20.dp)
            ) {
                Text("شروع شنیدن")
            }

            Button(
                enabled = listening,
                onClick = {
                    capture.stop()
                    listening = false
                    status = "شنیدن متوقف شد."
                },
                modifier = Modifier.padding(top = 8.dp)
            ) {
                Text("توقف")
            }

            Text(
                "در این نسخه گفتار تشخیص داده می‌شود؛ تبدیل گفتار به متن و پاسخ هوش مصنوعی هنوز متصل نشده‌اند.",
                modifier = Modifier.padding(top = 28.dp),
                style = MaterialTheme.typography.bodySmall
            )
        }
    }
}
