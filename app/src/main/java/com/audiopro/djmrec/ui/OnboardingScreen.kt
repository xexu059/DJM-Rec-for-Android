package com.audiopro.djmrec.ui

import android.Manifest
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BatterySaver
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.DoNotDisturbOn
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Usb
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.audiopro.djmrec.DjmRecApplication
import com.audiopro.djmrec.R
import com.audiopro.djmrec.ui.theme.AccentAmber
import com.audiopro.djmrec.ui.theme.AccentGreen
import com.audiopro.djmrec.ui.theme.DjmRecMotion
import com.audiopro.djmrec.ui.theme.rememberReducedMotion
import com.audiopro.djmrec.ui.theme.SurfaceDark
import com.audiopro.djmrec.ui.theme.SurfaceVariantDark
import com.audiopro.djmrec.ui.theme.TextPrimary
import com.audiopro.djmrec.ui.theme.TextSecondary

/**
 * First-run setup stepper. Collects every permission DJM REC needs (microphone, notifications,
 * camera), the two special-access grants that only Android Settings can give (Do Not Disturb
 * access and battery-optimisation exclusion for background capture), and finally the per-device
 * USB access prompt for the mixer.
 *
 * The stepper is hand-rolled on Material 3 to match the app's existing dark styling; each step
 * is either `required` (Continue stays disabled until granted, with "Saltar por ahora" as the escape
 * hatch) or recommended. Progress persists via MainViewModel so this screen never shows twice.
 */
private enum class OnboardingStep(
    val title: String,
    val detail: String,
    val icon: ImageVector,
    val required: Boolean,
    val actionLabel: String?
) {
    WELCOME(
        title = "Bienvenido a DJM REC",
        detail = "Graba sets con calidad de estudio directamente de tu mesa DJ por USB. " +
            "Unos pasos rápidos dan los permisos que DJM REC necesita. Puedes cambiarlos todos " +
            "después en los ajustes de Android.",
        icon = Icons.Filled.GraphicEq,
        required = false,
        actionLabel = null
    ),
    MICROPHONE(
        title = "Micrófono y acceso al audio",
        detail = "Android exige el permiso de micrófono para capturar audio de interfaces USB " +
            "y mostrar los niveles. No se graba nada hasta que pulsas Grabar, y tus grabaciones " +
            "nunca salen del móvil.",
        icon = Icons.Filled.Mic,
        required = true,
        actionLabel = "Permitir micrófono"
    ),
    NOTIFICATIONS(
        title = "Notificación de grabación",
        detail = "Una notificación fija mantiene la captura con la pantalla apagada y muestra " +
            "el estado con Guardar y cerrar. Sin ella, Android 13+ puede parar " +
            "la grabación sin avisar en un set largo.",
        icon = Icons.Filled.Notifications,
        required = true,
        actionLabel = "Permitir notificaciones"
    ),
    CAMERA(
        title = "Cámara para vídeo",
        detail = "Opcional. Solo se usa para grabar o emitir vídeo con la cámara. " +
            "La grabación de audio no cambia si lo saltas.",
        icon = Icons.Filled.Videocam,
        required = false,
        actionLabel = "Permitir cámara"
    ),
    DND(
        title = "Acceso a No molestar",
        detail = "DJM REC puede poner el móvil en No molestar mientras grabas para que los sonidos " +
            "de notificaciones no se cuelen en tu set. Android solo lo permite con un acceso especial " +
            "llamado acceso a la política de notificaciones.",
        icon = Icons.Filled.DoNotDisturbOn,
        required = false,
        actionLabel = "Abrir ajustes de No molestar"
    ),
    BACKGROUND(
        title = "Captura sin cortes en segundo plano",
        detail = "Los sets largos se graban con la pantalla apagada. Permite el uso en segundo plano (excluir de la " +
            "optimización de batería) para que Android no pare la captura a mitad.",
        icon = Icons.Filled.BatterySaver,
        required = false,
        actionLabel = "Permitir segundo plano"
    ),
    USB(
        title = "Acceso a la mesa USB",
        detail = "DJM REC lee el audio de la interfaz USB de tu mesa (dispositivos de audio USB). " +
            "Al conectar una mesa, Android pide acceso USB \u2014 elige Permitir y " +
            "marca \"usar siempre\" para que no vuelva a preguntar.",
        icon = Icons.Filled.Usb,
        required = false,
        actionLabel = "Permitir acceso USB"
    )
}

private class GrantState(
    val microphone: Boolean,
    val notifications: Boolean,
    val camera: Boolean,
    val dnd: Boolean,
    val background: Boolean
) {
    fun isGranted(step: OnboardingStep): Boolean = when (step) {
        OnboardingStep.WELCOME -> true
        OnboardingStep.MICROPHONE -> microphone
        OnboardingStep.NOTIFICATIONS -> notifications
        OnboardingStep.CAMERA -> camera
        OnboardingStep.DND -> dnd
        OnboardingStep.BACKGROUND -> background
        OnboardingStep.USB -> true // Per-device prompt; handled by its own step content.
    }
}

private fun hasRuntimePermission(context: Context, permission: String): Boolean =
    ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED

private fun currentGrants(context: Context): GrantState = GrantState(
    microphone = hasRuntimePermission(context, Manifest.permission.RECORD_AUDIO),
    notifications = Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
        hasRuntimePermission(context, Manifest.permission.POST_NOTIFICATIONS),
    camera = hasRuntimePermission(context, Manifest.permission.CAMERA),
    dnd = (context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager)
        .isNotificationPolicyAccessGranted,
    background = (context.getSystemService(Context.POWER_SERVICE) as PowerManager)
        .isIgnoringBatteryOptimizations(context.packageName)
)

@Composable
fun OnboardingScreen(onFinished: () -> Unit) {
    val context = LocalContext.current
    val steps = OnboardingStep.entries
    var stepIndex by rememberSaveable { mutableIntStateOf(0) }

    // Bumped whenever a grant may have changed (permission/settings results, activity resume),
    // so the status chips re-read the real system state instead of trusting a cached flag.
    var refreshTick by remember { mutableIntStateOf(0) }
    val grants = remember(refreshTick) { currentGrants(context) }

    // Re-check after returning from Android Settings (DND access, battery optimisation).
    DisposableEffect(context) {
        val activity = context as? ComponentActivity
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) refreshTick++
        }
        activity?.lifecycle?.addObserver(observer)
        onDispose { activity?.lifecycle?.removeObserver(observer) }
    }

    val runtimeLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { refreshTick++ }

    val settingsLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { refreshTick++ }

    val step = steps[stepIndex]
    val isLast = stepIndex == steps.lastIndex
    val stepGranted = grants.isGranted(step)

    Column(
        Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .padding(24.dp)
    ) {
        StepHeader(stepIndex = stepIndex, stepCount = steps.size)

        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState()),
            contentAlignment = Alignment.Center
        ) {
            val reducedMotion = rememberReducedMotion()
            AnimatedContent(
                targetState = stepIndex,
                transitionSpec = {
                    DjmRecMotion.pageTransform(forward = targetState >= initialState, vertical = true, reduced = reducedMotion)
                },
                label = "onboardingStep",
                modifier = Modifier.fillMaxWidth()
            ) { index ->
            // Shadow the outer locals so the outgoing copy fades its own step content.
            val step = steps[index]
            val stepGranted = grants.isGranted(step)
            val isLast = index == steps.lastIndex
            Column(
                Modifier.fillMaxWidth().padding(vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                Surface(shape = RoundedCornerShape(20.dp), tonalElevation = 1.dp) {
                    Column(
                        Modifier.fillMaxWidth().padding(24.dp),
                        verticalArrangement = Arrangement.spacedBy(16.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Surface(
                            shape = CircleShape,
                            color = SurfaceVariantDark,
                            modifier = Modifier.size(72.dp)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = step.icon,
                                    contentDescription = null,
                                    tint = AccentGreen,
                                    modifier = Modifier.size(36.dp)
                                )
                            }
                        }
                        Text(
                            text = step.title,
                            style = MaterialTheme.typography.headlineSmall,
                            color = TextPrimary,
                            textAlign = TextAlign.Center
                        )
                        Text(
                            text = step.detail,
                            style = MaterialTheme.typography.bodyMedium,
                            color = TextSecondary,
                            textAlign = TextAlign.Center
                        )
                        if (step == OnboardingStep.NOTIFICATIONS && Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
                            Text(
                                text = "En esta versión de Android las notificaciones no necesitan permiso.",
                                style = MaterialTheme.typography.bodySmall,
                                color = TextSecondary,
                                textAlign = TextAlign.Center
                            )
                        }

                        GrantStatusChip(granted = stepGranted, step = step)

                        when (step) {
                            OnboardingStep.MICROPHONE,
                            OnboardingStep.NOTIFICATIONS,
                            OnboardingStep.CAMERA -> {
                                val permission = when (step) {
                                    OnboardingStep.MICROPHONE -> Manifest.permission.RECORD_AUDIO
                                    OnboardingStep.NOTIFICATIONS -> Manifest.permission.POST_NOTIFICATIONS
                                    else -> Manifest.permission.CAMERA
                                }
                                if (!stepGranted && step.actionLabel != null) {
                                    OutlinedButton(
                                        onClick = { runtimeLauncher.launch(arrayOf(permission)) },
                                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                                    ) { Text(step.actionLabel) }
                                }
                            }

                            OnboardingStep.DND -> {
                                if (!stepGranted) OutlinedButton(
                                    onClick = {
                                        settingsLauncher.launch(
                                            Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS)
                                        )
                                    },
                                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                                ) { Text(step.actionLabel ?: "Abrir ajustes") }
                            }

                            OnboardingStep.BACKGROUND -> {
                                if (!stepGranted) OutlinedButton(
                                    onClick = {
                                        val request = Intent(
                                            Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                                            Uri.parse("package:${context.packageName}")
                                        )
                                        runCatching { settingsLauncher.launch(request) }
                                            .onFailure {
                                                settingsLauncher.launch(
                                                    Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
                                                )
                                            }
                                    },
                                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                                ) { Text(step.actionLabel ?: "Permitir segundo plano") }
                            }

                            OnboardingStep.USB -> UsbAccessContent()

                            OnboardingStep.WELCOME -> Unit
                        }
                    }
                }

                if (isLast) PendingSummary(grants = grants)
            }
            }
        }

        Row(
            Modifier.fillMaxWidth().padding(top = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (stepIndex > 0) {
                TextButton(onClick = { stepIndex-- }) { Text("Atrás") }
            } else {
                Spacer(Modifier.width(8.dp))
            }
            Spacer(Modifier.weight(1f))
            if (!stepGranted && step != OnboardingStep.USB && step != OnboardingStep.WELCOME) {
                TextButton(onClick = { stepIndex++ }) { Text("Saltar por ahora") }
            }
            Button(
                onClick = {
                    if (isLast) onFinished() else stepIndex++
                },
                enabled = stepGranted || !step.required,
                modifier = Modifier.heightIn(min = 48.dp)
            ) { Text(if (isLast) "Empezar a usar DJM REC" else "Continuar") }
        }
    }
}

@Composable
private fun StepHeader(stepIndex: Int, stepCount: Int) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            text = "CONFIGURACIÓN DE DJM REC",
            style = MaterialTheme.typography.labelSmall,
            color = TextSecondary
        )
        Text(
            text = "Paso ${stepIndex + 1} de $stepCount",
            style = MaterialTheme.typography.labelSmall,
            color = AccentGreen,
            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }
        )
        LinearProgressIndicator(
            progress = { (stepIndex + 1) / stepCount.toFloat() },
            modifier = Modifier.fillMaxWidth(),
            color = AccentGreen,
            trackColor = SurfaceVariantDark
        )
    }
}

@Composable
private fun GrantStatusChip(granted: Boolean, step: OnboardingStep) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Icon(
            imageVector = if (granted) Icons.Filled.CheckCircle else Icons.Filled.WarningAmber,
            contentDescription = null,
            tint = if (granted) AccentGreen else AccentAmber,
            modifier = Modifier.size(18.dp)
        )
        Text(
            text = when {
                granted -> "Concedido"
                step == OnboardingStep.NOTIFICATIONS && Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU -> "No necesario"
                step.required -> "Necesario \u2014 concédelo o sáltalo para continuar"
                else -> "Recomendado"
            },
            style = MaterialTheme.typography.bodySmall,
            color = if (granted) AccentGreen else AccentAmber,
            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }
        )
    }
}

/**
 * USB access is per-device (Android shows its own prompt), so this step reports live device
 * state from [com.audiopro.djmrec.usb.UsbAudioManager] and triggers its permission/scan flow
 * instead of a single runtime grant.
 */
@Composable
private fun UsbAccessContent() {
    val context = LocalContext.current
    val usbAudioManager = (context.applicationContext as DjmRecApplication).usbAudioManager
    val inputs by usbAudioManager.inputs.collectAsState()
    val notice by usbAudioManager.connectionNotice.collectAsState()

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Image(
            painter = painterResource(R.drawable.a9_usb),
            contentDescription = "Esquema del panel de la Pioneer DJM-A9: el puerto USB-B está arriba " +
                "a la izquierda. Los puertos MULTI I/O de arriba a la derecha están tachados y no sirven " +
                "para grabar.",
            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp))
        )
        Text(
            text = "Conecta el cable USB al puerto USB-B de ARRIBA A LA IZQUIERDA de tu mesa " +
                "(o al puerto USB de la parte trasera).",
            style = MaterialTheme.typography.bodyMedium,
            color = TextPrimary
        )
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                imageVector = Icons.Filled.WarningAmber,
                contentDescription = null,
                tint = AccentAmber,
                modifier = Modifier.size(18.dp)
            )
            Spacer(Modifier.width(8.dp))
            Text(
                text = "NO uses el puerto MULTI I/O de arriba a la derecha \u2014 esos puertos S/PDIF ópticos " +
                    "y coaxiales no llevan la mezcla de audio USB.",
                style = MaterialTheme.typography.bodySmall,
                color = AccentAmber
            )
        }
        if (inputs.isEmpty()) {
            Text(
                text = "Ahora no hay ningún dispositivo USB conectado. Conecta la mesa con un cable de datos " +
                    "(no uno solo de carga) \u2014 Android pedirá acceso USB cuando aparezca.",
                style = MaterialTheme.typography.bodySmall,
                color = TextSecondary
            )
        } else {
            inputs.forEach { input ->
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = if (input.hasPermission) Icons.Filled.CheckCircle else Icons.Filled.WarningAmber,
                        contentDescription = null,
                        tint = if (input.hasPermission) AccentGreen else AccentAmber,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(8.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            text = input.label,
                            style = MaterialTheme.typography.bodyMedium,
                            color = TextPrimary
                        )
                        Text(
                            text = when {
                                input.hasPermission -> "Acceso USB permitido"
                                input.captureCandidate -> "Esperando acceso USB"
                                else -> "Conectado, pero no ofrece entrada de audio"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = TextSecondary
                        )
                    }
                }
            }
        }
        notice?.let {
            Text(text = it, style = MaterialTheme.typography.bodySmall, color = TextSecondary)
        }
        val needsPrompt = inputs.any { !it.hasPermission }
        OutlinedButton(
            onClick = { usbAudioManager.scanForConnectedMixer("onboarding-usb-step") },
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
        ) { Text(if (needsPrompt) "Permitir acceso USB" else "Buscar mesa") }
    }
}

/** Compact reminder of still-missing grants, shown on the final step. */
@Composable
private fun PendingSummary(grants: GrantState) {
    val pending = buildList {
        if (!grants.microphone) add("Micrófono")
        if (!grants.notifications) add("Notificaciones")
        if (!grants.dnd) add("Acceso a No molestar")
        if (!grants.background) add("Segundo plano")
    }
    if (pending.isEmpty()) return
    Surface(shape = RoundedCornerShape(20.dp), color = SurfaceDark) {
        Row(
            Modifier.fillMaxWidth().padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Icon(
                imageVector = Icons.Filled.WarningAmber,
                contentDescription = null,
                tint = AccentAmber,
                modifier = Modifier.size(18.dp)
            )
            Column(Modifier.weight(1f)) {
                Text(
                    text = "Aún sin conceder",
                    style = MaterialTheme.typography.titleSmall,
                    color = TextPrimary
                )
                Text(
                    text = pending.joinToString(" \u00b7 ") +
                        ". Concédelos después en los ajustes de Android para que todo funcione.",
                    style = MaterialTheme.typography.bodySmall,
                    color = TextSecondary
                )
            }
        }
    }
}
