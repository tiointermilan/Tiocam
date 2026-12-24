package com.example.camera.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.camera.model.CameraMode
import com.example.ui.theme.FocusEmerald
import com.example.ui.theme.ObsidianCard
import com.example.ui.theme.ObsidianStroke
import com.example.ui.theme.ObsidianSurface
import com.example.ui.theme.OpticalCyan
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DiagnosticsSheet(
    uiState: CameraUiState,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val report = uiState.capabilityReport

    val resText = report.supportedVideoResolutions.joinToString(", ") { it.label }
    val fpsText = if (report.supports60Fps) "30/60 FPS" else "30 FPS"
    val eisText = when {
        report.supportsEis && uiState.videoSettings.eisEnabled -> "Didukung & Aktif"
        report.supportsEis -> "Didukung (Nonaktif)"
        else -> "Software Stabilizer"
    }
    val mfText = if (report.supportsManualFocus) "Aktif" else "Fixed/Auto"
    val wbText = if (report.supportsWbRggb) "RGGB Smooth" else "Preset Auto"
    val edgeText = if (report.supportsEdgeHq) "Edge HQ" else "Edge Fast"
    val nrText = if (report.supportsNrHq) "NR HQ" else "NR Fast"
    val tonemapText = if (report.supportsTonemapHq) "Tonemap HQ" else "Tonemap Auto"
    val zoomRangeText = String.format(
        Locale("id", "ID"),
        "%.1fx – %.1fx",
        report.minZoomRatio,
        report.maxZoomRatio
    )

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = ObsidianSurface,
        contentColor = TextPrimary,
        dragHandle = {
            Box(
                modifier = Modifier
                    .padding(top = 12.dp, bottom = 6.dp)
                    .width(40.dp)
                    .height(4.dp)
                    .clip(RoundedCornerShape(2.dp))
                    .background(ObsidianStroke)
            )
        }
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp)
                .verticalScroll(rememberScrollState())
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Info & Diagnostik TioLensCam",
                        style = MaterialTheme.typography.headlineSmall,
                        color = TextPrimary
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = "${report.lensFacingLabel} · ${report.hardwareLevelLabel} · ${report.androidVersionLabel}",
                        style = MaterialTheme.typography.bodyMedium,
                        color = OpticalCyan,
                        fontWeight = FontWeight.Medium
                    )
                }
                IconButton(
                    onClick = onDismiss,
                    modifier = Modifier.testTag("close_diagnostics_button")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = "Tutup Diagnostik",
                        tint = TextSecondary
                    )
                }
            }

            Spacer(modifier = Modifier.height(14.dp))
            HorizontalDivider(color = ObsidianStroke)
            Spacer(modifier = Modifier.height(16.dp))

            // OS Adaptation Banner
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(ObsidianCard)
                    .padding(14.dp)
            ) {
                Column {
                    Text(
                        text = "Adaptasi OS & Peningkatan Kualitas",
                        style = MaterialTheme.typography.labelLarge,
                        color = FocusEmerald
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = report.osOptimizationNote,
                        style = MaterialTheme.typography.bodySmall,
                        color = TextPrimary
                    )
                }
            }

            Spacer(modifier = Modifier.height(18.dp))

            DiagnosticRow(
                label = "5 Mode Kamera",
                value = CameraMode.entries.joinToString(" · ") { it.label }
            )
            DiagnosticRow(
                label = "Lokasi Galeri & LUT",
                value = "DCIM/TioLensCam · LUT: Documents/TioLensCam/LUTs"
            )
            DiagnosticRow(
                label = "Foto, Live & Watermark",
                value = "HDR+ Multi-Frame 3x + HDR HQ (JPEG 100%) + Live Photo + Watermark EXIF"
            )
            DiagnosticRow(
                label = "Portrait & Sinematik",
                value = "Hybrid AI Matting + 64-tap Disc Bokeh (f/1.4–f/16) · Rack Focus · Bloom"
            )
            DiagnosticRow(
                label = "Studio LUT 3D & Color Science",
                value = "Grid 17/33/65 titik (.cube) · Leica Vivid / Classic · Hasselblad Natural"
            )
            DiagnosticRow(
                label = "AI Compose & Thermal Guard",
                value = String.format(
                    Locale.US,
                    "Tracking + Histogram + CoolGuard (%.1f°C · %s) · Auto <20%%",
                    uiState.batteryTempC,
                    if (uiState.isThermalGuardActive) "Aktif" else "Normal"
                )
            )
            DiagnosticRow(
                label = "AE/AF Lock & Focus Assist",
                value = "Tekan lama KUNCI AE/AF + EV Slider · Focus Peaking & Zebra 95% (preview)"
            )
            DiagnosticRow(
                label = "Ketajaman, Noise & Tonemap",
                value = "$edgeText · $nrText · $tonemapText"
            )
            DiagnosticRow(
                label = "Mode Pro (Camera2 Manual)",
                value = "ISO ${report.isoMin}–${report.isoMax} · MF: $mfText · WB: $wbText · RAW DNG: ${if (report.supportsRawDng) "Aktif" else "N/A"} · ZSL: ${if (report.supportsZsl) "Aktif" else "N/A"}"
            )
            DiagnosticRow(
                label = "Resolusi, FPS & Bitrate Video",
                value = "$resText · $fpsText · ${uiState.videoSettings.bitrateMbps} Mbps"
            )
            DiagnosticRow(
                label = "Video Stabilizer (EIS)",
                value = eisText
            )
            DiagnosticRow(
                label = "Lensa Ultrawide (0.6x)",
                value = report.ultrawideLabel
            )
            DiagnosticRow(
                label = "Rentang Zoom",
                value = zoomRangeText,
                isLast = true
            )
        }
    }
}

@Composable
private fun DiagnosticRow(
    label: String,
    value: String,
    isLast: Boolean = false
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = TextSecondary
        )
        Spacer(modifier = Modifier.height(4.dp))
        Text(
            text = value,
            style = MaterialTheme.typography.titleMedium,
            color = TextPrimary,
            fontWeight = FontWeight.SemiBold
        )
        if (!isLast) {
            Spacer(modifier = Modifier.height(16.dp))
        }
    }
}
