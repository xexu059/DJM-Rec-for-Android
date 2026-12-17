package com.audiopro.djmrec.ui

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.audiopro.djmrec.BuildConfig
import com.audiopro.djmrec.ui.theme.SurfaceDark
import com.audiopro.djmrec.ui.theme.TextSecondary
import com.audiopro.djmrec.update.AppUpdate
import com.audiopro.djmrec.update.UpdateCheckResult
import com.audiopro.djmrec.update.UpdateChecker
import com.audiopro.djmrec.update.UpdateInstaller
import kotlinx.coroutines.launch

@Composable
fun SettingsScreen(viewModel: MainViewModel, onOpenSupport: () -> Unit = {}) {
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
    var advancedOpen by rememberSaveable { mutableStateOf(false) }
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

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)) {
        GroupLabel("Audio")
        SettingsGroup {
            PreferenceSwitch("Limitador de seguridad", "Frena los picos a -1 dBFS.", limiter, viewModel::setSafetyLimiter)
            PreferenceSwitch("Pregrabación", "Añade los 15 s anteriores a pulsar Grabar. Si paras y vuelves a grabar enseguida, el archivo nuevo empieza con lo que sonó entre medias.", preRecord, viewModel::setPreRecord)
            PreferenceSwitch("Recortar silencio inicial", "El archivo empieza en el primer sonido.", trimSilence, viewModel::setTrimLeadingSilence)
            PreferenceSwitch("Confirmar al parar", "Pregunta antes de guardar el set.", confirm, viewModel::setConfirmStop)
            SilenceAutoStopPreference(autoStopMinutes, viewModel::setSilenceAutoStopMinutes)
        }
        GroupLabel("Formato y entrada")
        SettingsGroup {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) { RecordingSetupControls(viewModel) }
        }
        GroupLabel("Pantalla")
        SettingsGroup {
            PreferenceSwitch("Forma de onda", "Graves azul, medios ámbar, agudos blanco.", waveform, viewModel::setWaveformEnabled)
            PreferenceSwitch("Pantalla siempre encendida", "También mientras solo escuchas.", keepScreen, viewModel::setKeepScreenOn)
        }
        GroupLabel("App")
        SettingsGroup {
            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Versión ${BuildConfig.VERSION_NAME}", style = MaterialTheme.typography.bodyMedium)
                updateStatus?.let { status ->
                    Text(
                        status,
                        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                        style = MaterialTheme.typography.bodySmall,
                        color = if (updateError) MaterialTheme.colorScheme.error else TextSecondary
                    )
                }
                if (updateBusy) LinearProgressIndicator(Modifier.fillMaxWidth())
                availableUpdate?.let { update ->
                    Button(
                        onClick = { requestInstall(update) },
                        enabled = !updateBusy,
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                    ) { Text("Instalar ${update.version}") }
                } ?: OutlinedButton(
                    onClick = ::checkForUpdates,
                    enabled = !updateBusy,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                ) { Text(if (updateBusy) "Espera" else "Buscar actualizaciones") }
            }
        }
        Row(
            Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable { advancedOpen = !advancedOpen }.padding(top = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("AVANZADO", style = MaterialTheme.typography.labelSmall, color = TextSecondary, modifier = Modifier.weight(1f))
            Icon(if (advancedOpen) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore, null, tint = TextSecondary)
        }
        if (advancedOpen) SettingsGroup {
            PreferenceSwitch("Forma de onda suave", "Desactívalo para gastar menos batería.", smooth, viewModel::setSmoothWaveform)
            PreferenceSwitch("Diagnóstico automático", "Envía errores y estado de conexión. Sin audio ni nombres de archivo.",
                diagnostics, com.audiopro.djmrec.diagnostics.RemoteDiagnostics::setEnabled)
            Text(diagnosticsStatus, style = MaterialTheme.typography.bodySmall, color = TextSecondary,
                modifier = Modifier.padding(horizontal = 16.dp))
            TextButton(onClick = {
                context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}")))
            }, modifier = Modifier.padding(horizontal = 4.dp)) { Text("Batería y permisos en Android") }
            TextButton(onClick = onOpenSupport, modifier = Modifier.padding(horizontal = 4.dp)) { Text("Ayuda y diagnóstico") }
        }
        Spacer(Modifier.height(16.dp))
    }
}

@Composable
private fun GroupLabel(text: String) {
    Text(text.uppercase(), style = MaterialTheme.typography.labelSmall, color = TextSecondary,
        modifier = Modifier.padding(top = 12.dp, start = 4.dp))
}

/** One rounded block per group, rows separated by hairlines rather than separate cards. */
@Composable
private fun SettingsGroup(content: @Composable ColumnScope.() -> Unit) {
    Surface(shape = RoundedCornerShape(10.dp), color = SurfaceDark) {
        Column(Modifier.fillMaxWidth(), content = content)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SilenceAutoStopPreference(minutes: Int, onChange: (Int) -> Unit) {
    Surface(color = Color.Transparent) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Parar tras silencio", style = MaterialTheme.typography.titleSmall)
            Text("Guarda el set cuando acaba la música.",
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
    Surface(color = Color.Transparent) {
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
