package com.audiopro.djmrec.ui

import android.content.Intent
import android.media.MediaPlayer
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RangeSlider
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.audiopro.djmrec.ui.theme.AppFont
import com.audiopro.djmrec.audio.RecordingFormat
import com.audiopro.djmrec.editor.EditMath
import com.audiopro.djmrec.editor.EditCut
import com.audiopro.djmrec.editor.EditSettings
import com.audiopro.djmrec.editor.EditorAnalysis
import com.audiopro.djmrec.editor.EditorState
import com.audiopro.djmrec.editor.MasterPreset
import com.audiopro.djmrec.editor.MasterPreview
import com.audiopro.djmrec.editor.MasterScore
import com.audiopro.djmrec.editor.MasterTweaks
import com.audiopro.djmrec.editor.Mastering
import com.audiopro.djmrec.editor.SetEditor
import com.audiopro.djmrec.editor.SetIssue
import com.audiopro.djmrec.storage.LibraryRecording
import com.audiopro.djmrec.ui.theme.AccentAmber
import com.audiopro.djmrec.ui.theme.AccentBlue
import com.audiopro.djmrec.ui.theme.AccentGreen
import com.audiopro.djmrec.ui.theme.AccentOrange
import com.audiopro.djmrec.ui.theme.AccentRed
import com.audiopro.djmrec.ui.theme.BackgroundDark
import com.audiopro.djmrec.ui.theme.SurfaceDark
import com.audiopro.djmrec.ui.theme.TextSecondary
import kotlinx.coroutines.delay
import java.util.Locale
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToLong

/** Loudness targets offered by the editor, with where they fit. */
private enum class LoudnessTarget(val lufs: Double?, val label: String, val hint: String) {
    OFF(null, "Mantener nivel", "El nivel queda como se grabó."),
    STREAMING(-14.0, "-14 LUFS", "Igual que la reproducción de YouTube, Spotify, SoundCloud y Mixcloud."),
    PODCAST(-16.0, "-16 LUFS", "Algo más bajo, con más margen; va bien para Apple Music."),
    LOUD(-11.0, "-11 LUFS", "Máster fuerte estilo club; el limitador frena los picos a -1 dBFS.")
}

/**
 * Post-set editor: trim, fades, loudness normalization and export to MP3/WAV/FLAC. Writes a
 * new "(editado)" file in Music/DJMRec; the original recording is never changed.
 */
@Composable
fun SetEditorDialog(recording: LibraryRecording, onClose: () -> Unit) {
    val context = LocalContext.current
    LaunchedEffect(recording.uri) { SetEditor.open(context, recording) }
    val close = {
        SetEditor.close()
        onClose()
    }
    // A back swipe by accident must not throw away the work: with a set loaded, leaving asks
    // first. Nothing to lose (still reading, failed, or already exported) closes straight away.
    var confirmExit by remember { mutableStateOf(false) }
    val requestClose: () -> Unit = {
        when (val current = SetEditor.state.value) {
            is EditorState.Exporting -> Unit
            is EditorState.Ready -> confirmExit = true
            is EditorState.Failed -> if (current.analysis != null) confirmExit = true else close()
            else -> close()
        }
        Unit
    }
    Dialog(onDismissRequest = requestClose,
        properties = DialogProperties(usePlatformDefaultWidth = false, dismissOnClickOutside = false)) {
        if (confirmExit) AlertDialog(
            onDismissRequest = { confirmExit = false },
            title = { Text("¿Salir sin exportar?") },
            text = { Text("Se pierden el máster y los cortes que has preparado. El set original no se toca.") },
            confirmButton = { TextButton(onClick = { confirmExit = false; close() }) { Text("Salir") } },
            dismissButton = { TextButton(onClick = { confirmExit = false }) { Text("Seguir editando") } }
        )
        Surface(Modifier.fillMaxSize(), color = BackgroundDark) {
            val state by SetEditor.state.collectAsState()
            Column(Modifier.fillMaxSize()) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = requestClose, enabled = state !is EditorState.Exporting) {
                        Icon(Icons.Default.Close, "Cerrar editor")
                    }
                    Column(Modifier.weight(1f)) {
                        Text("Editar y masterizar", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                        Text(recording.displayName, style = MaterialTheme.typography.bodySmall, color = TextSecondary,
                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
                when (val current = state) {
                    is EditorState.Analyzing -> AnalyzingPane(current.progress)
                    is EditorState.Failed -> if (current.analysis == null) {
                        MessagePane(current.message, action = "Cerrar", onAction = close)
                    } else {
                        EditorPane(current.analysis, state, onClose = close)
                    }
                    is EditorState.Ready -> EditorPane(current.analysis, state, onClose = close)
                    is EditorState.Exporting -> EditorPane(current.analysis, state, onClose = close)
                    is EditorState.Exported -> EditorPane(current.analysis, state, onClose = close)
                    EditorState.Idle -> AnalyzingPane(0f)
                }
            }
        }
    }
}

@Composable
private fun AnalyzingPane(progress: Float) {
    Column(Modifier.fillMaxSize().padding(24.dp), verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally) {
        Text("Leyendo tu set", style = MaterialTheme.typography.titleMedium)
        Text("Midiendo el volumen y dibujando la forma de onda. Los sets largos tardan un minuto.",
            style = MaterialTheme.typography.bodySmall, color = TextSecondary)
        LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth().padding(top = 16.dp))
        Text("${(progress * 100).toInt()}%", style = MaterialTheme.typography.labelMedium, color = TextSecondary,
            modifier = Modifier.padding(top = 8.dp))
    }
}

@Composable
private fun MessagePane(message: String, action: String, onAction: () -> Unit) {
    Column(Modifier.fillMaxSize().padding(24.dp), verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally) {
        Text(message, style = MaterialTheme.typography.bodyLarge)
        Button(onClick = onAction, modifier = Modifier.padding(top = 16.dp).heightIn(min = 48.dp)) { Text(action) }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun EditorPane(analysis: EditorAnalysis, state: EditorState, onClose: () -> Unit) {
    val context = LocalContext.current
    val duration = analysis.durationMillis.toFloat().coerceAtLeast(1f)
    var trimStart by rememberSaveable(analysis) { mutableFloatStateOf(0f) }
    var trimEnd by rememberSaveable(analysis) { mutableFloatStateOf(duration) }
    var fadeIn by rememberSaveable(analysis) { mutableFloatStateOf(0f) }
    var fadeOut by rememberSaveable(analysis) { mutableFloatStateOf(0f) }
    var target by rememberSaveable(analysis) { mutableStateOf(LoudnessTarget.OFF) }
    var format by rememberSaveable(analysis) { mutableStateOf(RecordingFormat.MP3) }
    var master by rememberSaveable(analysis) {
        mutableStateOf(if (SetEditor.openInMastering) MasterPreset.AUTO else null)
    }
    var bass by rememberSaveable(analysis) { mutableFloatStateOf(0f) }
    var mids by rememberSaveable(analysis) { mutableFloatStateOf(0f) }
    var treble by rememberSaveable(analysis) { mutableFloatStateOf(0f) }
    val tweaks = MasterTweaks(bass.toDouble(), mids.toDouble(), treble.toDouble())
    // Two pages: the master first, trimming and fades second.
    var page by rememberSaveable(analysis) { mutableStateOf(if (SetEditor.openInMastering) 0 else 1) }
    val exporting = state is EditorState.Exporting
    // Stretches removed from the middle of the set, and where the cursor stands on the waveform.
    var cuts by remember(analysis) { mutableStateOf(listOf<EditCut>()) }
    var cursor by remember(analysis) { mutableLongStateOf(-1L) }
    var cutFrom by remember(analysis) { mutableLongStateOf(-1L) }
    val keptMillis = (trimEnd - trimStart).roundToLong() - cuts.sumOf {
        (min(it.endMillis.toFloat(), trimEnd) - max(it.startMillis.toFloat(), trimStart)).coerceAtLeast(0f).roundToLong()
    }
    // Loudness of the kept range comes from the analysis pass, so this is instant.
    val measured = remember(analysis, trimStart.roundToLong() / 1000, trimEnd.roundToLong() / 1000) {
        analysis.loudnessLufs(trimStart.roundToLong(), trimEnd.roundToLong())
    }
    val gainDb = EditMath.normalizationGainDb(measured, target.lufs)
    val settings = EditSettings(
        trimStartMillis = trimStart.roundToLong(),
        trimEndMillis = trimEnd.roundToLong(),
        fadeInMillis = fadeIn.roundToLong(),
        fadeOutMillis = fadeOut.roundToLong(),
        targetLufs = target.lufs,
        format = format,
        mastering = master,
        masterTweaks = tweaks,
        cuts = cuts
    )
    val preview = rememberPreviewPlayer(analysis.recording)
    // Real-time master listening: original and master on the same audio, switched instantly.
    val masterPreview = remember(analysis) { MasterPreview(context.applicationContext, analysis) }
    DisposableEffect(masterPreview) { onDispose { masterPreview.stop() } }
    val previewPlaying by masterPreview.playing.collectAsState()
    val previewPosition by masterPreview.positionMillis.collectAsState()
    var listenMastered by remember { mutableStateOf(true) }
    var listenFrom by remember(analysis) { mutableLongStateOf(0L) }
    val currentPlan = remember(analysis, master, tweaks) { master?.let { Mastering.plan(analysis.spectrum, it, tweaks) } }
    LaunchedEffect(currentPlan, measured) {
        masterPreview.configure(currentPlan, EditMath.normalizationGainDb(measured, currentPlan?.preset?.targetLufs))
    }
    LaunchedEffect(exporting) { if (exporting) masterPreview.stop() }
    LaunchedEffect(cuts) { masterPreview.cuts = cuts }
    val score = remember(currentPlan, measured) {
        currentPlan?.let { Mastering.score(analysis.spectrum, it, measured, peakDb(analysis.samplePeak)) }
    }

    Column(Modifier.fillMaxSize()) {
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Row(Modifier.fillMaxWidth().padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("MÁSTER", "RECORTAR").forEachIndexed { index, label ->
                    val on = page == index
                    OutlinedButton(
                        onClick = { page = index },
                        modifier = Modifier.weight(1f).heightIn(min = 44.dp),
                        shape = RoundedCornerShape(8.dp),
                        border = androidx.compose.foundation.BorderStroke(1.dp, if (on) AccentOrange else TextSecondary.copy(alpha = 0.3f))
                    ) {
                        Text(label, style = MaterialTheme.typography.labelLarge, color = if (on) AccentOrange else TextSecondary)
                    }
                }
            }
            EditorSection("Onda") {
                ZoomWaveform(analysis, trimStart / duration, trimEnd / duration,
                    fadeIn / duration, fadeOut / duration, cuts, cursor, cutFrom,
                    onCursor = { cursor = it }) { from ->
                    // Faults are heard on the original, a few seconds around them.
                    preview.stop()
                    listenMastered = false
                    masterPreview.mastered = false
                    masterPreview.play(from, from + PREVIEW_MILLIS)
                }
                // Cutting tools: they all work at the cursor (tap the waveform to place it).
                val here = cursor
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    val ready = here >= 0 && !exporting
                    FilterChip(selected = false, enabled = ready && here < trimEnd - 1000, onClick = { trimStart = here.toFloat() },
                        label = { Text("⟦ Empezar aquí") })
                    FilterChip(selected = false, enabled = ready && here > trimStart + 1000, onClick = { trimEnd = here.toFloat() },
                        label = { Text("Acabar aquí ⟧") })
                    FilterChip(
                        selected = cutFrom >= 0,
                        enabled = ready,
                        onClick = {
                            if (cutFrom < 0) cutFrom = here
                            else {
                                val a = min(cutFrom, here)
                                val b = max(cutFrom, here)
                                if (b - a >= 100) cuts = cuts + EditCut(a, b)
                                cutFrom = -1L
                            }
                        },
                        label = { Text(if (cutFrom < 0) "✂ Quitar desde aquí" else "✂ Quitar hasta aquí") }
                    )
                    if (cutFrom >= 0) FilterChip(selected = false, onClick = { cutFrom = -1L }, label = { Text("Cancelar") })
                    FilterChip(selected = false, enabled = ready, onClick = {
                        preview.stop()
                        masterPreview.mastered = listenMastered && master != null
                        masterPreview.play(here, trimEnd.roundToLong())
                    }, label = { Text("▶ Escuchar aquí") })
                }
                Text(
                    when {
                        cutFrom >= 0 -> "Inicio del tramo en ${formatClock(cutFrom)}. Toca la onda donde acaba y pulsa «Quitar hasta aquí»."
                        here < 0 -> "Toca la onda para colocar el cursor. Pellizca para ampliar."
                        else -> "Cursor en ${formatClock(here)}"
                    },
                    style = MaterialTheme.typography.labelSmall, color = TextSecondary
                )
                if (cuts.isNotEmpty()) FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    cuts.sortedBy { it.startMillis }.forEach { cut ->
                        FilterChip(selected = false, enabled = !exporting, onClick = { cuts = cuts - cut },
                            label = { Text("Quitado ${formatClock(cut.startMillis)}–${formatClock(cut.endMillis)}  ✕") })
                    }
                }
            }
            if (page == 1) EditorSection("Recortar") {
                RangeSlider(
                    value = trimStart..trimEnd,
                    onValueChange = { range ->
                        trimStart = range.start
                        trimEnd = max(range.endInclusive, range.start + 1000f).coerceAtMost(duration)
                    },
                    valueRange = 0f..duration,
                    enabled = !exporting,
                    modifier = Modifier.semantics { contentDescription = "Inicio y final de la parte que se conserva" }
                )
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    TimeLabel("Inicio", trimStart.roundToLong())
                    TimeLabel("Duración", keptMillis)
                    TimeLabel("Final", trimEnd.roundToLong())
                }
            }
            if (page == 1) EditorSection("Fundidos") {
                val maxFadeIn = min(10_000f, keptMillis / 2f)
                val maxFadeOut = min(30_000f, keptMillis / 2f)
                SliderRow("Fundido de entrada", fadeIn.coerceAtMost(maxFadeIn), 0f..maxFadeIn, !exporting) { fadeIn = it }
                SliderRow("Fundido de salida", fadeOut.coerceAtMost(maxFadeOut), 0f..maxFadeOut, !exporting) { fadeOut = it }
            }
            if (page == 0) EditorSection("Masterización") {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(selected = master == null, onClick = { master = null }, enabled = !exporting,
                        label = { Text("Sin máster") })
                    MasterPreset.entries.forEach { option ->
                        FilterChip(selected = master == option, onClick = { master = option }, enabled = !exporting,
                            label = { Text(option.label) })
                    }
                }
                val preset = master
                if (preset == null) {
                    Text("Se exporta tal cual, con el volumen de la pestaña Recortar.",
                        style = MaterialTheme.typography.bodySmall, color = TextSecondary)
                } else {
                    Text(preset.hint, style = MaterialTheme.typography.bodySmall, color = TextSecondary)
                    val plan = currentPlan ?: Mastering.plan(analysis.spectrum, preset, tweaks)
                    MasterEqBars(plan.eqDb)
                    Text(String.format(Locale.US, "%.0f LUFS · compresión en 3 bandas · graves en mono · límite -1 dBFS",
                        preset.targetLufs), style = MaterialTheme.typography.labelMedium, color = AccentBlue)
                    // Three EQ knobs on top of the automatic master, like a mixer channel.
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                        EqKnob("GRAVES", bass, !exporting) { bass = it }
                        EqKnob("MEDIOS", mids, !exporting) { mids = it }
                        EqKnob("AGUDOS", treble, !exporting) { treble = it }
                    }
                }
                score?.let { MasterScoreCard(it) }
            }
            // A single listening control on both pages: original, or the master as it will sound.
            EditorSection("Escuchar") {
                // One listening control: the same moment as original or as master.
                val startMs = trimStart.roundToLong()
                val endMs = trimEnd.roundToLong()
                val shown = (if (previewPlaying) previewPosition else listenFrom).coerceIn(startMs, max(startMs, endMs - 1000))
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilledIconButton(onClick = {
                        if (previewPlaying) { listenFrom = previewPosition; masterPreview.stop() }
                        else { preview.stop(); masterPreview.mastered = listenMastered && master != null; masterPreview.play(shown, endMs) }
                    }, enabled = !exporting, modifier = Modifier.size(48.dp)) {
                        Icon(if (previewPlaying) Icons.Default.Stop else Icons.Default.PlayArrow,
                            if (previewPlaying) "Parar" else "Escuchar")
                    }
                    listOf(false to "ORIGINAL", true to "MASTERIZADO").forEach { (value, label) ->
                        val on = listenMastered == value
                        OutlinedButton(
                            onClick = { listenMastered = value; masterPreview.mastered = value },
                            enabled = master != null || !value,
                            modifier = Modifier.weight(1f).heightIn(min = 44.dp),
                            shape = RoundedCornerShape(8.dp),
                            border = androidx.compose.foundation.BorderStroke(1.dp, if (on) AccentOrange else TextSecondary.copy(alpha = 0.3f))
                        ) {
                            Text(label, style = MaterialTheme.typography.labelMedium, color = if (on) AccentOrange else TextSecondary)
                        }
                    }
                }
                var seek by remember { mutableFloatStateOf(-1f) }
                Slider(
                    value = if (seek >= 0f) seek else shown.toFloat(),
                    onValueChange = { seek = it },
                    onValueChangeFinished = {
                        val target = seek.roundToLong()
                        seek = -1f
                        listenFrom = target
                        if (previewPlaying) masterPreview.play(target, endMs)
                    },
                    valueRange = startMs.toFloat()..max(startMs + 1000, endMs).toFloat(),
                    enabled = !exporting
                )
                Text(formatClock(shown) + "  /  " + formatClock(endMs) +
                    if (master != null) "  ·  nivel del máster aproximado; al exportar se ajusta exacto" else "",
                    style = MaterialTheme.typography.labelSmall, color = TextSecondary)
            }
            if (page == 1 && master == null) EditorSection("Volumen") {
                Text(
                    measured?.let { String.format(Locale.US, "Selección: %.1f LUFS · pico %.1f dBFS", it, peakDb(analysis.samplePeak)) }
                        ?: "La selección está en silencio",
                    style = MaterialTheme.typography.bodyMedium
                )
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    LoudnessTarget.entries.forEach { option ->
                        FilterChip(selected = target == option, onClick = { target = option }, enabled = !exporting,
                            label = { Text(option.label) })
                    }
                }
                Text(target.hint, style = MaterialTheme.typography.bodySmall, color = TextSecondary)
                if (target.lufs != null && measured != null) {
                    Text(String.format(Locale.US, "Cambio de nivel: %+.1f dB", gainDb),
                        style = MaterialTheme.typography.bodyMedium, color = AccentGreen)
                }
            }
            EditorSection("Guardar como") {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(RecordingFormat.MP3 to "MP3 320 kbps", RecordingFormat.WAV to "WAV", RecordingFormat.FLAC to "FLAC")
                        .forEach { (option, label) ->
                            FilterChip(selected = format == option, onClick = { format = option }, enabled = !exporting,
                                label = { Text(label) })
                        }
                }
                Text("${SetEditor.editedName(analysis.recording.title, format, mastered = master != null)} en Music/DJMRec. El original no se toca.",
                    style = MaterialTheme.typography.bodySmall, color = TextSecondary)
            }
        }
        Surface(color = SurfaceDark, shadowElevation = 8.dp) {
            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                when (state) {
                    is EditorState.Exporting -> {
                        Text(
                            if (master != null && state.progress < 0.5f) "Analizando el máster ${(state.progress * 100).toInt()}%"
                            else "Exportando ${(state.progress * 100).toInt()}%",
                            style = MaterialTheme.typography.labelLarge
                        )
                        LinearProgressIndicator(progress = { state.progress }, modifier = Modifier.fillMaxWidth())
                        OutlinedButton(onClick = SetEditor::cancel, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                            Text("Cancelar exportación")
                        }
                    }
                    is EditorState.Exported -> {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Icon(Icons.Default.CheckCircle, null, tint = AccentGreen)
                            Text("Guardado ${state.displayName}", style = MaterialTheme.typography.bodyMedium,
                                maxLines = 2, overflow = TextOverflow.Ellipsis)
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(onClick = {
                                val share = Intent(Intent.ACTION_SEND).apply {
                                    type = mimeFor(state.displayName)
                                    putExtra(Intent.EXTRA_STREAM, state.uri)
                                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                }
                                runCatching { context.startActivity(Intent.createChooser(share, "Compartir set editado")) }
                            }, modifier = Modifier.weight(1f).heightIn(min = 48.dp)) {
                                Icon(Icons.Default.Share, null); Text(" Compartir")
                            }
                            Button(onClick = onClose, modifier = Modifier.weight(1f).heightIn(min = 48.dp)) { Text("Hecho") }
                        }
                        TextButton(onClick = SetEditor::backToEditing) { Text("Hacer otra versión") }
                    }
                    else -> {
                        if (state is EditorState.Failed) {
                            Text(state.message, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                        }
                        Button(
                            onClick = { preview.stop(); SetEditor.export(context, analysis, settings) },
                            enabled = keptMillis >= 1000,
                            modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp)
                        ) { Text(if (master != null) "Masterizar y exportar ${format.name}" else "Exportar ${format.name}") }
                    }
                }
            }
        }
    }
}

@Composable
private fun EditorSection(title: String, content: @Composable () -> Unit) {
    Surface(shape = RoundedCornerShape(10.dp), color = SurfaceDark) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(title.uppercase(), style = MaterialTheme.typography.labelSmall, color = TextSecondary)
            content()
        }
    }
}

@Composable
private fun TimeLabel(label: String, millis: Long) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(label, style = MaterialTheme.typography.labelSmall, color = TextSecondary)
        Text(elapsedText(millis), fontFamily = AppFont, style = MaterialTheme.typography.labelLarge)
    }
}

@Composable
private fun SliderRow(label: String, value: Float, range: ClosedFloatingPointRange<Float>, enabled: Boolean,
                      onChange: (Float) -> Unit) {
    Column {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(label, style = MaterialTheme.typography.bodyMedium)
            Text(if (value < 50f) "No" else String.format(Locale.US, "%.1f s", value / 1000f),
                style = MaterialTheme.typography.labelLarge, fontFamily = AppFont)
        }
        Slider(value, onChange, enabled = enabled && range.endInclusive > 0f,
            valueRange = 0f..max(range.endInclusive, 1f),
            modifier = Modifier.semantics { contentDescription = "Duración de $label" })
    }
}


/**
 * Overview of the whole set: bars outside the kept range are dimmed, and the fade ramps are
 * drawn into the bar heights so the result is visible before exporting.
 */
@Composable
private fun OverviewWaveform(analysis: EditorAnalysis, start: Float, end: Float, fadeIn: Float, fadeOut: Float) {
    val bars = remember(analysis) { overviewBars(analysis.hopPeaks, OVERVIEW_BARS) }
    val dim = TextSecondary.copy(alpha = 0.35f)
    Canvas(
        Modifier.fillMaxWidth().height(96.dp)
            .background(BackgroundDark, RoundedCornerShape(12.dp))
            .semantics { contentDescription = "Forma de onda del set" }
    ) {
        val slot = size.width / bars.size
        val barWidth = max(1f, slot * 0.7f)
        bars.forEachIndexed { index, peak ->
            val position = (index + 0.5f) / bars.size
            val inside = position in start..end
            var factor = 1f
            if (inside && fadeIn > 0f && position < start + fadeIn) factor = (position - start) / fadeIn
            if (inside && fadeOut > 0f && position > end - fadeOut) factor = min(factor, (end - position) / fadeOut)
            val height = max(2f, peak * factor.coerceIn(0f, 1f) * size.height * 0.9f)
            drawRoundRect(
                color = if (inside) AccentGreen else dim,
                topLeft = Offset(index * slot, (size.height - height) / 2f),
                size = Size(barWidth, height),
                cornerRadius = CornerRadius(barWidth / 2f)
            )
        }
    }
}

private enum class PreviewFrom { START, END, ISSUE }

/** Plays a few seconds of the original around the trim points. Main thread only. */
private class PreviewPlayer(val player: MediaPlayer) {
    var playingFrom by mutableStateOf<PreviewFrom?>(null)
    var stopAtMillis = 0L
    var ready = false

    fun toggle(from: PreviewFrom, startMillis: Long, endMillis: Long) {
        if (playingFrom == from) { stop(); return }
        if (!ready) return
        runCatching {
            player.seekTo(startMillis, MediaPlayer.SEEK_CLOSEST)
            player.start()
            stopAtMillis = endMillis
            playingFrom = from
        }
    }

    fun stop() {
        runCatching { if (player.isPlaying) player.pause() }
        playingFrom = null
    }
}

@Composable
private fun rememberPreviewPlayer(recording: LibraryRecording): PreviewPlayer {
    val context = LocalContext.current
    val preview = remember(recording.uri) { PreviewPlayer(MediaPlayer()) }
    DisposableEffect(preview) {
        val player = preview.player
        player.setOnPreparedListener { preview.ready = true }
        player.setOnCompletionListener { preview.playingFrom = null }
        runCatching { player.setDataSource(context, recording.uri); player.prepareAsync() }
        onDispose { runCatching { player.release() } }
    }
    val playingFrom = preview.playingFrom
    LaunchedEffect(preview, playingFrom) {
        while (preview.playingFrom != null) {
            val position = runCatching { preview.player.currentPosition.toLong() }.getOrDefault(0L)
            if (position >= preview.stopAtMillis) preview.stop()
            delay(100)
        }
    }
    return preview
}

private const val PREVIEW_MILLIS = 8_000L
private const val OVERVIEW_BARS = 160

/** Max-pools 100 ms hop peaks into [count] bars. */
internal fun overviewBars(hopPeaks: FloatArray, count: Int): FloatArray {
    if (hopPeaks.isEmpty()) return FloatArray(count)
    return FloatArray(count) { bar ->
        val from = (bar.toLong() * hopPeaks.size / count).toInt()
        val to = max(from + 1, ((bar + 1).toLong() * hopPeaks.size / count).toInt()).coerceAtMost(hopPeaks.size)
        var peak = 0f
        for (i in from until to) peak = max(peak, hopPeaks[i])
        peak
    }
}

private fun peakDb(peak: Double): Double = if (peak <= 0.0) -120.0 else 20.0 * log10(peak)

private fun mimeFor(fileName: String): String = when (fileName.substringAfterLast('.').lowercase()) {
    "wav" -> "audio/wav"
    "flac" -> "audio/flac"
    else -> "audio/mpeg"
}


/** The automatic EQ as six bars: orange boosts, blue cuts. */
@Composable
private fun MasterEqBars(eqDb: DoubleArray) {
    val labels = listOf("Sub", "Graves", "Med-gr", "Medios", "Med-ag", "Aire")
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Canvas(Modifier.fillMaxWidth().height(72.dp)) {
            val slot = size.width / eqDb.size
            val mid = size.height / 2
            drawLine(TextSecondary.copy(alpha = 0.4f), Offset(0f, mid), Offset(size.width, mid))
            eqDb.forEachIndexed { index, db ->
                val h = (db / 3.0).toFloat().coerceIn(-1f, 1f) * mid * 0.95f
                val left = slot * index + slot * 0.25f
                val top = if (h >= 0) mid - h else mid
                drawRoundRect(
                    color = if (db >= 0) AccentOrange else AccentBlue,
                    topLeft = Offset(left, top),
                    size = Size(slot * 0.5f, kotlin.math.abs(h).coerceAtLeast(2f)),
                    cornerRadius = CornerRadius(3f, 3f)
                )
            }
        }
        Row(Modifier.fillMaxWidth()) {
            labels.forEachIndexed { index, label ->
                Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(label, style = MaterialTheme.typography.labelSmall, color = TextSecondary)
                    Text(String.format(Locale.US, "%+.1f", eqDb[index]), style = MaterialTheme.typography.labelSmall)
                }
            }
        }
    }
}




private fun formatClock(millis: Long): String {
    val total = millis.coerceAtLeast(0) / 1000
    return if (total >= 3600) String.format(Locale.US, "%d:%02d:%02d", total / 3600, total / 60 % 60, total % 60)
    else String.format(Locale.US, "%d:%02d", total / 60, total % 60)
}

/** Measured before/after: tonal balance, loudness and peaks. */
@Composable
private fun MasterScoreCard(score: MasterScore) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("MEJORA", style = MaterialTheme.typography.labelSmall, color = TextSecondary,
                modifier = Modifier.padding(bottom = 6.dp))
            Text(String.format(Locale.US, "%+d %%", score.improvement), style = MaterialTheme.typography.headlineLarge,
                color = if (score.improvement > 0) AccentOrange else TextSecondary)
            Text("${score.before} → ${score.after} / 100", style = MaterialTheme.typography.labelMedium,
                color = TextSecondary, modifier = Modifier.padding(bottom = 6.dp))
        }
        Text(
            "Equilibrio ${score.tonalBefore} → ${score.tonalAfter}  ·  " +
                (score.lufsBefore?.let { String.format(Locale.US, "%.1f", it) } ?: "—") +
                String.format(Locale.US, " → %.0f LUFS  ·  pico %.1f → -1.0 dBFS", score.lufsAfter, score.peakBeforeDb),
            style = MaterialTheme.typography.labelSmall, color = TextSecondary
        )
        Text("Medida técnica de lo cerca que queda del estilo elegido, no una opinión sobre cómo suena.",
            style = MaterialTheme.typography.bodySmall, color = TextSecondary)
    }
}


/** Waveform colours, as on club players: one colour, RGB by band, or three stacked bands. */
private enum class WaveStyle(val label: String) { BLUE("Azul"), RGB("RGB"), THREE_BAND("3 bandas") }

/**
 * The set's waveform: pinch to zoom (down to 5 s across), drag to move, tap to place the cursor.
 * Clipping is marked in red under the wave, dropouts as amber bands, removed stretches darkened.
 */
@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
private fun ZoomWaveform(
    analysis: EditorAnalysis,
    start: Float,
    end: Float,
    fadeIn: Float,
    fadeOut: Float,
    cuts: List<EditCut>,
    cursorMillis: Long,
    cutFromMillis: Long,
    onCursor: (Long) -> Unit,
    onListen: (fromMillis: Long) -> Unit
) {
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("djmrec_editor", android.content.Context.MODE_PRIVATE) }
    var style by remember {
        mutableStateOf(runCatching { WaveStyle.valueOf(prefs.getString("wave_style", null) ?: "") }.getOrDefault(WaveStyle.THREE_BAND))
    }
    val peaks = analysis.hopPeaks
    val clipped = analysis.hopClipped
    val bands = analysis.hopLow.size == peaks.size && peaks.isNotEmpty()
    val hops = peaks.size.coerceAtLeast(1)
    val minSpan = (50f / hops).coerceAtMost(1f)
    var viewStart by remember(analysis) { mutableFloatStateOf(0f) }
    var viewSpan by remember(analysis) { mutableFloatStateOf(1f) }
    val issues = analysis.issues
    val durationMs = analysis.durationMillis.coerceAtLeast(1)
    fun focusOn(millis: Long) {
        viewSpan = max(minSpan, (20_000f / durationMs).coerceAtMost(1f))
        viewStart = (millis.toFloat() / durationMs - viewSpan / 2f).coerceIn(0f, 1f - viewSpan)
    }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            WaveStyle.entries.forEach { option ->
                FilterChip(selected = style == option, onClick = {
                    style = option
                    prefs.edit().putString("wave_style", option.name).apply()
                }, label = { Text(option.label) }, enabled = bands || option == WaveStyle.BLUE)
            }
        }
        Canvas(
            Modifier.fillMaxWidth().height(140.dp)
                .background(Color.Black, RoundedCornerShape(6.dp))
                .pointerInput(analysis) {
                    detectTransformGestures { centroid, pan, zoom, _ ->
                        val w = size.width.toFloat().coerceAtLeast(1f)
                        val anchor = viewStart + centroid.x / w * viewSpan
                        val span = (viewSpan / zoom).coerceIn(minSpan, 1f)
                        viewSpan = span
                        viewStart = (anchor - centroid.x / w * span - pan.x / w * span).coerceIn(0f, 1f - span)
                    }
                }
                .pointerInput(analysis) {
                    detectTapGestures { offset ->
                        val fraction = viewStart + offset.x / size.width.coerceAtLeast(1) * viewSpan
                        onCursor((fraction.coerceIn(0f, 1f) * durationMs).toLong())
                    }
                }
                .semantics { contentDescription = "Forma de onda del set; toca para colocar el cursor, pellizca para ampliar" }
        ) {
            val bars = (size.width / 2f).toInt().coerceAtLeast(1)
            val firstHop = (viewStart * hops).toInt()
            val lastHop = ((viewStart + viewSpan) * hops).toInt().coerceAtMost(hops)
            val visible = (lastHop - firstHop).coerceAtLeast(1)
            val count = min(bars, visible)
            val slot = size.width / count
            val mid = size.height / 2f
            fun xOf(millis: Long) = (millis.toFloat() / durationMs - viewStart) / viewSpan * size.width
            issues.filter { it.kind == SetIssue.Kind.DROPOUT }.forEach { issue ->
                val a = xOf(issue.startMillis).coerceAtLeast(0f)
                val b = xOf(issue.endMillis).coerceAtMost(size.width)
                if (b > a) drawRect(AccentAmber.copy(alpha = 0.22f), Offset(a, 0f), Size(b - a, size.height))
            }
            for (bar in 0 until count) {
                val from = firstHop + (bar.toLong() * visible / count).toInt()
                val to = max(from + 1, firstHop + ((bar + 1).toLong() * visible / count).toInt()).coerceAtMost(hops)
                var peak = 0f
                var low = 0f
                var midBand = 0f
                var high = 0f
                var clip = false
                for (i in from until to) {
                    if (i >= peaks.size) break
                    peak = max(peak, peaks[i])
                    if (bands) {
                        low = max(low, analysis.hopLow[i])
                        midBand = max(midBand, analysis.hopMid[i])
                        high = max(high, analysis.hopHigh[i])
                    }
                    if (i < clipped.size && clipped[i]) clip = true
                }
                val position = (from + to) / 2f / hops
                val inside = position in start..end
                var factor = 1f
                if (inside && fadeIn > 0f && position < start + fadeIn) factor = (position - start) / fadeIn
                if (inside && fadeOut > 0f && position > end - fadeOut) factor = min(factor, (end - position) / fadeOut)
                factor = factor.coerceIn(0f, 1f)
                val alpha = if (inside) 1f else 0.3f
                val x = bar * slot
                val w = max(1f, slot * 0.8f)
                fun column(level: Float, color: Color) {
                    val h = max(1f, level * factor * mid * 0.95f)
                    drawRect(color.copy(alpha = alpha), Offset(x, mid - h), Size(w, h * 2f))
                }
                when (style) {
                    WaveStyle.BLUE -> {
                        // One blue, lighter where the highs are strong.
                        val bright = if (bands && peak > 0f) (high / peak).coerceIn(0f, 1f) else 0f
                        column(peak, lerp(WaveBlue, Color.White, bright * 0.6f))
                    }
                    WaveStyle.RGB -> {
                        // Red lows, green mids, blue highs, mixed by their share.
                        val sum = (low + midBand + high).coerceAtLeast(1e-6f)
                        column(peak, Color(
                            red = (low / sum * 1.6f).coerceIn(0f, 1f),
                            green = (midBand / sum * 1.6f).coerceIn(0f, 1f),
                            blue = (high / sum * 1.6f).coerceIn(0f, 1f)
                        ))
                    }
                    WaveStyle.THREE_BAND -> {
                        // Stacked: lows blue, mids amber, highs white, each at its own level.
                        val scale = if (peak > 0f) peak / max(low, max(midBand, high)).coerceAtLeast(1e-6f) else 0f
                        column(low * scale, WaveBlue)
                        column(midBand * scale, WaveAmber)
                        column(high * scale, Color.White)
                    }
                }
                if (clip) drawRect(AccentRed, Offset(x, size.height - 5f), Size(w, 5f))
            }
            cuts.forEach { cut ->
                val a = xOf(cut.startMillis).coerceAtLeast(0f)
                val b = xOf(cut.endMillis).coerceAtMost(size.width)
                if (b > a) {
                    drawRect(Color.Black.copy(alpha = 0.75f), Offset(a, 0f), Size(b - a, size.height))
                    drawLine(AccentRed, Offset(a, 0f), Offset(a, size.height), strokeWidth = 2f)
                    drawLine(AccentRed, Offset(b, 0f), Offset(b, size.height), strokeWidth = 2f)
                }
            }
            listOf(start, end).forEach { edge ->
                val x = (edge - viewStart) / viewSpan * size.width
                if (x in 0f..size.width) drawLine(AccentOrange, Offset(x, 0f), Offset(x, size.height), strokeWidth = 3f)
            }
            if (cutFromMillis >= 0) {
                val x = xOf(cutFromMillis)
                if (x in 0f..size.width) drawLine(AccentRed, Offset(x, 0f), Offset(x, size.height), strokeWidth = 3f)
            }
            if (cursorMillis >= 0) {
                val x = xOf(cursorMillis)
                if (x in 0f..size.width) drawLine(Color.White, Offset(x, 0f), Offset(x, size.height), strokeWidth = 2f)
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(formatClock((viewStart * durationMs).toLong()), style = MaterialTheme.typography.labelSmall, color = TextSecondary)
            Text(if (viewSpan < 0.999f) String.format(Locale.US, "×%.0f", 1f / viewSpan) else "pellizca para ampliar",
                style = MaterialTheme.typography.labelSmall, color = TextSecondary)
            Text(formatClock(((viewStart + viewSpan) * durationMs).toLong()), style = MaterialTheme.typography.labelSmall, color = TextSecondary)
        }
        if (issues.isEmpty()) {
            Text("Sin saturaciones ni cortes de audio detectados", style = MaterialTheme.typography.labelSmall, color = AccentGreen)
        } else {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                issues.take(30).forEach { issue ->
                    FilterChip(
                        selected = false,
                        onClick = {
                            focusOn(issue.startMillis)
                            onCursor(issue.startMillis)
                            onListen(max(0L, issue.startMillis - 2_000))
                        },
                        label = {
                            Text("${issue.kind.label} ${formatClock(issue.startMillis)}",
                                color = if (issue.kind == SetIssue.Kind.CLIPPING) AccentRed else AccentAmber)
                        }
                    )
                }
            }
            if (issues.size > 30) Text("y ${issues.size - 30} más", style = MaterialTheme.typography.labelSmall, color = TextSecondary)
        }
    }
}

private val WaveBlue = Color(0xFF1E88FF)
private val WaveAmber = Color(0xFFFFA726)

private fun lerp(a: Color, b: Color, t: Float): Color = Color(
    red = a.red + (b.red - a.red) * t,
    green = a.green + (b.green - a.green) * t,
    blue = a.blue + (b.blue - a.blue) * t
)

/**
 * A mixer-style rotary knob, -4..+4 dB: drag up or down to turn, double tap to centre.
 */
@Composable
private fun EqKnob(label: String, value: Float, enabled: Boolean, onChange: (Float) -> Unit) {
    var current by remember { mutableFloatStateOf(value) }
    // Follows outside changes (a reset) without fighting the finger's finer steps.
    LaunchedEffect(value) { if (kotlin.math.abs(value - current) > 0.3f) current = value }
    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Canvas(
            Modifier.size(64.dp)
                .pointerInput(enabled) {
                    if (!enabled) return@pointerInput
                    detectVerticalDragGestures { _, dragAmount ->
                        current = (current - dragAmount / 40f).coerceIn(-4f, 4f)
                        onChange((current * 2).roundToLong() / 2f)
                    }
                }
                .pointerInput(enabled) {
                    if (!enabled) return@pointerInput
                    detectTapGestures(onDoubleTap = { current = 0f; onChange(0f) })
                }
                .semantics { contentDescription = "$label ${String.format(Locale.US, "%+.1f", value)} dB" }
        ) {
            val radius = size.minDimension / 2f
            val center = Offset(size.width / 2f, size.height / 2f)
            val sweepTotal = 270f
            val startAngle = 135f
            // Track, then the arc from the centre (12 o'clock) to the value.
            drawArc(Color.White.copy(alpha = 0.15f), startAngle, sweepTotal, false,
                topLeft = Offset(4f, 4f), size = Size(size.width - 8f, size.height - 8f), style = Stroke(5f))
            val angleForValue = startAngle + (current + 4f) / 8f * sweepTotal
            val zero = startAngle + sweepTotal / 2f
            drawArc(AccentOrange, min(zero, angleForValue), kotlin.math.abs(angleForValue - zero), false,
                topLeft = Offset(4f, 4f), size = Size(size.width - 8f, size.height - 8f), style = Stroke(5f))
            drawCircle(Color(0xFF26282C), radius * 0.72f, center)
            drawCircle(Color.White.copy(alpha = 0.08f), radius * 0.72f, center, style = Stroke(2f))
            val radians = Math.toRadians(angleForValue.toDouble())
            val tip = Offset(center.x + (radius * 0.6f * kotlin.math.cos(radians)).toFloat(),
                center.y + (radius * 0.6f * kotlin.math.sin(radians)).toFloat())
            val inner = Offset(center.x + (radius * 0.2f * kotlin.math.cos(radians)).toFloat(),
                center.y + (radius * 0.2f * kotlin.math.sin(radians)).toFloat())
            drawLine(Color.White, inner, tip, strokeWidth = 4f, cap = StrokeCap.Round)
        }
        Text(label, style = MaterialTheme.typography.labelSmall, color = TextSecondary)
        Text(String.format(Locale.US, "%+.1f dB", current), style = MaterialTheme.typography.labelMedium,
            color = if (kotlin.math.abs(current) < 0.05f) TextSecondary else AccentOrange)
    }
}
