@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.sachin.golive

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat

class MainActivity : ComponentActivity() {

    private val mpm by lazy { getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager }
    private val ovState = mutableStateMapOf<OverlayId, OverlayCfg>()
    private val logoVersion = mutableIntStateOf(0)

    private val captureLauncher =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
            if (r.resultCode == RESULT_OK && r.data != null) {
                val i = Intent(this, StreamService::class.java)
                    .setAction(StreamService.ACTION_START)
                    .putExtra(StreamService.EXTRA_RESULT_CODE, r.resultCode)
                    .putExtra(StreamService.EXTRA_DATA, r.data)
                ContextCompat.startForegroundService(this, i)
                moveTaskToBack(true) // go to the game; nothing is drawn over it
            } else {
                toast("Screen capture permission denied")
            }
        }

    private val permLauncher =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
            if (has(Manifest.permission.RECORD_AUDIO)) requestCapture()
            else toast("Microphone permission is required")
        }

    private val pickImage =
        registerForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
            if (uri != null) {
                if (Overlays.importLogo(this, uri)) {
                    logoVersion.intValue = logoVersion.intValue + 1
                    val c = ovState[OverlayId.LOGO] ?: Prefs.overlay(this, OverlayId.LOGO)
                    updateOverlay(OverlayId.LOGO, c.copy(enabled = true))
                } else {
                    toast("Could not load that image")
                }
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        OverlayId.values().forEach { ovState[it] = Prefs.overlay(this, it) }
        setContent { GoLiveTheme { Root() } }
    }

    // ------------------------------------------------------------- actions
    private fun has(p: String) =
        ContextCompat.checkSelfPermission(this, p) == PackageManager.PERMISSION_GRANTED

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_LONG).show()

    private fun goLive() {
        val p = Prefs.platform(this)
        if (Prefs.streamKey(this, p).isBlank()) {
            toast("Enter your stream key first")
            return
        }
        if (p == Platform.CUSTOM && Prefs.customUrl(this).isBlank()) {
            toast("Enter the server URL first")
            return
        }
        val needed = mutableListOf<String>()
        if (!has(Manifest.permission.RECORD_AUDIO)) needed.add(Manifest.permission.RECORD_AUDIO)
        if (Build.VERSION.SDK_INT >= 33 && !has(Manifest.permission.POST_NOTIFICATIONS)) {
            needed.add(Manifest.permission.POST_NOTIFICATIONS)
        }
        val camOn = (ovState[OverlayId.CAM]?.enabled == true) && !Prefs.turbo(this)
        if (camOn && !has(Manifest.permission.CAMERA)) needed.add(Manifest.permission.CAMERA)

        if (needed.isNotEmpty()) permLauncher.launch(needed.toTypedArray()) else requestCapture()
    }

    private fun requestCapture() = captureLauncher.launch(mpm.createScreenCaptureIntent())

    private fun stopLive() {
        startService(Intent(this, StreamService::class.java).setAction(StreamService.ACTION_STOP))
    }

    private fun updateOverlay(id: OverlayId, cfg: OverlayCfg) {
        ovState[id] = cfg
        Prefs.setOverlay(this, id, cfg)
        StreamService.instance?.syncOverlays()
    }

    private fun overlayRatio(id: OverlayId, text: String): Float = when (id) {
        OverlayId.LOGO -> Prefs.logoRatio(this)
        OverlayId.TEXT -> Overlays.textRatio(text)
        OverlayId.CAM -> 0.75f
    }

    // ------------------------------------------------------------------ UI
    @Composable
    private fun Root() {
        var tab by remember { mutableIntStateOf(0) }
        val names = listOf("Stream", "Overlays", "Settings")
        val icons = listOf("●", "▣", "⚙")
        Scaffold(
            bottomBar = {
                NavigationBar {
                    names.forEachIndexed { i, n ->
                        NavigationBarItem(
                            selected = tab == i,
                            onClick = { tab = i },
                            icon = { Text(icons[i]) },
                            label = { Text(n) }
                        )
                    }
                }
            }
        ) { pad ->
            Box(Modifier.padding(pad).fillMaxSize()) {
                when (tab) {
                    0 -> StreamTab()
                    1 -> OverlayTab()
                    else -> SettingsTab()
                }
            }
        }
    }

    @Composable
    private fun StreamTab() {
        val ctx = this
        var platform by remember { mutableStateOf(Prefs.platform(ctx)) }
        var key by remember { mutableStateOf(Prefs.streamKey(ctx, Prefs.platform(ctx))) }
        var custom by remember { mutableStateOf(Prefs.customUrl(ctx)) }
        var preset by remember { mutableStateOf(Prefs.preset(ctx)) }
        var micVol by remember { mutableFloatStateOf(Prefs.micVolume(ctx)) }

        val st by StreamService.state.collectAsState()
        val kbps by StreamService.bitrateKbps.collectAsState()
        val msg by StreamService.message.collectAsState()
        val brb by StreamService.brbOn.collectAsState()
        val muted by StreamService.micMuted.collectAsState()
        val recPath by StreamService.recordingPath.collectAsState()
        val liveAudio by StreamService.liveAudioMode.collectAsState()
        val busy = st == StreamState.LIVE || st == StreamState.CONNECTING

        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Text("GoLive", fontSize = 28.sp, fontWeight = FontWeight.Bold)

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
                            StreamState.LIVE -> "● LIVE  ·  " + kbps + " kbps"
                            StreamState.CONNECTING -> "Connecting..."
                            StreamState.ERROR -> "Error"
                            else -> "Offline"
                        },
                        fontWeight = FontWeight.Bold, fontSize = 18.sp
                    )
                    if (msg.isNotBlank() && st != StreamState.LIVE) Text(msg, fontSize = 13.sp)
                    if (busy && recPath.isNotBlank()) Text("Recording to: " + recPath, fontSize = 11.sp)
                }
            }

            Text("Platform", fontWeight = FontWeight.SemiBold)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Platform.values().forEach { p ->
                    FilterChip(
                        selected = platform == p,
                        enabled = !busy,
                        onClick = {
                            platform = p
                            Prefs.setPlatform(ctx, p)
                            key = Prefs.streamKey(ctx, p)
                        },
                        label = { Text(p.label, fontSize = 12.sp) }
                    )
                }
            }

            if (platform == Platform.CUSTOM) {
                OutlinedTextField(
                    value = custom,
                    onValueChange = { custom = it; Prefs.setCustomUrl(ctx, it) },
                    label = { Text("Server URL (rtmp:// or rtmps://)") },
                    singleLine = true,
                    enabled = !busy,
                    modifier = Modifier.fillMaxWidth()
                )
            }
            OutlinedTextField(
                value = key,
                onValueChange = { key = it; Prefs.setStreamKey(ctx, platform, it) },
                label = { Text(platform.label + " stream key") },
                singleLine = true,
                enabled = !busy,
                visualTransformation = PasswordVisualTransformation(),
                modifier = Modifier.fillMaxWidth()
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

            Button(
                onClick = { if (busy) stopLive() else goLive() },
                modifier = Modifier.fillMaxWidth().height(56.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = if (busy) Color(0xFF424250) else Color(0xFFE53935)
                ),
                shape = RoundedCornerShape(14.dp)
            ) {
                Text(if (busy) "STOP STREAM" else "GO LIVE", fontWeight = FontWeight.Bold, fontSize = 16.sp)
            }

            if (busy) {
                Text("Live controls", fontWeight = FontWeight.SemiBold)
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedButton(onClick = { StreamService.instance?.toggleBrb() }) {
                        Text(if (brb) "Back to game" else "BRB screen")
                    }
                    OutlinedButton(onClick = { StreamService.instance?.toggleMute() }) {
                        Text(if (muted) "Unmute mic" else "Mute mic")
                    }
                }
                Text("Audio source (switch anytime)", fontSize = 13.sp)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    AudioMode.values().forEach { a ->
                        val short = when (a) {
                            AudioMode.MIC -> "Mic"
                            AudioMode.INTERNAL -> "Game"
                            AudioMode.MIX -> "Game + Mic"
                        }
                        FilterChip(
                            selected = liveAudio == a,
                            enabled = a == AudioMode.MIC || Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q,
                            onClick = { StreamService.instance?.switchAudio(a) },
                            label = { Text(short) }
                        )
                    }
                }
                Text("Mic volume", fontSize = 13.sp)
                Slider(
                    value = micVol,
                    onValueChange = {
                        micVol = it
                        Prefs.setMicVolume(ctx, it)
                        StreamService.instance?.applyVolumes()
                    },
                    valueRange = 0f..2f
                )
            }
            Spacer(Modifier.height(8.dp))
        }
    }

    @Composable
    private fun OverlayTab() {
        val ctx = this
        var sel by remember { mutableStateOf(OverlayId.LOGO) }
        var text by remember { mutableStateOf(Prefs.overlayText(ctx)) }
        var colorIdx by remember { mutableIntStateOf(Prefs.overlayTextColor(ctx)) }
        var flip by remember { mutableStateOf(Prefs.camFlip(ctx)) }
        val landscape = Prefs.landscape(ctx)
        val aspect = if (landscape) 16f / 9f else 9f / 16f
        val logoVer = logoVersion.intValue
        val logoBmp = remember(logoVer) { Overlays.loadLogo(ctx) }
        val cfg = ovState[sel] ?: Prefs.overlay(ctx, sel)

        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text("Overlays", fontSize = 24.sp, fontWeight = FontWeight.Bold)
            Text(
                "Drag inside the preview to move the selected overlay. Changes apply live while streaming.",
                fontSize = 12.sp, color = Color(0xFF9A9AA5)
            )

            // ---- preview of the stream canvas
            BoxWithConstraints(
                Modifier
                    .fillMaxWidth(if (landscape) 1f else 0.5f)
                    .aspectRatio(aspect)
                    .background(Color(0xFF2A2A36), RoundedCornerShape(10.dp))
                    .pointerInput(sel) {
                        detectDragGestures { change, drag ->
                            change.consume()
                            val c = ovState[sel]
                            if (c != null) {
                                val h = (c.w * overlayRatio(sel, text) * aspect).coerceIn(1f, 100f)
                                val nx = (c.x + drag.x / size.width * 100f).coerceIn(0f, (100f - c.w).coerceAtLeast(0f))
                                val ny = (c.y + drag.y / size.height * 100f).coerceIn(0f, (100f - h).coerceAtLeast(0f))
                                updateOverlay(sel, c.copy(x = nx, y = ny))
                            }
                        }
                    }
            ) {
                Text(
                    "Game screen", color = Color(0xFF55556A), fontSize = 12.sp,
                    modifier = Modifier.align(Alignment.Center)
                )
                OverlayId.values().forEach { id ->
                    val c = ovState[id] ?: Prefs.overlay(ctx, id)
                    if (c.enabled) {
                        val h = (c.w * overlayRatio(id, text) * aspect).coerceIn(1f, 100f)
                        val selected = id == sel
                        Box(
                            Modifier
                                .offset(x = maxWidth * (c.x / 100f), y = maxHeight * (c.y / 100f))
                                .size(width = maxWidth * (c.w / 100f), height = maxHeight * (h / 100f))
                                .border(
                                    if (selected) 2.dp else 1.dp,
                                    if (selected) Color(0xFFE53935) else Color.White.copy(alpha = 0.6f)
                                ),
                            contentAlignment = Alignment.Center
                        ) {
                            when (id) {
                                OverlayId.LOGO -> {
                                    if (logoBmp != null) {
                                        Image(
                                            bitmap = logoBmp.asImageBitmap(),
                                            contentDescription = null,
                                            modifier = Modifier.fillMaxSize(),
                                            alpha = c.alpha
                                        )
                                    } else {
                                        Text("Logo", fontSize = 10.sp)
                                    }
                                }
                                OverlayId.TEXT -> Text(
                                    text, fontSize = 10.sp, maxLines = 1,
                                    color = Color(Overlays.textColors[colorIdx.coerceIn(0, Overlays.textColors.size - 1)])
                                )
                                OverlayId.CAM -> Text("Face cam", fontSize = 10.sp)
                            }
                        }
                    }
                }
            }

            // ---- which overlay to edit
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OverlayId.values().forEach { id ->
                    FilterChip(
                        selected = sel == id,
                        onClick = { sel = id },
                        label = { Text(id.label, fontSize = 12.sp) }
                    )
                }
            }

            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Show " + sel.label, Modifier.weight(1f))
                Switch(
                    checked = cfg.enabled,
                    onCheckedChange = { updateOverlay(sel, cfg.copy(enabled = it)) }
                )
            }

            LabeledSlider("Position X", cfg.x, 0f..100f) { updateOverlay(sel, cfg.copy(x = it)) }
            LabeledSlider("Position Y", cfg.y, 0f..100f) { updateOverlay(sel, cfg.copy(y = it)) }
            LabeledSlider("Size (width %)", cfg.w, 3f..100f) { updateOverlay(sel, cfg.copy(w = it)) }
            LabeledSlider("Opacity", cfg.alpha, 0.1f..1f) { updateOverlay(sel, cfg.copy(alpha = it)) }

            when (sel) {
                OverlayId.LOGO -> {
                    Button(onClick = { pickImage.launch("image/*") }) {
                        Text(if (logoBmp == null) "Pick image" else "Change image")
                    }
                    if (logoBmp == null) {
                        Text("Pick a PNG/JPG logo to show on stream.", fontSize = 12.sp, color = Color(0xFF9A9AA5))
                    }
                }
                OverlayId.TEXT -> {
                    OutlinedTextField(
                        value = text,
                        onValueChange = {
                            text = it
                            Prefs.setOverlayText(ctx, it)
                            StreamService.instance?.syncOverlays()
                        },
                        label = { Text("Text") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Overlays.textColors.forEachIndexed { i, col ->
                            Box(
                                Modifier
                                    .size(34.dp)
                                    .background(Color(col), CircleShape)
                                    .border(
                                        if (i == colorIdx) 3.dp else 1.dp,
                                        if (i == colorIdx) Color(0xFFE53935) else Color.Gray,
                                        CircleShape
                                    )
                                    .clickable {
                                        colorIdx = i
                                        Prefs.setOverlayTextColor(ctx, i)
                                        StreamService.instance?.syncOverlays()
                                    }
                            )
                        }
                    }
                }
                OverlayId.CAM -> {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Flip face cam 180°", Modifier.weight(1f))
                        Switch(
                            checked = flip,
                            onCheckedChange = {
                                flip = it
                                Prefs.setCamFlip(ctx, it)
                                StreamService.instance?.syncOverlays()
                            }
                        )
                    }
                    Text(
                        "Front camera in a small window. Works with landscape games. If your face looks upside-down, use Flip. Needs Camera permission when you go live.",
                        fontSize = 12.sp, color = Color(0xFF9A9AA5)
                    )
                }
            }
            Text(
                "Turbo mode (Settings) turns all overlays off for weak phones.",
                fontSize = 12.sp, color = Color(0xFF9A9AA5)
            )
            Spacer(Modifier.height(8.dp))
        }
    }

    @Composable
    private fun SettingsTab() {
        val ctx = this
        var audio by remember { mutableStateOf(Prefs.audio(ctx)) }
        var micVol by remember { mutableFloatStateOf(Prefs.micVolume(ctx)) }
        var gameVol by remember { mutableFloatStateOf(Prefs.gameVolume(ctx)) }
        var landscape by remember { mutableStateOf(Prefs.landscape(ctx)) }
        var bitrate by remember { mutableFloatStateOf(Prefs.bitrateKbps(ctx).toFloat()) }
        var turbo by remember { mutableStateOf(Prefs.turbo(ctx)) }
        var record by remember { mutableStateOf(Prefs.record(ctx)) }
        var notify by remember { mutableStateOf(Prefs.notifyDrop(ctx)) }
        var brbText by remember { mutableStateOf(Prefs.brbText(ctx)) }

        val st by StreamService.state.collectAsState()
        val busy = st == StreamState.LIVE || st == StreamState.CONNECTING

        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text("Settings", fontSize = 24.sp, fontWeight = FontWeight.Bold)

            Text("Audio", fontWeight = FontWeight.SemiBold)
            AudioMode.values().forEach { a ->
                val disabled = a != AudioMode.MIC && Build.VERSION.SDK_INT < Build.VERSION_CODES.Q
                Row(verticalAlignment = Alignment.CenterVertically) {
                    RadioButton(
                        selected = audio == a,
                        enabled = !disabled,
                        onClick = {
                            audio = a
                            Prefs.setAudio(ctx, a)
                            if (busy) StreamService.instance?.switchAudio(a)
                        }
                    )
                    Text(a.label)
                }
            }
            LabeledSlider("Mic volume", micVol, 0f..2f) {
                micVol = it
                Prefs.setMicVolume(ctx, it)
                StreamService.instance?.applyVolumes()
            }
            if (audio == AudioMode.MIX) {
                LabeledSlider("Game volume", gameVol, 0f..2f) {
                    gameVol = it
                    Prefs.setGameVolume(ctx, it)
                    StreamService.instance?.applyVolumes()
                }
            }

            Text("Video", fontWeight = FontWeight.SemiBold)
            SwitchRow("Landscape game", landscape, !busy) { landscape = it; Prefs.setLandscape(ctx, it) }
            val br = bitrate.toInt()
            LabeledSlider(
                if (br < 500) "Bitrate: Auto (from quality preset)" else "Bitrate: " + br + " kbps",
                bitrate, 0f..8000f, !busy
            ) {
                bitrate = it
                val v = if (it < 500f) 0 else (it / 100f).toInt() * 100
                Prefs.setBitrateKbps(ctx, v)
            }

            Text("Modes", fontWeight = FontWeight.SemiBold)
            SwitchRow("Turbo mode (no overlays, max 30 fps, no recording)", turbo, !busy) {
                turbo = it
                Prefs.setTurbo(ctx, it)
            }
            SwitchRow("Save a copy of the stream on this phone", record, !busy) {
                record = it
                Prefs.setRecord(ctx, it)
            }
            Text(
                "Saved in Android/data/com.sachin.golive/files/Movies",
                fontSize = 11.sp, color = Color(0xFF9A9AA5)
            )
            SwitchRow("Notify me when the stream drops", notify, true) {
                notify = it
                Prefs.setNotifyDrop(ctx, it)
            }

            OutlinedTextField(
                value = brbText,
                onValueChange = { brbText = it; Prefs.setBrbText(ctx, it) },
                label = { Text("BRB screen text") },
                singleLine = true,
                enabled = !busy,
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(8.dp))
        }
    }

    @Composable
    private fun LabeledSlider(
        label: String,
        value: Float,
        range: ClosedFloatingPointRange<Float>,
        enabled: Boolean = true,
        onChange: (Float) -> Unit
    ) {
        Column {
            Text(label, fontSize = 13.sp)
            Slider(value = value.coerceIn(range.start, range.endInclusive), onValueChange = onChange, valueRange = range, enabled = enabled)
        }
    }

    @Composable
    private fun SwitchRow(label: String, checked: Boolean, enabled: Boolean, onChange: (Boolean) -> Unit) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(label, Modifier.weight(1f))
            Switch(checked = checked, enabled = enabled, onCheckedChange = onChange)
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
        Surface(
            Modifier.fillMaxSize().background(Color(0xFF0E0E12)),
            color = Color(0xFF0E0E12),
            content = content
        )
    }
}
