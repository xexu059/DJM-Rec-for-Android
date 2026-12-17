package com.audiopro.djmrec.ui

import android.app.Activity
import android.content.pm.ActivityInfo
import android.os.SystemClock
import android.view.SurfaceView
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Cameraswitch
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.HighQuality
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.ScreenRotation
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.WbSunny
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.audiopro.djmrec.ui.theme.AppFont
import com.audiopro.djmrec.streaming.CameraFilter
import com.audiopro.djmrec.streaming.LiveStreamState
import com.audiopro.djmrec.streaming.LiveStreamStatus
import com.audiopro.djmrec.streaming.ManualExposureRange
import com.audiopro.djmrec.streaming.ShootingMode
import com.audiopro.djmrec.ui.theme.AccentAmber
import com.audiopro.djmrec.ui.theme.AccentOrange
import com.audiopro.djmrec.ui.theme.AccentRed
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

private val PanelColor = Color.Black.copy(alpha = 0.55f)
private val Hairline = Color.White.copy(alpha = 0.18f)

private enum class CameraPanel { QUALITY, LIGHT, COLOR, MORE }

/**
 * Phone video and Instagram Story camera, laid out like the native camera: the picture fills
 * the screen, live settings read out on one line, one big record button, and translucent panels
 * for light, colour and the rest. Nothing records until the button is pressed.
 * Tap = focus/meter there, hold = also lock exposure, double tap = back to automatic.
 */
@Composable
fun CameraNativeScreen(viewModel: MainViewModel, live: LiveStreamState) {
    val story = viewModel.instagramStoryMode.value
    val saving by viewModel.saving.collectAsState()
    val showMeters by viewModel.showCameraMeters.collectAsState()
    val mode by viewModel.shootingMode.collectAsState()
    val portrait = viewModel.cameraPortrait()
    var panel by rememberSaveable { mutableStateOf<CameraPanel?>(null) }
    var grid by rememberSaveable { mutableStateOf(false) }
    var confirmClose by rememberSaveable { mutableStateOf(false) }
    var boxSize by remember { mutableStateOf(IntSize.Zero) }
    var now by remember { mutableLongStateOf(SystemClock.elapsedRealtime()) }
    val view = LocalView.current
    val context = LocalContext.current
    val streaming = !live.localOnly
    val youtube by viewModel.youtubeBroadcastState.collectAsState()
    // In a stream the big button ends the broadcast; for phone video it records a clip.
    val recording = if (streaming) live.status == LiveStreamStatus.LIVE else live.recordingVideo
    val busy = live.status != LiveStreamStatus.LIVE
    var confirmEnd by rememberSaveable { mutableStateOf(false) }
    // Stopping a clip always asks first, so a touch by mistake never cuts it.
    var confirmStopClip by rememberSaveable { mutableStateOf(false) }
    // Pinch zoom works on a local value so the picture follows the fingers smoothly.
    var pinchZoom by remember { mutableFloatStateOf(live.zoom) }
    LaunchedEffect(live.zoom) { pinchZoom = live.zoom }

    // Like the native camera: the screen does not rotate while the camera is open, so turning
    // the phone never rebuilds the preview. Vertical/horizontal video is the rotate button.
    DisposableEffect(context, portrait) {
        val activity = context as? Activity
        val previous = activity?.requestedOrientation
        activity?.requestedOrientation = if (portrait) ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
            else ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
        onDispose {
            activity?.requestedOrientation = previous ?: ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        }
    }
    DisposableEffect(context) {
        val activity = context as? Activity
        val controller = activity?.window?.let { WindowCompat.getInsetsController(it, it.decorView) }
        controller?.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        controller?.hide(WindowInsetsCompat.Type.systemBars())
        onDispose { controller?.show(WindowInsetsCompat.Type.systemBars()) }
    }
    DisposableEffect(view) {
        val previous = view.keepScreenOn
        view.keepScreenOn = true
        onDispose { view.keepScreenOn = previous }
    }
    DisposableEffect(Unit) { onDispose { viewModel.detachLivePreview() } }
    LaunchedEffect(Unit) { while (true) { now = SystemClock.elapsedRealtime(); delay(500) } }

    fun close() {
        when {
            // Leaving the camera never ends a stream; the stop button does.
            streaming -> viewModel.cameraConsoleOpen.value = false
            recording -> confirmClose = true
            else -> viewModel.stopLiveStream()
        }
    }
    BackHandler { if (panel != null) panel = null else close() }

    /** Where the recorded frame sits inside the screen (the preview fits it, letterboxed). */
    fun frameRect(): FloatArray? {
        if (boxSize.width == 0 || boxSize.height == 0) return null
        val frameAspect = if (portrait) 9f / 16f else 16f / 9f
        val boxAspect = boxSize.width.toFloat() / boxSize.height
        val w = if (boxAspect > frameAspect) boxSize.height * frameAspect else boxSize.width.toFloat()
        val h = if (boxAspect > frameAspect) boxSize.height.toFloat() else boxSize.width / frameAspect
        return floatArrayOf((boxSize.width - w) / 2f, (boxSize.height - h) / 2f, w, h)
    }

    fun toFrame(offset: Offset): Pair<Float, Float>? {
        val r = frameRect() ?: return null
        val fx = (offset.x - r[0]) / r[2]
        val fy = (offset.y - r[1]) / r[3]
        return if (fx in 0f..1f && fy in 0f..1f) fx to fy else null
    }

    Box(
        Modifier.fillMaxSize().background(Color.Black).onSizeChanged { boxSize = it }
    ) {
        AndroidView(
            factory = { SurfaceView(it).also(viewModel::attachLivePreview) },
            modifier = Modifier.fillMaxSize()
        )
        // Gestures on the picture: pinch to zoom, tap to focus.
        Box(
            Modifier.fillMaxSize().pointerInput(live.zoomRange) {
                val range = live.zoomRange ?: return@pointerInput
                detectTransformGestures { _, _, zoomChange, _ ->
                    if (zoomChange != 1f) {
                        pinchZoom = (pinchZoom * zoomChange).coerceIn(range.start, range.endInclusive)
                        viewModel.setCameraZoom(pinchZoom)
                    }
                }
            }.pointerInput(portrait) {
                detectTapGestures(
                    onTap = { offset ->
                        if (panel != null) panel = null
                        else toFrame(offset)?.let { viewModel.focusAt(it.first, it.second, lockExposure = false) }
                    },
                    onLongPress = { offset ->
                        toFrame(offset)?.let { viewModel.focusAt(it.first, it.second, lockExposure = true) }
                    },
                    onDoubleTap = { viewModel.clearFocusPoint() }
                )
            }
        )
        if (grid) Canvas(Modifier.fillMaxSize()) {
            for (i in 1..2) {
                drawLine(Hairline, Offset(size.width * i / 3, 0f), Offset(size.width * i / 3, size.height))
                drawLine(Hairline, Offset(0f, size.height * i / 3), Offset(size.width, size.height * i / 3))
            }
        }
        live.focusPoint?.let { (fx, fy) ->
            val locked = live.cameraLocks.exposure
            Canvas(Modifier.fillMaxSize()) {
                val r = frameRect() ?: return@Canvas
                val center = Offset(r[0] + fx * r[2], r[1] + fy * r[3])
                drawCircle(if (locked) AccentOrange else Color.White, radius = 34.dp.toPx(), center = center,
                    style = androidx.compose.ui.graphics.drawscope.Stroke(width = 1.5.dp.toPx()))
            }
        }

        // ── Top: close, live readout, timer ─────────────────────────────────────────────
        Row(
            Modifier.align(Alignment.TopCenter).fillMaxWidth().background(PanelColor)
                .padding(horizontal = 8.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            IconButton(onClick = ::close) { Icon(Icons.Default.Close, "Cerrar cámara", tint = Color.White) }
            Text(
                cameraReadout(live),
                color = Color.White, fontFamily = AppFont, fontSize = 12.sp,
                maxLines = 1, modifier = Modifier.weight(1f)
            )
            if (recording && !streaming) {
                val since = live.videoStartedAtMillis
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Box(Modifier.size(8.dp).clip(CircleShape).background(AccentRed))
                    Text(cameraTime(if (since > 0) now - since else 0), color = Color.White,
                        fontFamily = AppFont, fontWeight = FontWeight.Bold)
                }
            } else if (streaming) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Box(Modifier.size(8.dp).clip(CircleShape).background(if (live.status == LiveStreamStatus.LIVE) AccentRed else AccentAmber))
                    Text(
                        listOfNotNull(
                            if (live.status == LiveStreamStatus.LIVE) "DIRECTO" else "CONECTANDO",
                            live.platform?.label?.uppercase(),
                            youtube.viewerCount?.let { "${formatViewerCount(it)} viendo" }
                        ).joinToString(" · "),
                        color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 1
                    )
                }
            } else {
                // Same camera, two destinations: a phone video or an Instagram Story.
                Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                    listOf(false to "VÍDEO", true to "HISTORIA").forEach { (target, label) ->
                        val selected = story == target
                        Text(
                            label,
                            color = if (selected) AccentOrange else Color.White.copy(alpha = 0.7f),
                            fontSize = 12.sp, letterSpacing = 1.sp,
                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                            modifier = Modifier.clip(RoundedCornerShape(4.dp))
                                .clickable(enabled = !selected && !busy) { viewModel.switchCameraTarget(target) }
                                .padding(horizontal = 8.dp, vertical = 8.dp)
                        )
                    }
                }
            }
        }

        // ── Bottom: meters, panel, mode, record ─────────────────────────────────────────
        Column(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            if (showMeters) CompactMeters(viewModel, Modifier.padding(horizontal = 16.dp))
            when {
                busy -> Text("Aplicando…", color = AccentAmber, fontSize = 12.sp,
                    modifier = Modifier.padding(horizontal = 16.dp))
                live.videoMessage != null -> Text(live.videoMessage.orEmpty(), color = AccentAmber, fontSize = 12.sp,
                    modifier = Modifier.padding(horizontal = 16.dp))
            }
            AnimatedVisibility(visible = panel != null, enter = fadeIn(), exit = fadeOut()) {
                Column(
                    Modifier.fillMaxWidth().padding(horizontal = 8.dp).clip(RoundedCornerShape(14.dp))
                        .background(PanelColor).border(BorderStroke(1.dp, Hairline), RoundedCornerShape(14.dp))
                        .padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    when (panel) {
                        CameraPanel.QUALITY -> if (streaming) StreamQualityPanel(live) else QualityPanel(live, viewModel, story, recording)
                        CameraPanel.LIGHT -> LightPanel(live, viewModel)
                        CameraPanel.COLOR -> ColorPanel(live, viewModel)
                        CameraPanel.MORE -> MorePanel(live, viewModel, grid, youtube.watchUrl, youtube.studioUrl) { grid = it }
                        null -> Unit
                    }
                }
            }
            // Zoom: one tap per lens step, pinch for anything in between.
            live.zoomRange?.let { range -> ZoomRow(range, pinchZoom) { level ->
                pinchZoom = level
                viewModel.setCameraZoom(level)
            } }
            // Shooting modes, like the native camera's mode strip.
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(18.dp, Alignment.CenterHorizontally)
            ) {
                ShootingMode.entries.forEach { option ->
                    val selected = option == mode
                    Text(
                        option.label.uppercase(),
                        color = if (selected) AccentOrange else Color.White.copy(alpha = 0.75f),
                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                        fontSize = 13.sp, letterSpacing = 1.sp,
                        modifier = Modifier.clickable(enabled = (streaming || !recording) && !busy) { viewModel.setShootingMode(option) }
                            .padding(horizontal = 6.dp, vertical = 6.dp)
                    )
                }
            }
            Row(
                Modifier.fillMaxWidth().background(PanelColor).padding(horizontal = 12.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                    PanelButton(Icons.Default.HighQuality, "Calidad", panel == CameraPanel.QUALITY) {
                        panel = if (panel == CameraPanel.QUALITY) null else CameraPanel.QUALITY
                    }
                    PanelButton(Icons.Default.WbSunny, "Luz", panel == CameraPanel.LIGHT) {
                        panel = if (panel == CameraPanel.LIGHT) null else CameraPanel.LIGHT
                    }
                    PanelButton(Icons.Default.Palette, "Color", panel == CameraPanel.COLOR) {
                        panel = if (panel == CameraPanel.COLOR) null else CameraPanel.COLOR
                    }
                    PanelButton(Icons.Default.Tune, "Más", panel == CameraPanel.MORE) {
                        panel = if (panel == CameraPanel.MORE) null else CameraPanel.MORE
                    }
                }
                RecordButton(recording = recording, enabled = if (streaming) true else !busy && (recording || !saving)) {
                    when {
                        streaming -> confirmEnd = true
                        recording -> confirmStopClip = true
                        else -> viewModel.startPreviewVideo()
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    IconButton(onClick = viewModel::toggleCameraOrientation, enabled = !streaming && !recording && !busy) {
                        Icon(Icons.Default.ScreenRotation, if (portrait) "Pasar a horizontal" else "Pasar a vertical",
                            tint = Color.White)
                    }
                    IconButton(onClick = viewModel::switchLiveCamera, enabled = (streaming || !recording) && !busy) {
                        Icon(Icons.Default.Cameraswitch, "Cambiar cámara", tint = Color.White)
                    }
                }
            }
        }
    }

    if (confirmStopClip) AlertDialog(
        onDismissRequest = { confirmStopClip = false },
        title = { Text(if (story) "¿Parar la historia?" else "¿Parar el vídeo?") },
        text = { Text("Se guarda lo grabado. Lo siguiente que grabes será un archivo nuevo.") },
        confirmButton = {
            TextButton(onClick = {
                confirmStopClip = false
                if (story) viewModel.stopInstagramStory() else viewModel.stopPreviewVideo()
            }) { Text("Parar y guardar") }
        },
        dismissButton = { TextButton(onClick = { confirmStopClip = false }) { Text("Seguir grabando") } }
    )
    if (confirmEnd) AlertDialog(
        onDismissRequest = { confirmEnd = false },
        title = { Text("¿Terminar la emisión?") },
        text = { Text("El directo se corta para todos los que lo están viendo.") },
        confirmButton = {
            TextButton(onClick = { confirmEnd = false; viewModel.stopLiveStream() }) { Text("Terminar", color = AccentRed) }
        },
        dismissButton = { TextButton(onClick = { confirmEnd = false }) { Text("Seguir en directo") } }
    )
    if (confirmClose) AlertDialog(
        onDismissRequest = { confirmClose = false },
        title = { Text("¿Cerrar la cámara?") },
        text = { Text("El clip que se está grabando se guarda en Movies/DJMRec.") },
        confirmButton = {
            TextButton(onClick = {
                confirmClose = false
                viewModel.stopPreviewVideo()
                viewModel.stopLiveStream()
            }) { Text("Cerrar") }
        },
        dismissButton = { TextButton(onClick = { confirmClose = false }) { Text("Seguir grabando") } }
    )
}

/** "ISO 400 · 1/100 · 3800K · 50 fps · 4K HEVC" — what the camera is doing right now. */
private fun cameraReadout(live: LiveStreamState): String {
    val hud = live.hud
    val parts = mutableListOf<String>()
    if (hud.iso > 0) parts += "ISO ${hud.iso}"
    if (hud.exposureTimeNs > 0) parts += ManualExposureRange.shutterLabel(hud.exposureTimeNs)
    parts += live.whiteBalanceLabel
    if (live.exposureCompensationEv != 0f && live.manualExposure == null) {
        parts += "%+.1f EV".format(live.exposureCompensationEv)
    }
    parts += "${if (hud.fps > 0) hud.fps else live.cameraFps} fps"
    if (live.videoSizeLabel.isNotEmpty()) parts += live.videoSizeLabel
    parts += live.videoCodecLabel
    if (live.cameraLocks.exposure) parts += "AE-L"
    if (live.manualFocus != null) parts += "MF"
    if (kotlin.math.abs(live.zoom - 1f) > 0.04f) parts += "%.1f×".format(live.zoom)
    if (live.phoneMic) parts += "MIC MÓVIL"
    return parts.joinToString(" · ")
}

@Composable
private fun RecordButton(recording: Boolean, enabled: Boolean, onClick: () -> Unit) {
    Box(
        Modifier.size(76.dp).clip(CircleShape).border(4.dp, Color.White, CircleShape)
            .clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Box(
            Modifier.size(if (recording) 30.dp else 60.dp)
                .clip(if (recording) RoundedCornerShape(6.dp) else CircleShape)
                .background(if (enabled) AccentRed else AccentRed.copy(alpha = 0.4f))
        )
    }
}

@Composable
private fun PanelButton(icon: ImageVector, label: String, selected: Boolean, onClick: () -> Unit) {
    Column(
        Modifier.clip(RoundedCornerShape(10.dp)).clickable(onClick = onClick).padding(6.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Icon(icon, label, tint = if (selected) AccentOrange else Color.White)
        Text(label, fontSize = 10.sp, color = if (selected) AccentOrange else Color.White)
    }
}

@Composable
private fun PanelChip(label: String, selected: Boolean, enabled: Boolean = true, onClick: () -> Unit) {
    Text(
        label,
        color = when {
            !enabled -> Color.White.copy(alpha = 0.3f)
            selected -> Color.Black
            else -> Color.White
        },
        fontSize = 13.sp,
        fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
        modifier = Modifier.clip(RoundedCornerShape(50))
            .background(if (selected && enabled) AccentOrange else Color.White.copy(alpha = 0.08f))
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 7.dp)
    )
}

@Composable
private fun ChipRow(content: @Composable RowScope.() -> Unit) {
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
        content = content
    )
}

@Composable
private fun PanelLabel(text: String) {
    Text(text.uppercase(), color = Color.White.copy(alpha = 0.6f), fontSize = 10.sp, letterSpacing = 1.sp)
}

@Composable
private fun LightPanel(live: LiveStreamState, viewModel: MainViewModel) {
    val manual = live.manualExposure
    val range = live.manualExposureRange
    val locks = live.cameraLocks
    PanelLabel("Exposición")
    ChipRow {
        PanelChip("Auto", manual == null && !locks.exposure) {
            if (manual != null) viewModel.setManualExposure(null)
            else if (locks.exposure) viewModel.setCameraLocks(locks.copy(exposure = false))
        }
        PanelChip("Bloquear", manual == null && locks.exposure) {
            if (manual != null) viewModel.setManualExposure(null)
            viewModel.setCameraLocks(locks.copy(exposure = true))
        }
        PanelChip("Manual", manual != null, enabled = range != null) {
            if (manual == null) viewModel.startManualExposure()
        }
    }
    if (manual != null && range != null) {
        CompositionLocalProvider(LocalContentColor provides Color.White) {
            ManualExposureControls(manual, range, viewModel)
        }
    } else {
        live.exposureCompensationRange?.let { evRange ->
            PanelLabel("Brillo (EV)  %+.1f".format(live.exposureCompensationEv))
            var ev by remember(live.exposureCompensationEv) { mutableFloatStateOf(live.exposureCompensationEv) }
            Slider(
                value = ev.coerceIn(evRange.start, evRange.endInclusive),
                onValueChange = { ev = it },
                onValueChangeFinished = { viewModel.setExposureCompensation(ev) },
                valueRange = evRange.start..evRange.endInclusive
            )
            ChipRow {
                listOf(-2f, -1.5f, -1f, 0f).forEach { value ->
                    PanelChip("%+.1f".format(value), kotlin.math.abs(live.exposureCompensationEv - value) < 0.08f) {
                        viewModel.setExposureCompensation(value)
                    }
                }
            }
        }
    }
    PanelLabel("Enfoque")
    ChipRow {
        PanelChip("AF", !locks.focus && live.manualFocus == null) {
            if (live.manualFocus != null) viewModel.setManualFocus(null)
            else viewModel.setCameraLocks(locks.copy(focus = false))
        }
        PanelChip("Fijar", locks.focus && live.manualFocus == null) { viewModel.setCameraLocks(locks.copy(focus = true)) }
        PanelChip("Manual", live.manualFocus != null, enabled = live.minFocusDiopters > 0f) {
            viewModel.setManualFocus(live.minFocusDiopters / 4f)
        }
    }
    live.manualFocus?.let { focus ->
        // Diopters: 0 is infinity, the maximum is the closest the lens focuses.
        var value by remember(focus) { mutableFloatStateOf(focus) }
        PanelLabel(if (value < 0.05f) "Distancia  ∞" else "Distancia  %.2f m".format(1f / value))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("∞", color = Color.White, fontSize = 12.sp)
            Slider(
                value = value, onValueChange = { value = it; viewModel.setManualFocus(it) },
                valueRange = 0f..live.minFocusDiopters, modifier = Modifier.weight(1f).padding(horizontal = 8.dp)
            )
            Text("Cerca", color = Color.White, fontSize = 12.sp)
        }
    }
}

/** Lens steps the open camera can reach, plus the current ratio while pinching. */
@Composable
private fun ZoomRow(range: ClosedFloatingPointRange<Float>, zoom: Float, onZoom: (Float) -> Unit) {
    val steps = buildList {
        if (range.start < 0.95f) add(range.start)
        listOf(1f, 2f, 3f, 5f, 10f).filter { it in range }.forEach { add(it) }
    }
    if (steps.size < 2 && range.endInclusive <= 1.05f) return
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically
    ) {
        val nearest = steps.minByOrNull { kotlin.math.abs(it - zoom) }
        steps.forEach { step ->
            val selected = step == nearest && kotlin.math.abs(step - zoom) < 0.05f
            val label = if (selected || step != nearest) zoomLabel(step) else zoomLabel(zoom)
            Box(
                Modifier.size(if (step == nearest) 40.dp else 34.dp).clip(CircleShape)
                    .background(PanelColor)
                    .border(1.dp, if (step == nearest) AccentOrange else Hairline, CircleShape)
                    .clickable { onZoom(step) },
                contentAlignment = Alignment.Center
            ) {
                Text(label, color = if (step == nearest) AccentOrange else Color.White,
                    fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
            }
        }
    }
}

private fun zoomLabel(value: Float): String =
    if (value < 1f || kotlin.math.abs(value - value.roundToInt()) > 0.05f) "%.1f×".format(value)
    else "${value.roundToInt()}×"

/** A stream keeps the size and frame rate it went live with; they show here for reference. */
@Composable
private fun StreamQualityPanel(live: LiveStreamState) {
    PanelLabel("Emisión (se elige antes de emitir)")
    ChipRow {
        PanelChip(live.videoSizeLabel.ifEmpty { "—" }, true, enabled = false) {}
        PanelChip("${live.cameraFps} fps", true, enabled = false) {}
        PanelChip(live.videoCodecLabel.ifEmpty { "H.264" }, true, enabled = false) {}
        if (live.bitrateBitsPerSecond > 0) PanelChip("${live.bitrateBitsPerSecond / 1_000_000} Mbps", true, enabled = false) {}
    }
    PanelLabel("Audio")
    ChipRow { PanelChip(if (live.phoneMic) "Micrófono del móvil" else "Mesa USB", true, enabled = false) {} }
}

@Composable
private fun ColorPanel(live: LiveStreamState, viewModel: MainViewModel) {
    val filter by viewModel.cameraFilter.collectAsState()
    PanelLabel(if (live.whiteBalanceKelvin != null && !live.whiteBalanceExact)
        "Balance de blancos (preset aproximado)" else "Balance de blancos")
    ChipRow {
        PanelChip("Auto", live.whiteBalanceKelvin == null) { viewModel.setWhiteBalance(null) }
        listOf(3200, 3400, 3800, 4000, 5500).forEach { k ->
            PanelChip("${k}K", live.whiteBalanceKelvin == k) { viewModel.setWhiteBalance(k) }
        }
    }
    live.whiteBalanceKelvin?.let { kelvin ->
        var value by remember(kelvin) { mutableFloatStateOf(kelvin.toFloat()) }
        PanelLabel("Temperatura  ${(value / 100).roundToInt() * 100}K")
        Slider(
            value = value.coerceIn(2500f, 7500f), onValueChange = { value = it },
            onValueChangeFinished = { viewModel.setWhiteBalance((value / 100).roundToInt() * 100) },
            valueRange = 2500f..7500f
        )
    }
    PanelLabel("Filtro")
    ChipRow {
        CameraFilter.entries.forEach { option ->
            PanelChip(option.label, option == filter) { viewModel.setCameraFilter(option) }
        }
    }
}

@Composable
private fun MorePanel(
    live: LiveStreamState,
    viewModel: MainViewModel,
    grid: Boolean,
    watchUrl: String?,
    studioUrl: String?,
    onGrid: (Boolean) -> Unit
) {
    val showMeters by viewModel.showCameraMeters.collectAsState()
    val uri = LocalUriHandler.current
    if (!live.localOnly) {
        PanelLabel("Emisión")
        ChipRow {
            watchUrl?.let { url -> PanelChip("Ver emisión", false) { runCatching { uri.openUri(url) } } }
            studioUrl?.let { url -> PanelChip("YouTube Studio", false) { runCatching { uri.openUri(url) } } }
            if (live.recordingVideo) PanelChip("Dejar de guardar vídeo", false) { viewModel.stopVideoRecording() }
        }
        PanelLabel("Cámara")
    }
    ChipRow {
        PanelChip("Estabilizar", live.stabilization, enabled = live.stabilizationSupported) {
            viewModel.setStabilization(!live.stabilization)
        }
        PanelChip("Desenfoque", live.backgroundBlur, enabled = live.backgroundBlurSupported) {
            viewModel.setBackgroundBlur(!live.backgroundBlur)
        }
        PanelChip("Cuadrícula", grid) { onGrid(!grid) }
        PanelChip("Medidores", showMeters) { viewModel.setShowCameraMeters(!showMeters) }
    }
}

/**
 * Everything about the file, chosen right in the camera: resolution, frame rate, codec, one file
 * or parts, and the audio set. Changes reopen the camera at once (not while recording).
 */
@Composable
private fun QualityPanel(live: LiveStreamState, viewModel: MainViewModel, story: Boolean, recording: Boolean) {
    val mode by viewModel.shootingMode.collectAsState()
    val proFps by viewModel.proFps.collectAsState()
    val phoneFps by viewModel.phoneVideoFps.collectAsState()
    val hevc by viewModel.hevcVideo.collectAsState()
    val split by viewModel.splitVideo.collectAsState()
    val setAudio by viewModel.recordSetAudio.collectAsState()
    val localQuality by viewModel.localQuality.collectAsState()
    val storyQuality by viewModel.storyQuality.collectAsState()
    val editable = !recording && live.status == LiveStreamStatus.LIVE
    PanelLabel("Resolución")
    ChipRow {
        if (story) {
            PanelChip("1080×1920", storyQuality == 1080, enabled = editable) { viewModel.setStoryQuality(1080) }
            PanelChip("4K", storyQuality == 2160, enabled = editable) { viewModel.setStoryQuality(2160) }
        } else {
            PanelChip("4K", localQuality == 2160, enabled = editable) { viewModel.setLocalQuality(2160) }
            PanelChip("1080p", localQuality == 1080, enabled = editable) { viewModel.setLocalQuality(1080) }
            PanelChip("720p", localQuality == 720, enabled = editable) { viewModel.setLocalQuality(720) }
        }
    }
    PanelLabel("Imágenes por segundo")
    ChipRow {
        when (mode) {
            ShootingMode.NORMAL, ShootingMode.PRO -> if (story) {
                PanelChip("60 fps", true, enabled = false) {}
            } else {
                PanelChip("30 fps", phoneFps == 30, enabled = editable) { viewModel.setPhoneVideoFps(30) }
                PanelChip("60 fps", phoneFps == 60, enabled = editable) { viewModel.setPhoneVideoFps(60) }
            }
            ShootingMode.CLUB_QUICK -> PanelChip("50 fps · sin parpadeo", true, enabled = false) {}
            ShootingMode.CLUB_PRO -> {
                PanelChip("25 fps · cine", proFps == 25, enabled = editable) { viewModel.setProFps(25) }
                PanelChip("50 fps · fluido", proFps == 50, enabled = editable) { viewModel.setProFps(50) }
            }
        }
    }
    if (!story) {
        PanelLabel("Códec")
        ChipRow {
            PanelChip("HEVC", hevc, enabled = editable) { viewModel.setHevcVideo(true) }
            PanelChip("H.264", !hevc, enabled = editable) { viewModel.setHevcVideo(false) }
        }
        PanelLabel("Archivo")
        ChipRow {
            PanelChip("Completo", !split, enabled = editable) { viewModel.setSplitVideo(false) }
            PanelChip("Partes de 10 min", split, enabled = editable) { viewModel.setSplitVideo(true) }
        }
        PanelLabel("Audio del set (sin pérdidas, aparte)")
        ChipRow {
            PanelChip("Grabar también", setAudio, enabled = !recording) { viewModel.setRecordSetAudio(true) }
            PanelChip("Solo vídeo", !setAudio, enabled = !recording) { viewModel.setRecordSetAudio(false) }
        }
    }
}

/** Thin stereo bars of the mixer signal; red when it clips. */
@Composable
private fun CompactMeters(viewModel: MainViewModel, modifier: Modifier = Modifier) {
    val levels by viewModel.levels.collectAsState()
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(3.dp)) {
        listOf(levels.left, levels.right).forEach { level ->
            val fraction = ((level.peakDb + 60f) / 60f).coerceIn(0f, 1f)
            Box(Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(2.dp)).background(Hairline)) {
                Box(
                    Modifier.fillMaxWidth(fraction).fillMaxHeight()
                        .background(if (level.isClipping) AccentRed else if (level.peakDb > -6f) AccentAmber else Color.White)
                )
            }
        }
    }
}
