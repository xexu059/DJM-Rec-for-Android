package com.audiopro.djmrec.streaming

import android.content.Context
import android.opengl.GLES20
import android.opengl.Matrix
import com.pedro.encoder.input.gl.render.BaseRenderOffScreen
import com.pedro.encoder.input.gl.render.filters.BaseFilterRender
import com.pedro.encoder.utils.gl.GlUtil
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Looks baked into the recorded video (and shown in the preview). One colour-grade pass per
 * frame, cheap enough for 4K: exposure, contrast, black level, temperature, tint, saturation and
 * vignette.
 */
enum class CameraFilter(
    val label: String,
    val exposureEv: Float = 0f,
    val contrast: Float = 1f,
    val blacks: Float = 0f,
    val temperature: Float = 0f,
    val tint: Float = 0f,
    val saturation: Float = 1f,
    val vignette: Float = 0f
) {
    NATURAL("Natural"),
    CLUB("Club", exposureEv = -0.15f, contrast = 1.22f, blacks = -0.06f, saturation = 1.15f, vignette = 0.3f),
    NEON("Neón", contrast = 1.15f, blacks = -0.04f, temperature = -0.2f, tint = 0.15f, saturation = 1.35f, vignette = 0.25f),
    COLD_NIGHT("Noche fría", contrast = 1.1f, blacks = -0.03f, temperature = -0.6f, saturation = 1.1f, vignette = 0.2f),
    WARM("Cálido", contrast = 1.08f, temperature = 0.45f, saturation = 1.05f, vignette = 0.15f),
    MONO("B/N", contrast = 1.3f, blacks = -0.05f, saturation = 0f, vignette = 0.3f),
    FLAT("Plano", contrast = 0.82f, blacks = 0.04f, saturation = 0.9f);

    companion object {
        fun fromName(name: String?): CameraFilter = entries.firstOrNull { it.name == name } ?: NATURAL
    }
}

/**
 * How the camera sets itself up when it opens.
 * - [NORMAL]: everything automatic.
 * - [CLUB_QUICK]: automatic but steady for clubs: fixed frame rate, exposure -1.5 EV so the room
 *   goes black and the lights stand out, tap the booth to lock focus and exposure.
 * - [CLUB_PRO]: full manual: shutter at twice the frame rate (1/50 at 25 fps, 1/100 at 50 fps),
 *   low ISO, fixed white balance around 3800 K.
 */
enum class ShootingMode(val label: String) {
    NORMAL("Normal"),
    CLUB_QUICK("Discoteca"),
    CLUB_PRO("Discoteca Pro"),
    /** Everything by hand: shutter, ISO, white balance in Kelvin, focus distance, zoom. */
    PRO("Profesional");

    companion object {
        fun fromName(name: String?): ShootingMode = entries.firstOrNull { it.name == name } ?: NORMAL
    }
}

/** What the camera is really doing, refreshed once a second for the on-screen readout. */
data class CameraHud(
    val iso: Int = 0,
    val exposureTimeNs: Long = 0L,
    val fps: Int = 0
)

/** RootEncoder filter running [CameraFilter] as a single fragment shader pass. */
class ColorGradeFilterRender(private val look: CameraFilter) : BaseFilterRender() {
    private val vertexData = floatArrayOf(
        // X, Y, Z, U, V
        -1f, -1f, 0f, 0f, 0f,
        1f, -1f, 0f, 1f, 0f,
        -1f, 1f, 0f, 0f, 1f,
        1f, 1f, 0f, 1f, 1f
    )
    private var program = -1
    private var aPositionHandle = -1
    private var aTextureHandle = -1
    private var uMVPMatrixHandle = -1
    private var uSTMatrixHandle = -1
    private var uSamplerHandle = -1
    private var uExposureHandle = -1
    private var uContrastHandle = -1
    private var uBlacksHandle = -1
    private var uTemperatureHandle = -1
    private var uTintHandle = -1
    private var uSaturationHandle = -1
    private var uVignetteHandle = -1

    init {
        squareVertex = ByteBuffer.allocateDirect(vertexData.size * BaseRenderOffScreen.FLOAT_SIZE_BYTES)
            .order(ByteOrder.nativeOrder())
            .asFloatBuffer()
        squareVertex.put(vertexData).position(0)
        Matrix.setIdentityM(MVPMatrix, 0)
        Matrix.setIdentityM(STMatrix, 0)
    }

    override fun initGlFilter(context: Context) {
        program = GlUtil.createProgram(VERTEX_SHADER, FRAGMENT_SHADER)
        aPositionHandle = GLES20.glGetAttribLocation(program, "aPosition")
        aTextureHandle = GLES20.glGetAttribLocation(program, "aTextureCoord")
        uMVPMatrixHandle = GLES20.glGetUniformLocation(program, "uMVPMatrix")
        uSTMatrixHandle = GLES20.glGetUniformLocation(program, "uSTMatrix")
        uSamplerHandle = GLES20.glGetUniformLocation(program, "uSampler")
        uExposureHandle = GLES20.glGetUniformLocation(program, "uExposure")
        uContrastHandle = GLES20.glGetUniformLocation(program, "uContrast")
        uBlacksHandle = GLES20.glGetUniformLocation(program, "uBlacks")
        uTemperatureHandle = GLES20.glGetUniformLocation(program, "uTemperature")
        uTintHandle = GLES20.glGetUniformLocation(program, "uTint")
        uSaturationHandle = GLES20.glGetUniformLocation(program, "uSaturation")
        uVignetteHandle = GLES20.glGetUniformLocation(program, "uVignette")
    }

    override fun drawFilter() {
        GLES20.glUseProgram(program)

        squareVertex.position(BaseRenderOffScreen.SQUARE_VERTEX_DATA_POS_OFFSET)
        GLES20.glVertexAttribPointer(aPositionHandle, 3, GLES20.GL_FLOAT, false,
            BaseRenderOffScreen.SQUARE_VERTEX_DATA_STRIDE_BYTES, squareVertex)
        GLES20.glEnableVertexAttribArray(aPositionHandle)

        squareVertex.position(BaseRenderOffScreen.SQUARE_VERTEX_DATA_UV_OFFSET)
        GLES20.glVertexAttribPointer(aTextureHandle, 2, GLES20.GL_FLOAT, false,
            BaseRenderOffScreen.SQUARE_VERTEX_DATA_STRIDE_BYTES, squareVertex)
        GLES20.glEnableVertexAttribArray(aTextureHandle)

        GLES20.glUniformMatrix4fv(uMVPMatrixHandle, 1, false, MVPMatrix, 0)
        GLES20.glUniformMatrix4fv(uSTMatrixHandle, 1, false, STMatrix, 0)
        GLES20.glUniform1f(uExposureHandle, look.exposureEv)
        GLES20.glUniform1f(uContrastHandle, look.contrast)
        GLES20.glUniform1f(uBlacksHandle, look.blacks)
        GLES20.glUniform1f(uTemperatureHandle, look.temperature)
        GLES20.glUniform1f(uTintHandle, look.tint)
        GLES20.glUniform1f(uSaturationHandle, look.saturation)
        GLES20.glUniform1f(uVignetteHandle, look.vignette)

        GLES20.glUniform1i(uSamplerHandle, 0)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, previousTexId)
    }

    override fun disableResources() {
        GlUtil.disableResources(aTextureHandle, aPositionHandle)
    }

    override fun release() {
        GLES20.glDeleteProgram(program)
    }

    private companion object {
        const val VERTEX_SHADER = """
attribute vec4 aPosition;
attribute vec4 aTextureCoord;
uniform mat4 uMVPMatrix;
uniform mat4 uSTMatrix;
varying vec2 vTextureCoord;
void main() {
  gl_Position = uMVPMatrix * aPosition;
  vTextureCoord = (uSTMatrix * aTextureCoord).xy;
}
"""

        const val FRAGMENT_SHADER = """
precision mediump float;
uniform sampler2D uSampler;
uniform float uExposure;
uniform float uContrast;
uniform float uBlacks;
uniform float uTemperature;
uniform float uTint;
uniform float uSaturation;
uniform float uVignette;
varying vec2 vTextureCoord;
void main() {
  vec4 pixel = texture2D(uSampler, vTextureCoord);
  vec3 c = pixel.rgb * exp2(uExposure);
  c = (c - 0.5) * uContrast + 0.5;
  if (uBlacks >= 0.0) {
    c = uBlacks + c * (1.0 - uBlacks);
  } else {
    c = (c + uBlacks) / (1.0 + uBlacks);
  }
  c *= vec3(1.0 + 0.1 * uTemperature, 1.0 - 0.06 * uTint, 1.0 - 0.1 * uTemperature);
  float luma = dot(c, vec3(0.2126, 0.7152, 0.0722));
  c = mix(vec3(luma), c, uSaturation);
  float d = distance(vTextureCoord, vec2(0.5));
  c *= 1.0 - uVignette * smoothstep(0.35, 0.85, d);
  gl_FragColor = vec4(clamp(c, 0.0, 1.0), pixel.a);
}
"""
    }
}
