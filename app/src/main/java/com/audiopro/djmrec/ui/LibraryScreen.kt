package com.audiopro.djmrec.ui

import android.content.Intent
import android.database.ContentObserver
import android.media.MediaPlayer
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.audiopro.djmrec.editor.SetEditor
import com.audiopro.djmrec.storage.*
import com.audiopro.djmrec.ui.theme.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

@Composable
fun LibraryScreen(onBack: (() -> Unit)? = null, viewModel: MainViewModel? = null) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var refresh by remember { mutableIntStateOf(0) }
    var query by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var recordings by remember { mutableStateOf<List<LibraryRecording>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var selected by remember { mutableStateOf<LibraryRecording?>(null) }
    var rename by remember { mutableStateOf<LibraryRecording?>(null) }
    var renameText by remember { mutableStateOf("") }
    var delete by remember { mutableStateOf<LibraryRecording?>(null) }
    var editing by remember { mutableStateOf<LibraryRecording?>(null) }
    var exportTarget by remember { mutableStateOf<LibraryRecording?>(null) }
    val snackbarHostState = remember { SnackbarHostState() }
    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        val target = exportTarget
        if (uri != null && target != null) scope.launch {
            busy = true
            withContext(Dispatchers.IO) { runCatching { RecordingLibrary.export(context, target, uri) } }
                .onSuccess { snackbarHostState.showSnackbar("Exportado \"${target.displayName}\"") }
                .onFailure { error = it.message ?: "No se pudo exportar una copia. Revisa el espacio libre y elige otro sitio." }
            busy = false
        }
        exportTarget = null
    }
    fun share(recording: LibraryRecording) {
        runCatching { context.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply {
            type = recording.mimeType
            putExtra(Intent.EXTRA_STREAM, recording.uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            clipData = android.content.ClipData.newRawUri(recording.displayName, recording.uri)
        }, "Compartir set")) }.onFailure { error = "No hay ninguna app para compartir" }
    }
    LaunchedEffect(refresh) {
        withContext(Dispatchers.IO) { runCatching { RecordingLibrary.list(context) } }
            .onSuccess { recordings = it }.onFailure { error = it.message ?: "No se pudieron cargar las grabaciones. Revisa el permiso de almacenamiento y actualiza." }
        loading = false
    }
    fun openEditor(recording: LibraryRecording, mastering: Boolean) {
        selected = selected?.takeUnless { it.uri == recording.uri }
        SetEditor.openInMastering = mastering
        editing = recording
    }
    // "Masterizar ahora" after a set: open it in the editor as soon as it is in the list.
    val masterRequest = viewModel?.masterRequest?.collectAsState()?.value
    LaunchedEffect(masterRequest, recordings) {
        val uri = masterRequest ?: return@LaunchedEffect
        // Same MediaStore item even if the volume name in the address differs.
        val match = recordings.firstOrNull {
            it.uri == uri || (it.uri.authority == uri.authority && it.uri.lastPathSegment == uri.lastPathSegment)
        } ?: return@LaunchedEffect
        viewModel?.masterRequest?.value = null
        openEditor(match, mastering = true)
    }
    DisposableEffect(Unit) {
        val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) { refresh++ }
        }
        context.contentResolver.registerContentObserver(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, true, observer)
        onDispose { context.contentResolver.unregisterContentObserver(observer) }
    }
    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("${recordings.size} SETS  ·  ${sizeLabel(recordings.sumOf { it.size })}", color = TextSecondary,
                style = MaterialTheme.typography.labelSmall, modifier = Modifier.weight(1f))
            IconButton(onClick = { refresh++ }) { Icon(Icons.Default.Refresh, "Actualizar sets", tint = TextSecondary) }
        }
        if (recordings.size > 5 || query.isNotEmpty()) OutlinedTextField(query, { query = it },
            modifier = Modifier.fillMaxWidth(), singleLine = true, shape = RoundedCornerShape(8.dp),
            placeholder = { Text("Buscar") }, leadingIcon = { Icon(Icons.Default.Search, null, tint = TextSecondary) })
        if (busy || loading) LinearProgressIndicator(Modifier.fillMaxWidth())
        val visible = recordings.filter { it.displayName.contains(query, ignoreCase = true) }
        if (visible.isEmpty() && !loading) {
            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                Text(if (query.isBlank()) "Aún no hay sets" else "Sin resultados", color = TextSecondary,
                    style = MaterialTheme.typography.bodyMedium)
            }
        } else LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(10.dp), contentPadding = PaddingValues(bottom = 8.dp)) {
            items(visible, key = { it.uri.toString() }) { recording ->
                var menu by remember { mutableStateOf(false) }
                Surface(shape = RoundedCornerShape(10.dp), color = SurfaceDark) {
                    Row(Modifier.fillMaxWidth().clickable { selected = recording }.padding(start = 14.dp, top = 6.dp, bottom = 6.dp, end = 2.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f).padding(end = 4.dp)) {
                            Text(recording.title, maxLines = 1, overflow = TextOverflow.Ellipsis,
                                style = MaterialTheme.typography.bodyLarge)
                            Text("${recording.extension.uppercase()}  ·  ${elapsedText(recording.duration)}  ·  ${sizeLabel(recording.size)}",
                                style = MaterialTheme.typography.labelSmall, color = TextSecondary)
                        }
                        IconButton(onClick = { openEditor(recording, mastering = true) }, enabled = !busy) {
                            Icon(Icons.Default.AutoAwesome, "Masterizar ${recording.title}", tint = AccentOrange)
                        }
                        IconButton(onClick = { share(recording) }) {
                            Icon(Icons.Default.Share, "Compartir ${recording.title}", tint = TextSecondary)
                        }
                        Box {
                            IconButton(onClick = { menu = true }) {
                                Icon(Icons.Default.MoreVert, "Más acciones para ${recording.title}", tint = TextSecondary)
                            }
                            DropdownMenu(menu, { menu = false }) {
                                DropdownMenuItem(text = { Text("Recortar y fundidos") }, enabled = !busy, onClick = {
                                    menu = false
                                    openEditor(recording, mastering = false)
                                })
                                DropdownMenuItem(text = { Text("Exportar una copia") }, enabled = !busy, onClick = { menu = false; exportTarget = recording; export.launch(recording.displayName) })
                                DropdownMenuItem(text = { Text("Renombrar") }, enabled = !busy, onClick = { menu = false; rename = recording; renameText = recording.title })
                                DropdownMenuItem(text = { Text("Borrar", color = AccentRed) }, enabled = !busy, onClick = { menu = false; delete = recording })
                            }
                        }
                    }
                }
            }
        }
        selected?.let { recording -> SetPlayer(recording, onClose = { selected = null }, onError = { error = it }) }
        SnackbarHost(snackbarHostState, Modifier.fillMaxWidth())
    }
    rename?.let { recording -> AlertDialog(onDismissRequest = { if (!busy) rename = null }, title = { Text("Renombrar set") },
        text = { OutlinedTextField(renameText, { renameText = it }, label = { Text("Nombre de la grabación") }, singleLine = true) },
        confirmButton = { TextButton(enabled = !busy, onClick = {
            scope.launch {
                busy = true
                val requestedName = renameText
                selected = selected?.takeUnless { it.uri == recording.uri }
                withContext(Dispatchers.IO) { runCatching { RecordingLibrary.rename(context, recording, requestedName) } }
                    .onSuccess {
                        rename = null
                        refresh++
                        snackbarHostState.showSnackbar("Renombrado a \"$requestedName\"")
                    }
                    .onFailure { error = it.message ?: "No se pudo renombrar. Prueba con otro nombre." }
                busy = false
            }
        }) { Text("Guardar") } }, dismissButton = { TextButton(onClick = { rename = null }, enabled = !busy) { Text("Cancelar") } }) }
    delete?.let { recording -> AlertDialog(onDismissRequest = { if (!busy) delete = null }, title = { Text("¿Borrar esta grabación?") },
        text = { Text("${recording.displayName}\nPodrás deshacerlo justo después. Las grabaciones antiguas en archivo se borran para siempre.") },
        confirmButton = { TextButton(enabled = !busy, onClick = {
            val target = recording
            selected = selected?.takeUnless { it.uri == target.uri }
            scope.launch {
                busy = true
                val result = withContext(Dispatchers.IO) { runCatching { RecordingLibrary.trash(context, target) } }
                busy = false
                delete = null
                result.onSuccess { undoable ->
                    refresh++
                    if (undoable) {
                        val outcome = snackbarHostState.showSnackbar(
                            message = "Movido a la papelera", actionLabel = "Deshacer",
                            duration = SnackbarDuration.Short
                        )
                        if (outcome == SnackbarResult.ActionPerformed) {
                            withContext(Dispatchers.IO) { runCatching { RecordingLibrary.untrash(context, target) } }
                        }
                        refresh++
                    } else {
                        snackbarHostState.showSnackbar("Grabación borrada")
                    }
                }.onFailure {
                    error = "No se pudo borrar \"${target.displayName}\": ${it.message ?: "el archivo está en uso"}. Cierra otras apps que lo usen e inténtalo de nuevo."
                    refresh++
                }
            }
        }) { Text("Borrar", color = AccentRed) } }, dismissButton = { TextButton(onClick = { delete = null }, enabled = !busy) { Text("Conservar") } }) }
    editing?.let { recording ->
        SetEditorDialog(recording, onClose = { editing = null; refresh++ })
    }
    error?.let { message -> AlertDialog(onDismissRequest = { error = null }, title = { Text("No se pudo completar la acción") },
        text = { Text(message) }, confirmButton = { TextButton(onClick = { error = null }) { Text("OK") } }) }
}

@Composable
private fun SetPlayer(recording: LibraryRecording, onClose: () -> Unit, onError: (String) -> Unit) {
    val context = LocalContext.current
    val player = remember(recording.uri) { MediaPlayer() }
    var ready by remember(recording.uri) { mutableStateOf(false) }
    var playing by remember(recording.uri) { mutableStateOf(false) }
    var position by remember(recording.uri) { mutableLongStateOf(0L) }
    var duration by remember(recording.uri) { mutableLongStateOf(recording.duration) }
    DisposableEffect(player) {
        player.setOnPreparedListener { ready = true; duration = it.duration.toLong(); it.start(); playing = true }
        player.setOnCompletionListener { playing = false; position = duration }
        player.setOnErrorListener { _, _, _ -> playing = false; ready = false; onError("No se pudo reproducir esta grabación"); true }
        runCatching { player.setDataSource(context, recording.uri); player.prepareAsync() }.onFailure { onError("No se pudo abrir la grabación") }
        onDispose { player.release() }
    }
    LaunchedEffect(player, playing) { while (playing) { position = runCatching { player.currentPosition.toLong() }.getOrDefault(position); delay(200) } }
    Surface(shape = RoundedCornerShape(16.dp), color = SurfaceVariantDark) {
        Column(Modifier.padding(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(enabled = ready, onClick = { if (playing) player.pause() else player.start(); playing = !playing }) {
                    Icon(if (playing) Icons.Default.Pause else Icons.Default.PlayArrow, if (playing) "Pausar reproducción" else "Reproducir grabación")
                }
                Text(recording.title, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                IconButton(onClick = onClose) { Icon(Icons.Default.Close, "Cerrar reproductor") }
            }
            Slider(position.toFloat().coerceIn(0f, duration.coerceAtLeast(1).toFloat()),
                { position = it.toLong(); player.seekTo(it.toInt()) }, enabled = ready,
                valueRange = 0f..duration.coerceAtLeast(1).toFloat())
            Text("${elapsedText(position)} / ${elapsedText(duration)}", style = MaterialTheme.typography.labelSmall)
        }
    }
}

private fun sizeLabel(bytes: Long): String = String.format(Locale.US, "%.1f MB", bytes / 1_048_576.0)
