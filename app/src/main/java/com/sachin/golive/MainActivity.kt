package com.sachin.golive

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat

class MainActivity : ComponentActivity() {

    private val mpm by lazy { getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager }

    private val captureLauncher =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
            if (r.resultCode == RESULT_OK && r.data != null) {
                val i = Intent(this, StreamService::class.java)
                    .setAction(StreamService.ACTION_START)
                    .putExtra(StreamService.EXTRA_RESULT_CODE, r.resultCode)
                    .putExtra(StreamService.EXTRA_DATA, r.data)
                ContextCompat.startForegroundService(this, i)
                // go to the game: send GoLive to background
                moveTaskToBack(true)
            } else {
                toast("Screen capture permission denied")
            }
        }

    private val permLauncher =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
            if (hasMic()) requestCapture() else toast("Microphone permission is required")
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { GoLiveTheme { Screen() } }
    }

    // ------------------------------------------------------------- actions
    private fun hasMic() = ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED

    private fun goLive() {
        if (Prefs.streamKey(this).isBlank()) {
            toast("Enter your YouTube stream key first")
            return
        }
        if (Prefs.bubble(this) && !Settings.canDrawOverlays(this)) {
            toast("Allow 'Display over other apps' for the floating stop button")
            startActivity(
                Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName"))
            )
            return
        }
        val needed = mutableListOf<String>()
        if (!hasMic()) needed += Manifest.permission.RECORD_AUDIO
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
            != PackageManager.PERMISSION_GRANTED
        ) needed += Manifest.permission.POST_NOTIFICATIONS

        if (needed.isNotEmpty()) permLauncher.launch(needed.toTypedArray()) else requestCapture()
    }

    private fun requestCapture() = captureLauncher.launch(mpm.createScreenCaptureIntent())

    private fun stopLive() {
        startService(Intent(this, StreamService::class.java).setAction(StreamService.ACTION_STOP))
    }

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_LONG).show()

    // ------------------------------------------------------------------ UI
    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    private fun Screen() {
        val ctx = this
        var key by remember { mutableStateOf(Prefs.streamKey(ctx)) }
        var preset by remember { mutableStateOf(Prefs.preset(ctx)) }
        var audio by remember { mutableStateOf(Prefs.audio(ctx)) }
        var landscape by remember { mutableStateOf(Prefs.landscape(ctx)) }
        var bubble by remember { mutableStateOf(Prefs.bubble(ctx)) }

        val st by StreamService.state.collectAsState()
        val kbps by StreamService.bitrateKbps.collectAsState()
        val msg by StreamService.message.collectAsState()
        val busy = st == StreamState.LIVE || st == StreamState.CONNECTING

        Column(
            Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Text("GoLive", fontSize = 28.sp, fontWeight = FontWeight.Bold)
            Text("Stream your Android gameplay to YouTube", color = Color(0xFF9A9AA5))

            // status
            Card(
                colors = CardDefaults.cardColors(
                    containerColor = when (st) {
                        StreamState.LIVE -> Color(0xFF1B5E20)
                        StreamState.CONNECTING -> Color(0xFF8D6E00)
                        StreamState.ERROR -> Color(0xFF7F1D1D)
                        else -> Color(0xFF1C1C24)
                    }
                ),
                shape = RoundedCornerShape(16.dp)
            ) {
                Column(Modifier.padding(16.dp)) {
                    Text(
                        when (st) {
                            StreamState.LIVE -> "● LIVE  ·  $kbps kbps"
                            StreamState.CONNECTING -> "Connecting..."
                            StreamState.ERROR -> "Error"
                            else -> "Offline"
                        },
                        fontWeight = FontWeight.Bold, fontSize = 18.sp
                    )
                    if (msg.isNotBlank() && st != StreamState.LIVE) Text(msg, fontSize = 13.sp)
                }
            }

            OutlinedTextField(
                value = key,
                onValueChange = { key = it; Prefs.setStreamKey(ctx, it) },
                label = { Text("YouTube stream key") },
                singleLine = true,
                enabled = !busy,
                visualTransformation = PasswordVisualTransformation(),
                modifier = Modifier.fillMaxWidth()
            )
            Text(
                "YouTube Studio → Go Live → Stream → copy Stream key",
                fontSize = 12.sp, color = Color(0xFF9A9AA5)
            )

            Text("Quality", fontWeight = FontWeight.SemiBold)
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Preset.values().toList().chunked(3).forEach { row ->
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        row.forEach { p ->
                            FilterChip(
                                selected = preset == p,
                                enabled = !busy,
                                onClick = { preset = p; Prefs.setPreset(ctx, p) },
                                label = { Text(p.label) }
                            )
                        }
                    }
                }
            }

            Text("Audio", fontWeight = FontWeight.SemiBold)
            AudioMode.values().forEach { a ->
                val disabled = busy ||
                        (a != AudioMode.MIC && Build.VERSION.SDK_INT < Build.VERSION_CODES.Q)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    RadioButton(
                        selected = audio == a, enabled = !disabled,
                        onClick = { audio = a; Prefs.setAudio(ctx, a) }
                    )
                    Text(a.label)
                }
            }

            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Landscape game", Modifier.weight(1f))
                Switch(checked = landscape, enabled = !busy,
                    onCheckedChange = { landscape = it; Prefs.setLandscape(ctx, it) })
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Floating stop button (shows in stream)", Modifier.weight(1f))
                Switch(checked = bubble, enabled = !busy,
                    onCheckedChange = { bubble = it; Prefs.setBubble(ctx, it) })
            }

            Spacer(Modifier.height(6.dp))

            Button(
                onClick = { if (busy) stopLive() else goLive() },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(56.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = if (busy) Color(0xFF424250) else Color(0xFFE53935)
                ),
                shape = RoundedCornerShape(14.dp)
            ) {
                Text(if (busy) "STOP STREAM" else "GO LIVE", fontWeight = FontWeight.Bold, fontSize = 16.sp)
            }
        }
    }
}

@Composable
fun GoLiveTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = Color(0xFFE53935),
            background = Color(0xFF0E0E12),
            surface = Color(0xFF16161C)
        )
    ) {
        androidx.compose.material3.Surface(
            Modifier.fillMaxSize().background(Color(0xFF0E0E12)),
            color = Color(0xFF0E0E12),
            content = content
        )
    }
}
