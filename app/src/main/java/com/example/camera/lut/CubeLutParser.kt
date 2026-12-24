package com.example.camera.lut

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import com.example.camera.model.LutPreset
import java.io.BufferedReader
import java.io.File
import java.io.InputStream
import java.io.InputStreamReader
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sqrt

object CubeLutParser {

    fun builtInPresets(): List<LutPreset> = listOf(
        createProceduralLut("natural_pro", "Natural Pro", 17) { r, g, b ->
            val lum = 0.299f * r + 0.587f * g + 0.114f * b
            val sR = smoothSCurve(r, 0.12f)
            val sG = smoothSCurve(g, 0.12f)
            val sB = smoothSCurve(b, 0.12f)
            Triple(
                lerp(lum, sR, 1.08f).coerceIn(0f, 1f),
                lerp(lum, sG, 1.06f).coerceIn(0f, 1f),
                lerp(lum, sB, 1.05f).coerceIn(0f, 1f)
            )
        },
        createProceduralLut("cine_teal_orange", "Cine Teal & Orange", 17) { r, g, b ->
            val lum = 0.299f * r + 0.587f * g + 0.114f * b
            val shadowWeight = (1f - lum).pow(1.4f)
            val highlightWeight = lum.pow(1.3f)
            val outR = (smoothSCurve(r, 0.22f) + highlightWeight * 0.09f - shadowWeight * 0.07f).coerceIn(0f, 1f)
            val outG = (smoothSCurve(g, 0.18f) + shadowWeight * 0.03f + highlightWeight * 0.02f).coerceIn(0f, 1f)
            val outB = (smoothSCurve(b, 0.20f) + shadowWeight * 0.11f - highlightWeight * 0.10f).coerceIn(0f, 1f)
            Triple(outR, outG, outB)
        },
        createProceduralLut("portra_warm", "Portra Warm", 17) { r, g, b ->
            val lum = 0.299f * r + 0.587f * g + 0.114f * b
            val outR = (0.02f + r * 0.96f + lum * 0.05f).coerceIn(0f, 1f)
            val outG = (0.015f + g * 0.95f + lum * 0.03f).coerceIn(0f, 1f)
            val outB = (0.025f + b * 0.89f).coerceIn(0f, 1f)
            Triple(outR, outG, outB)
        },
        createProceduralLut("fuji_vivid", "Fuji Vivid", 17) { r, g, b ->
            val lum = 0.299f * r + 0.587f * g + 0.114f * b
            val sR = smoothSCurve(r, 0.28f)
            val sG = smoothSCurve(g, 0.26f)
            val sB = smoothSCurve(b, 0.28f)
            Triple(
                lerp(lum, sR, 1.24f).coerceIn(0f, 1f),
                lerp(lum, sG, 1.26f).coerceIn(0f, 1f),
                lerp(lum, sB, 1.22f).coerceIn(0f, 1f)
            )
        },
        createProceduralLut("noir_mono", "Noir Mono", 17) { r, g, b ->
            val mono = (0.28f * r + 0.59f * g + 0.13f * b).coerceIn(0f, 1f)
            val contrast = smoothSCurve(mono, 0.42f)
            Triple(contrast, contrast, contrast)
        }
    )

    fun loadSavedCustomLuts(context: Context): List<LutPreset> {
        val dir = File(context.filesDir, "luts")
        if (!dir.exists()) return emptyList()
        return dir.listFiles { file -> file.extension.equals("cube", ignoreCase = true) }
            ?.mapNotNull { file ->
                try {
                    file.inputStream().use { parseCubeStream(it, file.nameWithoutExtension, file.absolutePath) }
                } catch (_: Exception) {
                    null
                }
            }
            ?: emptyList()
    }

    fun importCubeFile(context: Context, uri: Uri, displayName: String?): LutPreset? {
        val safeName = (displayName ?: "Custom_LUT_${System.currentTimeMillis()}")
            .removeSuffix(".cube")
            .removeSuffix(".CUBE")
            .replace(Regex("[^a-zA-Z0-9_\\- ]"), "_")
            .trim()
            .ifBlank { "Custom_LUT" }

        val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: return null
        val preset = bytes.inputStream().use { parseCubeStream(it, safeName, uri.toString()) } ?: return null

        // Save internal copy so it persists across restarts
        val internalDir = File(context.filesDir, "luts").apply { mkdirs() }
        val internalFile = File(internalDir, "$safeName.cube")
        internalFile.writeBytes(bytes)

        // Export copy to Documents/TioLensCam/LUTs
        exportToDocumentsLuts(context, "$safeName.cube", bytes)
        return preset.copy(fileUriString = internalFile.absolutePath, isBuiltIn = false)
    }

    private fun exportToDocumentsLuts(context: Context, fileName: String, bytes: ByteArray) {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val values = ContentValues().apply {
                    put(MediaStore.MediaColumns.DISPLAY_NAME, fileName)
                    put(MediaStore.MediaColumns.MIME_TYPE, "application/octet-stream")
                    put(MediaStore.MediaColumns.RELATIVE_PATH, "${Environment.DIRECTORY_DOCUMENTS}/TioLensCam/LUTs")
                }
                val resolver = context.contentResolver
                val outUri = resolver.insert(MediaStore.Files.getContentUri("external"), values)
                if (outUri != null) {
                    resolver.openOutputStream(outUri)?.use { it.write(bytes) }
                }
            } else {
                @Suppress("DEPRECATION")
                val docsDir = File(
                    Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOCUMENTS),
                    "TioLensCam/LUTs"
                )
                docsDir.mkdirs()
                File(docsDir, fileName).writeBytes(bytes)
            }
        } catch (_: Exception) {
            // Internal copy is already persisted safely even if public Documents write is restricted.
        }
    }

    fun parseCubeStream(
        inputStream: InputStream,
        fallbackName: String,
        sourcePath: String? = null
    ): LutPreset? {
        var title = fallbackName
        var size = -1
        var domainMin = floatArrayOf(0f, 0f, 0f)
        var domainMax = floatArrayOf(1f, 1f, 1f)
        val values = ArrayList<Float>(33 * 33 * 33 * 3)

        BufferedReader(InputStreamReader(inputStream)).use { reader ->
            var line: String? = reader.readLine()
            while (line != null) {
                val trimmed = line.trim()
                if (trimmed.isEmpty() || trimmed.startsWith("#")) {
                    line = reader.readLine()
                    continue
                }
                when {
                    trimmed.startsWith("TITLE", ignoreCase = true) -> {
                        val raw = trimmed.substringAfter("TITLE").trim().trim('"')
                        if (raw.isNotBlank()) title = raw
                    }
                    trimmed.startsWith("LUT_3D_SIZE", ignoreCase = true) -> {
                        size = trimmed.substringAfter("LUT_3D_SIZE").trim().toIntOrNull() ?: -1
                    }
                    trimmed.startsWith("DOMAIN_MIN", ignoreCase = true) -> {
                        val parts = trimmed.split(Regex("\\s+"))
                        if (parts.size >= 4) {
                            domainMin = floatArrayOf(
                                parts[1].toFloatOrNull() ?: 0f,
                                parts[2].toFloatOrNull() ?: 0f,
                                parts[3].toFloatOrNull() ?: 0f
                            )
                        }
                    }
                    trimmed.startsWith("DOMAIN_MAX", ignoreCase = true) -> {
                        val parts = trimmed.split(Regex("\\s+"))
                        if (parts.size >= 4) {
                            domainMax = floatArrayOf(
                                parts[1].toFloatOrNull() ?: 1f,
                                parts[2].toFloatOrNull() ?: 1f,
                                parts[3].toFloatOrNull() ?: 1f
                            )
                        }
                    }
                    !trimmed[0].isLetter() -> {
                        val parts = trimmed.split(Regex("\\s+"))
                        if (parts.size >= 3) {
                            val r = parts[0].toFloatOrNull()
                            val g = parts[1].toFloatOrNull()
                            val b = parts[2].toFloatOrNull()
                            if (r != null && g != null && b != null) {
                                val nr = normalizeDomain(r, domainMin[0], domainMax[0])
                                val ng = normalizeDomain(g, domainMin[1], domainMax[1])
                                val nb = normalizeDomain(b, domainMin[2], domainMax[2])
                                values.add(nr)
                                values.add(ng)
                                values.add(nb)
                            }
                        }
                    }
                }
                line = reader.readLine()
            }
        }

        if (size !in listOf(17, 33, 65)) {
            val guessed = Math.cbrt((values.size / 3).toDouble()).toInt()
            if (guessed in listOf(17, 33, 65) && guessed * guessed * guessed * 3 == values.size) {
                size = guessed
            } else {
                return null
            }
        }
        val expectedCount = size * size * size * 3
        if (values.size < expectedCount) return null

        val array = FloatArray(expectedCount) { idx -> values[idx] }
        return LutPreset(
            id = "cube_${title.lowercase().replace(" ", "_")}_$size",
            name = title,
            gridSize = size,
            isBuiltIn = false,
            fileUriString = sourcePath,
            data = array
        )
    }

    data class PackedLutAtlas(
        val gridSize: Int,
        val tilesPerRow: Int,
        val width: Int,
        val height: Int,
        val rgbaBuffer: ByteBuffer
    )

    /**
     * Packs 3D LUT (17/33/65) into a compact 2D tile grid so every Android 8-17 GPU
     * (including GLES 2.0 devices with 2048px max texture size) renders trilinear 3D LUTs cleanly.
     */
    fun packTo2dAtlas(lut: LutPreset): PackedLutAtlas {
        val n = lut.gridSize
        val tilesPerRow = ceil(sqrt(n.toDouble())).toInt()
        val tilesPerCol = ceil(n.toDouble() / tilesPerRow).toInt()
        val width = tilesPerRow * n
        val height = tilesPerCol * n
        val buffer = ByteBuffer.allocateDirect(width * height * 4).order(ByteOrder.nativeOrder())

        for (b in 0 until n) {
            val tileX = b % tilesPerRow
            val tileY = b / tilesPerRow
            for (g in 0 until n) {
                val py = tileY * n + g
                for (r in 0 until n) {
                    val px = tileX * n + r
                    val lutIndex = ((b * n * n) + (g * n) + r) * 3
                    val outOffset = (py * width + px) * 4
                    buffer.put(outOffset, (lut.data[lutIndex].coerceIn(0f, 1f) * 255f).toInt().toByte())
                    buffer.put(outOffset + 1, (lut.data[lutIndex + 1].coerceIn(0f, 1f) * 255f).toInt().toByte())
                    buffer.put(outOffset + 2, (lut.data[lutIndex + 2].coerceIn(0f, 1f) * 255f).toInt().toByte())
                    buffer.put(outOffset + 3, 255.toByte())
                }
            }
        }
        buffer.position(0)
        return PackedLutAtlas(n, tilesPerRow, width, height, buffer)
    }

    /**
     * Fast CPU trilinear 3D LUT sampling for full-resolution JPEG 100% export.
     */
    fun sampleTrilinear(lut: LutPreset, rIn: Float, gIn: Float, bIn: Float): FloatArray {
        val n = lut.gridSize
        val maxIdx = n - 1
        val rPos = rIn.coerceIn(0f, 1f) * maxIdx
        val gPos = gIn.coerceIn(0f, 1f) * maxIdx
        val bPos = bIn.coerceIn(0f, 1f) * maxIdx

        val r0 = rPos.toInt().coerceAtMost(maxIdx)
        val g0 = gPos.toInt().coerceAtMost(maxIdx)
        val b0 = bPos.toInt().coerceAtMost(maxIdx)
        val r1 = min(r0 + 1, maxIdx)
        val g1 = min(g0 + 1, maxIdx)
        val b1 = min(b0 + 1, maxIdx)

        val fr = rPos - r0
        val fg = gPos - g0
        val fb = bPos - b0

        val out = FloatArray(3)
        for (c in 0 until 3) {
            val c000 = lut.data[((b0 * n + g0) * n + r0) * 3 + c]
            val c100 = lut.data[((b0 * n + g0) * n + r1) * 3 + c]
            val c010 = lut.data[((b0 * n + g1) * n + r0) * 3 + c]
            val c110 = lut.data[((b0 * n + g1) * n + r1) * 3 + c]
            val c001 = lut.data[((b1 * n + g0) * n + r0) * 3 + c]
            val c101 = lut.data[((b1 * n + g0) * n + r1) * 3 + c]
            val c011 = lut.data[((b1 * n + g1) * n + r0) * 3 + c]
            val c111 = lut.data[((b1 * n + g1) * n + r1) * 3 + c]

            val c00 = lerp(c000, c100, fr)
            val c10 = lerp(c010, c110, fr)
            val c01 = lerp(c001, c101, fr)
            val c11 = lerp(c011, c111, fr)

            val c0 = lerp(c00, c10, fg)
            val c1 = lerp(c01, c11, fg)
            out[c] = lerp(c0, c1, fb).coerceIn(0f, 1f)
        }
        return out
    }

    private fun createProceduralLut(
        id: String,
        name: String,
        size: Int,
        transform: (Float, Float, Float) -> Triple<Float, Float, Float>
    ): LutPreset {
        val data = FloatArray(size * size * size * 3)
        val denom = (size - 1).toFloat()
        var ptr = 0
        for (b in 0 until size) {
            val fb = b / denom
            for (g in 0 until size) {
                val fg = g / denom
                for (r in 0 until size) {
                    val fr = r / denom
                    val (or, og, ob) = transform(fr, fg, fb)
                    data[ptr++] = or
                    data[ptr++] = og
                    data[ptr++] = ob
                }
            }
        }
        return LutPreset(id = id, name = name, gridSize = size, isBuiltIn = true, data = data)
    }

    private fun normalizeDomain(v: Float, minVal: Float, maxVal: Float): Float {
        val span = max(1e-5f, maxVal - minVal)
        return ((v - minVal) / span).coerceIn(0f, 1f)
    }

    private fun smoothSCurve(x: Float, strength: Float): Float {
        val s = x * x * (3f - 2f * x)
        return lerp(x, s, strength)
    }

    private fun lerp(a: Float, b: Float, t: Float): Float = a + (b - a) * t
}
