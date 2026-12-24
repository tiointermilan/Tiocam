package com.example.camera.engine

import android.annotation.SuppressLint
import android.content.ContentValues
import android.content.Context
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.params.RggbChannelVector
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.util.Range
import androidx.camera.camera2.interop.Camera2CameraControl
import androidx.camera.camera2.interop.Camera2Interop
import androidx.camera.camera2.interop.CaptureRequestOptions
import androidx.camera.camera2.interop.ExperimentalCamera2Interop
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.FocusMeteringAction
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.core.SurfaceOrientedMeteringPointFactory
import androidx.camera.core.UseCase
import androidx.camera.extensions.ExtensionsManager
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.video.FileOutputOptions
import androidx.camera.video.MediaStoreOutputOptions
import androidx.camera.video.Quality
import androidx.camera.video.QualitySelector
import androidx.camera.video.Recorder
import androidx.camera.video.Recording
import androidx.camera.video.VideoCapture
import androidx.camera.video.VideoRecordEvent
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleOwner
import com.example.camera.hardware.CameraCapabilityProbe
import com.example.camera.model.AiPowerMode
import com.example.camera.model.AiShortcutAction
import com.example.camera.model.AiShortcutSuggestion
import com.example.camera.model.CameraMode
import com.example.camera.model.DeviceCapabilityReport
import com.example.camera.model.FlashOption
import com.example.camera.model.ImagePipelineSettings
import com.example.camera.model.ProSettings
import com.example.camera.model.TrackedSubject
import com.example.camera.model.VideoResolution
import com.example.camera.model.VideoSettings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.pow

@androidx.annotation.OptIn(ExperimentalCamera2Interop::class)
class CameraEngine(
    private val context: Context,
    private val scope: CoroutineScope
) {
    private var cameraProvider: ProcessCameraProvider? = null
    private var extensionsManager: ExtensionsManager? = null
    private var camera: Camera? = null

    private var preview: Preview? = null
    private var imageCapture: ImageCapture? = null
    private var imageAnalysis: ImageAnalysis? = null
    private var videoCapture: VideoCapture<Recorder>? = null
    private var activeRecording: Recording? = null
    private var liveStopJob: Job? = null

    private val cameraExecutor: ExecutorService = Executors.newSingleThreadExecutor()
    private val analysisExecutor: ExecutorService = Executors.newSingleThreadExecutor()

    private var lastAnalysisTimestamp = 0L
    @Volatile
    private var currentAiPowerMode: AiPowerMode = AiPowerMode.SEIMBANG

    var latestReport: DeviceCapabilityReport = CameraCapabilityProbe.probe(
        context = context,
        cameraInfo = null,
        extensionsManager = null,
        cameraSelector = CameraSelector.DEFAULT_BACK_CAMERA,
        isFrontCamera = false
    )
        private set

    fun setAiPowerMode(mode: AiPowerMode) {
        currentAiPowerMode = mode
    }

    suspend fun initialize(): Boolean {
        return try {
            val provider = suspendCancellableCoroutine<ProcessCameraProvider> { cont ->
                val future = ProcessCameraProvider.getInstance(context)
                future.addListener({
                    try {
                        cont.resume(future.get())
                    } catch (e: Exception) {
                        if (cont.isActive) cont.cancel(e)
                    }
                }, ContextCompat.getMainExecutor(context))
            }
            cameraProvider = provider

            extensionsManager = try {
                suspendCancellableCoroutine<ExtensionsManager?> { cont ->
                    val extFuture = ExtensionsManager.getInstanceAsync(context, provider)
                    extFuture.addListener({
                        try {
                            cont.resume(extFuture.get())
                        } catch (_: Exception) {
                            cont.resume(null)
                        }
                    }, ContextCompat.getMainExecutor(context))
                }
            } catch (_: Exception) {
                null
            }
            true
        } catch (_: Exception) {
            false
        }
    }

    fun bindCamera(
        lifecycleOwner: LifecycleOwner,
        surfaceProvider: Preview.SurfaceProvider,
        mode: CameraMode,
        isFrontCamera: Boolean,
        flashOption: FlashOption,
        videoSettings: VideoSettings,
        pipeline: ImagePipelineSettings,
        proSettings: ProSettings,
        onReportUpdated: (DeviceCapabilityReport) -> Unit,
        onSceneAnalyzed: (TrackedSubject, AiShortcutSuggestion?, FloatArray) -> Unit,
        onZoomStateChanged: (Float) -> Unit
    ) {
        val provider = cameraProvider ?: return
        val selector = if (isFrontCamera) {
            CameraSelector.DEFAULT_FRONT_CAMERA
        } else {
            CameraSelector.DEFAULT_BACK_CAMERA
        }

        // Probe first to know exact hardware limits before building use cases
        val initialProbe = CameraCapabilityProbe.probe(
            context = context,
            cameraInfo = null,
            extensionsManager = extensionsManager,
            cameraSelector = selector,
            isFrontCamera = isFrontCamera
        )

        val previewBuilder = Preview.Builder()
        applyCamera2PreviewOptions(previewBuilder, mode, videoSettings, pipeline, initialProbe)
        val newPreview = previewBuilder.build().apply {
            setSurfaceProvider(surfaceProvider)
        }

        val captureMode = when {
            pipeline.hdrHq -> ImageCapture.CAPTURE_MODE_MAXIMIZE_QUALITY
            initialProbe.supportsZsl && !proSettings.enabled -> ImageCapture.CAPTURE_MODE_ZERO_SHUTTER_LAG
            else -> ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY
        }

        val imageCaptureBuilder = ImageCapture.Builder()
            .setCaptureMode(captureMode)
            .setJpegQuality(100)
            .setFlashMode(
                when (flashOption) {
                    FlashOption.ON -> ImageCapture.FLASH_MODE_ON
                    FlashOption.AUTO -> ImageCapture.FLASH_MODE_AUTO
                    else -> ImageCapture.FLASH_MODE_OFF
                }
            )

        if (proSettings.enabled && proSettings.rawDngEnabled && initialProbe.supportsRawDng) {
            imageCaptureBuilder.setOutputFormat(ImageCapture.OUTPUT_FORMAT_RAW_JPEG)
        }

        val newImageCapture = imageCaptureBuilder.build()

        val newAnalysis = ImageAnalysis.Builder()
            .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
            .build().apply {
                setAnalyzer(analysisExecutor) { imageProxy ->
                    analyzeFrame(imageProxy, mode, pipeline, onSceneAnalyzed)
                }
            }

        val newVideoCapture: VideoCapture<Recorder>? = if (mode == CameraMode.VIDEO || mode == CameraMode.LIVE) {
            buildVideoCapture(videoSettings, initialProbe)
        } else {
            null
        }

        provider.unbindAll()

        val primaryUseCases = when (mode) {
            CameraMode.VIDEO -> listOfNotNull(newPreview, newVideoCapture)
            CameraMode.LIVE -> listOfNotNull(newPreview, newImageCapture, newVideoCapture)
            else -> listOf(newPreview, newImageCapture, newAnalysis)
        }

        val boundCamera = tryBind(provider, lifecycleOwner, selector, primaryUseCases)
            ?: tryBind(provider, lifecycleOwner, selector, listOf(newPreview, newImageCapture))
            ?: tryBind(provider, lifecycleOwner, selector, listOf(newPreview))

        camera = boundCamera
        preview = newPreview
        imageCapture = newImageCapture
        imageAnalysis = newAnalysis
        videoCapture = newVideoCapture

        if (boundCamera != null) {
            val report = CameraCapabilityProbe.probe(
                context = context,
                cameraInfo = boundCamera.cameraInfo,
                extensionsManager = extensionsManager,
                cameraSelector = selector,
                isFrontCamera = isFrontCamera
            )
            latestReport = report
            onReportUpdated(report)

            boundCamera.cameraInfo.zoomState.observe(lifecycleOwner) { state ->
                onZoomStateChanged(state.zoomRatio)
            }

            boundCamera.cameraControl.enableTorch(flashOption == FlashOption.TORCH)
            applyDynamicProAndPipeline(proSettings, pipeline, report)
        }
    }

    private fun tryBind(
        provider: ProcessCameraProvider,
        owner: LifecycleOwner,
        selector: CameraSelector,
        useCases: List<UseCase>
    ): Camera? {
        return try {
            provider.bindToLifecycle(owner, selector, *useCases.toTypedArray())
        } catch (_: Exception) {
            null
        }
    }

    private fun applyCamera2PreviewOptions(
        builder: Preview.Builder,
        mode: CameraMode,
        videoSettings: VideoSettings,
        pipeline: ImagePipelineSettings,
        probe: DeviceCapabilityReport
    ) {
        val ext = Camera2Interop.Extender(builder)
        try {
            if ((mode == CameraMode.VIDEO || mode == CameraMode.SINEMATIK) &&
                videoSettings.eisEnabled &&
                probe.supportsEis
            ) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && probe.supportsPreviewStabilization) {
                    ext.setCaptureRequestOption(
                        CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE,
                        CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE_PREVIEW_STABILIZATION
                    )
                } else {
                    ext.setCaptureRequestOption(
                        CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE,
                        CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE_ON
                    )
                }
            }
            if (mode == CameraMode.VIDEO && videoSettings.fps == 60 && probe.supports60Fps) {
                ext.setCaptureRequestOption(
                    CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE,
                    Range(60, 60)
                )
            }
            if (pipeline.edgeHq && probe.supportsEdgeHq) {
                ext.setCaptureRequestOption(
                    CaptureRequest.EDGE_MODE,
                    CaptureRequest.EDGE_MODE_HIGH_QUALITY
                )
            }
            if (pipeline.nrHq && probe.supportsNrHq) {
                ext.setCaptureRequestOption(
                    CaptureRequest.NOISE_REDUCTION_MODE,
                    CaptureRequest.NOISE_REDUCTION_MODE_HIGH_QUALITY
                )
            }
            if (pipeline.tonemapHq && probe.supportsTonemapHq) {
                ext.setCaptureRequestOption(
                    CaptureRequest.TONEMAP_MODE,
                    CaptureRequest.TONEMAP_MODE_HIGH_QUALITY
                )
            }
        } catch (_: Exception) {
        }
    }

    private fun buildVideoCapture(
        videoSettings: VideoSettings,
        probe: DeviceCapabilityReport
    ): VideoCapture<Recorder> {
        val chosenRes = if (probe.supportedVideoResolutions.contains(videoSettings.resolution)) {
            videoSettings.resolution
        } else {
            probe.supportedVideoResolutions.lastOrNull() ?: VideoResolution.FHD_1080P
        }

        val quality = when (chosenRes) {
            VideoResolution.HD_720P -> Quality.HD
            VideoResolution.FHD_1080P -> Quality.FHD
            VideoResolution.UHD_4K -> Quality.UHD
        }

        val recorder = Recorder.Builder()
            .setQualitySelector(
                QualitySelector.from(
                    quality,
                    androidx.camera.video.FallbackStrategy.lowerQualityOrHigherThan(Quality.FHD)
                )
            )
            .setTargetVideoEncodingBitRate(videoSettings.bitrateMbps * 1_000_000)
            .build()

        val vcBuilder = VideoCapture.Builder(recorder)
        if (videoSettings.eisEnabled && probe.supportsEis) {
            vcBuilder.setVideoStabilizationEnabled(true)
        }
        if (videoSettings.fps == 60 && probe.supports60Fps) {
            vcBuilder.setTargetFrameRate(Range(60, 60))
        } else {
            vcBuilder.setTargetFrameRate(Range(30, 30))
        }
        return vcBuilder.build()
    }

    fun applyDynamicProAndPipeline(
        pro: ProSettings,
        pipeline: ImagePipelineSettings,
        report: DeviceCapabilityReport = latestReport
    ) {
        val cam = camera ?: return
        try {
            cam.cameraControl.setExposureCompensationIndex(
                pro.evIndex.coerceIn(report.evMinIndex, report.evMaxIndex)
            )
        } catch (_: Exception) {
        }

        try {
            val c2 = Camera2CameraControl.from(cam.cameraControl)
            val opts = CaptureRequestOptions.Builder()

            val manualAe = pro.enabled && (!pro.isoAuto || !pro.shutterAuto) && report.supportsManualSensor
            if (manualAe) {
                opts.setCaptureRequestOption(
                    CaptureRequest.CONTROL_AE_MODE,
                    CaptureRequest.CONTROL_AE_MODE_OFF
                )
                opts.setCaptureRequestOption(
                    CaptureRequest.SENSOR_SENSITIVITY,
                    pro.iso.coerceIn(report.isoMin, report.isoMax)
                )
                opts.setCaptureRequestOption(
                    CaptureRequest.SENSOR_EXPOSURE_TIME,
                    pro.shutterNs.coerceIn(report.shutterMinNs, report.shutterMaxNs)
                )
            } else {
                opts.setCaptureRequestOption(
                    CaptureRequest.CONTROL_AE_MODE,
                    CaptureRequest.CONTROL_AE_MODE_ON
                )
            }

            if (pro.enabled && !pro.mfAuto && report.supportsManualFocus) {
                opts.setCaptureRequestOption(
                    CaptureRequest.CONTROL_AF_MODE,
                    CaptureRequest.CONTROL_AF_MODE_OFF
                )
                opts.setCaptureRequestOption(
                    CaptureRequest.LENS_FOCUS_DISTANCE,
                    pro.focusDistance.coerceIn(0f, report.minFocusDistance)
                )
            } else {
                opts.setCaptureRequestOption(
                    CaptureRequest.CONTROL_AF_MODE,
                    CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE
                )
            }

            if (pro.enabled && !pro.wbAuto && report.supportsWbRggb) {
                opts.setCaptureRequestOption(
                    CaptureRequest.CONTROL_AWB_MODE,
                    CaptureRequest.CONTROL_AWB_MODE_OFF
                )
                opts.setCaptureRequestOption(
                    CaptureRequest.COLOR_CORRECTION_MODE,
                    CaptureRequest.COLOR_CORRECTION_MODE_TRANSFORM_MATRIX
                )
                opts.setCaptureRequestOption(
                    CaptureRequest.COLOR_CORRECTION_GAINS,
                    kelvinToRggb(pro.wbKelvin)
                )
            } else {
                opts.setCaptureRequestOption(
                    CaptureRequest.CONTROL_AWB_MODE,
                    CaptureRequest.CONTROL_AWB_MODE_AUTO
                )
            }

            if (report.supportsEdgeHq) {
                opts.setCaptureRequestOption(
                    CaptureRequest.EDGE_MODE,
                    if (pipeline.edgeHq) CaptureRequest.EDGE_MODE_HIGH_QUALITY else CaptureRequest.EDGE_MODE_FAST
                )
            }
            if (report.supportsNrHq) {
                opts.setCaptureRequestOption(
                    CaptureRequest.NOISE_REDUCTION_MODE,
                    if (pipeline.nrHq) CaptureRequest.NOISE_REDUCTION_MODE_HIGH_QUALITY else CaptureRequest.NOISE_REDUCTION_MODE_FAST
                )
            }
            if (report.supportsTonemapHq) {
                opts.setCaptureRequestOption(
                    CaptureRequest.TONEMAP_MODE,
                    if (pipeline.tonemapHq) CaptureRequest.TONEMAP_MODE_HIGH_QUALITY else CaptureRequest.TONEMAP_MODE_FAST
                )
            }

            c2.setCaptureRequestOptions(opts.build())
        } catch (_: Exception) {
        }
    }

    fun updateFlash(option: FlashOption) {
        imageCapture?.flashMode = when (option) {
            FlashOption.ON -> ImageCapture.FLASH_MODE_ON
            FlashOption.AUTO -> ImageCapture.FLASH_MODE_AUTO
            else -> ImageCapture.FLASH_MODE_OFF
        }
        try {
            camera?.cameraControl?.enableTorch(option == FlashOption.TORCH)
        } catch (_: Exception) {
        }
    }

    fun setZoomRatio(ratio: Float) {
        val cam = camera ?: return
        val clamped = ratio.coerceIn(latestReport.minZoomRatio, latestReport.maxZoomRatio)
        try {
            cam.cameraControl.setZoomRatio(clamped)
        } catch (_: Exception) {
        }
    }

    fun tapOrLockFocus(normX: Float, normY: Float, lockAeAf: Boolean, onResult: (Boolean) -> Unit) {
        val cam = camera ?: return
        try {
            val factory = SurfaceOrientedMeteringPointFactory(1f, 1f)
            val point = factory.createPoint(normX.coerceIn(0f, 1f), normY.coerceIn(0f, 1f))
            val actionBuilder = FocusMeteringAction.Builder(
                point,
                FocusMeteringAction.FLAG_AF or FocusMeteringAction.FLAG_AE or FocusMeteringAction.FLAG_AWB
            )
            if (lockAeAf) {
                actionBuilder.disableAutoCancel()
            } else {
                actionBuilder.setAutoCancelDuration(5, TimeUnit.SECONDS)
            }
            val future = cam.cameraControl.startFocusAndMetering(actionBuilder.build())
            future.addListener({
                try {
                    onResult(future.get().isFocusSuccessful)
                } catch (_: Exception) {
                    onResult(false)
                }
            }, ContextCompat.getMainExecutor(context))
        } catch (_: Exception) {
            onResult(false)
        }
    }

    fun unlockFocusAndExposure() {
        try {
            camera?.cameraControl?.cancelFocusAndMetering()
        } catch (_: Exception) {
        }
    }

    suspend fun captureRawJpegBytes(): ByteArray? = suspendCancellableCoroutine { cont ->
        val cap = imageCapture
        if (cap == null) {
            cont.resume(null)
            return@suspendCancellableCoroutine
        }
        val outputStream = ByteArrayOutputStream()
        val outputOptions = ImageCapture.OutputFileOptions.Builder(outputStream).build()
        cap.takePicture(
            outputOptions,
            cameraExecutor,
            object : ImageCapture.OnImageSavedCallback {
                override fun onImageSaved(outputFileResults: ImageCapture.OutputFileResults) {
                    if (cont.isActive) cont.resume(outputStream.toByteArray())
                }

                override fun onError(exception: ImageCaptureException) {
                    if (cont.isActive) cont.resume(null)
                }
            }
        )
    }

    suspend fun captureBurstJpegBytes(frameCount: Int): List<ByteArray> {
        val count = frameCount.coerceIn(1, 3)
        val frames = ArrayList<ByteArray>(count)
        for (i in 0 until count) {
            val bytes = captureRawJpegBytes()
            if (bytes != null) frames.add(bytes)
        }
        return frames
    }

    suspend fun captureRawDngAndJpeg(baseFileName: String): ByteArray? = suspendCancellableCoroutine { cont ->
        val cap = imageCapture
        if (cap == null) {
            cont.resume(null)
            return@suspendCancellableCoroutine
        }
        val jpegStream = ByteArrayOutputStream()
        val jpegOptions = ImageCapture.OutputFileOptions.Builder(jpegStream).build()

        val rawOptions = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val cv = ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, "${baseFileName}.dng")
                put(MediaStore.Images.Media.MIME_TYPE, "image/x-adobe-dng")
                put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_DCIM}/TioLensCam")
            }
            ImageCapture.OutputFileOptions.Builder(
                context.contentResolver,
                MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                cv
            ).build()
        } else {
            @Suppress("DEPRECATION")
            val dir = File(
                Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DCIM),
                "TioLensCam"
            ).apply { mkdirs() }
            ImageCapture.OutputFileOptions.Builder(File(dir, "${baseFileName}.dng")).build()
        }

        cap.takePicture(
            rawOptions,
            jpegOptions,
            cameraExecutor,
            object : ImageCapture.OnImageSavedCallback {
                override fun onImageSaved(outputFileResults: ImageCapture.OutputFileResults) {
                    if (cont.isActive) cont.resume(jpegStream.toByteArray())
                }

                override fun onError(exception: ImageCaptureException) {
                    if (cont.isActive) cont.resume(null)
                }
            }
        )
    }

    @SuppressLint("MissingPermission")
    fun startVideoRecording(
        fileNamePrefix: String,
        includeAudio: Boolean,
        isLiveBurst: Boolean = false,
        onStarted: () -> Unit,
        onFinalized: (Uri?) -> Unit
    ) {
        val vc = videoCapture ?: run {
            onFinalized(null)
            return
        }
        if (activeRecording != null) return

        val fileName = "${fileNamePrefix}.mp4"
        var pending = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val cv = ContentValues().apply {
                put(MediaStore.Video.Media.DISPLAY_NAME, fileName)
                put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
                put(MediaStore.Video.Media.RELATIVE_PATH, "${Environment.DIRECTORY_DCIM}/TioLensCam")
            }
            val options = MediaStoreOutputOptions.Builder(
                context.contentResolver,
                MediaStore.Video.Media.EXTERNAL_CONTENT_URI
            ).setContentValues(cv).build()
            vc.output.prepareRecording(context, options)
        } else {
            @Suppress("DEPRECATION")
            val dir = File(
                Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DCIM),
                "TioLensCam"
            ).apply { mkdirs() }
            val file = File(dir, fileName)
            val options = FileOutputOptions.Builder(file).build()
            vc.output.prepareRecording(context, options)
        }

        if (includeAudio && !isLiveBurst) {
            pending = pending.withAudioEnabled()
        }

        activeRecording = pending.start(ContextCompat.getMainExecutor(context)) { event ->
            when (event) {
                is VideoRecordEvent.Start -> onStarted()
                is VideoRecordEvent.Finalize -> {
                    activeRecording = null
                    if (!event.hasError()) {
                        val uri = event.outputResults.outputUri
                        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q && uri.path != null) {
                            MediaScannerConnection.scanFile(
                                context,
                                arrayOf(uri.path),
                                arrayOf("video/mp4"),
                                null
                            )
                        }
                        onFinalized(uri)
                    } else {
                        onFinalized(null)
                    }
                }
            }
        }

        if (isLiveBurst) {
            liveStopJob?.cancel()
            liveStopJob = scope.launch(Dispatchers.Main) {
                delay(2000L)
                stopVideoRecording()
            }
        }
    }

    fun stopVideoRecording() {
        liveStopJob?.cancel()
        liveStopJob = null
        try {
            activeRecording?.stop()
        } catch (_: Exception) {
        }
    }

    private fun analyzeFrame(
        image: ImageProxy,
        mode: CameraMode,
        pipeline: ImagePipelineSettings,
        onSceneAnalyzed: (TrackedSubject, AiShortcutSuggestion?, FloatArray) -> Unit
    ) {
        try {
            val now = System.currentTimeMillis()
            val minIntervalMs = 1000L / currentAiPowerMode.targetAnalysisFps.coerceAtLeast(1)
            if (now - lastAnalysisTimestamp < minIntervalMs) {
                return
            }
            lastAnalysisTimestamp = now

            val yPlane = image.planes.firstOrNull() ?: return
            val buf = yPlane.buffer
            val rowStride = yPlane.rowStride
            val width = image.width
            val height = image.height
            if (width <= 0 || height <= 0) return

            val stepX = (width / 16).coerceAtLeast(1)
            val stepY = (height / 16).coerceAtLeast(1)
            var sumLum = 0L
            var sampleCount = 0
            var highClipCount = 0
            val histCounts = IntArray(24)

            var weightedX = 0f
            var weightedY = 0f
            var weightSum = 0f

            var y = stepY
            while (y < height - stepY) {
                val ny = y.toFloat() / height
                val rowOff = y * rowStride
                var x = stepX
                while (x < width - stepX) {
                    val idx = rowOff + x
                    if (idx < buf.limit()) {
                        val lum = buf.get(idx).toInt() and 0xFF
                        sumLum += lum
                        sampleCount++
                        val bin = (lum * 23) / 255
                        histCounts[bin]++
                        if (lum >= 242) highClipCount++

                        val rightIdx = idx + stepX
                        val downIdx = idx + stepY * rowStride
                        if (rightIdx < buf.limit() && downIdx < buf.limit()) {
                            val lumR = buf.get(rightIdx).toInt() and 0xFF
                            val lumD = buf.get(downIdx).toInt() and 0xFF
                            val grad = (abs(lum - lumR) + abs(lum - lumD)).toFloat()
                            val nx = x.toFloat() / width
                            val centerBias = 1f - ((nx - 0.5f).pow(2) + (ny - 0.48f).pow(2))
                            val w = grad * centerBias.coerceAtLeast(0.2f)
                            weightedX += nx * w
                            weightedY += ny * w
                            weightSum += w
                        }
                    }
                    x += stepX
                }
                y += stepY
            }

            val avgLuma = if (sampleCount > 0) (sumLum.toFloat() / sampleCount) / 255f else 0.5f
            val clipRatio = if (sampleCount > 0) highClipCount.toFloat() / sampleCount else 0f
            val maxBin = histCounts.maxOrNull()?.coerceAtLeast(1) ?: 1
            val normalizedHist = FloatArray(24) { idx -> histCounts[idx].toFloat() / maxBin }

            val subjectX = if (weightSum > 10f) (weightedX / weightSum).coerceIn(0.2f, 0.8f) else 0.5f
            val subjectY = if (weightSum > 10f) (weightedY / weightSum).coerceIn(0.2f, 0.78f) else 0.45f
            val tracked = TrackedSubject(
                centerX = subjectX,
                centerY = subjectY,
                radiusX = 0.22f,
                radiusY = 0.29f,
                confidence = if (weightSum > 100f) 0.88f else 0.45f,
                isFaceDetected = weightSum > 140f && subjectY in 0.22f..0.68f
            )

            val suggestion = when {
                avgLuma < 0.20f && !pipeline.hdrHq -> AiShortcutSuggestion(
                    title = "Cahaya Rendah",
                    subtitle = "Aktifkan HDR HQ",
                    actionType = AiShortcutAction.ENABLE_HDR_HQ
                )
                clipRatio > 0.14f && !pipeline.hdrHq -> AiShortcutSuggestion(
                    title = "Highlight Tinggi",
                    subtitle = "Aktifkan HDR HQ",
                    actionType = AiShortcutAction.ENABLE_HDR_HQ
                )
                tracked.isFaceDetected && mode == CameraMode.FOTO -> AiShortcutSuggestion(
                    title = "Subjek Terdeteksi",
                    subtitle = "Beralih ke Portrait",
                    actionType = AiShortcutAction.SWITCH_PORTRAIT
                )
                else -> null
            }

            onSceneAnalyzed(tracked, suggestion, normalizedHist)
        } finally {
            image.close()
        }
    }

    /**
     * Converts color temperature (2800K..7500K) to smooth RGGB channel gains for Camera2 Manual WB.
     */
    private fun kelvinToRggb(kelvin: Int): RggbChannelVector {
        val temp = (kelvin.coerceIn(2400, 8500)) / 100f
        val r = if (temp <= 66f) 1f else (1.2929f * (temp - 60f).pow(-0.1332f)).coerceIn(0.5f, 1.5f)
        val g = if (temp <= 66f) {
            (0.39008f * ln(temp) - 0.63184f).coerceIn(0.5f, 1.3f)
        } else {
            (1.12989f * (temp - 60f).pow(-0.0755f)).coerceIn(0.5f, 1.3f)
        }
        val b = if (temp >= 66f) 1f else if (temp <= 19f) 0.3f else {
            (0.5432f * ln(temp - 10f) - 1.19625f).coerceIn(0.35f, 1.4f)
        }
        val invR = (1.15f / r).coerceIn(0.8f, 2.8f)
        val invG = (1.0f / g).coerceIn(0.8f, 1.6f)
        val invB = (1.15f / b).coerceIn(0.8f, 2.8f)
        return RggbChannelVector(invR, invG, invG, invB)
    }

    fun shutdown() {
        stopVideoRecording()
        try {
            cameraProvider?.unbindAll()
        } catch (_: Exception) {
        }
        cameraExecutor.shutdown()
        analysisExecutor.shutdown()
    }
}
