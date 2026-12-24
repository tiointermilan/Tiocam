package com.example.camera.hardware

import android.content.Context
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CameraMetadata
import android.os.Build
import android.util.Range
import androidx.camera.camera2.interop.Camera2CameraInfo
import androidx.camera.camera2.interop.ExperimentalCamera2Interop
import androidx.camera.core.CameraInfo
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageCapture
import androidx.camera.extensions.ExtensionMode
import androidx.camera.extensions.ExtensionsManager
import androidx.camera.video.Quality
import androidx.camera.video.Recorder
import com.example.camera.model.DeviceCapabilityReport
import com.example.camera.model.VideoResolution
import java.util.Locale

@androidx.annotation.OptIn(ExperimentalCamera2Interop::class)
object CameraCapabilityProbe {

    fun probe(
        context: Context,
        cameraInfo: CameraInfo?,
        extensionsManager: ExtensionsManager?,
        cameraSelector: CameraSelector,
        isFrontCamera: Boolean
    ): DeviceCapabilityReport {
        val sdk = Build.VERSION.SDK_INT
        val androidLabel = "Android ${Build.VERSION.RELEASE} (API $sdk)"
        val lensLabel = if (isFrontCamera) "Kamera Depan" else "Kamera Belakang"

        val cameraManager = context.getSystemService(Context.CAMERA_SERVICE) as? CameraManager
        val characteristics: CameraCharacteristics? = try {
            if (cameraInfo != null) {
                val camId = Camera2CameraInfo.from(cameraInfo).cameraId
                cameraManager?.getCameraCharacteristics(camId)
            } else {
                findDefaultCharacteristics(cameraManager, isFrontCamera)
            }
        } catch (_: Exception) {
            null
        }

        val hwLevel = characteristics?.get(CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL)
        val hwLevelLabel = when (hwLevel) {
            CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL_3 -> "Level 3 Camera2"
            CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL_FULL -> "Full Camera2"
            CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL_LIMITED -> "Limited Camera2"
            CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL_LEGACY -> "Legacy Camera2"
            CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL_EXTERNAL -> "External Camera2"
            else -> "Camera2"
        }

        val capabilities = characteristics?.get(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES)
            ?: IntArray(0)
        val supportsManualSensor = capabilities.contains(
            CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_MANUAL_SENSOR
        )

        val isoRange: Range<Int>? = characteristics?.get(CameraCharacteristics.SENSOR_INFO_SENSITIVITY_RANGE)
        val isoMin = (isoRange?.lower ?: 100).coerceAtLeast(25)
        val isoMax = (isoRange?.upper ?: 6400).coerceAtLeast(isoMin)

        val exposureRange: Range<Long>? = characteristics?.get(CameraCharacteristics.SENSOR_INFO_EXPOSURE_TIME_RANGE)
        val shutterMinNs = (exposureRange?.lower ?: 125_000L).coerceAtLeast(10_000L)
        val shutterMaxNs = (exposureRange?.upper ?: 1_000_000_000L).coerceAtLeast(shutterMinNs)

        val minFocusDist = characteristics?.get(CameraCharacteristics.LENS_INFO_MINIMUM_FOCUS_DISTANCE) ?: 0f
        val supportsManualFocus = minFocusDist > 0f && (
            hwLevel == CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL_FULL ||
                hwLevel == CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL_3 ||
                supportsManualSensor
            )

        val awbModes = characteristics?.get(CameraCharacteristics.CONTROL_AWB_AVAILABLE_MODES) ?: intArrayOf()
        val ccModes = characteristics?.get(CameraCharacteristics.COLOR_CORRECTION_AVAILABLE_ABERRATION_MODES)
        val supportsWbRggb = awbModes.contains(CameraMetadata.CONTROL_AWB_MODE_OFF) || ccModes != null

        val edgeModes = characteristics?.get(CameraCharacteristics.EDGE_AVAILABLE_EDGE_MODES) ?: intArrayOf()
        val supportsEdgeHq = edgeModes.contains(CameraMetadata.EDGE_MODE_HIGH_QUALITY)

        val nrModes = characteristics?.get(CameraCharacteristics.NOISE_REDUCTION_AVAILABLE_NOISE_REDUCTION_MODES)
            ?: intArrayOf()
        val supportsNrHq = nrModes.contains(CameraMetadata.NOISE_REDUCTION_MODE_HIGH_QUALITY)

        val tonemapModes = characteristics?.get(CameraCharacteristics.TONEMAP_AVAILABLE_TONE_MAP_MODES)
            ?: intArrayOf()
        val supportsTonemapHq = tonemapModes.contains(CameraMetadata.TONEMAP_MODE_HIGH_QUALITY)

        // Video capabilities via CameraX Recorder when available
        val supportedResolutions = mutableListOf<VideoResolution>()
        if (cameraInfo != null) {
            try {
                val videoCaps = Recorder.getVideoCapabilities(cameraInfo)
                val dynamicRange = androidx.camera.core.DynamicRange.SDR
                if (videoCaps.isQualitySupported(Quality.HD, dynamicRange)) {
                    supportedResolutions.add(VideoResolution.HD_720P)
                }
                if (videoCaps.isQualitySupported(Quality.FHD, dynamicRange)) {
                    supportedResolutions.add(VideoResolution.FHD_1080P)
                }
                if (videoCaps.isQualitySupported(Quality.UHD, dynamicRange)) {
                    supportedResolutions.add(VideoResolution.UHD_4K)
                }
            } catch (_: Exception) {
            }
        }
        if (supportedResolutions.isEmpty()) {
            supportedResolutions.addAll(listOf(VideoResolution.HD_720P, VideoResolution.FHD_1080P))
        }

        val fpsRanges = characteristics?.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES)
            ?: emptyArray()
        val supports60Fps = fpsRanges.any { it.upper >= 60 }

        val stabModes = characteristics?.get(CameraCharacteristics.CONTROL_AVAILABLE_VIDEO_STABILIZATION_MODES)
            ?: intArrayOf()
        val supportsEis = stabModes.contains(CameraMetadata.CONTROL_VIDEO_STABILIZATION_MODE_ON) ||
            (sdk >= Build.VERSION_CODES.TIRAMISU && stabModes.contains(
                CameraMetadata.CONTROL_VIDEO_STABILIZATION_MODE_PREVIEW_STABILIZATION
            ))
        val supportsPreviewStab = sdk >= Build.VERSION_CODES.TIRAMISU &&
            stabModes.contains(CameraMetadata.CONTROL_VIDEO_STABILIZATION_MODE_PREVIEW_STABILIZATION)

        // Zoom & Ultrawide probing
        val zoomState = cameraInfo?.zoomState?.value
        val rawMinZoom = zoomState?.minZoomRatio ?: probeZoomRatioLower(characteristics)
        val rawMaxZoom = zoomState?.maxZoomRatio ?: (characteristics?.get(
            CameraCharacteristics.SCALER_AVAILABLE_MAX_DIGITAL_ZOOM
        ) ?: 10.0f)

        val hasSeparateUltrawide = !isFrontCamera && hasSeparateUltrawideCamera(cameraManager)
        val hasZoomRatioUltrawide = rawMinZoom < 0.92f
        val hasUltrawide = hasZoomRatioUltrawide || hasSeparateUltrawide

        val minZoom = if (hasZoomRatioUltrawide) rawMinZoom.coerceAtLeast(0.5f) else 1.0f
        val maxZoom = rawMaxZoom.coerceIn(2.0f, 10.0f)

        val ultrawideLabel = when {
            hasZoomRatioUltrawide -> String.format(Locale.US, "Didukung (%.1fx+)", minZoom)
            hasSeparateUltrawide -> "Lensa Terpisah (0.6x)"
            else -> "Hanya Lensa Utama 1.0x+"
        }

        // CameraX Vendor Extensions probing (Android 12+ / vendor supported)
        val supportsVendorHdr = try {
            extensionsManager?.isExtensionAvailable(cameraSelector, ExtensionMode.HDR) == true
        } catch (_: Exception) {
            false
        }
        val supportsVendorNight = try {
            extensionsManager?.isExtensionAvailable(cameraSelector, ExtensionMode.NIGHT) == true
        } catch (_: Exception) {
            false
        }

        // Ultra HDR JPEG_R (Android 14+ / API 34+) and RAW DNG + ZSL (CameraX 1.5+)
        var supportsUltraHdr = false
        var supportsRawDng = false
        var supportsZsl = false
        if (cameraInfo != null) {
            try {
                val imgCaps = ImageCapture.getImageCaptureCapabilities(cameraInfo)
                val formats = imgCaps.supportedOutputFormats
                if (sdk >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                    supportsUltraHdr = formats.contains(ImageCapture.OUTPUT_FORMAT_JPEG_ULTRA_HDR)
                }
                supportsRawDng = formats.contains(ImageCapture.OUTPUT_FORMAT_RAW_JPEG)
            } catch (_: Exception) {
            }
            try {
                supportsZsl = cameraInfo.isZslSupported
            } catch (_: Exception) {
            }
        }

        // Exposure compensation range
        val evState = cameraInfo?.exposureState
        val evMin = evState?.exposureCompensationRange?.lower ?: -12
        val evMax = evState?.exposureCompensationRange?.upper ?: 12
        val evStep = evState?.exposureCompensationStep?.toFloat() ?: 0.25f

        val focalLengths = characteristics?.get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)
        val focalMm = focalLengths?.firstOrNull() ?: 4.7f

        val osNote = when {
            sdk <= Build.VERSION_CODES.Q -> {
                "Optimasi OS Lama (API $sdk): HDR+ Multi-Frame Stacking, Unsharp Clarity & Hybrid Disc Bokeh aktif melampaui kamera bawaan."
            }
            sdk <= Build.VERSION_CODES.TIRAMISU -> {
                "Optimasi Camera2 + HDR+ (API $sdk): Multi-Frame Denoise, Edge/NR/Tonemap HQ & GPU 3D LUT aktif."
            }
            else -> {
                val ultra = if (supportsUltraHdr) " + Ultra HDR" else ""
                "Optimasi Flagship API $sdk: Preview Stabilization$ultra, HDR+ Multi-Frame, Camera2 Manual & 64-tap GPU Bokeh aktif."
            }
        }

        return DeviceCapabilityReport(
            lensFacingLabel = lensLabel,
            hardwareLevelLabel = hwLevelLabel,
            androidVersionLabel = androidLabel,
            osOptimizationNote = osNote,
            supportsManualSensor = supportsManualSensor,
            isoMin = isoMin,
            isoMax = isoMax,
            shutterMinNs = shutterMinNs,
            shutterMaxNs = shutterMaxNs,
            minFocusDistance = minFocusDist,
            supportsManualFocus = supportsManualFocus,
            supportsWbRggb = supportsWbRggb,
            supportsEdgeHq = supportsEdgeHq,
            supportsNrHq = supportsNrHq,
            supportsTonemapHq = supportsTonemapHq,
            supportedVideoResolutions = supportedResolutions,
            supports60Fps = supports60Fps,
            supportsEis = supportsEis,
            supportsPreviewStabilization = supportsPreviewStab,
            hasUltrawide = hasUltrawide,
            ultrawideLabel = ultrawideLabel,
            minZoomRatio = minZoom,
            maxZoomRatio = maxZoom,
            supportsVendorHdr = supportsVendorHdr,
            supportsVendorNight = supportsVendorNight,
            supportsUltraHdrJpegR = supportsUltraHdr,
            supportsRawDng = supportsRawDng,
            supportsZsl = supportsZsl,
            evMinIndex = evMin,
            evMaxIndex = evMax,
            evStep = evStep,
            focalLengthMm = focalMm
        )
    }

    private fun findDefaultCharacteristics(
        manager: CameraManager?,
        isFront: Boolean
    ): CameraCharacteristics? {
        if (manager == null) return null
        val targetFacing = if (isFront) {
            CameraCharacteristics.LENS_FACING_FRONT
        } else {
            CameraCharacteristics.LENS_FACING_BACK
        }
        return manager.cameraIdList.firstNotNullOfOrNull { id ->
            val chars = manager.getCameraCharacteristics(id)
            if (chars.get(CameraCharacteristics.LENS_FACING) == targetFacing) chars else null
        }
    }

    private fun probeZoomRatioLower(characteristics: CameraCharacteristics?): Float {
        if (characteristics == null) return 1.0f
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            characteristics.get(CameraCharacteristics.CONTROL_ZOOM_RATIO_RANGE)?.lower ?: 1.0f
        } else {
            1.0f
        }
    }

    private fun hasSeparateUltrawideCamera(manager: CameraManager?): Boolean {
        if (manager == null) return false
        return try {
            val backFocalLengths = mutableListOf<Float>()
            for (id in manager.cameraIdList) {
                val chars = manager.getCameraCharacteristics(id)
                if (chars.get(CameraCharacteristics.LENS_FACING) == CameraCharacteristics.LENS_FACING_BACK) {
                    val fl = chars.get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)?.firstOrNull()
                    if (fl != null) backFocalLengths.add(fl)
                }
            }
            if (backFocalLengths.size < 2) return false
            val minFl = backFocalLengths.minOrNull() ?: return false
            val maxFl = backFocalLengths.maxOrNull() ?: return false
            minFl < maxFl * 0.72f
        } catch (_: Exception) {
            false
        }
    }
}
