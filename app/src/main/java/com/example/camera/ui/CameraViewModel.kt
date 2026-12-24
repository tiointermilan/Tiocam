package com.example.camera.ui

import android.app.Application
import android.net.Uri
import androidx.camera.core.Preview
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.viewModelScope
import com.example.camera.engine.CameraEngine
import com.example.camera.engine.HorizonAndBatteryMonitor
import com.example.camera.gl.GlRenderParams
import com.example.camera.lut.CubeLutParser
import com.example.camera.model.ActiveDrawer
import com.example.camera.model.AiPowerMode
import com.example.camera.model.AiShortcutAction
import com.example.camera.model.AiShortcutSuggestion
import com.example.camera.model.CameraMode
import com.example.camera.model.CapturedMediaItem
import com.example.camera.model.ColorScienceProfile
import com.example.camera.model.DeviceCapabilityReport
import com.example.camera.model.FlashOption
import com.example.camera.model.FocusReticleState
import com.example.camera.model.ImagePipelineSettings
import com.example.camera.model.LutPreset
import com.example.camera.model.PortraitSettings
import com.example.camera.model.ProSettings
import com.example.camera.model.TimerOption
import com.example.camera.model.TrackedSubject
import com.example.camera.model.VideoResolution
import com.example.camera.model.VideoSettings
import com.example.camera.processing.PhotoCaptureMetadata
import com.example.camera.processing.PhotoPostProcessor
import com.example.camera.storage.MediaRepository
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class CameraUiState(
    val isCameraReady: Boolean = false,
    val mode: CameraMode = CameraMode.FOTO,
    val isFrontCamera: Boolean = false,
    val flashOption: FlashOption = FlashOption.OFF,
    val zoomRatio: Float = 1.0f,
    val capabilityReport: DeviceCapabilityReport = DeviceCapabilityReport(),
    val proSettings: ProSettings = ProSettings(),
    val pipelineSettings: ImagePipelineSettings = ImagePipelineSettings(),
    val portraitSettings: PortraitSettings = PortraitSettings(),
    val videoSettings: VideoSettings = VideoSettings(),
    val availableLuts: List<LutPreset> = emptyList(),
    val selectedLut: LutPreset? = null,
    val lutIntensity: Float = 0.35f,
    val aiPowerMode: AiPowerMode = AiPowerMode.SEIMBANG,
    val autoLowPowerUnder20: Boolean = true,
    val batteryPercent: Int = 100,
    val batteryTempC: Float = 33.0f,
    val isThermalGuardActive: Boolean = false,
    val horizonDegrees: Float = 0f,
    val trackedSubject: TrackedSubject = TrackedSubject(),
    val aiSuggestion: AiShortcutSuggestion? = null,
    val histogramBins: FloatArray = FloatArray(24),
    val focusReticle: FocusReticleState = FocusReticleState(),
    val timerOption: TimerOption = TimerOption.OFF,
    val countdownSeconds: Int = 0,
    val activeDrawer: ActiveDrawer = ActiveDrawer.NONE,
    val showDiagnostics: Boolean = false,
    val showGallery: Boolean = false,
    val galleryItems: List<CapturedMediaItem> = emptyList(),
    val isCapturing: Boolean = false,
    val isRecording: Boolean = false,
    val recordingSeconds: Int = 0,
    val statusBanner: String? = null
)

class CameraViewModel(application: Application) : AndroidViewModel(application) {

    private val appContext = application.applicationContext
    private val engine = CameraEngine(appContext, viewModelScope)
    private val monitor = HorizonAndBatteryMonitor(appContext)

    private val _uiState = MutableStateFlow(CameraUiState())
    val uiState: StateFlow<CameraUiState> = _uiState.asStateFlow()

    private var currentLifecycleOwner: LifecycleOwner? = null
    private var currentSurfaceProvider: Preview.SurfaceProvider? = null
    private var bannerJob: Job? = null
    private var recordingTimerJob: Job? = null
    private var reticleHideJob: Job? = null
    private var countdownJob: Job? = null
    private var userPreferredPowerMode: AiPowerMode = AiPowerMode.SEIMBANG

    val glRenderParams: StateFlow<GlRenderParams> = _uiState
        .map { state ->
            val bokehActive = state.mode == CameraMode.PORTRAIT || state.mode == CameraMode.SINEMATIK
            val apertureFactor = if (bokehActive) {
                ((16f - state.portraitSettings.apertureFStop) / (16f - 1.4f)).coerceIn(0f, 1f)
            } else {
                0f
            }
            GlRenderParams(
                lutPreset = state.selectedLut,
                lutIntensity = state.lutIntensity,
                focusPeaking = state.pipelineSettings.focusPeaking,
                zebra95 = state.pipelineSettings.zebra95,
                bokehStrength = apertureFactor,
                bokehTaps = state.aiPowerMode.bokehTaps,
                bloomIntensity = if (bokehActive) state.portraitSettings.bloomIntensity else 0f,
                rackFocusTarget = if (bokehActive) state.portraitSettings.rackFocusTarget else 0f,
                subjectCenterX = state.trackedSubject.centerX,
                subjectCenterY = state.trackedSubject.centerY,
                subjectRadiusX = state.trackedSubject.radiusX,
                subjectRadiusY = state.trackedSubject.radiusY,
                hdrPreviewBoost = state.pipelineSettings.hdrHq,
                cinemaCrop = state.mode == CameraMode.SINEMATIK,
                colorProfileId = state.pipelineSettings.colorProfile.shaderId
            )
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), GlRenderParams())

    init {
        val builtIn = CubeLutParser.builtInPresets()
        val savedCustom = CubeLutParser.loadSavedCustomLuts(appContext)
        val allLuts = builtIn + savedCustom
        _uiState.update {
            it.copy(
                availableLuts = allLuts,
                selectedLut = builtIn.firstOrNull(),
                lutIntensity = 0.35f
            )
        }

        viewModelScope.launch {
            engine.initialize()
            _uiState.update { it.copy(isCameraReady = true) }
            rebindIfReady()
        }

        viewModelScope.launch {
            monitor.horizonDegrees.collect { deg ->
                _uiState.update { it.copy(horizonDegrees = deg) }
            }
        }

        viewModelScope.launch {
            monitor.batteryPercent.collect { pct ->
                _uiState.update { state ->
                    val targetMode = computeEffectivePowerMode(state, pct, state.isThermalGuardActive)
                    engine.setAiPowerMode(targetMode)
                    state.copy(batteryPercent = pct, aiPowerMode = targetMode)
                }
            }
        }

        viewModelScope.launch {
            monitor.batteryTempC.collect { temp ->
                _uiState.update { it.copy(batteryTempC = temp) }
            }
        }

        viewModelScope.launch {
            monitor.isThermalGuardActive.collect { hot ->
                _uiState.update { state ->
                    val targetMode = computeEffectivePowerMode(state, state.batteryPercent, hot)
                    engine.setAiPowerMode(targetMode)
                    state.copy(isThermalGuardActive = hot, aiPowerMode = targetMode)
                }
            }
        }

        refreshGallery()
    }

    private fun computeEffectivePowerMode(
        state: CameraUiState,
        batteryPct: Int,
        thermalHot: Boolean
    ): AiPowerMode {
        return if (thermalHot || (state.autoLowPowerUnder20 && batteryPct < 20)) {
            AiPowerMode.HEMAT_DAYA
        } else {
            userPreferredPowerMode
        }
    }

    fun startSensors() {
        monitor.start()
    }

    fun stopSensors() {
        monitor.stop()
    }

    fun attachCameraSession(owner: LifecycleOwner, provider: Preview.SurfaceProvider) {
        currentLifecycleOwner = owner
        currentSurfaceProvider = provider
        if (_uiState.value.isCameraReady) {
            rebindIfReady()
        }
    }

    private fun rebindIfReady() {
        val owner = currentLifecycleOwner ?: return
        val provider = currentSurfaceProvider ?: return
        val s = _uiState.value
        engine.bindCamera(
            lifecycleOwner = owner,
            surfaceProvider = provider,
            mode = s.mode,
            isFrontCamera = s.isFrontCamera,
            flashOption = s.flashOption,
            videoSettings = s.videoSettings,
            pipeline = s.pipelineSettings,
            proSettings = s.proSettings,
            onReportUpdated = { report ->
                _uiState.update { st ->
                    val clampedRes = if (report.supportedVideoResolutions.contains(st.videoSettings.resolution)) {
                        st.videoSettings.resolution
                    } else {
                        report.supportedVideoResolutions.lastOrNull() ?: VideoResolution.FHD_1080P
                    }
                    val clampedFps = if (st.videoSettings.fps == 60 && !report.supports60Fps) 30 else st.videoSettings.fps
                    st.copy(
                        capabilityReport = report,
                        videoSettings = st.videoSettings.copy(resolution = clampedRes, fps = clampedFps)
                    )
                }
            },
            onSceneAnalyzed = { subject, suggestion, histBins ->
                _uiState.update { st ->
                    st.copy(
                        trackedSubject = subject,
                        aiSuggestion = suggestion,
                        histogramBins = histBins
                    )
                }
            },
            onZoomStateChanged = { ratio ->
                _uiState.update { it.copy(zoomRatio = ratio) }
            }
        )
    }

    fun selectMode(mode: CameraMode) {
        if (_uiState.value.isRecording) {
            engine.stopVideoRecording()
        }
        _uiState.update {
            val nextDrawer = when (mode) {
                CameraMode.PORTRAIT, CameraMode.SINEMATIK ->
                    if (it.activeDrawer == ActiveDrawer.VIDEO) ActiveDrawer.PORTRAIT else it.activeDrawer
                CameraMode.VIDEO ->
                    if (it.activeDrawer == ActiveDrawer.PORTRAIT) ActiveDrawer.VIDEO else it.activeDrawer
                else ->
                    if (it.activeDrawer == ActiveDrawer.PORTRAIT || it.activeDrawer == ActiveDrawer.VIDEO) {
                        ActiveDrawer.NONE
                    } else {
                        it.activeDrawer
                    }
            }
            it.copy(mode = mode, activeDrawer = nextDrawer)
        }
        rebindIfReady()
    }

    fun toggleCameraFacing() {
        if (_uiState.value.isRecording) return
        _uiState.update { it.copy(isFrontCamera = !it.isFrontCamera, zoomRatio = 1.0f) }
        rebindIfReady()
    }

    fun cycleFlash() {
        val next = when (_uiState.value.flashOption) {
            FlashOption.OFF -> FlashOption.AUTO
            FlashOption.AUTO -> FlashOption.ON
            FlashOption.ON -> FlashOption.TORCH
            FlashOption.TORCH -> FlashOption.OFF
        }
        _uiState.update { it.copy(flashOption = next) }
        engine.updateFlash(next)
        showBanner("Flash: ${next.label}")
    }

    fun setZoom(ratio: Float) {
        val report = _uiState.value.capabilityReport
        val clamped = ratio.coerceIn(report.minZoomRatio, report.maxZoomRatio)
        _uiState.update { it.copy(zoomRatio = clamped) }
        engine.setZoomRatio(clamped)
    }

    fun toggleDrawer(drawer: ActiveDrawer) {
        _uiState.update {
            val next = if (it.activeDrawer == drawer) ActiveDrawer.NONE else drawer
            val proEnabled = if (next == ActiveDrawer.PRO) true else it.proSettings.enabled
            it.copy(
                activeDrawer = next,
                proSettings = it.proSettings.copy(enabled = proEnabled)
            )
        }
        if (drawer == ActiveDrawer.PRO) {
            val s = _uiState.value
            engine.applyDynamicProAndPipeline(s.proSettings, s.pipelineSettings)
        }
    }

    fun toggleProEnabled() {
        _uiState.update {
            val newEnabled = !it.proSettings.enabled
            it.copy(
                proSettings = it.proSettings.copy(enabled = newEnabled),
                activeDrawer = if (newEnabled) ActiveDrawer.PRO else ActiveDrawer.NONE
            )
        }
        val s = _uiState.value
        engine.applyDynamicProAndPipeline(s.proSettings, s.pipelineSettings)
    }

    fun updateProSettings(transform: (ProSettings) -> ProSettings) {
        _uiState.update { it.copy(proSettings = transform(it.proSettings).copy(enabled = true)) }
        val s = _uiState.value
        engine.applyDynamicProAndPipeline(s.proSettings, s.pipelineSettings)
    }

    fun updatePipelineSettings(
        rebindNeeded: Boolean = false,
        transform: (ImagePipelineSettings) -> ImagePipelineSettings
    ) {
        _uiState.update { it.copy(pipelineSettings = transform(it.pipelineSettings)) }
        val s = _uiState.value
        if (rebindNeeded) {
            rebindIfReady()
        } else {
            engine.applyDynamicProAndPipeline(s.proSettings, s.pipelineSettings)
        }
    }

    fun updatePortraitSettings(transform: (PortraitSettings) -> PortraitSettings) {
        _uiState.update { it.copy(portraitSettings = transform(it.portraitSettings)) }
    }

    fun toggleRackFocus() {
        _uiState.update {
            val next = if (it.portraitSettings.rackFocusTarget < 0.5f) 1f else 0f
            it.copy(portraitSettings = it.portraitSettings.copy(rackFocusTarget = next))
        }
        val label = if (_uiState.value.portraitSettings.rackFocusTarget > 0.5f) {
            "Rack Focus: Latar Belakang"
        } else {
            "Rack Focus: Subjek Utama"
        }
        showBanner(label)
    }

    fun updateVideoSettings(transform: (VideoSettings) -> VideoSettings) {
        _uiState.update { it.copy(videoSettings = transform(it.videoSettings)) }
        if (_uiState.value.mode == CameraMode.VIDEO || _uiState.value.mode == CameraMode.LIVE) {
            rebindIfReady()
        }
    }

    fun selectLut(preset: LutPreset?) {
        _uiState.update { it.copy(selectedLut = preset) }
    }

    fun setLutIntensity(intensity: Float) {
        _uiState.update { it.copy(lutIntensity = intensity.coerceIn(0f, 1f)) }
    }

    fun importCubeLut(uri: Uri, displayName: String?) {
        viewModelScope.launch {
            val imported = CubeLutParser.importCubeFile(appContext, uri, displayName)
            if (imported != null) {
                _uiState.update { state ->
                    val updatedList = (state.availableLuts.filterNot { it.id == imported.id }) + imported
                    state.copy(
                        availableLuts = updatedList,
                        selectedLut = imported
                    )
                }
                showBanner("LUT ${imported.name} (${imported.gridSize} titik) diimpor")
            } else {
                showBanner("File .cube tidak valid (dukung 17/33/65)")
            }
        }
    }

    fun setAiPowerMode(mode: AiPowerMode) {
        userPreferredPowerMode = mode
        engine.setAiPowerMode(mode)
        _uiState.update { it.copy(aiPowerMode = mode) }
    }

    fun setAutoLowPowerUnder20(enabled: Boolean) {
        _uiState.update { state ->
            val effective = if (enabled && state.batteryPercent < 20) {
                AiPowerMode.HEMAT_DAYA
            } else {
                userPreferredPowerMode
            }
            engine.setAiPowerMode(effective)
            state.copy(autoLowPowerUnder20 = enabled, aiPowerMode = effective)
        }
    }

    fun applyAiShortcut(action: AiShortcutAction) {
        when (action) {
            AiShortcutAction.ENABLE_HDR_HQ, AiShortcutAction.ENABLE_NIGHT_BOOST -> {
                updatePipelineSettings(rebindNeeded = true) { it.copy(hdrHq = true) }
                showBanner("HDR HQ Aktif")
            }
            AiShortcutAction.SWITCH_PORTRAIT -> {
                selectMode(CameraMode.PORTRAIT)
            }
            AiShortcutAction.LOCK_HORIZON -> {
                updatePipelineSettings { it.copy(horizonLevel = true) }
            }
        }
    }

    fun onViewfinderTap(normX: Float, normY: Float, isLongPress: Boolean) {
        if (_uiState.value.focusReticle.isLocked && !isLongPress) {
            engine.unlockFocusAndExposure()
            _uiState.update {
                it.copy(
                    focusReticle = it.focusReticle.copy(isLocked = false, isVisible = false)
                )
            }
            showBanner("Kunci AE/AF dilepas")
            return
        }

        reticleHideJob?.cancel()
        _uiState.update {
            it.copy(
                focusReticle = it.focusReticle.copy(
                    normX = normX,
                    normY = normY,
                    isVisible = true,
                    isLocked = isLongPress,
                    isFocused = false
                )
            )
        }

        engine.tapOrLockFocus(normX, normY, lockAeAf = isLongPress) { focused ->
            _uiState.update {
                it.copy(focusReticle = it.focusReticle.copy(isFocused = focused))
            }
        }

        if (isLongPress) {
            showBanner("KUNCI AE/AF Aktif")
        } else {
            reticleHideJob = viewModelScope.launch {
                delay(3200L)
                _uiState.update {
                    if (!it.focusReticle.isLocked) {
                        it.copy(focusReticle = it.focusReticle.copy(isVisible = false))
                    } else {
                        it
                    }
                }
            }
        }
    }

    fun setEvIndex(index: Int) {
        val report = _uiState.value.capabilityReport
        val clamped = index.coerceIn(report.evMinIndex, report.evMaxIndex)
        val evVal = clamped * report.evStep
        _uiState.update {
            it.copy(
                proSettings = it.proSettings.copy(evIndex = clamped),
                focusReticle = it.focusReticle.copy(evValue = evVal)
            )
        }
        val s = _uiState.value
        engine.applyDynamicProAndPipeline(s.proSettings, s.pipelineSettings)
    }

    fun cycleTimer() {
        val next = when (_uiState.value.timerOption) {
            TimerOption.OFF -> TimerOption.THREE
            TimerOption.THREE -> TimerOption.TEN
            TimerOption.TEN -> TimerOption.OFF
        }
        _uiState.update { it.copy(timerOption = next) }
        showBanner(if (next == TimerOption.OFF) "Timer: Mati" else "Timer: ${next.label}")
    }

    fun selectColorProfile(profile: ColorScienceProfile) {
        _uiState.update {
            it.copy(pipelineSettings = it.pipelineSettings.copy(colorProfile = profile))
        }
    }

    fun toggleRawDng() {
        val next = !_uiState.value.proSettings.rawDngEnabled
        _uiState.update {
            it.copy(proSettings = it.proSettings.copy(enabled = true, rawDngEnabled = next))
        }
        rebindIfReady()
        showBanner(if (next) "RAW+JPEG (DNG) Aktif" else "Format JPEG 100%")
    }

    fun onShutterPressed(hasAudioPermission: Boolean) {
        val state = _uiState.value
        if (state.countdownSeconds > 0) {
            countdownJob?.cancel()
            _uiState.update { it.copy(countdownSeconds = 0) }
            showBanner("Timer dibatalkan")
            return
        }

        if (state.mode == CameraMode.VIDEO) {
            if (state.isRecording) {
                engine.stopVideoRecording()
                stopRecordingTimer()
            } else {
                val ts = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
                engine.startVideoRecording(
                    fileNamePrefix = "TioVid_$ts",
                    includeAudio = hasAudioPermission,
                    isLiveBurst = false,
                    onStarted = {
                        _uiState.update { it.copy(isRecording = true, recordingSeconds = 0) }
                        startRecordingTimer()
                    },
                    onFinalized = { uri ->
                        stopRecordingTimer()
                        _uiState.update { it.copy(isRecording = false, recordingSeconds = 0) }
                        if (uri != null) {
                            showBanner("Video disimpan ke DCIM/TioLensCam")
                            refreshGallery()
                        } else {
                            showBanner("Perekaman video dibatalkan")
                        }
                    }
                )
            }
            return
        }

        if (state.isCapturing) return

        val delaySecs = state.timerOption.seconds
        if (delaySecs > 0) {
            countdownJob?.cancel()
            countdownJob = viewModelScope.launch {
                for (sec in delaySecs downTo 1) {
                    _uiState.update { it.copy(countdownSeconds = sec) }
                    delay(1000L)
                }
                _uiState.update { it.copy(countdownSeconds = 0) }
                executePhotoCapture()
            }
        } else {
            executePhotoCapture()
        }
    }

    private fun executePhotoCapture() {
        val state = _uiState.value
        if (state.isCapturing) return
        _uiState.update { it.copy(isCapturing = true) }

        val ts = SimpleDateFormat("yyyyMMdd_HHmmss_SSS", Locale.US).format(Date())
        val isLive = state.mode == CameraMode.LIVE
        val baseName = if (isLive) "TioLive_$ts" else "TioLens_$ts"

        if (isLive) {
            engine.startVideoRecording(
                fileNamePrefix = baseName,
                includeAudio = false,
                isLiveBurst = true,
                onStarted = {},
                onFinalized = { refreshGallery() }
            )
        }

        viewModelScope.launch {
            val s = _uiState.value
            val useRawDng = s.proSettings.enabled && s.proSettings.rawDngEnabled && s.capabilityReport.supportsRawDng
            val useMultiFrame = !useRawDng && !isLive && s.mode == CameraMode.FOTO && s.pipelineSettings.hdrPlusMultiFrame

            val burstFrames: List<ByteArray> = when {
                useRawDng -> listOfNotNull(engine.captureRawDngAndJpeg(baseName))
                useMultiFrame -> engine.captureBurstJpegBytes(3)
                else -> listOfNotNull(engine.captureRawJpegBytes())
            }

            if (burstFrames.isNotEmpty()) {
                val bokehActive = s.mode == CameraMode.PORTRAIT || s.mode == CameraMode.SINEMATIK
                val savedUri = PhotoPostProcessor.processAndSaveJpeg(
                    context = appContext,
                    rawBurstBytes = burstFrames,
                    meta = PhotoCaptureMetadata(
                        mode = s.mode,
                        baseFileName = baseName,
                        isFrontCamera = s.isFrontCamera,
                        hdrHqEnabled = s.pipelineSettings.hdrHq,
                        hdrPlusMultiFrame = useMultiFrame,
                        colorProfile = s.pipelineSettings.colorProfile,
                        watermarkEnabled = s.pipelineSettings.watermarkExif,
                        lutPreset = s.selectedLut,
                        lutIntensity = s.lutIntensity,
                        bokehEnabled = bokehActive,
                        bokehTaps = if (s.isThermalGuardActive) 32 else s.aiPowerMode.bokehTaps,
                        apertureFStop = if (bokehActive) s.portraitSettings.apertureFStop else 1.8f,
                        bloomIntensity = if (bokehActive) s.portraitSettings.bloomIntensity else 0f,
                        rackFocusTarget = if (bokehActive) s.portraitSettings.rackFocusTarget else 0f,
                        trackedSubject = s.trackedSubject,
                        cinemaAspect = s.mode == CameraMode.SINEMATIK,
                        isoUsed = s.proSettings.iso,
                        shutterNsUsed = s.proSettings.shutterNs,
                        focalLengthMm = s.capabilityReport.focalLengthMm
                    )
                )
                if (savedUri != null) {
                    val label = when {
                        isLive -> "Live Photo disimpan (JPEG 100% + Clip)"
                        useRawDng -> "RAW (.dng) + JPEG 100% disimpan"
                        useMultiFrame -> "HDR+ ${burstFrames.size}-Frame disimpan"
                        else -> "Foto disimpan ke DCIM/TioLensCam"
                    }
                    showBanner(label)
                    refreshGallery()
                } else {
                    showBanner("Gagal memproses foto")
                }
            } else {
                showBanner("Gagal menangkap gambar")
            }
            _uiState.update { it.copy(isCapturing = false) }
        }
    }

    fun setShowDiagnostics(show: Boolean) {
        _uiState.update { it.copy(showDiagnostics = show) }
    }

    fun setShowGallery(show: Boolean) {
        if (show) refreshGallery()
        _uiState.update { it.copy(showGallery = show) }
    }

    fun refreshGallery() {
        viewModelScope.launch {
            val items = MediaRepository.loadTioLensMedia(appContext)
            _uiState.update { it.copy(galleryItems = items) }
        }
    }

    fun deleteGalleryItem(item: CapturedMediaItem) {
        viewModelScope.launch {
            if (MediaRepository.deleteMedia(appContext, item)) {
                refreshGallery()
                showBanner("Media dihapus")
            }
        }
    }

    private fun startRecordingTimer() {
        recordingTimerJob?.cancel()
        recordingTimerJob = viewModelScope.launch {
            while (true) {
                delay(1000L)
                _uiState.update { it.copy(recordingSeconds = it.recordingSeconds + 1) }
            }
        }
    }

    private fun stopRecordingTimer() {
        recordingTimerJob?.cancel()
        recordingTimerJob = null
    }

    private fun showBanner(message: String) {
        bannerJob?.cancel()
        _uiState.update { it.copy(statusBanner = message) }
        bannerJob = viewModelScope.launch {
            delay(2400L)
            _uiState.update { it.copy(statusBanner = null) }
        }
    }

    override fun onCleared() {
        super.onCleared()
        monitor.stop()
        engine.shutdown()
    }
}
