package com.audiopro.djmrec.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.audiopro.djmrec.audio.*
import com.audiopro.djmrec.ui.components.*
import com.audiopro.djmrec.ui.theme.*
import java.util.Locale

/** Fixed recording workspace; detailed controls live in a sheet. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RecorderScreen(viewModel: MainViewModel, onOpenLibrary: () -> Unit = {}) {
    val device by viewModel.deviceState.collectAsState()
    val state by viewModel.recordingState.collectAsState()
    val saving by viewModel.saving.collectAsState()
    val levels by viewModel.levels.collectAsState()
    val elapsed by viewModel.elapsedMillis.collectAsState()
    val awaitingAudio by viewModel.awaitingAudio.collectAsState()
    val limiterReduction by viewModel.limiterReductionDb.collectAsState()
    val waveform by viewModel.waveformEnabled.collectAsState()
    val smooth by viewModel.smoothWaveform.collectAsState()
    val confirmStop by viewModel.confirmStop.collectAsState()
    val health by viewModel.recordingHealth.collectAsState()
    val format by viewModel.selectedFormat.collectAsState()
    val gain by viewModel.recordingGainDb.collectAsState()
    val saved by viewModel.lastSaved.collectAsState()
    val advanced by viewModel.advancedMode.collectAsState()
    val multitrackActive by viewModel.multitrackActive.collectAsState()
    val multitrackTracks by viewModel.multitrackTracks.collectAsState()
    var setupOpen by rememberSaveable { mutableStateOf(false) }
    var stopPrompt by rememberSaveable { mutableStateOf(false) }
    var detailsOpen by rememberSaveable { mutableStateOf(false) }
    var inputsOpen by rememberSaveable { mutableStateOf(false) }
    // Hoisted to the view model so MainScreen can hide the app chrome for true fullscreen.
    var powerSave by viewModel.powerSaveActive
    val connectionNotice by viewModel.connectionNotice.collectAsState()
    val context = LocalContext.current
    val active = state is RecordingState.Recording || state is RecordingState.Paused
    val signal = levels.left.peakDb > -55 || levels.right.peakDb > -55
    // Keep-awake is owned by MainActivity (window flag) so it holds on every screen while a
    // recording is active; this screen no longer toggles it.
    if (inputsOpen) InputPicker(viewModel) { inputsOpen = false }
    if (setupOpen) ModalBottomSheet(onDismissRequest = { setupOpen = false },
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Text("Configuración de grabación", style = MaterialTheme.typography.headlineSmall)
            RecordingSetupControls(viewModel)
            Button(onClick = { setupOpen = false }, modifier = Modifier.fillMaxWidth()) { Text("Hecho") }
        }
    }
    if (stopPrompt) AlertDialog(onDismissRequest = { stopPrompt = false },
        title = { Text("¿Guardar este set?") }, text = { Text("La grabación terminará. La entrada sigue lista para tu próximo set.") },
        confirmButton = { TextButton(onClick = { stopPrompt = false; powerSave = false; viewModel.stopRecording() }) { Text("Parar y guardar") } },
        dismissButton = { TextButton(onClick = { stopPrompt = false }) { Text("Seguir grabando") } })
    if (detailsOpen) AlertDialog(onDismissRequest = { detailsOpen = false }, title = { Text("Estado de la entrada") },
        text = { Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text((state as? RecordingState.Error)?.message ?: health.message)
            Text(device?.allInOneProfile?.setupHint ?: device?.pioneerMixerProfile?.let {
                if (it.isHardwareConfirmed) "Grabación comprobada en ${it.displayName}."
                else "${it.displayName}: perfil implementado, pendiente de probar en el equipo real."
            } ?: "Usa un cable USB de datos. Concede los permisos de audio y USB cuando se pidan.")
            if (health.freeBytes in 1 until Long.MAX_VALUE)
                Text(String.format(Locale.US, "%.1f GB libres", health.freeBytes / 1_073_741_824.0))
        } }, confirmButton = { TextButton(onClick = { detailsOpen = false }) { Text("OK") } })
    val inputHeader: @Composable () -> Unit = {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(8.dp).background(if (device != null) AccentGreen else TextSecondary, CircleShape))
            Column(Modifier.weight(1f).heightIn(min = 48.dp).clickable { inputsOpen = true }.padding(horizontal = 10.dp),
                verticalArrangement = Arrangement.Center) {
                Text(device?.productName ?: "Conecta tu mesa", maxLines = 1, overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.titleMedium)
                Text(device?.let { "${it.preferredSampleRate / 1000f} kHz / ${it.bitResolution}-bit / USB" }
                    ?: "Entrada de audio USB", style = MaterialTheme.typography.labelMedium, color = TextSecondary)
            }
            IconButton(onClick = { powerSave = true }) {
                Icon(Icons.Default.BatterySaver, "Modo ahorro de energía", tint = TextSecondary)
            }
            IconButton(onClick = { setupOpen = true }) { Icon(Icons.Default.Tune, "Configuración de grabación") }
        }
    }
    val signalPanel: @Composable () -> Unit = {
        Surface(Modifier.fillMaxSize(), shape = RoundedCornerShape(20.dp), color = SurfaceDark) {
            BoxWithConstraints(Modifier.padding(12.dp)) {
                val compact = maxHeight < 160.dp
                Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically) {
                        val label = when {
                            saving -> "GUARDANDO"
                            state is RecordingState.Recording -> "REC"
                            state is RecordingState.Paused -> "EN PAUSA"
                            state is RecordingState.Preparing -> "PREPARANDO"
                            state is RecordingState.Monitoring -> if (signal) "ENTRADA ACTIVA" else "LISTA / SIN SEÑAL"
                            else -> "EN ESPERA"
                        }
                        AnimatedContent(targetState = label, label = "captureStatus") { status ->
                            Text(status, color = if (active) AccentRed else AccentGreen,
                                style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold,
                                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
                        }
                        Text(if (advanced && device != null) "MULTIPISTA" else if (waveform) "3 BANDAS" else "MEDIDORES",
                            style = MaterialTheme.typography.labelSmall, color = TextSecondary)
                    }
                    if (advanced && device != null && !compact) {
                        // Advanced mode: one lane per input pair; the master lane carries the set's meter.
                        MultitrackPanel(viewModel, onOpenSetup = { setupOpen = true }, modifier = Modifier.fillMaxWidth().weight(1f))
                    } else {
                        if (waveform && !compact) LiveRgbWaveform(viewModel.waveformBins, Modifier.fillMaxWidth().weight(1f), smooth = smooth,
                            active = state is RecordingState.Monitoring || active, onVisible = viewModel::setWaveformVisible)
                        else if (!compact) Spacer(Modifier.weight(1f))
                        StereoVuMeter(levels)
                    }
                }
            }
        }
    }
    val transport: @Composable (Boolean) -> Unit = { compact ->
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        val attention = saving || state is RecordingState.Error ||
            (active && (levels.left.isClipping || levels.right.isClipping || limiterReduction >= 3f)) ||
            health.level == RecordingHealthLevel.LOW_BATTERY || health.level == RecordingHealthLevel.OVERHEATING
        // Only speaks up when something needs attention; otherwise the meters say it all.
        if (!compact && (attention || device == null)) {
            val message = when {
                saving -> "Terminando tu grabación..."
                state is RecordingState.Error -> (state as RecordingState.Error).message
                active && (levels.left.isClipping || levels.right.isClipping) -> "Saturación: baja la salida de la mesa"
                active && limiterReduction >= 3f ->
                    String.format(Locale.US, "El limitador está frenando picos (-%.0f dB): baja la salida de la mesa o la ganancia", limiterReduction)
                state is RecordingState.Recording && awaitingAudio &&
                    (health.level == RecordingHealthLevel.GOOD || health.level == RecordingHealthLevel.SILENCE) ->
                    "Esperando audio. El silencio antes del primer sonido se recorta del archivo."
                active -> health.message
                device == null -> connectionNotice ?: "Conecta la mesa, permite el acceso USB y comprueba la señal"
                else -> health.message
            }
            Surface(shape = RoundedCornerShape(14.dp), color = SurfaceVariantDark.copy(alpha = 0.5f)) {
                Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable { detailsOpen = true }
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Icon(if (attention) Icons.Default.WarningAmber else Icons.Default.Info, null,
                        Modifier.size(18.dp), tint = if (attention) AccentAmber else TextSecondary)
                    Text(message, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
                        style = MaterialTheme.typography.bodySmall, color = TextSecondary)
                    Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, Modifier.size(18.dp), tint = TextSecondary)
                }
            }
        }
        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(elapsedText(elapsed), style = MaterialTheme.typography.displaySmall,
                color = if (state is RecordingState.Recording) TextPrimary else TextSecondary)
            val armedTracks = if (multitrackActive) multitrackTracks.count { it.armed } else 0
            Text("${format.name}  ·  ${if (gain > 0) "+" else ""}$gain dB" +
                if (armedTracks > 0) "  ·  +$armedTracks pista${if (armedTracks == 1) "" else "s"}" else "",
                style = MaterialTheme.typography.labelSmall, color = TextSecondary)
        }
        // Transport like a deck: pause on the left, the big record/stop key in the middle.
        Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                if (active) OutlinedIconButton(
                    onClick = { if (state is RecordingState.Paused) viewModel.resumeRecording() else viewModel.pauseRecording() },
                    enabled = !saving, modifier = Modifier.size(56.dp)
                ) {
                    Icon(if (state is RecordingState.Paused) Icons.Default.PlayArrow else Icons.Default.Pause,
                        if (state is RecordingState.Paused) "Reanudar" else "Pausa")
                }
            }
            val canStart = device != null && state !is RecordingState.Preparing && !saving
            Box(
                Modifier.size(84.dp).clip(CircleShape)
                    .border(3.dp, if (active || canStart) TextPrimary else TextSecondary.copy(alpha = 0.4f), CircleShape)
                    .clickable(enabled = if (active) !saving else canStart) {
                        if (active) { if (confirmStop) stopPrompt = true else viewModel.stopRecording() }
                        else viewModel.startRecording()
                    }
                    .semantics { contentDescription = if (active) "Guardar set" else "Grabar set" },
                contentAlignment = Alignment.Center
            ) {
                when {
                    saving || state is RecordingState.Preparing ->
                        CircularProgressIndicator(Modifier.size(28.dp), strokeWidth = 2.dp, color = TextPrimary)
                    active -> Box(Modifier.size(30.dp).clip(RoundedCornerShape(4.dp)).background(AccentRed))
                    else -> Box(Modifier.size(64.dp).clip(CircleShape)
                        .background(if (canStart) AccentRed else AccentRed.copy(alpha = 0.35f)))
                }
            }
            Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                Text(
                    when {
                        saving -> "GUARDANDO"
                        active -> "PARAR"
                        device == null -> "SIN MESA"
                        else -> "GRABAR"
                    },
                    style = MaterialTheme.typography.labelSmall, color = TextSecondary
                )
            }
        }
        }
    }
    // Power saving replaces the whole workspace: the waveform/meters leave composition (which
    // also stops the native waveform analyzer) while capture keeps running untouched.
    val reducedMotion = rememberReducedMotion()
    AnimatedContent(
        targetState = powerSave,
        transitionSpec = { DjmRecMotion.fadeTransform(reduced = reducedMotion) },
        label = "powerSave"
    ) { powerSaveOn ->
    if (powerSaveOn) {
        PowerSaveOverlay(
            recording = active,
            saving = saving,
            elapsedMillis = elapsed,
            onStop = {
                if (confirmStop) stopPrompt = true
                else { powerSave = false; viewModel.stopRecording() }
            },
            onClose = { powerSave = false }
        )
    } else BoxWithConstraints(Modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 8.dp)) {
        if (maxWidth >= 600.dp && maxWidth > maxHeight) {
            Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                Column(Modifier.weight(1.2f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    inputHeader()
                    Box(Modifier.weight(1f)) { signalPanel() }
                }
                Column(Modifier.weight(1f).align(Alignment.CenterVertically)) { transport(true) }
            }
        } else {
            Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                inputHeader()
                Box(Modifier.weight(1f)) { signalPanel() }
                transport(false)
            }
        }
    }
    }
    saved?.let { recording ->
        AlertDialog(onDismissRequest = viewModel::dismissSavedRecording,
            title = { Text(if (recording.notice != null) "Grabación detenida" else "Set guardado") },
            text = {
                Text(listOfNotNull(recording.notice,
                    "${recording.name}\n${elapsedText(recording.durationMillis)} / Music/DJMRec",
                    recording.alsoSaved?.let { "Copia MP3: $it" },
                    recording.tracksFolder?.takeIf { recording.tracksSaved > 0 }?.let {
                        "${recording.tracksSaved} archivo${if (recording.tracksSaved == 1) "" else "s"} de pista: $it"
                    }).joinToString("\n\n"))
            },
            confirmButton = { TextButton(onClick = {
                viewModel.masterRequest.value = recording.uri
                viewModel.dismissSavedRecording()
                onOpenLibrary()
            }) { Text("Masterizar ahora") } },
            dismissButton = { TextButton(onClick = viewModel::dismissSavedRecording) { Text("Más tarde") } })
    }
}

@Composable
internal fun RecordingSetupControls(viewModel: MainViewModel) {
    val live by viewModel.liveStreamState.collectAsState()
    val device by viewModel.deviceState.collectAsState()
    val state by viewModel.recordingState.collectAsState()
    val saving by viewModel.saving.collectAsState()
    val format by viewModel.selectedFormat.collectAsState()
    val gain by viewModel.recordingGainDb.collectAsState()
    val pair by viewModel.usbChannelOffset.collectAsState()
    val enabled = !saving && !live.isActive && (state is RecordingState.Idle || state is RecordingState.Monitoring || state is RecordingState.Error)
    if (!enabled) Text("Ajustes bloqueados mientras se graba o emite.", style = MaterialTheme.typography.bodySmall, color = TextSecondary)
    Text("Formato de archivo", style = MaterialTheme.typography.titleSmall)
    FormatSelector(format, viewModel.availableFormats, enabled, viewModel::selectFormat)
    if (format != RecordingFormat.MP3) {
        val mp3Copy by viewModel.mp3Copy.collectAsState()
        Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Guardar también una copia MP3", style = MaterialTheme.typography.bodyMedium)
                Text("320 kbps, lista para compartir; el original ${format.name} sigue sin pérdidas.",
                    style = MaterialTheme.typography.bodySmall, color = TextSecondary)
            }
            Switch(mp3Copy, viewModel::setMp3Copy, enabled = enabled)
        }
    }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text("Ganancia: ${if (gain > 0) "+" else ""}$gain dB", modifier = Modifier.weight(1f))
        TextButton(onClick = { viewModel.setRecordingGainDb(0) }, enabled = enabled) { Text("Volver a 0 dB") }
    }
    Slider(gain.toFloat(), { viewModel.setRecordingGainDb(it.toInt()) }, enabled = enabled,
        valueRange = 0f..12f, steps = 11, modifier = Modifier.semantics { contentDescription = "Ganancia de grabación en decibelios" })
    Text("0 dB mantiene el nivel de entrada. Mantén los picos por debajo de 0 dBFS.", style = MaterialTheme.typography.bodySmall, color = TextSecondary)
    val advanced by viewModel.advancedMode.collectAsState()
    val multitrackCapable = device?.let { it.requiresIsoCapture && MultitrackLayout.isAvailable(it.channelCount) }
    HorizontalDivider(color = OutlineSubtle)
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text("Modo avanzado", style = MaterialTheme.typography.bodyMedium)
            Text(
                when (multitrackCapable) {
                    false -> "Esta entrada tiene un solo par estéreo, así que no hay pistas extra que grabar."
                    else -> "Graba cada par de entrada como pista propia junto al máster, con ganancia y forma de onda por pista."
                },
                style = MaterialTheme.typography.bodySmall, color = TextSecondary
            )
        }
        Switch(advanced, viewModel::setAdvancedMode, enabled = enabled,
            modifier = Modifier.semantics { contentDescription = "Modo avanzado: grabación multipista" })
    }
    if (advanced && multitrackCapable == true) {
        Text("Las pistas se guardan sin pérdidas (en un set MP3 van en FLAC) en una carpeta junto al set, " +
            "empezando y terminando en la misma muestra que el máster.",
            style = MaterialTheme.typography.bodySmall, color = TextSecondary)
    }
    if (device?.requiresIsoCapture == true) {
        Text(if (advanced) "Par máster" else "Par de entrada estéreo", style = MaterialTheme.typography.titleSmall)
        ChannelPairSelector(pair, device!!.channelCount / 2, enabled, viewModel::setUsbChannelOffset)
        Text(when {
            advanced -> "Auto pone el máster en la salida máster de la mesa (USB 1/2 en otros equipos). Los demás pares son pistas."
            else -> device?.allInOneProfile?.recordChannelOffset?.let { "Auto: máster en USB ${it + 1}/${it + 2}." }
                ?: if (device?.pioneerMixerProfile == null) "Auto usa USB 1/2. Elige otro par para escucharlo antes de grabar."
                else "Auto fija un par con sonido; la S11 usa su REC OUT. La elección se recuerda por mesa."
        }, style = MaterialTheme.typography.bodySmall, color = TextSecondary)
    }
}

internal fun elapsedText(millis: Long): String {
    val seconds = millis.coerceAtLeast(0) / 1000
    return String.format(Locale.US, "%02d:%02d:%02d", seconds / 3600, seconds / 60 % 60, seconds % 60)
}
