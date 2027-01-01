package ai.ava.livevoice

import android.Manifest
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.os.Bundle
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
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme {
                Surface(modifier = Modifier.fillMaxSize()) {
                    AudioDiagnosticScreen(
                        hasPermission = {
                            ContextCompat.checkSelfPermission(
                                this, Manifest.permission.RECORD_AUDIO
                            ) == PackageManager.PERMISSION_GRANTED
                        },
                        requestPermission = { callback -> permissionCallback = callback },
                        runAudioTest = { onStatus ->
                            lifecycleScope.launch {
                                val result = withContext(Dispatchers.IO) { recordAndPlay() }
                                onStatus(result)
                            }
                        }
                    )
                }
            }
        }
    }

    private var permissionCallback: ((Boolean) -> Unit)? = null

    private val permissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            permissionCallback?.invoke(granted)
            permissionCallback = null
        }

    private fun requestMicPermission(callback: (Boolean) -> Unit) {
        permissionCallback = callback
        permissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
    }

    private fun recordAndPlay(): String {
        val sampleRate = 16_000
        val channelIn = AudioFormat.CHANNEL_IN_MONO
        val encoding = AudioFormat.ENCODING_PCM_16BIT
        val minIn = AudioRecord.getMinBufferSize(sampleRate, channelIn, encoding)
        if (minIn <= 0) return "خطا در آماده‌سازی میکروفون: $minIn"

        val recorder = AudioRecord(
            MediaRecorder.AudioSource.VOICE_RECOGNITION,
            sampleRate,
            channelIn,
            encoding,
            maxOf(minIn, sampleRate * 2)
        )
        if (recorder.state != AudioRecord.STATE_INITIALIZED) {
            recorder.release()
            return "میکروفون راه‌اندازی نشد."
        }

        val pcm = ShortArray(sampleRate * 2)
        return try {
            recorder.startRecording()
            var offset = 0
            while (offset < pcm.size) {
                val read = recorder.read(pcm, offset, pcm.size - offset)
                if (read < 0) return "خطای ضبط صدا: $read"
                offset += read
            }
            recorder.stop()

            val minOut = AudioTrack.getMinBufferSize(
                sampleRate, AudioFormat.CHANNEL_OUT_MONO, encoding
            )
            if (minOut <= 0) return "خطا در آماده‌سازی خروجی صدا: $minOut"

            val player = AudioTrack.Builder()
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setSampleRate(sampleRate)
                        .setEncoding(encoding)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .build()
                )
                .setBufferSizeInBytes(maxOf(minOut, pcm.size * 2))
                .setTransferMode(AudioTrack.MODE_STREAM)
                .build()

            try {
                player.play()
                var written = 0
                while (written < pcm.size) {
                    val count = player.write(pcm, written, pcm.size - written)
                    if (count <= 0) return "خطای پخش صدا: $count"
                    written += count
                }
                "آزمایش میکروفون و پخش صدا با موفقیت تمام شد."
            } finally {
                runCatching { player.stop() }
                player.release()
            }
        } catch (error: Exception) {
            "خطای صوتی: ${error.message ?: error.javaClass.simpleName}"
        } finally {
            runCatching { recorder.stop() }
            recorder.release()
        }
    }

    @Composable
    private fun AudioDiagnosticScreen(
        hasPermission: () -> Boolean,
        requestPermission: ((Boolean) -> Unit) -> Unit,
        runAudioTest: ((String) -> Unit) -> Unit
    ) {
        var status by remember { mutableStateOf("برای شروع، آزمایش میکروفون را اجرا کن.") }
        var busy by remember { mutableStateOf(false) }
        val permission = rememberLauncherForActivityResult(
            ActivityResultContracts.RequestPermission()
        ) { granted ->
            if (granted) {
                busy = true
                runAudioTest { result -> status = result; busy = false }
            } else {
                status = "مجوز میکروفون داده نشد."
            }
        }

        Column(
            modifier = Modifier.fillMaxSize().padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Text("آوا · چت صوتی زنده", style = MaterialTheme.typography.headlineMedium)
            Text("نمونهٔ اولیهٔ موتور صوتی آفلاین", modifier = Modifier.padding(top = 8.dp))
            Text(status, modifier = Modifier.padding(vertical = 24.dp))
            Button(
                enabled = !busy,
                onClick = {
                    if (hasPermission()) {
                        busy = true
                        runAudioTest { result -> status = result; busy = false }
                    } else {
                        permission.launch(Manifest.permission.RECORD_AUDIO)
                    }
                }
            ) {
                Text(if (busy) "در حال آزمایش..." else "آزمایش میکروفون و پخش صدا")
            }
            Text(
                "این مرحله فقط مسیر ضبط و پخش اندروید را بررسی می‌کند؛ مدل‌های هوش مصنوعی در مراحل بعد اضافه می‌شوند.",
                modifier = Modifier.padding(top = 20.dp),
                style = MaterialTheme.typography.bodySmall
            )
        }
    }
}
