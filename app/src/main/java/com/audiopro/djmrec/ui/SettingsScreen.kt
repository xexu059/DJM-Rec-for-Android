package com.audiopro.djmrec.ui

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Coffee
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.audiopro.djmrec.BuildConfig
import com.audiopro.djmrec.ui.theme.TextSecondary
import com.audiopro.djmrec.update.AppUpdate
import com.audiopro.djmrec.update.UpdateCheckResult
import com.audiopro.djmrec.update.UpdateChecker
import com.audiopro.djmrec.update.UpdateInstaller
import kotlinx.coroutines.launch

@Composable
fun SettingsScreen(viewModel: MainViewModel) {
    val waveform by viewModel.waveformEnabled.collectAsState()
    val smooth by viewModel.smoothWaveform.collectAsState()
    val keepScreen by viewModel.keepScreenOn.collectAsState()
    val confirm by viewModel.confirmStop.collectAsState()
    val trimSilence by viewModel.trimLeadingSilence.collectAsState()
    val limiter by viewModel.safetyLimiter.collectAsState()
    val preRecord by viewModel.preRecord.collectAsState()
    val autoStopMinutes by viewModel.silenceAutoStopMinutes.collectAsState()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val diagnostics by com.audiopro.djmrec.diagnostics.RemoteDiagnostics.enabled.collectAsState()
    val diagnosticsStatus by com.audiopro.djmrec.diagnostics.RemoteDiagnostics.status.collectAsState()
    var availableUpdate by remember { mutableStateOf<AppUpdate?>(null) }
    var pendingPermissionUpdate by remember { mutableStateOf<AppUpdate?>(null) }
    var installRequest by remember { mutableStateOf<AppUpdate?>(null) }
    var updateBusy by remember { mutableStateOf(false) }
    var updateStatus by remember { mutableStateOf<String?>(null) }
    var updateError by remember { mutableStateOf(false) }
    val unknownSourcesPermission = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) {
        val update = pendingPermissionUpdate
        pendingPermissionUpdate = null
        if (update != null && context.packageManager.canRequestPackageInstalls()) {
            installRequest = update
        } else if (update != null) {
            updateError = true
            updateStatus = "No se concedió el permiso de instalación."
        }
    }

    LaunchedEffect(installRequest?.tag) {
        val update = installRequest ?: return@LaunchedEffect
        updateBusy = true
        updateError = false
        updateStatus = "Descargando DJM REC ${update.version}..."
        runCatching { UpdateInstaller.download(context.applicationContext, update) }
            .onSuccess { apk ->
                updateStatus = "Descarga verificada. Abriendo el instalador de Android..."
                runCatching { UpdateInstaller.install(context, apk) }
                    .onFailure { error ->
                        updateError = true
                        updateStatus = error.message ?: "No se pudo abrir el instalador de Android"
                    }
            }
            .onFailure { error ->
                updateError = true
                updateStatus = error.message ?: "Falló la descarga de la actualización"
            }
        updateBusy = false
        installRequest = null
    }

    fun checkForUpdates() {
        scope.launch {
            updateBusy = true
            updateError = false
            updateStatus = "Buscando actualizaciones en GitHub..."
            when (val result = UpdateChecker.checkNow(context.applicationContext)) {
                is UpdateCheckResult.Available -> {
                    availableUpdate = result.update
                    updateStatus = "DJM REC ${result.update.version} está disponible."
                }
                UpdateCheckResult.Current -> {
                    availableUpdate = null
                    updateStatus = "DJM REC está actualizada."
                }
                is UpdateCheckResult.Failed -> {
                    updateError = true
                    updateStatus = result.message
                }
            }
            updateBusy = false
        }
    }

    fun requestInstall(update: AppUpdate) {
        if (context.packageManager.canRequestPackageInstalls()) {
            installRequest = update
        } else {
            pendingPermissionUpdate = update
            updateStatus = "Permite que DJM REC instale actualizaciones y vuelve aquí."
            unknownSourcesPermission.launch(
                Intent(
                    Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    Uri.parse("package:${context.packageName}")
                )
            )
        }
    }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Text("Captura", style = MaterialTheme.typography.titleLarge)
        Text("La escucha se activa sola al conectar el USB y dar permiso. Solo se graba cuando pulsas Grabar.", color = TextSecondary)
        PreferenceSwitch("Limitador de seguridad", "Frena los picos a -1 dBFS en vez de saturar, así una mezcla fuerte o +12 dB de ganancia suenan limpios en la grabación y en el directo.", limiter, viewModel::setSafetyLimiter)
        PreferenceSwitch("Pregrabación", "Guarda los últimos 15 segundos con la mesa conectada, así aunque pulses Grabar tarde se guarda el inicio de la mezcla.", preRecord, viewModel::setPreRecord)
        SilenceAutoStopPreference(autoStopMinutes, viewModel::setSilenceAutoStopMinutes)
        PreferenceSwitch("Recortar silencio inicial", "Empieza el archivo en el primer sonido, con medio segundo antes. Quita los segundos en silencio antes de que llegue el audio. Se aplica a la siguiente grabación.", trimSilence, viewModel::setTrimLeadingSilence)
        PreferenceSwitch("Confirmar al parar", "Pregunta antes de parar desde la grabadora. Guardar y cerrar en la notificación actúa al momento.", confirm, viewModel::setConfirmStop)
        Surface(shape = RoundedCornerShape(20.dp), tonalElevation = 1.dp) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) { RecordingSetupControls(viewModel) }
        }
        Text("Diagnóstico y privacidad", style = MaterialTheme.typography.titleLarge)
        PreferenceSwitch("Automatic diagnostics", "Send bounded mixer connection and recording-health events to Firebase Analytics, plus non-fatal errors and crashes to Crashlytics. No recorded audio or filenames. Enabled by default in production builds.",
            diagnostics, com.audiopro.djmrec.diagnostics.RemoteDiagnostics::setEnabled)
        Text(diagnosticsStatus, style = MaterialTheme.typography.bodySmall, color = TextSecondary)
        Text("Pantalla", style = MaterialTheme.typography.titleLarge)
        PreferenceSwitch("Forma de onda en directo", "Bandas al estilo CDJ: azul = graves, ámbar = medios, blanco = agudos.", waveform, viewModel::setWaveformEnabled)
        PreferenceSwitch("Forma de onda suave", "Se desplaza a la frecuencia de la pantalla. Desactívalo para gastar menos gráficos.", smooth, viewModel::setSmoothWaveform)
        PreferenceSwitch("Mantener la pantalla encendida", "Al grabar el móvil nunca se duerme; esto además deja la pantalla encendida mientras escuchas. La captura sigue si la pantalla se bloquea.", keepScreen, viewModel::setKeepScreenOn)
        Text("Grabación en segundo plano", style = MaterialTheme.typography.titleLarge)
        Text("Deja activada la notificación fija. Permite el uso de batería en segundo plano en los ajustes de Android para sets largos. Forzar detención, reiniciar o desconectar el USB terminan la captura.", color = TextSecondary)
        OutlinedButton(onClick = {
            context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}")))
        }, modifier = Modifier.fillMaxWidth()) { Text("Ajustes de la app en Android") }
        Text("Actualizaciones", style = MaterialTheme.typography.titleLarge)
        Surface(shape = RoundedCornerShape(20.dp), tonalElevation = 1.dp) {
            Column(Modifier.fillMaxWidth().padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("DJM REC", style = MaterialTheme.typography.titleMedium)
                Text(
                    "Versión instalada ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})",
                    style = MaterialTheme.typography.bodyMedium,
                    color = TextSecondary
                )
                updateStatus?.let { status ->
                    Text(
                        status,
                        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                        style = MaterialTheme.typography.bodySmall,
                        color = if (updateError) MaterialTheme.colorScheme.error else TextSecondary
                    )
                }
                if (updateBusy) LinearProgressIndicator(Modifier.fillMaxWidth())
                OutlinedButton(
                    onClick = ::checkForUpdates,
                    enabled = !updateBusy,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                ) { Text(if (updateBusy) "Espera" else "Buscar actualizaciones") }
                availableUpdate?.let { update ->
                    Button(
                        onClick = { requestInstall(update) },
                        enabled = !updateBusy,
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                    ) { Text("Descargar e instalar ${update.version}") }
                    Text(
                        "La descarga se verifica antes de que Android pida confirmar la instalación.",
                        style = MaterialTheme.typography.bodySmall,
                        color = TextSecondary
                    )
                }
            }
        }
        Text("Apoya DJM REC", style = MaterialTheme.typography.titleLarge)
        Surface(shape = RoundedCornerShape(20.dp), tonalElevation = 1.dp) {
            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    "DJM REC es gratis y está hecha para DJs. Si te salvó un set, puedes invitar a un café al autor.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = TextSecondary
                )
                OutlinedButton(
                    onClick = {
                        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://buymeacoffee.com/p2gr")))
                    },
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                ) {
                    Icon(Icons.Filled.Coffee, contentDescription = null)
                    Spacer(Modifier.width(8.dp))
                    Text("Invítale a un café")
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SilenceAutoStopPreference(minutes: Int, onChange: (Int) -> Unit) {
    Surface(shape = RoundedCornerShape(20.dp), tonalElevation = 1.dp) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Parada automática tras silencio", style = MaterialTheme.typography.titleSmall)
            Text("Guarda y para una grabación que siga en marcha cuando acaba la música, por ejemplo al final de la noche. El directo sigue.",
                style = MaterialTheme.typography.bodySmall, color = TextSecondary)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(0, 5, 10, 20, 30).forEach { option ->
                    FilterChip(
                        selected = minutes == option,
                        onClick = { onChange(option) },
                        label = { Text(if (option == 0) "No" else "$option min") }
                    )
                }
            }
        }
    }
}

@Composable
private fun PreferenceSwitch(title: String, detail: String, value: Boolean, onChange: (Boolean) -> Unit) {
    Surface(shape = RoundedCornerShape(20.dp), tonalElevation = 1.dp) {
        Row(Modifier.fillMaxWidth().toggleable(value = value, role = Role.Switch, onValueChange = onChange).padding(16.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleSmall)
                Text(detail, style = MaterialTheme.typography.bodySmall, color = TextSecondary)
            }
            Switch(value, null)
        }
    }
}
