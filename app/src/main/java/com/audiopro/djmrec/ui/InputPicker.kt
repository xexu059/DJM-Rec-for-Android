package com.audiopro.djmrec.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Usb
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.audiopro.djmrec.audio.RecordingState

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun InputPicker(viewModel: MainViewModel, onDismiss: () -> Unit) {
    val inputs by viewModel.usbInputs.collectAsState()
    val device by viewModel.deviceState.collectAsState()
    val notice by viewModel.connectionNotice.collectAsState()
    val state by viewModel.recordingState.collectAsState()
    val saving by viewModel.saving.collectAsState()
    val live by viewModel.liveStreamState.collectAsState()
    val locked = saving || live.isActive || state is RecordingState.Recording ||
        state is RecordingState.Paused || state is RecordingState.Preparing
    LaunchedEffect(Unit) { viewModel.rescanUsbDevices() }
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        LazyColumn(Modifier.fillMaxWidth(), contentPadding = PaddingValues(20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Entradas de audio", Modifier.weight(1f), style = MaterialTheme.typography.headlineSmall)
                    IconButton(onClick = viewModel::refreshInputs) { Icon(Icons.Default.Refresh, "Buscar dispositivos USB") }
                }
                Text(if (locked) "La entrada queda bloqueada mientras se graba, conecta o emite."
                    else "Elige tu mesa o interfaz de audio. Puede que se pida permiso USB.",
                    style = MaterialTheme.typography.bodyMedium)
            }
            notice?.let { message -> item { Text(message, color = MaterialTheme.colorScheme.onSurfaceVariant) } }
            if (inputs.isEmpty()) item {
                Text("No se detectan dispositivos USB. Conecta el puerto de audio PC/Mac con un cable de datos y activa USB OTG si tu móvil lo necesita.")
            }
            items(inputs, key = { it.deviceName }) { input ->
                val selected = input.deviceName == device?.deviceName
                Surface(shape = RoundedCornerShape(16.dp), tonalElevation = if (selected) 4.dp else 1.dp) {
                    Row(Modifier.fillMaxWidth().clickable(enabled = !locked && input.captureCandidate && !selected) {
                        viewModel.selectInput(input.deviceName)
                        onDismiss()
                    }.padding(16.dp), verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Icon(if (selected) Icons.Default.CheckCircle else Icons.Default.Usb, null)
                        Column(Modifier.weight(1f)) {
                            Text(input.label, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            Text(when {
                                selected -> device!!.profileDescription
                                !input.captureCandidate -> "No anuncia entrada de audio USB"
                                !input.hasPermission -> "Toca para permitir el acceso USB"
                                else -> "Toca para revisar la entrada de audio"
                            }, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
            device?.let { input -> item {
                Text(input.profileDescription, style = MaterialTheme.typography.titleSmall)
                Text(input.allInOneProfile?.setupHint ?: "Comprueba los dos medidores y escucha una prueba corta antes de un set completo. La detección automática no reconoce formatos propietarios sin documentar.",
                    style = MaterialTheme.typography.bodySmall)
            } }
            item { Button(onClick = onDismiss, modifier = Modifier.fillMaxWidth()) { Text("Hecho") } }
        }
    }
}
