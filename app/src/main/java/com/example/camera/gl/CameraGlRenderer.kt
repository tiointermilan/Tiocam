package com.example.camera.gl

import android.graphics.SurfaceTexture
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLSurface
import android.opengl.GLES11Ext
import android.opengl.GLES20
import android.opengl.Matrix
import android.os.Handler
import android.os.HandlerThread
import android.util.Size
import android.view.Surface
import com.example.camera.lut.CubeLutParser
import com.example.camera.model.LutPreset
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.max

data class GlRenderParams(
    val lutPreset: LutPreset? = null,
    val lutIntensity: Float = 0.35f,
    val focusPeaking: Boolean = false,
    val zebra95: Boolean = false,
    val bokehStrength: Float = 0f, // 0f = off, 0.1f..1.0f
    val bokehTaps: Int = 64,
    val bloomIntensity: Float = 0f,
    val rackFocusTarget: Float = 0f,
    val subjectCenterX: Float = 0.5f,
    val subjectCenterY: Float = 0.45f,
    val subjectRadiusX: Float = 0.22f,
    val subjectRadiusY: Float = 0.30f,
    val hdrPreviewBoost: Boolean = false,
    val cinemaCrop: Boolean = false,
    val colorProfileId: Int = 0
)

class CameraGlRenderer {

    private var glThread: HandlerThread? = null
    private var glHandler: Handler? = null

    private var eglDisplay: EGLDisplay = EGL14.EGL_NO_DISPLAY
    private var eglContext: EGLContext = EGL14.EGL_NO_CONTEXT
    private var eglSurface: EGLSurface = EGL14.EGL_NO_SURFACE

    private var programId = 0
    private var oesTextureId = 0
    private var lutTextureId = 0

    private var cameraSurfaceTexture: SurfaceTexture? = null
    private var cameraInputSurface: Surface? = null

    private var viewWidth = 1080
    private var viewHeight = 1920
    private var cameraWidth = 1080
    private var cameraHeight = 1920
    private var sensorRotationDegrees = 90

    private val stMatrix = FloatArray(16).apply { Matrix.setIdentityM(this, 0) }
    private val quadVertices: FloatBuffer = ByteBuffer.allocateDirect(16 * 4)
        .order(ByteOrder.nativeOrder())
        .asFloatBuffer()
        .put(
            floatArrayOf(
                -1f, -1f, 0f, 0f,
                1f, -1f, 1f, 0f,
                -1f, 1f, 0f, 1f,
                1f, 1f, 1f, 1f
            )
        ).apply { position(0) }

    @Volatile
    private var params = GlRenderParams()

    @Volatile
    private var currentLutId: String? = null
    private var lutGridSize = 0
    private var lutTilesPerRow = 1
    private var lutTexWidth = 1
    private var lutTexHeight = 1

    private val frameAvailable = AtomicBoolean(false)
    private val isReleased = AtomicBoolean(false)
    private var frameCounter = 0f

    // Uniform locations
    private var uStMatrixLoc = -1
    private var uCropScaleLoc = -1
    private var uTexelSizeLoc = -1
    private var uLutEnabledLoc = -1
    private var uLutIntensityLoc = -1
    private var uLutGridSizeLoc = -1
    private var uLutTilesPerRowLoc = -1
    private var uLutTexSizeLoc = -1
    private var uFocusPeakingLoc = -1
    private var uZebraLoc = -1
    private var uTimeLoc = -1
    private var uBokehStrengthLoc = -1
    private var uBokehTapsLoc = -1
    private var uBloomLoc = -1
    private var uRackFocusLoc = -1
    private var uSubjectRectLoc = -1
    private var uHdrBoostLoc = -1
    private var uCinemaCropLoc = -1
    private var uColorProfileLoc = -1
    private var uCameraTexLoc = -1
    private var uLutTexLoc = -1

    fun start(
        outputSurfaceTexture: SurfaceTexture,
        width: Int,
        height: Int,
        onReady: () -> Unit
    ) {
        stop()
        isReleased.set(false)
        viewWidth = max(1, width)
        viewHeight = max(1, height)

        val thread = HandlerThread("TioLensGL").apply { start() }
        glThread = thread
        val handler = Handler(thread.looper)
        glHandler = handler

        handler.post {
            if (initEgl(outputSurfaceTexture)) {
                initGlResources()
                onReady()
            }
        }
    }

    fun updateOutputSize(width: Int, height: Int) {
        viewWidth = max(1, width)
        viewHeight = max(1, height)
        glHandler?.post {
            if (!isReleased.get() && eglDisplay != EGL14.EGL_NO_DISPLAY) {
                GLES20.glViewport(0, 0, viewWidth, viewHeight)
                drawFrameInternal(updateTexImage = false)
            }
        }
    }

    fun updateRenderParams(newParams: GlRenderParams) {
        val lutChanged = newParams.lutPreset?.id != currentLutId
        params = newParams
        glHandler?.post {
            if (isReleased.get() || eglDisplay == EGL14.EGL_NO_DISPLAY) return@post
            if (lutChanged) {
                uploadLut(newParams.lutPreset)
            }
            drawFrameInternal(updateTexImage = false)
        }
    }

    fun attachCameraResolution(
        resolution: Size,
        rotationDegrees: Int,
        onSurfaceReady: (Surface) -> Unit
    ) {
        cameraWidth = max(1, resolution.width)
        cameraHeight = max(1, resolution.height)
        sensorRotationDegrees = rotationDegrees

        glHandler?.post {
            if (isReleased.get() || eglDisplay == EGL14.EGL_NO_DISPLAY) return@post
            cameraInputSurface?.release()
            cameraSurfaceTexture?.release()

            val st = SurfaceTexture(oesTextureId).apply {
                setDefaultBufferSize(resolution.width, resolution.height)
                setOnFrameAvailableListener({
                    frameAvailable.set(true)
                    glHandler?.post { drawFrameInternal(updateTexImage = true) }
                }, glHandler)
            }
            cameraSurfaceTexture = st
            val surface = Surface(st)
            cameraInputSurface = surface
            onSurfaceReady(surface)
        }
    }

    fun updateTransformation(rotationDegrees: Int) {
        sensorRotationDegrees = rotationDegrees
    }

    fun stop() {
        isReleased.set(true)
        val handler = glHandler
        val thread = glThread
        glHandler = null
        glThread = null

        if (handler != null && thread != null && thread.isAlive) {
            handler.post {
                releaseGlResources()
                releaseEgl()
                thread.quitSafely()
            }
        }
    }

    private fun initEgl(outputSurfaceTexture: SurfaceTexture): Boolean {
        val display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
        if (display == EGL14.EGL_NO_DISPLAY) return false
        val version = IntArray(2)
        if (!EGL14.eglInitialize(display, version, 0, version, 1)) return false

        val configAttribs = intArrayOf(
            EGL14.EGL_RED_SIZE, 8,
            EGL14.EGL_GREEN_SIZE, 8,
            EGL14.EGL_BLUE_SIZE, 8,
            EGL14.EGL_ALPHA_SIZE, 8,
            EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
            EGL14.EGL_NONE
        )
        val configs = arrayOfNulls<EGLConfig>(1)
        val numConfigs = IntArray(1)
        if (!EGL14.eglChooseConfig(display, configAttribs, 0, configs, 0, 1, numConfigs, 0)) {
            return false
        }
        val config = configs[0] ?: return false

        val ctxAttribs = intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE)
        val context = EGL14.eglCreateContext(display, config, EGL14.EGL_NO_CONTEXT, ctxAttribs, 0)
        if (context == EGL14.EGL_NO_CONTEXT) return false

        val surfAttribs = intArrayOf(EGL14.EGL_NONE)
        val surface = EGL14.eglCreateWindowSurface(display, config, outputSurfaceTexture, surfAttribs, 0)
        if (surface == EGL14.EGL_NO_SURFACE) return false

        if (!EGL14.eglMakeCurrent(display, surface, surface, context)) return false

        eglDisplay = display
        eglContext = context
        eglSurface = surface
        GLES20.glViewport(0, 0, viewWidth, viewHeight)
        return true
    }

    private fun initGlResources() {
        programId = createProgram(VERTEX_SHADER, FRAGMENT_SHADER)
        GLES20.glUseProgram(programId)

        uStMatrixLoc = GLES20.glGetUniformLocation(programId, "uStMatrix")
        uCropScaleLoc = GLES20.glGetUniformLocation(programId, "uCropScale")
        uTexelSizeLoc = GLES20.glGetUniformLocation(programId, "uTexelSize")
        uLutEnabledLoc = GLES20.glGetUniformLocation(programId, "uLutEnabled")
        uLutIntensityLoc = GLES20.glGetUniformLocation(programId, "uLutIntensity")
        uLutGridSizeLoc = GLES20.glGetUniformLocation(programId, "uLutGridSize")
        uLutTilesPerRowLoc = GLES20.glGetUniformLocation(programId, "uLutTilesPerRow")
        uLutTexSizeLoc = GLES20.glGetUniformLocation(programId, "uLutTexSize")
        uFocusPeakingLoc = GLES20.glGetUniformLocation(programId, "uFocusPeaking")
        uZebraLoc = GLES20.glGetUniformLocation(programId, "uZebra")
        uTimeLoc = GLES20.glGetUniformLocation(programId, "uTime")
        uBokehStrengthLoc = GLES20.glGetUniformLocation(programId, "uBokehStrength")
        uBokehTapsLoc = GLES20.glGetUniformLocation(programId, "uBokehTaps")
        uBloomLoc = GLES20.glGetUniformLocation(programId, "uBloom")
        uRackFocusLoc = GLES20.glGetUniformLocation(programId, "uRackFocus")
        uSubjectRectLoc = GLES20.glGetUniformLocation(programId, "uSubjectRect")
        uHdrBoostLoc = GLES20.glGetUniformLocation(programId, "uHdrBoost")
        uCinemaCropLoc = GLES20.glGetUniformLocation(programId, "uCinemaCrop")
        uColorProfileLoc = GLES20.glGetUniformLocation(programId, "uColorProfile")
        uCameraTexLoc = GLES20.glGetUniformLocation(programId, "uCameraTex")
        uLutTexLoc = GLES20.glGetUniformLocation(programId, "uLutTex")

        val textures = IntArray(2)
        GLES20.glGenTextures(2, textures, 0)
        oesTextureId = textures[0]
        lutTextureId = textures[1]

        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, oesTextureId)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)

        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, lutTextureId)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)

        uploadLut(params.lutPreset)
    }

    private fun uploadLut(lut: LutPreset?) {
        currentLutId = lut?.id
        if (lut == null) {
            lutGridSize = 0
            return
        }
        val packed = CubeLutParser.packTo2dAtlas(lut)
        lutGridSize = packed.gridSize
        lutTilesPerRow = packed.tilesPerRow
        lutTexWidth = packed.width
        lutTexHeight = packed.height

        GLES20.glActiveTexture(GLES20.GL_TEXTURE1)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, lutTextureId)
        GLES20.glTexImage2D(
            GLES20.GL_TEXTURE_2D,
            0,
            GLES20.GL_RGBA,
            packed.width,
            packed.height,
            0,
            GLES20.GL_RGBA,
            GLES20.GL_UNSIGNED_BYTE,
            packed.rgbaBuffer
        )
    }

    private fun drawFrameInternal(updateTexImage: Boolean) {
        if (isReleased.get() || eglDisplay == EGL14.EGL_NO_DISPLAY || programId == 0) return

        val st = cameraSurfaceTexture
        if (updateTexImage && st != null) {
            try {
                st.updateTexImage()
                st.getTransformMatrix(stMatrix)
            } catch (_: Exception) {
                return
            }
        } else if (st == null) {
            GLES20.glClearColor(0.03f, 0.04f, 0.06f, 1f)
            GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)
            EGL14.eglSwapBuffers(eglDisplay, eglSurface)
            return
        }

        frameCounter = (frameCounter + 0.08f) % 62.83f
        val p = params

        // Center-crop ratio calculation accounting for sensor rotation
        val isRotated = sensorRotationDegrees == 90 || sensorRotationDegrees == 270
        val camDisplayW = if (isRotated) cameraHeight.toFloat() else cameraWidth.toFloat()
        val camDisplayH = if (isRotated) cameraWidth.toFloat() else cameraHeight.toFloat()
        val camAspect = camDisplayW / max(1f, camDisplayH)
        val viewAspect = viewWidth.toFloat() / max(1f, viewHeight.toFloat())

        val cropScaleX = if (camAspect > viewAspect) viewAspect / camAspect else 1f
        val cropScaleY = if (camAspect < viewAspect) camAspect / viewAspect else 1f

        GLES20.glUseProgram(programId)

        val aPosLoc = GLES20.glGetAttribLocation(programId, "aPosition")
        val aTexLoc = GLES20.glGetAttribLocation(programId, "aTexCoord")
        quadVertices.position(0)
        GLES20.glEnableVertexAttribArray(aPosLoc)
        GLES20.glVertexAttribPointer(aPosLoc, 2, GLES20.GL_FLOAT, false, 16, quadVertices)
        quadVertices.position(2)
        GLES20.glEnableVertexAttribArray(aTexLoc)
        GLES20.glVertexAttribPointer(aTexLoc, 2, GLES20.GL_FLOAT, false, 16, quadVertices)

        GLES20.glUniformMatrix4fv(uStMatrixLoc, 1, false, stMatrix, 0)
        GLES20.glUniform2f(uCropScaleLoc, cropScaleX, cropScaleY)
        GLES20.glUniform2f(uTexelSizeLoc, 1f / max(1f, viewWidth.toFloat()), 1f / max(1f, viewHeight.toFloat()))

        val lutActive = if (lutGridSize > 0 && p.lutIntensity > 0.005f) 1f else 0f
        GLES20.glUniform1f(uLutEnabledLoc, lutActive)
        GLES20.glUniform1f(uLutIntensityLoc, p.lutIntensity.coerceIn(0f, 1f))
        GLES20.glUniform1f(uLutGridSizeLoc, lutGridSize.toFloat())
        GLES20.glUniform1f(uLutTilesPerRowLoc, lutTilesPerRow.toFloat())
        GLES20.glUniform2f(uLutTexSizeLoc, lutTexWidth.toFloat(), lutTexHeight.toFloat())

        GLES20.glUniform1f(uFocusPeakingLoc, if (p.focusPeaking) 1f else 0f)
        GLES20.glUniform1f(uZebraLoc, if (p.zebra95) 1f else 0f)
        GLES20.glUniform1f(uTimeLoc, frameCounter)
        GLES20.glUniform1f(uBokehStrengthLoc, p.bokehStrength.coerceIn(0f, 1f))
        GLES20.glUniform1i(uBokehTapsLoc, p.bokehTaps.coerceIn(8, 64))
        GLES20.glUniform1f(uBloomLoc, p.bloomIntensity.coerceIn(0f, 1f))
        GLES20.glUniform1f(uRackFocusLoc, p.rackFocusTarget.coerceIn(0f, 1f))
        GLES20.glUniform4f(
            uSubjectRectLoc,
            p.subjectCenterX,
            p.subjectCenterY,
            p.subjectRadiusX,
            p.subjectRadiusY
        )
        GLES20.glUniform1f(uHdrBoostLoc, if (p.hdrPreviewBoost) 1f else 0f)
        GLES20.glUniform1f(uCinemaCropLoc, if (p.cinemaCrop) 1f else 0f)
        GLES20.glUniform1i(uColorProfileLoc, p.colorProfileId)

        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, oesTextureId)
        GLES20.glUniform1i(uCameraTexLoc, 0)

        GLES20.glActiveTexture(GLES20.GL_TEXTURE1)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, lutTextureId)
        GLES20.glUniform1i(uLutTexLoc, 1)

        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)

        GLES20.glDisableVertexAttribArray(aPosLoc)
        GLES20.glDisableVertexAttribArray(aTexLoc)

        EGL14.eglSwapBuffers(eglDisplay, eglSurface)
    }

    private fun releaseGlResources() {
        cameraInputSurface?.release()
        cameraInputSurface = null
        cameraSurfaceTexture?.release()
        cameraSurfaceTexture = null

        if (oesTextureId != 0 || lutTextureId != 0) {
            GLES20.glDeleteTextures(2, intArrayOf(oesTextureId, lutTextureId), 0)
            oesTextureId = 0
            lutTextureId = 0
        }
        if (programId != 0) {
            GLES20.glDeleteProgram(programId)
            programId = 0
        }
    }

    private fun releaseEgl() {
        if (eglDisplay != EGL14.EGL_NO_DISPLAY) {
            EGL14.eglMakeCurrent(eglDisplay, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
            if (eglSurface != EGL14.EGL_NO_SURFACE) {
                EGL14.eglDestroySurface(eglDisplay, eglSurface)
                eglSurface = EGL14.EGL_NO_SURFACE
            }
            if (eglContext != EGL14.EGL_NO_CONTEXT) {
                EGL14.eglDestroyContext(eglDisplay, eglContext)
                eglContext = EGL14.EGL_NO_CONTEXT
            }
            EGL14.eglTerminate(eglDisplay)
            eglDisplay = EGL14.EGL_NO_DISPLAY
        }
    }

    private fun createProgram(vertexSource: String, fragmentSource: String): Int {
        val vs = compileShader(GLES20.GL_VERTEX_SHADER, vertexSource)
        val fs = compileShader(GLES20.GL_FRAGMENT_SHADER, fragmentSource)
        val program = GLES20.glCreateProgram()
        GLES20.glAttachShader(program, vs)
        GLES20.glAttachShader(program, fs)
        GLES20.glLinkProgram(program)
        GLES20.glDeleteShader(vs)
        GLES20.glDeleteShader(fs)
        return program
    }

    private fun compileShader(type: Int, source: String): Int {
        val shader = GLES20.glCreateShader(type)
        GLES20.glShaderSource(shader, source)
        GLES20.glCompileShader(shader)
        return shader
    }

    companion object {
        private const val VERTEX_SHADER = """
            attribute vec4 aPosition;
            attribute vec2 aTexCoord;
            uniform mat4 uStMatrix;
            uniform vec2 uCropScale;
            varying vec2 vScreenUv;
            varying vec2 vCamUv;
            void main() {
                gl_Position = aPosition;
                vScreenUv = vec2(aTexCoord.x, 1.0 - aTexCoord.y);
                vec2 centered = (aTexCoord - 0.5) * uCropScale + 0.5;
                vCamUv = (uStMatrix * vec4(centered, 0.0, 1.0)).xy;
            }
        """

        private const val FRAGMENT_SHADER = """
            #extension GL_OES_EGL_image_external : require
            precision mediump float;
            varying vec2 vScreenUv;
            varying vec2 vCamUv;

            uniform samplerExternalOES uCameraTex;
            uniform sampler2D uLutTex;
            uniform vec2 uTexelSize;

            uniform float uLutEnabled;
            uniform float uLutIntensity;
            uniform float uLutGridSize;
            uniform float uLutTilesPerRow;
            uniform vec2 uLutTexSize;

            uniform float uFocusPeaking;
            uniform float uZebra;
            uniform float uTime;

            uniform float uBokehStrength;
            uniform int uBokehTaps;
            uniform float uBloom;
            uniform float uRackFocus;
            uniform vec4 uSubjectRect;

            uniform float uHdrBoost;
            uniform float uCinemaCrop;
            uniform int uColorProfile;

            float luma(vec3 c) {
                return dot(c, vec3(0.299, 0.587, 0.114));
            }

            vec3 applyColorScience(vec3 col, int profileId, vec2 uv) {
                if (profileId == 0) return col;
                float l = luma(col);
                if (profileId == 1) {
                    // Leica Vivid: punchy midtone micro-contrast + rich saturation
                    vec3 sat = mix(vec3(l), col, 1.18);
                    vec3 curve = sat * sat * (3.0 - 2.0 * sat);
                    return clamp(mix(sat, curve, 0.25), 0.0, 1.0);
                } else if (profileId == 2) {
                    // Leica Classic: warm filmic highlights, subtle optical corner vignette
                    float d = length(uv - vec2(0.5));
                    float vig = smoothstep(0.92, 0.28, d);
                    vec3 graded = mix(vec3(l), col, 0.94);
                    graded.r = clamp(graded.r * 1.03, 0.0, 1.0);
                    graded.b = clamp(graded.b * 0.96, 0.0, 1.0);
                    return clamp(graded * mix(0.84, 1.0, vig), 0.0, 1.0);
                } else {
                    // Hasselblad Natural: balanced natural color, clean shadow rolloff
                    vec3 sat = mix(vec3(l), col, 1.06);
                    float shadowLift = smoothstep(0.28, 0.0, l) * 0.04;
                    return clamp(sat + shadowLift, 0.0, 1.0);
                }
            }

            vec2 sampleSliceUv(float r, float g, float sliceIdx) {
                float tileX = mod(sliceIdx, uLutTilesPerRow);
                float tileY = floor(sliceIdx / uLutTilesPerRow);
                float px = tileX * uLutGridSize + r * (uLutGridSize - 1.0) + 0.5;
                float py = tileY * uLutGridSize + g * (uLutGridSize - 1.0) + 0.5;
                return vec2(px / uLutTexSize.x, py / uLutTexSize.y);
            }

            vec3 apply3dLut(vec3 col) {
                float maxIdx = uLutGridSize - 1.0;
                float bSlice = clamp(col.b, 0.0, 1.0) * maxIdx;
                float slice0 = floor(bSlice);
                float slice1 = min(slice0 + 1.0, maxIdx);
                float fb = bSlice - slice0;
                vec3 c0 = texture2D(uLutTex, sampleSliceUv(col.r, col.g, slice0)).rgb;
                vec3 c1 = texture2D(uLutTex, sampleSliceUv(col.r, col.g, slice1)).rgb;
                return mix(c0, c1, fb);
            }

            void main() {
                if (uCinemaCrop > 0.5 && (vScreenUv.y < 0.13 || vScreenUv.y > 0.87)) {
                    gl_FragColor = vec4(0.015, 0.02, 0.03, 1.0);
                    return;
                }

                vec3 baseColor = texture2D(uCameraTex, vCamUv).rgb;
                vec3 color = baseColor;

                // Hybrid Matting + up to 64-tap Disc Bokeh + Rack Focus + Optical Bloom
                if (uBokehStrength > 0.01) {
                    vec2 diff = (vScreenUv - uSubjectRect.xy) / max(uSubjectRect.zw, vec2(0.08));
                    float dist = length(diff);
                    float fgSharpMask = smoothstep(0.65, 1.38, dist);

                    // Color-affinity protection against subject center sample
                    vec3 centerCol = texture2D(uCameraTex, vec2(0.5, 0.45)).rgb;
                    float colDiff = length(baseColor - centerCol);
                    float hybridMatte = clamp(mix(fgSharpMask, fgSharpMask * smoothstep(0.05, 0.45, colDiff), 0.35), 0.0, 1.0);

                    // Rack focus transitions focal plane smoothly between foreground subject (0.0) and background (1.0)
                    float blurWeight = mix(hybridMatte, 1.0 - hybridMatte, uRackFocus);
                    float radius = uBokehStrength * blurWeight * 0.022;

                    if (radius > 0.0012) {
                        vec3 acc = vec3(0.0);
                        float totalW = 0.0;
                        float goldenAngle = 2.3999632;
                        for (int i = 0; i < 64; i++) {
                            if (i >= uBokehTaps) break;
                            float fi = float(i);
                            float rFrac = sqrt((fi + 0.5) / float(uBokehTaps));
                            float theta = fi * goldenAngle;
                            vec2 offset = vec2(cos(theta), sin(theta)) * rFrac * radius;
                            vec3 s = texture2D(uCameraTex, clamp(vCamUv + offset, 0.002, 0.998)).rgb;
                            float sLum = luma(s);
                            float highlightBoost = 1.0 + uBloom * 2.2 * smoothstep(0.68, 0.98, sLum);
                            acc += s * highlightBoost;
                            totalW += highlightBoost;
                        }
                        vec3 bokehCol = acc / max(totalW, 0.001);
                        color = mix(baseColor, bokehCol, smoothstep(0.08, 0.45, blurWeight));
                    }
                }

                // Subtle adaptive HDR tone boost for preview clarity on legacy OS
                if (uHdrBoost > 0.5) {
                    float l = luma(color);
                    float shadowLift = smoothstep(0.35, 0.0, l) * 0.07;
                    float hiCompress = smoothstep(0.75, 1.0, l) * 0.04;
                    color = clamp(color + shadowLift - hiCompress, 0.0, 1.0);
                }

                // Apply flagship Color Science Profile (Standar / Leica Vivid / Leica Classic / Hasselblad)
                color = applyColorScience(color, uColorProfile, vScreenUv);

                // Apply 3D LUT (.cube 17/33/65) with intensity slider
                if (uLutEnabled > 0.5) {
                    vec3 lutCol = apply3dLut(color);
                    color = mix(color, lutCol, uLutIntensity);
                }

                // Focus Peaking (real-time Sobel edge highlight)
                if (uFocusPeaking > 0.5) {
                    vec2 dx = vec2(uTexelSize.x * 2.0, 0.0);
                    vec2 dy = vec2(0.0, uTexelSize.y * 2.0);
                    float lL = luma(texture2D(uCameraTex, vCamUv - dx).rgb);
                    float lR = luma(texture2D(uCameraTex, vCamUv + dx).rgb);
                    float lU = luma(texture2D(uCameraTex, vCamUv - dy).rgb);
                    float lD = luma(texture2D(uCameraTex, vCamUv + dy).rgb);
                    float edge = abs(lR - lL) + abs(lD - lU);
                    if (edge > 0.22) {
                        color = mix(color, vec3(0.15, 0.95, 0.72), 0.85);
                    }
                }

                // Zebra 95% highlight warning stripes
                if (uZebra > 0.5) {
                    float curLum = luma(baseColor);
                    if (curLum >= 0.95) {
                        float stripe = sin((gl_FragCoord.x + gl_FragCoord.y) * 0.45 + uTime * 3.0);
                        if (stripe > 0.2) {
                            color = mix(color, vec3(0.98, 0.28, 0.28), 0.78);
                        }
                    }
                }

                gl_FragColor = vec4(color, 1.0);
            }
        """
    }
}
