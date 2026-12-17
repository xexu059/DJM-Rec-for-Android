package com.audiopro.djmrec.ui

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Build
import androidx.activity.result.IntentSenderRequest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.background
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AddPhotoAlternate
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.OpenInBrowser
import androidx.compose.material.icons.filled.LiveTv
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.TextButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.audiopro.djmrec.BuildConfig
import com.audiopro.djmrec.audio.RecordingState
import com.audiopro.djmrec.streaming.LivePlatform
import com.audiopro.djmrec.streaming.LiveStreamConfig
import com.audiopro.djmrec.streaming.LiveStreamQuality
import com.audiopro.djmrec.streaming.LiveStreamState
import com.audiopro.djmrec.streaming.LiveStreamStatus
import com.audiopro.djmrec.streaming.LiveVideoMode
import com.audiopro.djmrec.streaming.StreamSetupStatus
import com.audiopro.djmrec.streaming.StreamingSetupRepository
import com.audiopro.djmrec.streaming.VideoRecordingPolicy
import com.audiopro.djmrec.streaming.YouTubePrivacy
import com.audiopro.djmrec.streaming.YouTubeBroadcastStatus
import com.audiopro.djmrec.ui.theme.AccentAmber
import com.audiopro.djmrec.ui.theme.AccentGreen
import com.audiopro.djmrec.ui.theme.AccentRed
import com.audiopro.djmrec.ui.theme.DjmRecMotion
import com.audiopro.djmrec.ui.theme.rememberReducedMotion
import com.google.android.gms.auth.api.identity.AuthorizationClient
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.common.api.Scope
import com.google.android.gms.common.api.ApiException
import com.google.android.gms.common.api.CommonStatusCodes
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.coroutines.resume
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext

@Composable
fun LiveStreamScreen(viewModel: MainViewModel) {
    val context = LocalContext.current
    val recordingState by viewModel.recordingState.collectAsState()
    val liveState by viewModel.liveStreamState.collectAsState()
    val setupState by viewModel.streamSetupState.collectAsState()
    val youtubeBroadcast by viewModel.youtubeBroadcastState.collectAsState()
    var platform by rememberSaveable { mutableStateOf(LivePlatform.YOUTUBE) }
    var serverUrl by rememberSaveable { mutableStateOf(LivePlatform.YOUTUBE.defaultServerUrl) }
    var streamKey by viewModel.liveStreamKey
    var videoMode by rememberSaveable { mutableStateOf(LiveVideoMode.BACK_CAMERA) }
    var step by rememberSaveable { mutableStateOf(0) }
    var confirmEnd by remember { mutableStateOf(false) }
    var authorizing by remember { mutableStateOf(false) }
    // Stream shape follows how the phone is held when the user goes live. The encoder keeps that
    // orientation for the whole broadcast; on-screen controls rotate with the device.
    val streamPortrait = LocalConfiguration.current.orientation == Configuration.ORIENTATION_PORTRAIT
    val orientationLabel = if (streamPortrait) "Vertical (9:16)" else "Horizontal (16:9)"
    val artworkPreferences = remember(context) {
        context.getSharedPreferences("livestream", Context.MODE_PRIVATE)
    }
    var artworkUri by rememberSaveable {
        mutableStateOf(artworkPreferences.getString("custom_artwork_uri", null))
    }
    var localError by remember { mutableStateOf<String?>(null) }
    var pendingCameraConfig by remember { mutableStateOf<LiveStreamConfig?>(null) }
    var pendingInstagramStory by remember { mutableStateOf(false) }
    var showStreamWizard by rememberSaveable { mutableStateOf(false) }
    var youtubeTitle by rememberSaveable {
        mutableStateOf("Sesión DJ ${SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())}")
    }
    var youtubePrivacy by rememberSaveable { mutableStateOf(YouTubePrivacy.UNLISTED) }
    var destinationUrl by rememberSaveable { mutableStateOf<String?>(null) }
    var openedVerificationUrl by remember { mutableStateOf<String?>(null) }
    // A lossless local copy is the only safe copy of a streamed set, so it is on by default.
    var alsoRecordAudio by rememberSaveable { mutableStateOf(true) }
    var saveVideo by rememberSaveable { mutableStateOf(false) }

    fun openUrl(url: String) {
        runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
            .onFailure { localError = "No hay ningún navegador disponible" }
    }

    fun shareBroadcast(url: String) {
        val share = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, youtubeTitle)
            putExtra(Intent.EXTRA_TEXT, "Watch my DJ set live: $url")
        }
        runCatching { context.startActivity(Intent.createChooser(share, "Compartir emisión")) }
            .onFailure { localError = "No hay ninguna app para compartir" }
    }

    fun acceptYouTubeToken(token: String?) {
        authorizing = false
        if (token.isNullOrBlank()) {
            viewModel.setStreamSetupError(LivePlatform.YOUTUBE, "Google no devolvió un token de acceso")
        } else {
            viewModel.prepareYouTubeDestination(token, youtubeTitle, youtubePrivacy)
        }
    }

    val googleAuthorizationClient = remember(context) { Identity.getAuthorizationClient(context) }
    // Keeps YouTube API calls (viewer stats, broadcast finalization) working on long sets, where
    // the access token captured at connect time has already expired.
    LaunchedEffect(Unit) {
        StreamingSetupRepository.accessTokenRefresher = { silentYouTubeToken(googleAuthorizationClient) }
    }
    val googleAuthorization = rememberLauncherForActivityResult(
        ActivityResultContracts.StartIntentSenderForResult()
    ) { result ->
        try {
            acceptYouTubeToken(
                googleAuthorizationClient.getAuthorizationResultFromIntent(result.data).accessToken
            )
        } catch (error: ApiException) {
            authorizing = false
            viewModel.setStreamSetupError(
                LivePlatform.YOUTUBE,
                googleAuthorizationError(context, error)
            )
        }
    }

    fun connectYouTube() {
        val activity = context as? Activity
        if (activity == null) {
            viewModel.setStreamSetupError(LivePlatform.YOUTUBE, "La autorización de YouTube no está disponible")
            return
        }
        val request = AuthorizationRequest.builder()
            .setRequestedScopes(listOf(Scope("https://www.googleapis.com/auth/youtube.force-ssl")))
            .build()
        authorizing = true
        Identity.getAuthorizationClient(activity).authorize(request)
            .addOnSuccessListener { result ->
                if (result.hasResolution()) {
                    val pendingIntent = result.pendingIntent
                    if (pendingIntent != null) {
                        googleAuthorization.launch(IntentSenderRequest.Builder(pendingIntent.intentSender).build())
                    } else {
                        authorizing = false
                        viewModel.setStreamSetupError(LivePlatform.YOUTUBE, "Google no pudo abrir el inicio de sesión. Inténtalo de nuevo.")
                    }
                } else {
                    acceptYouTubeToken(result.accessToken)
                }
            }
            .addOnFailureListener { error ->
                authorizing = false
                viewModel.setStreamSetupError(
                    LivePlatform.YOUTUBE,
                    if (error is ApiException) googleAuthorizationError(context, error)
                    else error.localizedMessage ?: "Falló la autorización de Google"
                )
            }
    }

    val cameraPermission = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        val config = pendingCameraConfig
        val instagramStory = pendingInstagramStory
        pendingCameraConfig = null
        pendingInstagramStory = false
        if (granted && config != null) {
            viewModel.startLiveStream(config, instagramStory)
        } else if (!granted) {
            localError = "Se denegó el permiso de cámara. Elige una imagen o permite el acceso a la cámara."
        }
    }

    val artworkPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            runCatching {
                context.contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
            }
            artworkUri?.takeIf { it != uri.toString() }?.let { previous ->
                runCatching {
                    context.contentResolver.releasePersistableUriPermission(
                        Uri.parse(previous),
                        Intent.FLAG_GRANT_READ_URI_PERMISSION
                    )
                }
            }
            artworkUri = uri.toString()
            artworkPreferences.edit().putString("custom_artwork_uri", uri.toString()).apply()
            localError = null
        }
    }

    val captureReady = recordingState is RecordingState.Monitoring ||
        recordingState is RecordingState.Recording || recordingState is RecordingState.Paused

    LaunchedEffect(platform) {
        viewModel.cancelStreamSetup()
        destinationUrl = null
        openedVerificationUrl = null
    }

    LaunchedEffect(setupState.credentials) {
        val credentials = setupState.credentials ?: return@LaunchedEffect
        if (credentials.platform == platform) {
            serverUrl = credentials.serverUrl
            streamKey = credentials.streamKey
            destinationUrl = credentials.destinationUrl
            localError = null
            viewModel.consumeStreamCredentials()
            step = 1
        }
    }

    LaunchedEffect(setupState.verificationUrl) {
        val url = setupState.verificationUrl ?: return@LaunchedEffect
        if (openedVerificationUrl != url) {
            openedVerificationUrl = url
            openUrl(url)
        }
    }

    // A finished Instagram Story recording goes straight to Instagram's share screen.
    val storyVideo by viewModel.storyVideo.collectAsState()
    LaunchedEffect(storyVideo) {
        val video = storyVideo ?: return@LaunchedEffect
        viewModel.consumeStoryVideo()
        shareVideoToInstagram(context, video)
    }

    /** Opens the camera straight away: phone video, or an Instagram Story when [story]. */
    fun openCamera(story: Boolean) {
        viewModel.consumeStoryError()
        viewModel.rememberCameraTarget(story)
        val config = if (story) viewModel.instagramStoryConfig() else viewModel.localVideoConfig()
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) !=
            PackageManager.PERMISSION_GRANTED) {
            pendingCameraConfig = config
            pendingInstagramStory = story
            cameraPermission.launch(Manifest.permission.CAMERA)
        } else viewModel.startLiveStream(config, instagramStory = story)
    }

    // Tapping the Cámara tab goes straight into the camera, the way it was last used.
    val openRequest by viewModel.cameraOpenRequest.collectAsState()
    LaunchedEffect(openRequest) {
        if (!openRequest) return@LaunchedEffect
        viewModel.cameraOpenRequest.value = false
        val setRecording = recordingState is RecordingState.Recording || recordingState is RecordingState.Paused
        when {
            liveState.isActive && liveState.usesCamera -> viewModel.cameraConsoleOpen.value = true
            !liveState.isActive && !setRecording && !showStreamWizard &&
                youtubeBroadcast.status != YouTubeBroadcastStatus.INTERRUPTED -> openCamera(viewModel.lastCameraStory)
        }
    }

    if (liveState.isActive && liveState.usesCamera && viewModel.cameraConsoleOpen.value) {
        CameraLiveScreen(viewModel)
        return
    }

    LaunchedEffect(youtubeBroadcast.status) {
        if (platform == LivePlatform.YOUTUBE && youtubeBroadcast.status == YouTubeBroadcastStatus.COMPLETE) {
            streamKey = ""
            destinationUrl = null
            step = 0
        }
    }

    val localOnly = platform == LivePlatform.LOCAL
    val destinationReady = localOnly || runCatching {
        LiveStreamConfig(platform, serverUrl, streamKey, videoMode, streamPortrait).endpoint()
    }.isSuccess
    val videoWillSave = localOnly || (saveVideo && videoMode != LiveVideoMode.ARTWORK)
    val pictureReady = videoMode != LiveVideoMode.ARTWORK || !artworkUri.isNullOrBlank()
    val streamQuality by viewModel.streamQuality.collectAsState()
    val phoneVideoFps by viewModel.phoneVideoFps.collectAsState()
    val splitVideo by viewModel.splitVideo.collectAsState()
    val health by viewModel.recordingHealth.collectAsState()
    val device by viewModel.deviceState.collectAsState()

    fun goLive() {
        // 4K is for phone recording only; a stream falls back to 1440p.
        val quality = if (!localOnly && streamQuality == LiveStreamQuality.P2160) LiveStreamQuality.P1440
            else streamQuality
        // Phone video gets the saved camera setup (mode, filter, HEVC, frame rate) and always
        // opens as a preview first.
        val config = viewModel.withCameraPrefs(LiveStreamConfig(platform, serverUrl, streamKey, videoMode,
            streamPortrait, artworkUri, quality = quality, recordVideo = videoWillSave,
            alsoRecordAudio = alsoRecordAudio, splitVideo = splitVideo))
        localError = if (config.streams) runCatching { config.endpoint() }.exceptionOrNull()?.message else null
        if (localError != null) { step = 0; return }
        if (!pictureReady) { step = 1; return }
        if (videoMode != LiveVideoMode.ARTWORK && ContextCompat.checkSelfPermission(context,
                Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            pendingCameraConfig = config
            cameraPermission.launch(Manifest.permission.CAMERA)
        } else viewModel.startLiveStream(config)
    }

    // The key remains memory-only so a local encoder/camera failure can be retried.
    // Changing provider clears it; no draft key is written to preferences or saved state.
    Column(Modifier.fillMaxSize()) {
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)) {
            if (liveState.isActive) {
                LiveStatusCard(liveState, captureReady)
                Text(when {
                    liveState.localOnly && !liveState.recordingVideo -> "Cámara lista. Vuelve a la cámara y pulsa Grabar."
                    liveState.localOnly -> "El vídeo de la cámara y el audio de la mesa se están guardando en Movies/DJMRec."
                    liveState.usesCamera -> "Tu cámara y el audio de la mesa se están emitiendo."
                    else -> "Tu imagen y el audio de la mesa se están emitiendo. Puedes seguir grabando en el móvil."
                })
                if (liveState.recordingVideo) {
                    Text(if (liveState.videoSplit) "Guardando vídeo · parte ${liveState.videoSegment} · nueva parte cada ${VideoRecordingPolicy.SPLIT_MINUTES} min" else "Guardando vídeo en un solo archivo",
                        style = MaterialTheme.typography.bodyMedium, color = AccentGreen)
                }
                liveState.videoMessage?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = AccentAmber) }
                if (liveState.overheated) {
                    Text("El móvil se está calentando: fps y calidad de vídeo reducidos hasta que se enfríe.",
                        style = MaterialTheme.typography.bodySmall, color = AccentAmber)
                }
                if (liveState.recordingVideo && !liveState.localOnly) {
                    OutlinedButton(onClick = viewModel::stopVideoRecording, modifier = Modifier.fillMaxWidth()) {
                        Text("Dejar de guardar vídeo")
                    }
                }
                if (liveState.usesCamera) {
                    Button(onClick = { viewModel.cameraConsoleOpen.value = true }, modifier = Modifier.fillMaxWidth()) {
                        Text("Volver a la cámara")
                    }
                }
                youtubeBroadcast.viewerCount?.let { count ->
                    Text("${formatViewerCount(count)} viéndolo ahora",
                        style = MaterialTheme.typography.titleMedium, color = AccentGreen)
                }
                youtubeBroadcast.healthIssues.forEach { issue ->
                    Text(issue, style = MaterialTheme.typography.bodySmall, color = AccentAmber)
                }
                youtubeBroadcast.watchUrl?.let { url ->
                    OutlinedButton(onClick = { shareBroadcast(url) }) { Text("Compartir emisión") }
                }
                youtubeBroadcast.studioUrl?.let { url ->
                    OutlinedButton(onClick = { openUrl(url) }) { Text("Abrir YouTube Studio") }
                }
            } else {
                if (youtubeBroadcast.status == YouTubeBroadcastStatus.INTERRUPTED) {
                    Surface(color = AccentAmber.copy(alpha = 0.14f), shape = RoundedCornerShape(16.dp)) {
                        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("La emisión de YouTube sigue abierta", style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold)
                            Text(youtubeBroadcast.message, style = MaterialTheme.typography.bodyMedium)
                            Button(onClick = viewModel::resumeYouTubeBroadcast,
                                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                                Text("Reanudar emisión")
                            }
                            OutlinedButton(onClick = viewModel::endYouTubeBroadcast,
                                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                                Text("Terminar emisión")
                            }
                        }
                    }
                }
                CameraShortcutCard(viewModel, liveOpen = showStreamWizard,
                    onVideo = { openCamera(story = false) }, onStory = { openCamera(story = true) },
                    onLive = {
                        showStreamWizard = !showStreamWizard
                        // Phone video has its own button; the wizard is for streams only.
                        if (platform == LivePlatform.LOCAL) { platform = LivePlatform.YOUTUBE; serverUrl = LivePlatform.YOUTUBE.defaultServerUrl }
                    })
                if (showStreamWizard) {
                    Text("Comparte tu sesión", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                    Text("Elige destino e imagen y empieza. La mesa USB se prepara sola.",
                        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf("Destino", "Imagen", "Empezar").forEachIndexed { index, label ->
                            FilterChip(selected = step == index,
                                onClick = { step = index }, enabled = index == 0 || destinationReady && (index == 1 || pictureReady),
                                label = { Text("${index + 1} $label") })
                        }
                    }
                    val reducedMotion = rememberReducedMotion()
                    AnimatedContent(
                        targetState = step,
                        transitionSpec = {
                            DjmRecMotion.pageTransform(forward = targetState >= initialState, vertical = true, reduced = reducedMotion)
                        },
                        label = "wizardStep"
                    ) { currentStep ->
                    // AnimatedContent stacks its content roots at one origin; this Column restores
                    // the vertical flow between the step's fields.
                    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    when (currentStep) {
                        0 -> {
                            Text("¿Dónde vas a emitir o grabar?", style = MaterialTheme.typography.titleMedium)
                            LivePlatform.entries.filter { it != LivePlatform.LOCAL }.forEach { option ->
                                LiveChoiceButton(
                                    label = option.label,
                                    platform = option,
                                    selected = platform == option,
                                    enabled = !setupState.isBusy && !authorizing,
                                    onClick = {
                                        if (platform != option) {
                                            viewModel.abandonYouTubeSetup()
                                            platform = option; serverUrl = option.defaultServerUrl
                                            streamKey = ""; destinationUrl = null; localError = null
                                            if (option == LivePlatform.LOCAL && videoMode == LiveVideoMode.ARTWORK) {
                                                videoMode = LiveVideoMode.BACK_CAMERA
                                            }
                                        }
                                    }
                                )
                            }
                            // Field-level validation feedback: errors point at the field that caused them.
                            val keyError = localError?.takeIf { it.contains("key", ignoreCase = true) }
                            val serverError = localError?.takeIf { keyError == null }
                            when (platform) {
                                LivePlatform.YOUTUBE -> {
                                    if (destinationReady) {
                                        Text("Destino de YouTube listo", color = AccentGreen)
                                        (youtubeBroadcast.watchUrl ?: destinationUrl)?.let { url ->
                                            TextButton(onClick = { openUrl(url) }) { Text("Abrir emisión") }
                                        }
                                    } else {
                                        OutlinedTextField(
                                            value = youtubeTitle,
                                            onValueChange = { youtubeTitle = it },
                                            enabled = !setupState.isBusy && !authorizing,
                                            label = { Text("Título de la emisión") },
                                            supportingText = { Text(if (youtubeTitle.isBlank()) "Obligatorio" else "Se muestra a los espectadores en YouTube.") },
                                            singleLine = true,
                                            modifier = Modifier.fillMaxWidth()
                                        )
                                        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                            YouTubePrivacy.entries.forEach { option ->
                                                FilterChip(youtubePrivacy == option, { youtubePrivacy = option }, enabled = !setupState.isBusy && !authorizing,
                                                    label = { Text(option.label) })
                                            }
                                        }
                                    }
                                }
                                LivePlatform.MIXCLOUD -> {
                                    Text("Abre Mixcloud, inicia sesión y copia aquí tu clave de emisión. Necesitas Mixcloud Pro.")
                                    OutlinedButton(onClick = { platform.setupUrl?.let(::openUrl) }) { Text("Abrir configuración de Mixcloud") }
                                    StreamKeyField(streamKey, { streamKey = it; localError = null }, "Clave de emisión de Mixcloud", keyError != null, keyError)
                                }
                                LivePlatform.LOCAL -> {
                                    Text("No se emite nada. El vídeo de la cámara y el audio de la mesa se guardan en MP4 " +
                                        "en Movies/DJMRec. Eliges vídeo completo o en partes en el paso de imagen.")
                                }
                                LivePlatform.CUSTOM -> {
                                    Text("Copia el servidor y la clave de emisión de tu servicio de streaming.")
                                    OutlinedTextField(serverUrl, { serverUrl = it; localError = null }, label = { Text("Servidor RTMP / RTMPS") },
                                        singleLine = true, isError = serverError != null,
                                        supportingText = serverError?.let { text -> { Text(text) } },
                                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                                        modifier = Modifier.fillMaxWidth())
                                    StreamKeyField(streamKey, { streamKey = it; localError = null }, "Clave de emisión", keyError != null, keyError)
                                }
                            }
                            if (setupState.isBusy || authorizing) {
                                LinearProgressIndicator(Modifier.fillMaxWidth())
                                Text(if (authorizing) "Conectando con Google..." else setupState.message)
                            } else if (setupState.status == StreamSetupStatus.ERROR) {
                                Text(setupState.message, color = MaterialTheme.colorScheme.error)
                            }
                        }
                        1 -> {
                            Text(if (localOnly) "¿Qué cámara?" else "¿Qué verán los espectadores?", style = MaterialTheme.typography.titleMedium)
                            LiveVideoMode.entries.filter { !localOnly || it != LiveVideoMode.ARTWORK }.forEach { option ->
                                LiveChoiceButton(
                                    label = option.label,
                                    selected = videoMode == option,
                                    onClick = { videoMode = option; localError = null }
                                )
                            }
                            if (videoMode == LiveVideoMode.ARTWORK) {
                                CustomArtworkPicker(artworkUri, true, { artworkPicker.launch(arrayOf("image/*")) }, {
                                    artworkUri = null
                                    artworkPreferences.edit().remove("custom_artwork_uri").apply()
                                })
                                Text("Una imagen fija gasta menos batería que la cámara.", style = MaterialTheme.typography.bodySmall)
                            }
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                Text("Orientación: $orientationLabel")
                            }
                            Text("Según cómo sujetes el móvil al empezar. El vídeo mantiene esa forma; los controles giran con el móvil.",
                                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text(if (localOnly) "Calidad de vídeo" else "Calidad de emisión", style = MaterialTheme.typography.titleMedium)
                            (if (localOnly) LiveStreamQuality.LOCAL_PRESETS else LiveStreamQuality.PRESETS).forEach { option ->
                                LiveChoiceButton(
                                    label = option.detail,
                                    selected = streamQuality == option,
                                    onClick = { viewModel.setStreamQuality(option) }
                                )
                            }
                            LiveChoiceButton(
                                label = "Personalizada",
                                selected = !streamQuality.preset,
                                onClick = {
                                    if (streamQuality.preset) {
                                        viewModel.setStreamQuality(
                                            streamQuality.copy(id = "custom", label = "Personalizada", preset = false)
                                        )
                                    }
                                }
                            )
                            if (!streamQuality.preset) {
                                Text("Resolución", style = MaterialTheme.typography.titleSmall)
                                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    listOf(720 to 1280, 1080 to 1920, 1440 to 2560).forEach { (height, width) ->
                                        FilterChip(
                                            selected = streamQuality.height == height,
                                            onClick = { viewModel.setStreamQuality(streamQuality.copy(width = width, height = height)) },
                                            label = { Text("${height}p") }
                                        )
                                    }
                                }
                                Text("Tasa de bits: ${streamQuality.videoBitrate / 1_000_000} Mbps",
                                    style = MaterialTheme.typography.titleSmall)
                                Slider(
                                    value = (streamQuality.videoBitrate / 1_000_000).toFloat(),
                                    onValueChange = {
                                        viewModel.setStreamQuality(streamQuality.copy(videoBitrate = it.toInt() * 1_000_000))
                                    },
                                    valueRange = 5f..30f,
                                    steps = 24
                                )
                            }
                            if (localOnly && videoMode != LiveVideoMode.ARTWORK) {
                                Text("Imágenes por segundo", style = MaterialTheme.typography.titleSmall)
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    listOf(30, 60).forEach { fps ->
                                        FilterChip(
                                            selected = phoneVideoFps == fps,
                                            onClick = { viewModel.setPhoneVideoFps(fps) },
                                            label = { Text("$fps fps") }
                                        )
                                    }
                                }
                                Text("60 fps se ve más fluido; con poca luz, 30 fps da una imagen más luminosa. " +
                                    "Si la cámara no puede grabar 60 fps a esta resolución, graba a 30.",
                                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            if (videoWillSave) {
                                Text("Archivo de vídeo", style = MaterialTheme.typography.titleSmall)
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    FilterChip(selected = !splitVideo, onClick = { viewModel.setSplitVideo(false) },
                                        label = { Text("Vídeo completo") })
                                    FilterChip(selected = splitVideo, onClick = { viewModel.setSplitVideo(true) },
                                        label = { Text("En partes de ${VideoRecordingPolicy.SPLIT_MINUTES} min") })
                                }
                                Text(if (splitVideo)
                                    "Un archivo nuevo cada ${VideoRecordingPolicy.SPLIT_MINUTES} minutos. Si la app se cierra de golpe, " +
                                        "solo se pierde la parte que se estaba grabando."
                                else
                                    "Un solo archivo de principio a fin. Si la app se cierra de golpe a mitad, ese vídeo se pierde " +
                                        "(el audio del set tiene su propia recuperación).",
                                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            if (localOnly && streamQuality == LiveStreamQuality.P2160) {
                                Text("4K graba a 48 Mbps para la mejor imagen. Llena el almacenamiento rápido y calienta el móvil; " +
                                    "si tu móvil no puede grabar 4K aquí, graba en Full HD.",
                                    style = MaterialTheme.typography.bodySmall, color = AccentAmber)
                            }
                            Text("Más resolución y tasa de bits necesitan buena conexión de subida. Si la emisión va a saltos o se corta, elige 720p o baja la tasa de bits.",
                                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text("Medidores, tiempos y controles solo se ven en tu móvil. Los espectadores solo ven la cámara o la imagen.")
                        }
                        else -> {
                            Text(if (localOnly) "¿Listo para grabar?" else "¿Listo para tu público?", style = MaterialTheme.typography.titleMedium)
                            Surface(color = MaterialTheme.colorScheme.surfaceVariant, shape = RoundedCornerShape(16.dp)) {
                                Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Text(platform.label, fontWeight = FontWeight.Bold)
                                    Text("${videoMode.label} / $orientationLabel")
                                    Text(streamQuality.detail)
                                    Text(device?.productName ?: "Ninguna mesa seleccionada")
                                    Text(
                                        when {
                                            captureReady -> health.message
                                            device == null -> "Conecta una mesa USB antes de empezar."
                                            else -> "La escucha de la mesa empieza sola al empezar."
                                        },
                                        color = if (captureReady && health.level == com.audiopro.djmrec.audio.RecordingHealthLevel.GOOD) AccentGreen
                                        else MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    StreamSetupMeters(viewModel)
                                }
                            }
                            GoLiveSwitch(
                                title = "Grabar también el audio del set",
                                detail = "Guarda el audio sin pérdidas (en tu formato elegido) mientras ${if (localOnly) "grabas" else "emites"}. " +
                                    "Las emisiones van comprimidas y las plataformas pueden silenciar sesiones DJ: esta es tu copia segura.",
                                checked = alsoRecordAudio,
                                onChange = { alsoRecordAudio = it }
                            )
                            if (!localOnly && videoMode != LiveVideoMode.ARTWORK) {
                                GoLiveSwitch(
                                    title = "Guardar vídeo en el móvil",
                                    detail = "Guarda un MP4 de la cámara con el audio de la mesa a 320 kbps en Movies/DJMRec, con calidad " +
                                        "completa aunque la emisión tenga que bajar su calidad.",
                                    checked = saveVideo,
                                    onChange = { saveVideo = it }
                                )
                            }
                            if (videoWillSave) {
                                Text(VideoRecordingPolicy.storageSummary(viewModel.freeStorageBytes(),
                                    VideoRecordingPolicy.recordBitrate(streamQuality.height)),
                                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            Text("Pon música y comprueba los dos medidores antes de empezar. El micrófono del móvil nunca se usa.")
                            Text("El directo sigue siendo experimental. Revisa la vista previa del servicio al conectar.",
                                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                    }
                    }
                }
                if (liveState.status == LiveStreamStatus.ERROR) Text(liveState.message, color = MaterialTheme.colorScheme.error)
                localError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }
        }
        if (liveState.isActive || showStreamWizard) Surface(shadowElevation = 8.dp) {
            Row(Modifier.fillMaxWidth().padding(16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically) {
                if (!liveState.isActive && step > 0) TextButton(onClick = { step-- }) { Text("Atrás") }
                Button(onClick = {
                    if (liveState.isActive) confirmEnd = true
                    else when (step) {
                        0 -> if (platform == LivePlatform.YOUTUBE && !destinationReady) connectYouTube() else step = 1
                        1 -> step = 2
                        else -> goLive()
                    }
                }, enabled = liveState.isActive || when (step) {
                    0 -> !setupState.isBusy && !authorizing && (destinationReady || platform == LivePlatform.YOUTUBE && youtubeTitle.isNotBlank())
                    1 -> destinationReady && pictureReady
                    else -> destinationReady && pictureReady && device != null
                }, modifier = Modifier.weight(1f).heightIn(min = 56.dp)) {
                    Text(if (liveState.isActive) { if (liveState.localOnly) "Parar vídeo" else "Terminar emisión" } else when (step) {
                        0 -> if (platform == LivePlatform.YOUTUBE && !destinationReady) "Conectar YouTube" else "Continuar"
                        1 -> if (localOnly) "Revisar grabación" else "Revisar emisión"
                        else -> if (localOnly) "Abrir cámara" else "Emitir en ${platform.label}"
                    })
                }
            }
        }
    }
    if (confirmEnd) AlertDialog(onDismissRequest = { confirmEnd = false },
        title = { Text(if (liveState.localOnly) "¿Parar la grabación de vídeo?" else "¿Terminar el directo?") },
        text = { Text(if (liveState.localOnly) "El vídeo se guarda en Movies/DJMRec. La grabación de audio sigue."
            else "Los espectadores se desconectarán. La grabación en el móvil sigue.") },
        confirmButton = { TextButton(onClick = { confirmEnd = false; viewModel.stopLiveStream() }) {
            Text(if (liveState.localOnly) "Parar vídeo" else "Terminar emisión") } },
        dismissButton = { TextButton(onClick = { confirmEnd = false }) {
            Text(if (liveState.localOnly) "Seguir grabando" else "Seguir emitiendo") } })
}

@Composable
private fun GoLiveSwitch(title: String, detail: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleSmall)
            Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked, onChange)
    }
}

@Composable
private fun LiveChoiceButton(
    label: String,
    selected: Boolean,
    enabled: Boolean = true,
    platform: LivePlatform? = null,
    onClick: () -> Unit
) {
    OutlinedButton(
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
        colors = ButtonDefaults.outlinedButtonColors(
            containerColor = if (selected) MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)
            else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
            contentColor = if (selected) MaterialTheme.colorScheme.primary
            else MaterialTheme.colorScheme.onSurface
        ),
        border = BorderStroke(
            1.dp,
            if (selected) MaterialTheme.colorScheme.primary
            else MaterialTheme.colorScheme.outline.copy(alpha = 0.25f)
        )
    ) {
        platform?.let {
            com.audiopro.djmrec.ui.components.PlatformIcon(it,
                if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.width(10.dp))
        }
        Text(label, modifier = Modifier.weight(1f))
    }
}

@Composable
private fun StreamSetupMeters(viewModel: MainViewModel) {
    val levels by viewModel.levels.collectAsState()
    com.audiopro.djmrec.ui.components.StereoVuMeter(levels)
}

@Composable
private fun CustomArtworkPicker(
    artworkUri: String?,
    enabled: Boolean,
    onChoose: () -> Unit,
    onRemove: () -> Unit
) {
    val context = LocalContext.current
    var preview by remember { mutableStateOf<Bitmap?>(null) }
    var previewLoading by remember { mutableStateOf(false) }
    LaunchedEffect(artworkUri) {
        previewLoading = !artworkUri.isNullOrBlank()
        preview = if (artworkUri.isNullOrBlank()) null else withContext(Dispatchers.IO) {
            decodeArtworkPreview(context, artworkUri)
        }
        previewLoading = false
    }
    DisposableEffect(preview) {
        val activeBitmap = preview
        onDispose { activeBitmap?.recycle() }
    }
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f)
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            if (!artworkUri.isNullOrBlank()) {
                Surface(
                    modifier = Modifier.fillMaxWidth().aspectRatio(16f / 9f),
                    shape = RoundedCornerShape(10.dp),
                    color = Color.Black
                ) {
                    val bitmap = preview
                    if (bitmap != null) {
                        Image(
                            bitmap = bitmap.asImageBitmap(),
                            contentDescription = "Imagen elegida para la emisión",
                            contentScale = ContentScale.Fit,
                            modifier = Modifier.fillMaxSize()
                        )
                    } else if (previewLoading) {
                        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            CircularProgressIndicator(modifier = Modifier.size(24.dp), strokeWidth = 2.dp)
                        }
                    } else {
                        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            Text("Imagen no disponible. Elige otra.")
                        }
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedButton(onClick = onChoose, enabled = enabled, modifier = Modifier.weight(1f)) {
                        Icon(Icons.Filled.AddPhotoAlternate, contentDescription = null)
                        Text("Cambiar", modifier = Modifier.padding(start = 8.dp))
                    }
                    OutlinedButton(onClick = onRemove, enabled = enabled) {
                        Icon(Icons.Filled.DeleteOutline, contentDescription = null)
                        Text("Quitar", modifier = Modifier.padding(start = 8.dp))
                    }
                }
            } else {
                Text("Elige una imagen que se verá con el audio de la mesa. No hay imagen por defecto.")
                OutlinedButton(
                    onClick = onChoose,
                    enabled = enabled,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(Icons.Filled.AddPhotoAlternate, contentDescription = null)
                    Text("Elegir imagen", modifier = Modifier.padding(start = 8.dp))
                }
            }
        }
    }
}

/** Masked stream-key input with a show/hide toggle (keys are sensitive but must be checkable). */
@Composable
private fun StreamKeyField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    isError: Boolean,
    supportingText: String?
) {
    var visible by remember { mutableStateOf(false) }
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        label = { Text(label) },
        singleLine = true,
        isError = isError,
        supportingText = supportingText?.let { text -> { Text(text) } },
        visualTransformation = if (visible) VisualTransformation.None else PasswordVisualTransformation(),
        trailingIcon = {
            IconButton(onClick = { visible = !visible }) {
                Icon(
                    if (visible) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                    contentDescription = if (visible) "Ocultar clave" else "Mostrar clave"
                )
            }
        },
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Next),
        modifier = Modifier.fillMaxWidth()
    )
}

private fun decodeArtworkPreview(context: Context, artworkUri: String): Bitmap? = runCatching {
    ImageDecoder.decodeBitmap(ImageDecoder.createSource(context.contentResolver, Uri.parse(artworkUri))) {
            decoder, info, _ ->
        decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        val longestSide = maxOf(info.size.width, info.size.height)
        decoder.setTargetSampleSize((longestSide / 1_280).coerceAtLeast(1))
    }
}.getOrNull()

/** Silent token renewal for long sets: returns null when re-consent would need user action. */
private suspend fun silentYouTubeToken(client: AuthorizationClient): String? =
    suspendCancellableCoroutine { continuation ->
        val request = AuthorizationRequest.builder()
            .setRequestedScopes(listOf(Scope("https://www.googleapis.com/auth/youtube.force-ssl")))
            .build()
        client.authorize(request)
            .addOnSuccessListener { result ->
                continuation.resume(if (result.hasResolution()) null else result.accessToken)
            }
            .addOnFailureListener { continuation.resume(null) }
    }

private fun googleAuthorizationError(context: Context, error: ApiException): String {
    val unregistered = error.statusCode == CommonStatusCodes.DEVELOPER_ERROR ||
        error.message.orEmpty().contains("UNREGISTERED_ON_API_CONSOLE", ignoreCase = true)
    if (!unregistered) return error.localizedMessage ?: "Falló la autorización de Google"

    val sha1 = appSigningSha1(context).ifBlank { "unknown" }
    return "Google OAuth client missing. Register Android package ${BuildConfig.APPLICATION_ID} " +
        "with signing SHA-1 $sha1 against client ${BuildConfig.GOOGLE_OAUTH_CLIENT_ID} in " +
        "Google Cloud, then enable YouTube Data API v3."
}

@Suppress("DEPRECATION")
private fun appSigningSha1(context: Context): String = runCatching {
    val packageInfo = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
        context.packageManager.getPackageInfo(
            context.packageName,
            PackageManager.GET_SIGNING_CERTIFICATES
        )
    } else {
        context.packageManager.getPackageInfo(context.packageName, PackageManager.GET_SIGNATURES)
    }
    val signature = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
        packageInfo.signingInfo?.apkContentsSigners?.firstOrNull()
    } else {
        packageInfo.signatures?.firstOrNull()
    } ?: return@runCatching ""
    MessageDigest.getInstance("SHA-1")
        .digest(signature.toByteArray())
        .joinToString(":") { byte -> "%02X".format(byte.toInt() and 0xFF) }
}.getOrDefault("")

@Composable
private fun LiveStatusCard(liveState: LiveStreamState, captureReady: Boolean) {
    val color = when (liveState.status) {
        LiveStreamStatus.LIVE -> AccentRed
        LiveStreamStatus.PREPARING,
        LiveStreamStatus.CONNECTING,
        LiveStreamStatus.RECONNECTING -> AccentAmber
        LiveStreamStatus.ERROR -> AccentRed
        LiveStreamStatus.IDLE -> if (captureReady) AccentGreen else MaterialTheme.colorScheme.onSurfaceVariant
    }
    val message = if (liveState.status == LiveStreamStatus.IDLE && !captureReady) {
        "Conecta la mesa y espera la señal USB"
    } else liveState.message
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(22.dp),
        color = color.copy(alpha = 0.10f)
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Box(Modifier.background(color, CircleShape).padding(5.dp))
                Text(
                    if (liveState.localOnly && liveState.status == LiveStreamStatus.LIVE) "GRABANDO VÍDEO"
                    else liveState.status.name.replace('_', ' '),
                    color = color,
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold
                )
                if (liveState.status == LiveStreamStatus.PREPARING ||
                    liveState.status == LiveStreamStatus.CONNECTING ||
                    liveState.status == LiveStreamStatus.RECONNECTING) {
                    CircularProgressIndicator(modifier = Modifier.height(16.dp), strokeWidth = 2.dp, color = color)
                }
            }
            Text(message, style = MaterialTheme.typography.titleMedium)
            if (liveState.isActive) {
                Text(
                    if (liveState.audioPcmBytes == 0L) "Audio de la mesa: esperando señal"
                    else String.format(
                        Locale.US,
                        "Audio de la mesa: %.1f dBFS",
                        liveState.audioPeakDb
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = if (liveState.audioPcmBytes == 0L) AccentAmber
                    else MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            if (liveState.status == LiveStreamStatus.LIVE && !liveState.localOnly) {
                val mbps = liveState.bitrateBitsPerSecond / 1_000_000f
                Text(
                    String.format(
                        Locale.US,
                        "Subida %.2f Mbps",
                        mbps
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (liveState.usesCamera) {
                    Text(
                        "Cámara ${if (liveState.cameraOpened) "abierta" else "abriéndose"} | " +
                            "${liveState.cameraFramesCaptured} imágenes capturadas",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                if (liveState.droppedAudioFrames > 0 || liveState.droppedVideoFrames > 0) Text(
                    "Perdidos: audio ${liveState.droppedAudioFrames} | vídeo ${liveState.droppedVideoFrames}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}


/**
 * One-tap Instagram Story: records vertical (1080x1920) rear-camera video with the mixer's
 * audio; stopping it opens Instagram with the video.
 */
@Composable
private fun CameraShortcutCard(
    viewModel: MainViewModel,
    liveOpen: Boolean,
    onVideo: () -> Unit,
    onStory: () -> Unit,
    onLive: () -> Unit
) {
    val storyError by viewModel.storyError.collectAsState()
    val primary = MaterialTheme.colorScheme.primary
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        CameraTile("Vídeo local", "4K · se guarda en el móvil", Modifier.fillMaxWidth(), onVideo) {
            com.audiopro.djmrec.ui.components.LocalVideoIcon(primary, 28.dp)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            CameraTile("Instagram", "Historia vertical", Modifier.weight(1f), onStory) {
                com.audiopro.djmrec.ui.components.StoryIcon(primary, 28.dp)
            }
            CameraTile(if (liveOpen) "Directo ▴" else "Directo", "YouTube · Mixcloud · RTMP", Modifier.weight(1f), onLive) {
                com.audiopro.djmrec.ui.components.LiveIcon(primary, 28.dp)
            }
        }
        storyError?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = AccentAmber) }
    }
}

@Composable
private fun CameraTile(title: String, detail: String, modifier: Modifier, onClick: () -> Unit,
                       icon: @Composable () -> Unit) {
    Surface(modifier = modifier, shape = RoundedCornerShape(10.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)) {
        Column(Modifier.fillMaxWidth().heightIn(min = 120.dp).clickable(onClick = onClick).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)) {
            icon()
            Spacer(Modifier.height(24.dp))
            Text(title.uppercase(), style = MaterialTheme.typography.titleMedium)
            Text(detail, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/**
 * Hands a saved video to Instagram, which then asks where to post it (Story, Reels, Feed,
 * Messages). Without Instagram installed, Android's share sheet opens instead.
 */
internal fun shareVideoToInstagram(context: android.content.Context, video: Uri) {
    val send = Intent(Intent.ACTION_SEND).apply {
        type = "video/mp4"
        putExtra(Intent.EXTRA_STREAM, video)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    val openedInstagram = runCatching {
        context.startActivity(Intent(send).setPackage("com.instagram.android"))
    }.isSuccess
    if (!openedInstagram) {
        runCatching { context.startActivity(Intent.createChooser(send, "Compartir vídeo")) }
    }
}
