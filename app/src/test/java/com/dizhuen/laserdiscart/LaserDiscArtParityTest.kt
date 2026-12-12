package com.dizhuen.laserdiscart

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.abs
import kotlin.math.sqrt

class LaserDiscArtParityTest {

    @Test
    fun testEcma267ScramblerVectorsMatchPcRust() {
        val scrambler = DvdScrambler()
        val ks0 = scrambler.keystreamForLba(0)
        assertEquals(0x01, ks0[0].toInt() and 0xFF)
        assertEquals(0x00, ks0[1].toInt() and 0xFF)
        assertEquals(0x22, ks0[2].toInt() and 0xFF)
        assertEquals(0x04, ks0[3].toInt() and 0xFF)
        assertEquals(0x04, ks0[4].toInt() and 0xFF)
        val ks16 = scrambler.keystreamForLba(16)
        assertEquals(0x00, ks16[0].toInt() and 0xFF)
        assertEquals(0x0A, ks16[1].toInt() and 0xFF)
        assertEquals(0x01, ks16[2].toInt() and 0xFF)
        assertEquals(0x54, ks16[3].toInt() and 0xFF)
    }

    @Test
    fun testDvdBitOffsetsAndAritaGeometryMatchPcRust() {
        val offsets = buildDvdPayloadBitOffsets()
        assertEquals(2048, offsets.size)
        assertEquals(232, offsets[0])
        assertEquals(35480, offsets[2047])

        val arita = builtinPresets()[0]
        val s = RenderSettings.fromPreset(arita)
        val geo = SpiralGeometry(arita.mediaType, s)
        assertTrue(abs(geo.avgPitchUm() - 0.740) < 0.002)
    }

    @Test
    fun testSequentialSplitPartGenerationMatchesContinuousExactly() {
        val arita = builtinPresets()[0]
        val s = RenderSettings.fromPreset(arita).copy(
            totalSectors = 160,
            usableSectors = 160,
            coveragePercent = 100f,
            calibrationMode = true
        )
        val tone = buildToneGrid(emptyList(), 128, DiscMediaType.DvdPlusR, s, true)

        val wholePlan = SplitPlan("dvd_iso", "art.iso", DVD_BYTES_PER_SECTOR, 160, 160, 1)
        val wholeOut = ByteArrayOutputStream()
        generatePartToStream(1, wholePlan, tone, 128, DiscMediaType.DvdPlusR, s, wholeOut, AtomicLong(), AtomicLong(), AtomicBoolean())

        val splitPlan = SplitPlan("dvd_iso", "art.iso", DVD_BYTES_PER_SECTOR, 160, 64, 3)
        val combined = ByteArrayOutputStream()
        val shas = mutableMapOf<Int, String>()
        for (p in 1..splitPlan.totalParts) {
            val partOut = ByteArrayOutputStream()
            val sha = generatePartToStream(p, splitPlan, tone, 128, DiscMediaType.DvdPlusR, s, partOut, AtomicLong(), AtomicLong(), AtomicBoolean())
            assertEquals(64, sha.length)
            shas[p] = sha
            combined.write(partOut.toByteArray())
        }
        assertArrayEquals(wholeOut.toByteArray(), combined.toByteArray())
        val manifest = buildJoinManifestText(splitPlan, shas)
        assertTrue(manifest.contains("total_parts=3"))
        assertTrue(manifest.contains("part_3_sha256="))
    }

    @Test
    fun testAll21EffectsAnd10DitheringModes() {
        val w = 96; val h = 96
        val argb = IntArray(w * h)
        for (y in 0 until h) {
            for (x in 0 until w) {
                val r = sqrt(((x - 48) * (x - 48) + (y - 48) * (y - 48)).toDouble())
                if (r < 34.0) {
                    val v = if (((x / 10) + (y / 10)) % 2 == 0) 210 else 65
                    argb[y * w + x] = (0xFF shl 24) or (v shl 16) or (v shl 8) or v
                }
            }
        }
        val layer = ImageLayer(1L, "test", SourcePhoto(w, h, argb))
        val fx = ImageEffects(
            autoLevels = true, claheStrength = 0.4f, unsharpAmount = 0.7f, clarityAmount = 0.3f,
            dotGainComp = 0.15f, sCurveStrength = 0.3f, silhouetteOutlinePx = 3f, silhouetteOutlineLight = true,
            detailOutlineStrength = 0.5f, detailOutlineThreshold = 0.12f, dogInkStrength = 0.25f,
            edgeGlowStrength = 0.2f, bilateralSmooth = 0.3f, gaussianBlur = 0.6f, medianDenoise = true,
            posterizeLevels = 5, embossStrength = 0.15f, engravingStrength = 0.15f, concentricHalftone = 0.15f,
            popArtDots = 0.15f, solarizeThreshold = 0.85f, ringVignette = 0.2f, morphologyDelta = 1
        )
        for (mode in DitheringMode.entries) {
            val s = RenderSettings.fromPreset(builtinPresets()[0]).copy(dithering = mode, effects = fx)
            val grid = buildToneGrid(listOf(layer), 96, DiscMediaType.DvdPlusR, s, true)
            val bright = grid.count { (it.toInt() and 0xFF) >= 128 }
            assertTrue("Mode $mode collapsed: $bright", bright in 30 until (96 * 96))
        }
    }
}
