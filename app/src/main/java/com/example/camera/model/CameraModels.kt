package com.example.camera.model

import android.net.Uri
import android.os.Build

enum class CameraMode(val label: String) {
    FOTO("FOTO"),
    LIVE("LIVE"),
    PORTRAIT("PORTRAIT"),
    SINEMATIK("SINEMATIK"),
    VIDEO("VIDEO")
}

enum class FlashOption(val label: String) {
    OFF("Mati"),
    AUTO("Otomatis"),
    ON("Aktif"),
    TORCH("Obor")
}

enum class AiPowerMode(val label: String, val targetAnalysisFps: Int, val bokehTaps: Int) {
    HEMAT_DAYA("Hemat Daya", 6, 16),
    SEIMBANG("Seimbang", 15, 32),
    MAKSIMAL("Maksimal", 30, 64)
}

enum class VideoResolution(val label: String, val shortLabel: String, val width: Int, val height: Int) {
    HD_720P("720p HD", "720p", 1280, 720),
    FHD_1080P("1080p FHD", "1080p", 1920, 1080),
    UHD_4K("4K UHD", "4K", 3840, 2160)
}

enum class TimerOption(val seconds: Int, val label: String) {
    OFF(0, "0s"),
    THREE(3, "3s"),
    TEN(10, "10s")
}

enum class ColorScienceProfile(val label: String, val shaderId: Int) {
    STANDARD("Standar", 0),
    LEICA_VIVID("Leica Vivid", 1),
    LEICA_CLASSIC("Leica Classic", 2),
    HASSELBLAD("Hasselblad", 3)
}

enum class ActiveDrawer {
    NONE,
    PRO,
    LUT,
    PORTRAIT,
    VIDEO,
    PIPELINE
}

data class LutPreset(
    val id: String,
    val name: String,
    val gridSize: Int, // 17, 33, or 65
    val isBuiltIn: Boolean = true,
    val fileUriString: String? = null,
    val data: FloatArray // flattened RGB triplets size = gridSize^3 * 3
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is LutPreset) return false
        return id == other.id && name == other.name && gridSize == other.gridSize
    }

    override fun hashCode(): Int {
        var result = id.hashCode()
        result = 31 * result + name.hashCode()
        result = 31 * result + gridSize
        return result
    }
}

data class ProSettings(
    val enabled: Boolean = false,
    val isoAuto: Boolean = true,
    val iso: Int = 200,
    val shutterAuto: Boolean = true,
    val shutterNs: Long = 16_666_666L, // 1/60s
    val mfAuto: Boolean = true,
    val focusDistance: Float = 0f, // 0f = infinity, up to minFocusDistance
    val wbAuto: Boolean = true,
    val wbKelvin: Int = 5200,
    val evIndex: Int = 0,
    val rawDngEnabled: Boolean = false
)

data class ImagePipelineSettings(
    val hdrHq: Boolean = true,
    val hdrPlusMultiFrame: Boolean = true,
    val watermarkExif: Boolean = true,
    val edgeHq: Boolean = true,
    val nrHq: Boolean = true,
    val tonemapHq: Boolean = true,
    val focusPeaking: Boolean = false,
    val zebra95: Boolean = false,
    val liveHistogram: Boolean = false,
    val gridOverlay: Boolean = true,
    val horizonLevel: Boolean = true,
    val colorProfile: ColorScienceProfile = ColorScienceProfile.STANDARD
)

data class PortraitSettings(
    val apertureFStop: Float = 2.0f, // f/1.4 .. f/16
    val bloomIntensity: Float = 0.25f, // 0f .. 1f
    val rackFocusTarget: Float = 0f // 0f = foreground subject, 1f = background
)

data class VideoSettings(
    val resolution: VideoResolution = VideoResolution.FHD_1080P,
    val fps: Int = 30,
    val bitrateMbps: Int = 50,
    val eisEnabled: Boolean = true
)

data class TrackedSubject(
    val centerX: Float = 0.5f,
    val centerY: Float = 0.44f,
    val radiusX: Float = 0.22f,
    val radiusY: Float = 0.30f,
    val confidence: Float = 0.0f,
    val isFaceDetected: Boolean = false
)

data class AiShortcutSuggestion(
    val title: String,
    val subtitle: String,
    val actionType: AiShortcutAction
)

enum class AiShortcutAction {
    ENABLE_HDR_HQ,
    SWITCH_PORTRAIT,
    ENABLE_NIGHT_BOOST,
    LOCK_HORIZON
}

data class FocusReticleState(
    val normX: Float = 0.5f,
    val normY: Float = 0.5f,
    val isVisible: Boolean = false,
    val isLocked: Boolean = false,
    val isFocused: Boolean = false,
    val evValue: Float = 0f
)

data class DeviceCapabilityReport(
    val lensFacingLabel: String = "Kamera Belakang",
    val hardwareLevelLabel: String = "Full Camera2",
    val androidVersionLabel: String = "Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})",
    val osOptimizationNote: String = "",
    val supportsManualSensor: Boolean = true,
    val isoMin: Int = 100,
    val isoMax: Int = 6400,
    val shutterMinNs: Long = 125_000L, // 1/8000s
    val shutterMaxNs: Long = 1_000_000_000L, // 1s
    val minFocusDistance: Float = 10f,
    val supportsManualFocus: Boolean = true,
    val supportsWbRggb: Boolean = true,
    val supportsEdgeHq: Boolean = true,
    val supportsNrHq: Boolean = true,
    val supportsTonemapHq: Boolean = true,
    val supportedVideoResolutions: List<VideoResolution> = listOf(VideoResolution.HD_720P, VideoResolution.FHD_1080P),
    val supports60Fps: Boolean = true,
    val supportsEis: Boolean = true,
    val supportsPreviewStabilization: Boolean = false,
    val hasUltrawide: Boolean = false,
    val ultrawideLabel: String = "Hanya Lensa Utama 1.0x+",
    val minZoomRatio: Float = 1.0f,
    val maxZoomRatio: Float = 10.0f,
    val supportsVendorHdr: Boolean = false,
    val supportsVendorNight: Boolean = false,
    val supportsUltraHdrJpegR: Boolean = false,
    val supportsRawDng: Boolean = false,
    val supportsZsl: Boolean = false,
    val evMinIndex: Int = -12,
    val evMaxIndex: Int = 12,
    val evStep: Float = 0.25f,
    val focalLengthMm: Float = 4.7f
)

data class CapturedMediaItem(
    val uri: Uri,
    val displayName: String,
    val isVideo: Boolean,
    val isLivePhoto: Boolean = false,
    val pairedMotionUri: Uri? = null,
    val dateAddedMillis: Long,
    val sizeBytes: Long,
    val mimeType: String
)
