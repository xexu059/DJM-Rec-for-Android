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
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.LocalContext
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
import com.audiopro.djmrec.editor.EditSettings
import com.audiopro.djmrec.editor.EditorAnalysis
import com.audiopro.djmrec.editor.EditorState
import com.audiopro.djmrec.editor.MasterPreset
import com.audiopro.djmrec.editor.MasterTweaks
import com.audiopro.djmrec.editor.Mastering
import com.audiopro.djmrec.editor.SetEditor
import com.audiopro.djmrec.storage.LibraryRecording
import com.audiopro.djmrec.ui.theme.AccentBlue
import com.audiopro.djmrec.ui.theme.AccentGreen
import com.audiopro.djmrec.ui.theme.AccentOrange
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
    Dialog(onDismissRequest = { if (SetEditor.state.value !is EditorState.Exporting) close() },
        properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize(), color = BackgroundDark) {
            val state by SetEditor.state.collectAsState()
            Column(Modifier.fillMaxSize()) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = close, enabled = state !is EditorState.Exporting) {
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
    val keptMillis = (trimEnd - trimStart).roundToLong()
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
        masterTweaks = tweaks
    )
    val preview = rememberPreviewPlayer(analysis.recording)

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
            if (page == 1) EditorSection("Recortar") {
                OverviewWaveform(analysis, trimStart / duration, trimEnd / duration,
                    fadeIn / duration, fadeOut / duration)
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
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    PreviewButton("Escuchar el inicio", preview.playingFrom == PreviewFrom.START, Modifier.weight(1f)) {
                        preview.toggle(PreviewFrom.START, trimStart.roundToLong(), trimStart.roundToLong() + PREVIEW_MILLIS)
                    }
                    PreviewButton("Escuchar el final", preview.playingFrom == PreviewFrom.END, Modifier.weight(1f)) {
                        val end = trimEnd.roundToLong()
                        preview.toggle(PreviewFrom.END, max(trimStart.roundToLong(), end - PREVIEW_MILLIS), end)
                    }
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
                    val plan = remember(analysis, preset, tweaks) { Mastering.plan(analysis.spectrum, preset, tweaks) }
                    MasterEqBars(plan.eqDb)
                    Text(String.format(Locale.US, "%.0f LUFS · compresión en 3 bandas · graves en mono · límite -1 dBFS",
                        preset.targetLufs), style = MaterialTheme.typography.labelMedium, color = AccentBlue)
                    TweakSlider("Graves", bass, !exporting) { bass = it }
                    TweakSlider("Medios", mids, !exporting) { mids = it }
                    TweakSlider("Agudos", treble, !exporting) { treble = it }
                }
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
                        // Same moment of the set in both, to compare by ear.
                        AbCompare(analysis, state.uri, trimStart.roundToLong(), keptMillis)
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

@Composable
private fun PreviewButton(label: String, playing: Boolean, modifier: Modifier, onClick: () -> Unit) {
    OutlinedButton(onClick = onClick, modifier = modifier.heightIn(min = 48.dp)) {
        Icon(if (playing) Icons.Default.Stop else Icons.Default.PlayArrow, null, Modifier.size(18.dp))
        Text(if (playing) " Parar" else " $label", maxLines = 1)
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

private enum class PreviewFrom { START, END }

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

@Composable
private fun TweakSlider(label: String, value: Float, enabled: Boolean, onChange: (Float) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(label, style = MaterialTheme.typography.labelLarge, modifier = Modifier.width(64.dp))
        Slider(value = value, onValueChange = { onChange((it * 2).roundToLong() / 2f) }, valueRange = -4f..4f,
            enabled = enabled, modifier = Modifier.weight(1f))
        Text(String.format(Locale.US, "%+.1f dB", value), style = MaterialTheme.typography.labelMedium,
            modifier = Modifier.width(60.dp))
    }
}

/**
 * A/B listening after a master: one button switches between the original and the new file at
 * the same moment of the set.
 */
@Composable
private fun AbCompare(analysis: EditorAnalysis, masterUri: android.net.Uri, trimStartMillis: Long, keptMillis: Long) {
    val context = LocalContext.current
    val original = remember(analysis) { MediaPlayer() }
    val mastered = remember(masterUri) { MediaPlayer() }
    var playing by remember { mutableStateOf<Boolean?>(null) } // true = master, false = original
    var ready by remember { mutableIntStateOf(0) }
    DisposableEffect(original, mastered) {
        runCatching {
            original.setDataSource(context, analysis.recording.uri)
            original.setOnPreparedListener { ready++ }
            original.prepareAsync()
            mastered.setDataSource(context, masterUri)
            mastered.setOnPreparedListener { ready++ }
            mastered.prepareAsync()
        }
        onDispose {
            runCatching { original.release() }
            runCatching { mastered.release() }
        }
    }
    fun play(master: Boolean) {
        if (ready < 2) return
        // Position within the kept range, taken from whichever is playing.
        val position = when (playing) {
            true -> runCatching { mastered.currentPosition.toLong() }.getOrDefault(0L)
            false -> runCatching { original.currentPosition.toLong() - trimStartMillis }.getOrDefault(0L)
            null -> keptMillis / 3
        }.coerceIn(0L, max(0L, keptMillis - 1000))
        runCatching { if (original.isPlaying) original.pause() }
        runCatching { if (mastered.isPlaying) mastered.pause() }
        val player = if (master) mastered else original
        val seek = if (master) position else trimStartMillis + position
        runCatching { player.seekTo(seek, MediaPlayer.SEEK_CLOSEST); player.start() }
        playing = master
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        FilterChip(selected = playing == false, onClick = { play(false) }, enabled = ready >= 2,
            label = { Text("A · Original") })
        FilterChip(selected = playing == true, onClick = { play(true) }, enabled = ready >= 2,
            label = { Text("B · Máster") })
        if (playing != null) TextButton(onClick = {
            runCatching { if (original.isPlaying) original.pause() }
            runCatching { if (mastered.isPlaying) mastered.pause() }
            playing = null
        }) { Text("Parar") }
    }
}
