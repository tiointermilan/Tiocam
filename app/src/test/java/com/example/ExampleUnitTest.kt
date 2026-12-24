package com.example

import com.example.camera.lut.CubeLutParser
import com.example.camera.processing.PhotoPostProcessor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream

class ExampleUnitTest {

    @Test
    fun builtInLuts_haveExpectedPresetsAnd17Grid() {
        val presets = CubeLutParser.builtInPresets()
        assertEquals(5, presets.size)
        presets.forEach { lut ->
            assertEquals(17, lut.gridSize)
            assertEquals(17 * 17 * 17 * 3, lut.data.size)
        }
    }

    @Test
    fun parseCubeStream_supports17GridAndPack2dAtlas() {
        val sb = StringBuilder().apply {
            appendLine("TITLE \"Test 17 LUT\"")
            appendLine("LUT_3D_SIZE 17")
            appendLine("DOMAIN_MIN 0.0 0.0 0.0")
            appendLine("DOMAIN_MAX 1.0 1.0 1.0")
            for (b in 0 until 17) {
                for (g in 0 until 17) {
                    for (r in 0 until 17) {
                        appendLine("${r / 16f} ${g / 16f} ${b / 16f}")
                    }
                }
            }
        }
        val lut = CubeLutParser.parseCubeStream(
            ByteArrayInputStream(sb.toString().toByteArray()),
            fallbackName = "Fallback"
        )
        assertNotNull(lut)
        assertEquals("Test 17 LUT", lut!!.name)
        assertEquals(17, lut.gridSize)

        val sampled = CubeLutParser.sampleTrilinear(lut, 0.5f, 0.25f, 0.75f)
        assertEquals(0.5f, sampled[0], 0.01f)
        assertEquals(0.25f, sampled[1], 0.01f)
        assertEquals(0.75f, sampled[2], 0.01f)

        val atlas = CubeLutParser.packTo2dAtlas(lut)
        assertEquals(17, atlas.gridSize)
        assertTrue(atlas.width <= 2048 && atlas.height <= 2048)
    }

    @Test
    fun packTo2dAtlas_65GridFitsWithinMobileGpuTextureLimit() {
        val size = 65
        val data = FloatArray(size * size * size * 3) { 0.5f }
        val lut = com.example.camera.model.LutPreset(
            id = "test65",
            name = "Test 65",
            gridSize = size,
            data = data
        )
        val atlas = CubeLutParser.packTo2dAtlas(lut)
        assertEquals(9, atlas.tilesPerRow)
        assertTrue(atlas.width <= 1024 && atlas.height <= 1024)
    }

    @Test
    fun formatShutter_formatsSubSecondAndLongExposure() {
        assertEquals("1/1000s", PhotoPostProcessor.formatShutter(1_000_000L))
        assertEquals("1/60s", PhotoPostProcessor.formatShutter(16_666_666L))
        assertEquals("0.5s", PhotoPostProcessor.formatShutter(500_000_000L))
    }
}
