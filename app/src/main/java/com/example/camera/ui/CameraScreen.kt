package com.example.camera.ui

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.ThumbnailUtils
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.util.Size
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.PhotoLibrary
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Cameraswitch
import androidx.compose.material.icons.rounded.CenterFocusStrong
import androidx.compose.material.icons.rounded.FlashAuto
import androidx.compose.material.icons.rounded.FlashOff
import androidx.compose.material.icons.rounded.FlashOn
import androidx.compose.material.icons.rounded.FlashlightOn
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.Timer
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.Videocam
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Fill
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.example.camera.gl.GlCameraPreviewView
import com.example.camera.gl.GlRenderParams
import com.example.camera.model.ActiveDrawer
import com.example.camera.model.AiPowerMode
import com.example.camera.model.CameraMode
import com.example.camera.model.CapturedMediaItem
import com.example.camera.model.ColorScienceProfile
import com.example.camera.model.FlashOption
import com.example.camera.model.TimerOption
import com.example.ui.theme.CinemaRed
import com.example.ui.theme.FocusEmerald
import com.example.ui.theme.LeicaAmber
import com.example.ui.theme.ObsidianCard
import com.example.ui.theme.ObsidianStroke
import com.example.ui.theme.ObsidianSurface
import com.example.ui.theme.ObsidianVoid
import com.example.ui.theme.IceBlue
import com.example.ui.theme.OpticalCyan
import com.example.ui.theme.SapphireBlue
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

@Composable
fun CameraScreen(
    viewModel: CameraViewModel,
    uiState: CameraUiState,
    glRenderParams: GlRenderParams,
    hasAudioPermission: Boolean
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current

    val cubePickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) {
            try {
                context.contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
            } catch (_: Exception) {
            }
            val displayName = queryFileName(context, uri)
            viewModel.importCubeLut(uri, displayName)
        }
    }

    var pinchZoomRef by remember { mutableFloatStateOf(1f) }
    LaunchedEffect(uiState.zoomRatio) {
        pinchZoomRef = uiState.zoomRatio
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(ObsidianVoid)
    ) {
        // 1. Live GPU-accelerated Viewfinder + Gesture Detection
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(Unit) {
                    detectTapGestures(
                        onTap = { offset ->
                            val nx = (offset.x / size.width.toFloat()).coerceIn(0f, 1f)
                            val ny = (offset.y / size.height.toFloat()).coerceIn(0f, 1f)
                            viewModel.onViewfinderTap(nx, ny, isLongPress = false)
                        },
                        onLongPress = { offset ->
                            val nx = (offset.x / size.width.toFloat()).coerceIn(0f, 1f)
                            val ny = (offset.y / size.height.toFloat()).coerceIn(0f, 1f)
                            viewModel.onViewfinderTap(nx, ny, isLongPress = true)
                        }
                    )
                }
                .pointerInput(uiState.capabilityReport.minZoomRatio, uiState.capabilityReport.maxZoomRatio) {
                    detectTransformGestures { _, _, zoomChange, _ ->
                        if (abs(zoomChange - 1f) > 0.005f) {
                            pinchZoomRef = (pinchZoomRef * zoomChange).coerceIn(
                                uiState.capabilityReport.minZoomRatio,
                                uiState.capabilityReport.maxZoomRatio
                            )
                            viewModel.setZoom(pinchZoomRef)
                        }
                    }
                }
        ) {
            val viewW = constraints.maxWidth.toFloat()
            val viewH = constraints.maxHeight.toFloat()

            GlCameraPreviewView(
                renderParams = glRenderParams,
                onSurfaceProviderReady = { provider ->
                    viewModel.attachCameraSession(lifecycleOwner, provider)
                },
                modifier = Modifier.fillMaxSize()
            )

            // 2. Grid, Horizon Level & AI Compose Subject Tracking Overlay
            Canvas(modifier = Modifier.fillMaxSize()) {
                val w = size.width
                val h = size.height

                if (uiState.pipelineSettings.gridOverlay) {
                    val gridColor = Color.White.copy(alpha = 0.16f)
                    drawLine(gridColor, Offset(w / 3f, 0f), Offset(w / 3f, h), strokeWidth = 1.dp.toPx())
                    drawLine(gridColor, Offset(2f * w / 3f, 0f), Offset(2f * w / 3f, h), strokeWidth = 1.dp.toPx())
                    drawLine(gridColor, Offset(0f, h / 3f), Offset(w, h / 3f), strokeWidth = 1.dp.toPx())
                    drawLine(gridColor, Offset(0f, 2f * h / 3f), Offset(w, 2f * h / 3f), strokeWidth = 1.dp.toPx())
                }

                if (uiState.pipelineSettings.horizonLevel) {
                    val isFlat = abs(uiState.horizonDegrees) < 1.5f
                    val levelColor = if (isFlat) FocusEmerald else Color.White.copy(alpha = 0.65f)
                    val cx = w / 2f
                    val cy = h * 0.48f
                    // Fixed guide ticks
                    drawLine(Color.White.copy(alpha = 0.35f), Offset(cx - 56.dp.toPx(), cy), Offset(cx - 38.dp.toPx(), cy), 1.5.dp.toPx())
                    drawLine(Color.White.copy(alpha = 0.35f), Offset(cx + 38.dp.toPx(), cy), Offset(cx + 56.dp.toPx(), cy), 1.5.dp.toPx())
                    rotate(degrees = -uiState.horizonDegrees, pivot = Offset(cx, cy)) {
                        drawLine(levelColor, Offset(cx - 32.dp.toPx(), cy), Offset(cx + 32.dp.toPx(), cy), 2.dp.toPx())
                    }
                }

                // AI Compose Subject Tracking Box
                val sub = uiState.trackedSubject
                if (sub.confidence > 0.55f) {
                    val boxW = sub.radiusX * w * 1.4f
                    val boxH = sub.radiusY * h * 1.15f
                    val left = sub.centerX * w - boxW / 2f
                    val top = sub.centerY * h - boxH / 2f
                    val corner = 14.dp.toPx()
                    val trackColor = OpticalCyan.copy(alpha = 0.72f)
                    val sw = 2.dp.toPx()

                    // Top-left
                    drawLine(trackColor, Offset(left, top), Offset(left + corner, top), sw)
                    drawLine(trackColor, Offset(left, top), Offset(left, top + corner), sw)
                    // Top-right
                    drawLine(trackColor, Offset(left + boxW - corner, top), Offset(left + boxW, top), sw)
                    drawLine(trackColor, Offset(left + boxW, top), Offset(left + boxW, top + corner), sw)
                    // Bottom-left
                    drawLine(trackColor, Offset(left, top + boxH), Offset(left + corner, top + boxH), sw)
                    drawLine(trackColor, Offset(left, top + boxH - corner), Offset(left, top + boxH), sw)
                    // Bottom-right
                    drawLine(trackColor, Offset(left + boxW - corner, top + boxH), Offset(left + boxW, top + boxH), sw)
                    drawLine(trackColor, Offset(left + boxW, top + boxH - corner), Offset(left + boxW, top + boxH), sw)
                }
            }

            // 3. Tap-to-Focus & Long-Press AE/AF Lock Reticle + EV Slider
            val reticle = uiState.focusReticle
            if (reticle.isVisible) {
                val density = LocalDensity.current
                val reticleSizePx = with(density) { 74.dp.toPx() }
                val rx = (reticle.normX * viewW - reticleSizePx / 2f).roundToInt()
                val ry = (reticle.normY * viewH - reticleSizePx / 2f).roundToInt()
                val ringColor = when {
                    reticle.isLocked -> LeicaAmber
                    reticle.isFocused -> FocusEmerald
                    else -> OpticalCyan
                }

                Box(
                    modifier = Modifier
                        .offset { IntOffset(rx, ry) }
                        .size(74.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Canvas(modifier = Modifier.fillMaxSize()) {
                        drawCircle(
                            color = ringColor,
                            style = Stroke(width = if (reticle.isLocked) 2.5.dp.toPx() else 1.8.dp.toPx())
                        )
                    }
                    if (reticle.isLocked) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Icon(
                                imageVector = Icons.Rounded.Lock,
                                contentDescription = "KUNCI AE/AF",
                                tint = LeicaAmber,
                                modifier = Modifier.size(16.dp)
                            )
                            Text(
                                text = "AE/AF",
                                style = MaterialTheme.typography.labelSmall,
                                color = OpticalCyan,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }

                // Floating EV Compensation Bar on right edge when focus reticle is active
                val report = uiState.capabilityReport
                if (report.evMaxIndex > report.evMinIndex) {
                    Column(
                        modifier = Modifier
                            .align(Alignment.CenterEnd)
                            .padding(end = 12.dp)
                            .clip(RoundedCornerShape(16.dp))
                            .background(ObsidianSurface.copy(alpha = 0.85f))
                            .border(1.dp, ObsidianStroke, RoundedCornerShape(16.dp))
                            .padding(horizontal = 10.dp, vertical = 10.dp)
                            .width(120.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text(
                            text = String.format(
                                Locale.US,
                                "EV %+.1f",
                                uiState.proSettings.evIndex * report.evStep
                            ),
                            style = MaterialTheme.typography.labelMedium,
                            color = OpticalCyan
                        )
                        Slider(
                            value = uiState.proSettings.evIndex.toFloat(),
                            onValueChange = { v -> viewModel.setEvIndex(v.roundToInt()) },
                            valueRange = report.evMinIndex.toFloat()..report.evMaxIndex.toFloat(),
                            modifier = Modifier.testTag("ev_compensation_slider"),
                            colors = SliderDefaults.colors(
                                thumbColor = LeicaAmber,
                                activeTrackColor = LeicaAmber,
                                inactiveTrackColor = ObsidianStroke
                            )
                        )
                    }
                }
            }
        }

        // 4. Top Flagship Controls & Telemetry Bar
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .statusBarsPadding()
                .align(Alignment.TopCenter)
                .widthIn(max = 600.dp)
        ) {
            TopFlagshipBar(
                uiState = uiState,
                onCycleFlash = viewModel::cycleFlash,
                onCycleTimer = viewModel::cycleTimer,
                onToggleHdr = {
                    viewModel.updatePipelineSettings(rebindNeeded = true) {
                        it.copy(hdrHq = !it.hdrHq)
                    }
                },
                onToggleLut = { viewModel.toggleDrawer(ActiveDrawer.LUT) },
                onTogglePro = { viewModel.toggleProEnabled() },
                onTogglePipeline = { viewModel.toggleDrawer(ActiveDrawer.PIPELINE) },
                onOpenDiagnostics = { viewModel.setShowDiagnostics(true) }
            )

            // Subtle Telemetry + AE/AF Lock + Thermal Guard + Recording Badge Strip
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (uiState.isRecording) {
                    val mins = uiState.recordingSeconds / 60
                    val secs = uiState.recordingSeconds % 60
                    TelemetryPill(
                        text = String.format(Locale.US, "REC %02d:%02d", mins, secs),
                        accent = CinemaRed
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                }
                if (uiState.focusReticle.isLocked) {
                    TelemetryPill(
                        text = "KUNCI AE/AF",
                        accent = LeicaAmber
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                }
                if (uiState.pipelineSettings.colorProfile != ColorScienceProfile.STANDARD) {
                    TelemetryPill(
                        text = uiState.pipelineSettings.colorProfile.label,
                        accent = LeicaAmber
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                }
                uiState.selectedLut?.let { lut ->
                    if (uiState.lutIntensity > 0.01f) {
                        TelemetryPill(
                            text = "${lut.name} ${(uiState.lutIntensity * 100).roundToInt()}%",
                            accent = OpticalCyan
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                    }
                }
                if (uiState.isThermalGuardActive) {
                    TelemetryPill(
                        text = String.format(Locale.US, "CoolGuard %.1f°C", uiState.batteryTempC),
                        accent = LeicaAmber
                    )
                } else if (uiState.aiPowerMode == AiPowerMode.HEMAT_DAYA) {
                    TelemetryPill(
                        text = "Hemat Daya (${uiState.batteryPercent}%)",
                        accent = FocusEmerald
                    )
                }
            }

            // Live Luminance Histogram Overlay
            if (uiState.pipelineSettings.liveHistogram) {
                LiveHistogramOverlay(
                    bins = uiState.histogramBins,
                    modifier = Modifier
                        .align(Alignment.End)
                        .padding(end = 14.dp, top = 6.dp)
                )
            }

            // Status toast banner
            AnimatedVisibility(
                visible = uiState.statusBanner != null,
                enter = fadeIn(),
                exit = fadeOut(),
                modifier = Modifier.align(Alignment.CenterHorizontally)
            ) {
                Box(
                    modifier = Modifier
                        .padding(top = 6.dp)
                        .clip(RoundedCornerShape(20.dp))
                        .background(ObsidianCard.copy(alpha = 0.92f))
                        .border(1.dp, OpticalCyan.copy(alpha = 0.5f), RoundedCornerShape(20.dp))
                        .padding(horizontal = 14.dp, vertical = 6.dp)
                ) {
                    Text(
                        text = uiState.statusBanner.orEmpty(),
                        style = MaterialTheme.typography.labelLarge,
                        color = TextPrimary
                    )
                }
            }
        }

        // Countdown Timer Large Center Indicator
        if (uiState.countdownSeconds > 0) {
            Box(
                modifier = Modifier
                    .align(Alignment.Center)
                    .size(110.dp)
                    .clip(CircleShape)
                    .background(ObsidianVoid.copy(alpha = 0.65f))
                    .border(2.dp, OpticalCyan, CircleShape),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = uiState.countdownSeconds.toString(),
                    fontSize = 48.sp,
                    fontWeight = FontWeight.Bold,
                    color = OpticalCyan
                )
            }
        }

        // 5. Bottom Control Deck (AI Shortcut, Mode Quick Pill, Drawers, Zoom, Modes, Shutter)
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .align(Alignment.BottomCenter)
                .background(ObsidianVoid.copy(alpha = 0.82f))
                .navigationBarsPadding()
                .padding(bottom = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            // AI Compose Shortcut Pill
            uiState.aiSuggestion?.let { suggestion ->
                Row(
                    modifier = Modifier
                        .padding(top = 6.dp, bottom = 2.dp)
                        .minimumInteractiveComponentSize()
                        .clip(RoundedCornerShape(20.dp))
                        .background(ObsidianCard.copy(alpha = 0.92f))
                        .border(1.dp, OpticalCyan.copy(alpha = 0.6f), RoundedCornerShape(20.dp))
                        .clickable { viewModel.applyAiShortcut(suggestion.actionType) }
                        .padding(horizontal = 12.dp, vertical = 6.dp)
                        .testTag("ai_shortcut_pill"),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Rounded.AutoAwesome,
                        contentDescription = "Pintasan AI",
                        tint = OpticalCyan,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = "${suggestion.title} · ${suggestion.subtitle}",
                        style = MaterialTheme.typography.labelMedium,
                        color = TextPrimary
                    )
                }
            }

            // Expandable Tool Drawer (LUT / PRO / PORTRAIT / VIDEO / PIPELINE)
            CameraDrawerHost(
                uiState = uiState,
                onSelectLut = viewModel::selectLut,
                onLutIntensityChange = viewModel::setLutIntensity,
                onImportCubeClick = { cubePickerLauncher.launch(arrayOf("*/*")) },
                onUpdatePro = viewModel::updateProSettings,
                onToggleRawDng = viewModel::toggleRawDng,
                onUpdatePortrait = viewModel::updatePortraitSettings,
                onToggleRackFocus = viewModel::toggleRackFocus,
                onUpdateVideo = viewModel::updateVideoSettings,
                onUpdatePipeline = viewModel::updatePipelineSettings,
                onSelectColorProfile = viewModel::selectColorProfile,
                onSetAiPowerMode = viewModel::setAiPowerMode,
                onSetAutoLowPower = viewModel::setAutoLowPowerUnder20
            )

            // Context quick-access bar + Zoom lens selector
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 600.dp)
                    .padding(horizontal = 14.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                ZoomLensBar(
                    minZoom = uiState.capabilityReport.minZoomRatio,
                    maxZoom = uiState.capabilityReport.maxZoomRatio,
                    hasUltrawide = uiState.capabilityReport.hasUltrawide,
                    currentZoom = uiState.zoomRatio,
                    onSelectZoom = viewModel::setZoom
                )

                // Contextual quick button for Portrait/Sinematik or Video settings
                when (uiState.mode) {
                    CameraMode.PORTRAIT, CameraMode.SINEMATIK -> {
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            SelectableChip(
                                text = String.format(Locale.US, "f/%.1f", uiState.portraitSettings.apertureFStop),
                                selected = uiState.activeDrawer == ActiveDrawer.PORTRAIT,
                                accentColor = OpticalCyan,
                                onClick = { viewModel.toggleDrawer(ActiveDrawer.PORTRAIT) }
                            )
                            if (uiState.mode == CameraMode.SINEMATIK) {
                                SelectableChip(
                                    text = if (uiState.portraitSettings.rackFocusTarget < 0.5f) "Rack" else "Latar",
                                    selected = uiState.portraitSettings.rackFocusTarget >= 0.5f,
                                    accentColor = LeicaAmber,
                                    onClick = viewModel::toggleRackFocus
                                )
                            }
                        }
                    }
                    CameraMode.VIDEO -> {
                        val eisBadge = if (uiState.videoSettings.eisEnabled && uiState.capabilityReport.supportsEis) "EIS" else ""
                        SelectableChip(
                            text = "${uiState.videoSettings.resolution.shortLabel}·${uiState.videoSettings.fps} $eisBadge".trim(),
                            selected = uiState.activeDrawer == ActiveDrawer.VIDEO,
                            accentColor = OpticalCyan,
                            onClick = { viewModel.toggleDrawer(ActiveDrawer.VIDEO) }
                        )
                    }
                    else -> {
                        SelectableChip(
                            text = uiState.capabilityReport.hardwareLevelLabel.substringBefore(" "),
                            selected = false,
                            accentColor = FocusEmerald,
                            onClick = { viewModel.setShowDiagnostics(true) }
                        )
                    }
                }
            }

            // 5-Mode Carousel: FOTO · LIVE · PORTRAIT · SINEMATIK · VIDEO
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 600.dp)
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 12.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically
            ) {
                CameraMode.entries.forEach { mode ->
                    val selected = uiState.mode == mode
                    Box(
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .clip(RoundedCornerShape(16.dp))
                            .background(
                                if (selected) OpticalCyan.copy(alpha = 0.16f) else Color.Transparent
                            )
                            .clickable { viewModel.selectMode(mode) }
                            .padding(horizontal = 14.dp, vertical = 8.dp)
                            .testTag("mode_${mode.name.lowercase(Locale.US)}"),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = mode.label,
                            style = MaterialTheme.typography.labelLarge,
                            color = if (selected) OpticalCyan else TextSecondary,
                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(6.dp))

            // Primary Shutter Row: Gallery | Shutter | Flip Camera
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 520.dp)
                    .padding(horizontal = 28.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                GalleryThumbnailButton(
                    latestItem = uiState.galleryItems.firstOrNull(),
                    onClick = { viewModel.setShowGallery(true) }
                )

                FlagshipShutterButton(
                    mode = uiState.mode,
                    isCapturing = uiState.isCapturing,
                    isRecording = uiState.isRecording,
                    onClick = { viewModel.onShutterPressed(hasAudioPermission) }
                )

                IconButton(
                    onClick = viewModel::toggleCameraFacing,
                    modifier = Modifier
                        .size(52.dp)
                        .clip(CircleShape)
                        .background(ObsidianCard)
                        .border(1.dp, ObsidianStroke, CircleShape)
                        .testTag("flip_camera_button")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Cameraswitch,
                        contentDescription = "Ganti Kamera Depan/Belakang",
                        tint = TextPrimary,
                        modifier = Modifier.size(24.dp)
                    )
                }
            }
        }
    }

    if (uiState.showDiagnostics) {
        DiagnosticsSheet(
            uiState = uiState,
            onDismiss = { viewModel.setShowDiagnostics(false) }
        )
    }
}

@Composable
private fun TopFlagshipBar(
    uiState: CameraUiState,
    onCycleFlash: () -> Unit,
    onCycleTimer: () -> Unit,
    onToggleHdr: () -> Unit,
    onToggleLut: () -> Unit,
    onTogglePro: () -> Unit,
    onTogglePipeline: () -> Unit,
    onOpenDiagnostics: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 10.dp, vertical = 8.dp)
            .clip(RoundedCornerShape(18.dp))
            .background(ObsidianSurface.copy(alpha = 0.78f))
            .border(1.dp, ObsidianStroke.copy(alpha = 0.75f), RoundedCornerShape(18.dp))
            .padding(horizontal = 4.dp, vertical = 2.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        IconButton(
            onClick = onCycleFlash,
            modifier = Modifier.testTag("flash_button")
        ) {
            val icon = when (uiState.flashOption) {
                FlashOption.OFF -> Icons.Rounded.FlashOff
                FlashOption.AUTO -> Icons.Rounded.FlashAuto
                FlashOption.ON -> Icons.Rounded.FlashOn
                FlashOption.TORCH -> Icons.Rounded.FlashlightOn
            }
            Icon(
                imageVector = icon,
                contentDescription = "Flash ${uiState.flashOption.label}",
                tint = if (uiState.flashOption == FlashOption.OFF) TextSecondary else LeicaAmber,
                modifier = Modifier.size(21.dp)
            )
        }

        IconButton(
            onClick = onCycleTimer,
            modifier = Modifier.testTag("timer_button")
        ) {
            if (uiState.timerOption == TimerOption.OFF) {
                Icon(
                    imageVector = Icons.Rounded.Timer,
                    contentDescription = "Timer Mati",
                    tint = TextSecondary,
                    modifier = Modifier.size(21.dp)
                )
            } else {
                Text(
                    text = uiState.timerOption.label,
                    style = MaterialTheme.typography.labelLarge,
                    color = OpticalCyan,
                    fontWeight = FontWeight.Bold
                )
            }
        }

        SelectableChip(
            text = "HDR+",
            selected = uiState.pipelineSettings.hdrHq,
            accentColor = OpticalCyan,
            modifier = Modifier.testTag("hdr_toggle_chip"),
            onClick = onToggleHdr
        )

        IconButton(
            onClick = onToggleLut,
            modifier = Modifier.testTag("lut_studio_button")
        ) {
            Icon(
                imageVector = Icons.Rounded.Palette,
                contentDescription = "Studio LUT 3D",
                tint = if (uiState.activeDrawer == ActiveDrawer.LUT || uiState.selectedLut != null) {
                    OpticalCyan
                } else {
                    TextSecondary
                },
                modifier = Modifier.size(21.dp)
            )
        }

        SelectableChip(
            text = "PRO",
            selected = uiState.proSettings.enabled || uiState.activeDrawer == ActiveDrawer.PRO,
            accentColor = LeicaAmber,
            modifier = Modifier.testTag("pro_mode_chip"),
            onClick = onTogglePro
        )

        IconButton(
            onClick = onTogglePipeline,
            modifier = Modifier.testTag("pipeline_ai_button")
        ) {
            Icon(
                imageVector = Icons.Rounded.Tune,
                contentDescription = "Ketajaman, Noise & AI Management",
                tint = if (uiState.activeDrawer == ActiveDrawer.PIPELINE) FocusEmerald else TextPrimary,
                modifier = Modifier.size(21.dp)
            )
        }

        IconButton(
            onClick = onOpenDiagnostics,
            modifier = Modifier.testTag("info_diagnostics_button")
        ) {
            Icon(
                imageVector = Icons.Outlined.Info,
                contentDescription = "Info & Diagnostik tiocam",
                tint = OpticalCyan,
                modifier = Modifier.size(21.dp)
            )
        }
    }
}

@Composable
private fun LiveHistogramOverlay(
    bins: FloatArray,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .width(124.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(ObsidianVoid.copy(alpha = 0.72f))
            .border(1.dp, ObsidianStroke, RoundedCornerShape(10.dp))
            .padding(horizontal = 8.dp, vertical = 6.dp)
    ) {
        Text(
            text = "LUMA HIST",
            style = MaterialTheme.typography.labelSmall,
            color = OpticalCyan
        )
        Spacer(modifier = Modifier.height(3.dp))
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(36.dp)
        ) {
            if (bins.isEmpty()) return@Canvas
            val w = size.width
            val h = size.height
            val step = w / (bins.size - 1).coerceAtLeast(1)
            val path = Path().apply {
                moveTo(0f, h)
                bins.forEachIndexed { idx, v ->
                    val x = idx * step
                    val y = h - (v.coerceIn(0f, 1f) * h)
                    lineTo(x, y)
                }
                lineTo(w, h)
                close()
            }
            drawPath(path = path, color = OpticalCyan.copy(alpha = 0.35f), style = Fill)
            drawPath(path = path, color = OpticalCyan, style = Stroke(width = 1.5.dp.toPx()))
        }
    }
}

@Composable
private fun ZoomLensBar(
    minZoom: Float,
    maxZoom: Float,
    hasUltrawide: Boolean,
    currentZoom: Float,
    onSelectZoom: (Float) -> Unit
) {
    val stops = buildList {
        if (hasUltrawide && minZoom < 0.9f) add(minZoom)
        add(1.0f)
        if (maxZoom >= 2.0f) add(2.0f)
        if (maxZoom >= 5.0f) add(5.0f)
        if (!hasUltrawide && maxZoom >= 9.5f) add(10.0f)
    }

    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(18.dp))
            .background(ObsidianSurface.copy(alpha = 0.85f))
            .border(1.dp, ObsidianStroke, RoundedCornerShape(18.dp))
            .padding(horizontal = 4.dp, vertical = 2.dp),
        horizontalArrangement = Arrangement.spacedBy(2.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        stops.forEach { stop ->
            val isClosest = stops.minByOrNull { abs(it - currentZoom) } == stop
            val label = if (isClosest) {
                String.format(Locale.US, "%.1fx", currentZoom)
            } else {
                if (stop < 1f) String.format(Locale.US, "%.1fx", stop) else "${stop.roundToInt()}x"
            }

            Box(
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .heightIn(min = 34.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(if (isClosest) OpticalCyan.copy(alpha = 0.22f) else Color.Transparent)
                    .clickable { onSelectZoom(stop) }
                    .padding(horizontal = 10.dp, vertical = 6.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelMedium,
                    color = if (isClosest) OpticalCyan else TextSecondary,
                    fontWeight = if (isClosest) FontWeight.Bold else FontWeight.Medium
                )
            }
        }
    }
}

@Composable
private fun FlagshipShutterButton(
    mode: CameraMode,
    isCapturing: Boolean,
    isRecording: Boolean,
    onClick: () -> Unit
) {
    val scale by animateFloatAsState(
        targetValue = if (isCapturing) 0.88f else 1.0f,
        animationSpec = spring(),
        label = "shutter_scale"
    )

    val outerColor = when {
        mode == CameraMode.VIDEO -> CinemaRed
        mode == CameraMode.LIVE -> OpticalCyan
        mode == CameraMode.SINEMATIK -> LeicaAmber
        else -> Color.White
    }

    Box(
        modifier = Modifier
            .size(76.dp)
            .scale(scale)
            .clip(CircleShape)
            .border(3.5.dp, outerColor, CircleShape)
            .clickable(onClick = onClick)
            .padding(7.dp)
            .testTag("shutter_button"),
        contentAlignment = Alignment.Center
    ) {
        if (mode == CameraMode.VIDEO && isRecording) {
            Box(
                modifier = Modifier
                    .size(28.dp)
                    .clip(RoundedCornerShape(7.dp))
                    .background(CinemaRed)
            )
        } else {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .clip(CircleShape)
                    .background(
                        when (mode) {
                            CameraMode.VIDEO -> CinemaRed
                            CameraMode.LIVE -> OpticalCyan
                            else -> Color.White
                        }
                    )
            )
        }
    }
}

@Composable
private fun GalleryThumbnailButton(
    latestItem: CapturedMediaItem?,
    onClick: () -> Unit
) {
    val context = LocalContext.current
    val thumb by produceState<ImageBitmap?>(initialValue = null, latestItem?.uri) {
        value = if (latestItem == null) {
            null
        } else {
            withContext(Dispatchers.IO) {
                loadThumbnailBitmap(context, latestItem)?.asImageBitmap()
            }
        }
    }

    Box(
        modifier = Modifier
            .size(52.dp)
            .clip(CircleShape)
            .background(ObsidianCard)
            .border(1.5.dp, ObsidianStroke, CircleShape)
            .clickable(onClick = onClick)
            .testTag("open_gallery_button"),
        contentAlignment = Alignment.Center
    ) {
        if (thumb != null) {
            Image(
                bitmap = thumb!!,
                contentDescription = "Buka Galeri tiocam",
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
        } else {
            Icon(
                imageVector = Icons.Outlined.PhotoLibrary,
                contentDescription = "Buka Galeri tiocam",
                tint = TextPrimary,
                modifier = Modifier.size(24.dp)
            )
        }
        if (latestItem?.isVideo == true) {
            Box(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(4.dp)
                    .size(16.dp)
                    .clip(CircleShape)
                    .background(ObsidianVoid.copy(alpha = 0.8f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Rounded.Videocam,
                    contentDescription = null,
                    tint = OpticalCyan,
                    modifier = Modifier.size(10.dp)
                )
            }
        }
    }
}

@Composable
private fun TelemetryPill(text: String, accent: Color) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(10.dp))
            .background(ObsidianSurface.copy(alpha = 0.85f))
            .border(1.dp, accent.copy(alpha = 0.5f), RoundedCornerShape(10.dp))
            .padding(horizontal = 8.dp, vertical = 3.dp)
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            color = IceBlue,
            fontWeight = FontWeight.Bold
        )
    }
}

private fun loadThumbnailBitmap(context: android.content.Context, item: CapturedMediaItem): Bitmap? {
    return try {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            context.contentResolver.loadThumbnail(item.uri, Size(192, 192), null)
        } else if (item.isVideo) {
            item.uri.path?.let {
                @Suppress("DEPRECATION")
                ThumbnailUtils.createVideoThumbnail(it, MediaStore.Images.Thumbnails.MINI_KIND)
            }
        } else {
            context.contentResolver.openInputStream(item.uri)?.use { stream ->
                val opts = BitmapFactory.Options().apply { inSampleSize = 8 }
                BitmapFactory.decodeStream(stream, null, opts)
            }
        }
    } catch (_: Exception) {
        null
    }
}

private fun queryFileName(context: android.content.Context, uri: Uri): String? {
    return try {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { cursor ->
                if (cursor.moveToFirst()) cursor.getString(0) else null
            }
    } catch (_: Exception) {
        null
    }
}
