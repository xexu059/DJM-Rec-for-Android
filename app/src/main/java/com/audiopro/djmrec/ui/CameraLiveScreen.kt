package com.audiopro.djmrec.ui

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.SystemClock
import android.view.SurfaceView
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Cameraswitch
import androidx.compose.material.icons.filled.FiberManualRecord
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.audiopro.djmrec.ui.theme.AppFont
import com.audiopro.djmrec.audio.RecordingState
import com.audiopro.djmrec.streaming.LivePlatform
import com.audiopro.djmrec.streaming.LiveStreamState
import com.audiopro.djmrec.streaming.ManualExposure
import com.audiopro.djmrec.streaming.ManualExposureRange
import com.audiopro.djmrec.streaming.LiveStreamStatus
import com.audiopro.djmrec.streaming.YouTubeBroadcastStatus
import com.audiopro.djmrec.ui.components.StereoVuMeter
import com.audiopro.djmrec.ui.theme.AccentAmber
import com.audiopro.djmrec.ui.theme.AccentRed
import com.audiopro.djmrec.ui.theme.rememberReducedMotion
import kotlinx.coroutines.delay
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.roundToInt

/** These Compose overlays are local UI siblings of the camera surface, never encoder filters. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CameraLiveScreen(viewModel: MainViewModel) {
    val live by viewModel.liveStreamState.collectAsState()
    // Every camera session (phone video, Instagram Story, live stream) uses the native-style
    // camera with the full set of controls.
    if (live.usesCamera) {
        CameraNativeScreen(viewModel, live)
        return
    }
    val youtube by viewModel.youtubeBroadcastState.collectAsState()
    val recording by viewModel.recordingState.collectAsState()
    val elapsed by viewModel.elapsedMillis.collectAsState()
    val gain by viewModel.recordingGainDb.collectAsState()
    val saving by viewModel.saving.collectAsState()
    var confirmStop by rememberSaveable { mutableStateOf(false) }
    // Phone video (not Instagram Story) opens as a preview; Rec starts each clip.
    val instagramStory = viewModel.instagramStoryMode.value
    val previewMode = live.localOnly && !instagramStory
    val previewing = previewMode && !live.recordingVideo
    var settings by rememberSaveable { mutableStateOf(false) }
    var grid by rememberSaveable { mutableStateOf(false) }
    var awake by rememberSaveable { mutableStateOf(true) }
    var now by remember { mutableLongStateOf(SystemClock.elapsedRealtime()) }
    val view = LocalView.current
    val context = LocalContext.current

    fun openUrl(url: String) {
        runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
    }
    fun shareUrl(url: String) {
        val share = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, "Watch my DJ set live: $url")
        }
        runCatching { context.startActivity(Intent.createChooser(share, "Compartir emisión")) }
    }

    // True fullscreen camera while a set is running; an edge swipe still reveals system bars.
    DisposableEffect(context) {
        val activity = context as? Activity
        val controller = activity?.window?.let { WindowCompat.getInsetsController(it, it.decorView) }
        controller?.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        controller?.hide(WindowInsetsCompat.Type.systemBars())
        onDispose { controller?.show(WindowInsetsCompat.Type.systemBars()) }
    }
    DisposableEffect(view, awake) {
        val previous = view.keepScreenOn
        view.keepScreenOn = awake
        onDispose { view.keepScreenOn = previous }
    }
    DisposableEffect(Unit) { onDispose { viewModel.detachLivePreview() } }
    LaunchedEffect(Unit) { while (true) { now = SystemClock.elapsedRealtime(); delay(1000) } }
    // Back leaves the console WITHOUT ending the stream — the console is a view on a running
    // service stream. Ending the stream is always the explicit red button.
    BackHandler { if (settings) settings = false else viewModel.cameraConsoleOpen.value = false }

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        AndroidView(
            factory = { SurfaceView(it).also(viewModel::attachLivePreview) },
            modifier = Modifier.fillMaxSize()
        )
        if (grid) Canvas(Modifier.fillMaxSize()) {
            for (i in 1..2) {
                drawLine(Color.White.copy(alpha = 0.35f), Offset(size.width * i / 3, 0f), Offset(size.width * i / 3, size.height))
                drawLine(Color.White.copy(alpha = 0.35f), Offset(0f, size.height * i / 3), Offset(size.width, size.height * i / 3))
            }
        }
        Surface(Modifier.align(Alignment.TopCenter).fillMaxWidth().padding(12.dp),
            color = Color.Black.copy(alpha = 0.78f), contentColor = Color.White,
            shape = RoundedCornerShape(16.dp)) {
            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically) {
                    Row(verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        // Explicit, labeled exit: leaves the console while the stream keeps
                        // running (the red End stream button is the only way to stop the show).
                        Row(
                            modifier = Modifier.clickable { viewModel.cameraConsoleOpen.value = false }
                                .heightIn(min = 48.dp).padding(horizontal = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, null, Modifier.size(18.dp))
                            Text("Salir", style = MaterialTheme.typography.labelMedium)
                        }
                        LiveDot(if (previewing) LiveStreamStatus.IDLE else live.status)
                        Text(
                            when {
                                previewing && live.status == LiveStreamStatus.LIVE -> "VISTA PREVIA"
                                live.status == LiveStreamStatus.LIVE && live.localOnly -> "REC · Móvil"
                                live.status == LiveStreamStatus.LIVE -> "EN DIRECTO · ${live.platform?.label.orEmpty()}"
                                else -> live.status.name.replace('_', ' ')
                            },
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.Bold
                        )
                        val since = when {
                            previewing -> 0L
                            previewMode -> live.videoStartedAtMillis
                            else -> live.startedAtMillis
                        }
                        Text(cameraTime(if (since > 0) now - since else 0),
                            fontFamily = AppFont, style = MaterialTheme.typography.labelMedium)
                    }
                    Row(verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                        youtube.viewerCount?.let { count ->
                            Surface(shape = RoundedCornerShape(50), color = Color.White.copy(alpha = 0.14f)) {
                                Row(Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                    Icon(Icons.Default.Visibility, "Viéndolo ahora",
                                        modifier = Modifier.size(14.dp))
                                    Text(formatViewerCount(count), style = MaterialTheme.typography.labelMedium)
                                }
                            }
                        }
                        youtube.watchUrl?.let { url ->
                            IconButton(onClick = { shareUrl(url) }) {
                                Icon(Icons.Default.Share, "Compartir enlace")
                            }
                        }
                    }
                }
                CameraAudioMeter(viewModel)
                Text(when {
                    live.overheated -> "Calentamiento: 15 fps y menos calidad hasta que el móvil se enfríe"
                    live.localOnly -> live.videoMessage ?: when {
                        !live.recordingVideo -> "Vista previa"
                        live.videoSplit -> "Guardando vídeo · parte ${live.videoSegment}"
                        else -> "Guardando vídeo"
                    }
                    live.status == LiveStreamStatus.RECONNECTING -> "Reconectando — revisa la red"
                    live.platform == LivePlatform.YOUTUBE && youtube.status != YouTubeBroadcastStatus.LIVE -> youtube.message
                    youtube.healthIssues.isNotEmpty() -> youtube.healthIssues.first()
                    live.audioFramesSent == 0L -> "Esperando audio de salida"
                    else -> "Audio AAC enviado · pico ${live.audioPeakDb.roundToInt()} dBFS"
                }, style = MaterialTheme.typography.labelMedium, maxLines = 1)
            }
        }
        Surface(Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(12.dp),
            color = Color.Black.copy(alpha = 0.78f), contentColor = Color.White,
            shape = RoundedCornerShape(16.dp)) {
            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(if (previewing) "Vista previa · ajusta la imagen y pulsa Grabar" else when (recording) {
                        is RecordingState.Recording -> "REC ${cameraTime(elapsed)}"
                        is RecordingState.Paused -> "Grabación en pausa · ${cameraTime(elapsed)}"
                        else -> if (live.localOnly) "Solo vídeo · grabación de audio apagada" else "Solo emisión · grabación en el móvil apagada"
                    }, fontFamily = AppFont, style = MaterialTheme.typography.labelLarge)
                    Text("ganancia ${if (gain > 0) "+" else ""}$gain dB · " +
                        if (live.localOnly) "${live.cameraFps} fps"
                        else "${live.bitrateBitsPerSecond / 1000} kbps" + if (live.recordingVideo) " · guardando vídeo" else "",
                        style = MaterialTheme.typography.labelMedium)
                }
                if (live.usesCamera) CameraLightControls(live, viewModel)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly,
                    verticalAlignment = Alignment.CenterVertically) {
                    val recordingActive =
                        recording is RecordingState.Recording || recording is RecordingState.Paused
                    if (previewMode) {
                        // Starts/stops one video clip; the camera stays open in between.
                        Button(
                            onClick = {
                                if (live.recordingVideo) viewModel.stopPreviewVideo() else viewModel.startPreviewVideo()
                            },
                            enabled = live.recordingVideo || !saving,
                            colors = ButtonDefaults.buttonColors(containerColor = AccentRed)
                        ) {
                            Icon(if (live.recordingVideo) Icons.Default.Stop else Icons.Default.FiberManualRecord, null)
                            Text(if (live.recordingVideo) " Parar" else " Grabar")
                        }
                    } else Button(
                        onClick = {
                            if (recordingActive) viewModel.stopRecording() else viewModel.startRecording()
                        },
                        enabled = !saving && (recordingActive || recording is RecordingState.Monitoring),
                        colors = ButtonDefaults.buttonColors(containerColor = AccentRed)
                    ) {
                        Icon(Icons.Default.FiberManualRecord, null)
                        Text(if (recordingActive) " Parar" else " Grabar")
                    }
                    IconButton(onClick = viewModel::switchLiveCamera, modifier = Modifier.size(48.dp)) {
                        Icon(Icons.Default.Cameraswitch, "Cambiar cámara")
                    }
                    if (previewMode) {
                        OutlinedButton(onClick = { confirmStop = true }) { Text("Cerrar") }
                    } else Button(
                        onClick = { if (instagramStory) viewModel.stopInstagramStory() else confirmStop = true },
                        colors = ButtonDefaults.buttonColors(containerColor = AccentRed)
                    ) {
                        Icon(Icons.Default.Stop, null)
                        Text(when {
                            instagramStory -> "Parar y compartir"
                            live.localOnly -> "Parar vídeo"
                            else -> "Terminar emisión"
                        })
                    }
                    IconButton(onClick = { settings = true }, modifier = Modifier.size(48.dp)) {
                        Icon(Icons.Default.Settings, "Controles")
                    }
                }
            }
        }
    }
    if (confirmStop && previewMode) AlertDialog(
        onDismissRequest = { confirmStop = false },
        title = { Text("¿Cerrar la cámara?") },
        text = { Text(if (live.recordingVideo) "El clip que se está grabando se guarda en Movies/DJMRec."
            else "Ahora mismo no se está grabando nada.") },
        confirmButton = { TextButton(onClick = {
            confirmStop = false
            if (live.recordingVideo) viewModel.stopPreviewVideo()
            viewModel.stopLiveStream()
        }) { Text("Cerrar") } },
        dismissButton = { TextButton(onClick = { confirmStop = false }) { Text("Seguir con la cámara") } }
    ) else if (confirmStop) AlertDialog(
        onDismissRequest = { confirmStop = false },
        title = { Text(if (live.localOnly) "¿Parar la grabación de vídeo?" else "¿Terminar el directo?") },
        text = { Text(if (live.localOnly) "El vídeo se guarda en Movies/DJMRec. La grabación de audio sigue."
            else "Los espectadores se desconectarán. La grabación en el móvil sigue.") },
        confirmButton = { TextButton(onClick = { confirmStop = false; viewModel.stopLiveStream() }) {
            Text(if (live.localOnly) "Parar vídeo" else "Terminar emisión") } },
        dismissButton = { TextButton(onClick = { confirmStop = false }) {
            Text(if (live.localOnly) "Seguir grabando" else "Seguir emitiendo") } }
    )
    if (settings) ModalBottomSheet(onDismissRequest = { settings = false }) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("Emisión", style = MaterialTheme.typography.titleLarge)
            Text("${live.platform?.label.orEmpty()} · ${if (live.status == LiveStreamStatus.LIVE) "En directo" else live.status.name.replace('_', ' ')}")
            youtube.viewerCount?.let { count ->
                Text("${formatViewerCount(count)} viéndolo ahora", style = MaterialTheme.typography.titleMedium)
            }
            youtube.healthIssues.forEach { issue ->
                Text(issue, style = MaterialTheme.typography.bodySmall, color = AccentAmber)
            }
            youtube.watchUrl?.let { url ->
                OutlinedButton(onClick = { openUrl(url) }, modifier = Modifier.fillMaxWidth()) {
                    Text("Abrir página de la emisión")
                }
                OutlinedButton(onClick = { shareUrl(url) }, modifier = Modifier.fillMaxWidth()) {
                    Text("Compartir enlace")
                }
            }
            youtube.studioUrl?.let { url ->
                OutlinedButton(onClick = { openUrl(url) }, modifier = Modifier.fillMaxWidth()) {
                    Text("Abrir YouTube Studio")
                }
            }
            if (live.recordingVideo && !live.localOnly) {
                Text(if (live.videoSplit) "Guardando vídeo · parte ${live.videoSegment}" else "Guardando vídeo", style = MaterialTheme.typography.bodyMedium)
                OutlinedButton(onClick = viewModel::stopVideoRecording, modifier = Modifier.fillMaxWidth()) {
                    Text("Dejar de guardar vídeo")
                }
            }
            live.videoMessage?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = AccentAmber) }
            HorizontalDivider()
            Text("Cámara", style = MaterialTheme.typography.titleLarge)
            Text("Las luces y los estroboscopios hacen que la exposición, el enfoque y el color automáticos cambien sin parar. " +
                "Apunta a la cabina y bloquéalos. Cambiar de cámara los desbloquea.",
                style = MaterialTheme.typography.bodySmall)
            val locks = live.cameraLocks
            CameraLockRow("Bloquear exposición", locks.exposure, enabled = live.manualExposure == null) {
                viewModel.setCameraLocks(locks.copy(exposure = it))
            }
            if (live.manualExposure != null) {
                Text("La exposición manual está activa: el brillo ya está fijo.", style = MaterialTheme.typography.bodySmall)
            }
            CameraLockRow("Bloquear enfoque", locks.focus) { viewModel.setCameraLocks(locks.copy(focus = it)) }
            CameraLockRow("Desenfoque de fondo", live.backgroundBlur, enabled = live.backgroundBlurSupported) {
                viewModel.setBackgroundBlur(it)
            }
            if (!live.backgroundBlurSupported) {
                Text("Desenfoque de fondo: la cámara de este móvil no lo ofrece a otras apps a esta resolución.",
                    style = MaterialTheme.typography.bodySmall)
            }
            CameraLockRow("Bloquear balance de blancos", locks.whiteBalance) { viewModel.setCameraLocks(locks.copy(whiteBalance = it)) }
            HorizontalDivider()
            Text("Controles", style = MaterialTheme.typography.titleLarge)
            Text("Medidores, tiempos y guías solo aparecen en tu pantalla.")
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text("Cuadrícula"); Switch(grid, { grid = it })
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text("Mantener pantalla encendida"); Switch(awake, { awake = it })
            }
            Text("Ganancia de la mesa: ${if (gain > 0) "+" else ""}$gain dB")
            Slider(value = gain.toFloat(), onValueChange = { viewModel.setRecordingGainDb(it.roundToInt()) },
                valueRange = 0f..12f, steps = 11,
                enabled = recording is RecordingState.Monitoring && !saving)
            Text(if (recording is RecordingState.Monitoring) "La ganancia cambia el audio que se envía. Vigila que no sature."
                else "La ganancia está bloqueada mientras se graba o guarda un set.", style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun CameraLockRow(label: String, locked: Boolean, enabled: Boolean = true, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically) {
        Text(label); Switch(locked, onChange, enabled = enabled)
    }
}

/**
 * On-screen light controls, so the brightness can be fixed without opening the settings sheet:
 * Auto, Lock (freeze what auto exposure has now) or Manual (fixed shutter + ISO, which also
 * stops the flicker of lights on mains power), plus a white-balance lock for colour shifts.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CameraLightControls(live: LiveStreamState, viewModel: MainViewModel) {
    val locks = live.cameraLocks
    val manual = live.manualExposure
    val range = live.manualExposureRange
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Text("Luz", style = MaterialTheme.typography.labelMedium)
            FilterChip(
                selected = manual == null && !locks.exposure,
                onClick = {
                    if (manual != null) viewModel.setManualExposure(null)
                    else if (locks.exposure) viewModel.setCameraLocks(locks.copy(exposure = false))
                },
                label = { Text("Auto") }
            )
            FilterChip(
                selected = manual == null && locks.exposure,
                onClick = {
                    if (manual != null) viewModel.setManualExposure(null)
                    viewModel.setCameraLocks(locks.copy(exposure = true))
                },
                label = { Text("Bloquear") }
            )
            FilterChip(
                selected = manual != null,
                onClick = { if (manual == null) viewModel.startManualExposure() },
                enabled = range != null,
                label = { Text("Manual") }
            )
            FilterChip(
                selected = locks.whiteBalance,
                onClick = { viewModel.setCameraLocks(locks.copy(whiteBalance = !locks.whiteBalance)) },
                label = { Text("Bloquear color") }
            )
            FilterChip(
                selected = live.backgroundBlur,
                onClick = { viewModel.setBackgroundBlur(!live.backgroundBlur) },
                enabled = live.backgroundBlurSupported,
                label = { Text("Desenfoque") }
            )
            FilterChip(
                selected = live.stabilization,
                onClick = { viewModel.setStabilization(!live.stabilization) },
                enabled = live.stabilizationSupported,
                label = { Text("Estabilizar") }
            )
            Text("${live.cameraFps} fps", style = MaterialTheme.typography.labelMedium)
        }
        if (manual != null && range != null) ManualExposureControls(manual, range, viewModel)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ManualExposureControls(manual: ManualExposure, range: ManualExposureRange, viewModel: MainViewModel) {
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Text("Obturador", style = MaterialTheme.typography.labelMedium)
        range.shutterTimesNs.forEach { shutter ->
            FilterChip(
                selected = shutter == manual.exposureTimeNs,
                onClick = {
                    // Keep the brightness: a shorter shutter gets a proportionally higher ISO.
                    val iso = (manual.iso.toDouble() * manual.exposureTimeNs / shutter).roundToInt()
                    viewModel.setManualExposure(ManualExposure(shutter, iso))
                },
                label = { Text(ManualExposureRange.shutterLabel(shutter)) }
            )
        }
    }
    // ISO on a logarithmic slider: each step is the same change in brightness.
    val logMin = ln(range.isoMin.toFloat())
    val logMax = ln(range.isoMax.toFloat())
    val span = (logMax - logMin).coerceAtLeast(0.0001f)
    var position by remember(manual.iso, range) {
        mutableFloatStateOf(((ln(manual.iso.toFloat()) - logMin) / span).coerceIn(0f, 1f))
    }
    val shownIso = (range.isoMin * (range.isoMax.toFloat() / range.isoMin).pow(position)).roundToInt()
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("ISO $shownIso", style = MaterialTheme.typography.labelMedium,
            fontFamily = AppFont, modifier = Modifier.widthIn(min = 72.dp))
        Slider(
            value = position,
            onValueChange = {
                position = it
                val iso = (range.isoMin * (range.isoMax.toFloat() / range.isoMin).pow(it)).roundToInt()
                viewModel.setManualExposure(manual.copy(iso = iso))
            },
            modifier = Modifier.weight(1f)
        )
    }
    Text("1/50 o 1/100 evitan el parpadeo de las luces con corriente de 50 Hz (Europa); 1/60 o 1/120 con 60 Hz. " +
        "Ajusta el brillo con el ISO.", style = MaterialTheme.typography.bodySmall)
}

@Composable
private fun CameraAudioMeter(viewModel: MainViewModel) {
    val levels by viewModel.levels.collectAsState()
    StereoVuMeter(levels, Modifier.fillMaxWidth())
}

internal fun cameraTime(millis: Long): String {
    val seconds = millis.coerceAtLeast(0) / 1000
    return "%02d:%02d:%02d".format(java.util.Locale.US, seconds / 3600, seconds / 60 % 60, seconds % 60)
}

/** Pulsing red dot while live, steady amber while connecting (steady under reduced motion). */
@Composable
private fun LiveDot(status: LiveStreamStatus) {
    val color = when (status) {
        LiveStreamStatus.LIVE, LiveStreamStatus.ERROR -> AccentRed
        LiveStreamStatus.PREPARING, LiveStreamStatus.CONNECTING, LiveStreamStatus.RECONNECTING -> AccentAmber
        LiveStreamStatus.IDLE -> Color.White
    }
    val reducedMotion = rememberReducedMotion()
    val alpha = if (status != LiveStreamStatus.LIVE || reducedMotion) 1f else {
        val transition = rememberInfiniteTransition(label = "liveDot")
        val pulse by transition.animateFloat(
            initialValue = 1f,
            targetValue = 0.35f,
            animationSpec = infiniteRepeatable(tween(900), RepeatMode.Reverse),
            label = "liveDotPulse"
        )
        pulse
    }
    Box(Modifier.size(10.dp).background(color.copy(alpha = alpha), CircleShape))
}

internal fun formatViewerCount(count: Int): String = when {
    count >= 1_000_000 -> String.format(java.util.Locale.US, "%.1fM", count / 1_000_000f)
    count >= 1_000 -> String.format(java.util.Locale.US, "%.1fK", count / 1_000f)
    else -> count.toString()
}
