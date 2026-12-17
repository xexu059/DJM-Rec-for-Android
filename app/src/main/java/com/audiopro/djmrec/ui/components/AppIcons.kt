package com.audiopro.djmrec.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Cloud
import androidx.compose.material.icons.outlined.Dns
import androidx.compose.material.icons.outlined.PlayCircle
import androidx.compose.material.icons.outlined.Sensors
import androidx.compose.material.icons.outlined.Smartphone
import androidx.compose.material.icons.outlined.Videocam
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.audiopro.djmrec.streaming.LivePlatform

/** The app's own icons for where a video goes. Generic marks, not the services' logos. */

@Composable
fun LocalVideoIcon(tint: Color, size: Dp = 24.dp) {
    Icon(Icons.Outlined.Videocam, contentDescription = null, tint = tint, modifier = Modifier.size(size))
}

@Composable
fun LiveIcon(tint: Color, size: Dp = 24.dp) {
    Icon(Icons.Outlined.Sensors, contentDescription = null, tint = tint, modifier = Modifier.size(size))
}

/** A story: a ring split into segments (one per clip) around a play mark. */
@Composable
fun StoryIcon(tint: Color, size: Dp = 24.dp) {
    Canvas(Modifier.size(size)) {
        val stroke = this.size.minDimension * 0.08f
        val inset = stroke
        val segments = 6
        val gap = 14f
        val sweep = 360f / segments - gap
        for (i in 0 until segments) {
            drawArc(
                color = tint,
                startAngle = -90f + gap / 2 + i * (360f / segments),
                sweepAngle = sweep,
                useCenter = false,
                topLeft = Offset(inset, inset),
                size = Size(this.size.width - inset * 2, this.size.height - inset * 2),
                style = Stroke(width = stroke, cap = StrokeCap.Round)
            )
        }
        val w = this.size.width
        val h = this.size.height
        val play = Path().apply {
            moveTo(w * 0.42f, h * 0.34f)
            lineTo(w * 0.68f, h * 0.5f)
            lineTo(w * 0.42f, h * 0.66f)
            close()
        }
        drawPath(play, tint)
    }
}

@Composable
fun PlatformIcon(platform: LivePlatform, tint: Color, size: Dp = 22.dp) {
    val icon = when (platform) {
        LivePlatform.YOUTUBE -> Icons.Outlined.PlayCircle
        LivePlatform.MIXCLOUD -> Icons.Outlined.Cloud
        LivePlatform.CUSTOM -> Icons.Outlined.Dns
        LivePlatform.LOCAL -> Icons.Outlined.Smartphone
    }
    Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(size))
}
