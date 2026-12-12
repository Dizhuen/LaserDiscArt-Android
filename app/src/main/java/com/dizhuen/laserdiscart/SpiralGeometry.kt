package com.dizhuen.laserdiscart

import kotlin.math.PI
import kotlin.math.sqrt

class SpiralGeometry(mediaType: DiscMediaType, s: RenderSettings) {
    companion object {
        private const val LUT_STEPS = 16384
    }

    val rIn: Double = s.innerRadiusMm.coerceIn(15.0, 50.0)
    val rOut: Double = s.outerRadiusMm.coerceIn(rIn + 2.0, 59.5)
    val totalLengthMm: Double
    val basePitchMm: Double
    private val lutL = DoubleArray(LUT_STEPS + 1)
    private val lutR = DoubleArray(LUT_STEPS + 1)
    private val lutTheta = DoubleArray(LUT_STEPS + 1)

    init {
        totalLengthMm = if (mediaType == DiscMediaType.CdR) {
            (s.totalSectors.toDouble() / CD_SECTORS_PER_SECOND) * s.linearVelocityMmS.coerceAtLeast(100.0)
        } else {
            s.totalSectors.toDouble() * DVD_CHANNEL_BITS_PER_SECTOR.toDouble() * (s.channelBitLengthNm.coerceAtLeast(50.0) * 1e-6)
        }
        var pitchMm = PI * (rOut * rOut - rIn * rIn) / totalLengthMm
        val dr = (rOut - rIn) / LUT_STEPS.toDouble()
        lutR[0] = rIn
        var accL = 0.0
        var accTh = 0.0
        for (i in 1..LUT_STEPS) {
            val rMid = rIn + (i.toDouble() - 0.5) * dr
            val u = (i.toDouble() - 0.5) / LUT_STEPS.toDouble()
            val scale = (1.0 + s.pitchLinear * u + s.pitchQuadratic * u * u + s.pitchCubic * u * u * u).coerceAtLeast(0.5)
            val dTh = (2.0 * PI * dr) / (pitchMm * scale)
            val arc = rMid * dTh
            accL += sqrt(arc * arc + dr * dr)
            accTh += dTh
            lutR[i] = rIn + i.toDouble() * dr
            lutL[i] = accL
            lutTheta[i] = accTh
        }
        val norm = accL / totalLengthMm
        for (i in 0..LUT_STEPS) {
            lutL[i] /= norm
            lutTheta[i] /= norm
        }
        pitchMm *= norm
        basePitchMm = pitchMm
    }

    fun avgPitchUm(): Double = basePitchMm * 1000.0
    fun estimatedTurns(): Double = (rOut - rIn) / basePitchMm

    fun arcLengthToPolar(lengthMm: Double, outPolar: DoubleArray) {
        if (lengthMm <= 0.0) {
            outPolar[0] = rIn
            outPolar[1] = 0.0
            return
        }
        if (lengthMm >= totalLengthMm) {
            outPolar[0] = rOut
            outPolar[1] = lutTheta[LUT_STEPS]
            return
        }
        var lo = 0
        var hi = LUT_STEPS
        while (lo + 1 < hi) {
            val mid = (lo + hi) ushr 1
            if (lutL[mid] <= lengthMm) lo = mid else hi = mid
        }
        val span = lutL[hi] - lutL[lo]
        val t = if (span > 0.0) (lengthMm - lutL[lo]) / span else 0.0
        outPolar[0] = lutR[lo] + t * (lutR[hi] - lutR[lo])
        outPolar[1] = lutTheta[lo] + t * (lutTheta[hi] - lutTheta[lo])
    }
}

fun buildDvdPayloadBitOffsets(): IntArray {
    val offsets = IntArray(DVD_BYTES_PER_SECTOR)
    for (k in 0 until DVD_BYTES_PER_SECTOR) {
        val row: Int
        val col: Int
        if (k < 160) {
            row = 0
            col = 12 + k
        } else {
            val rem = k - 160
            row = 1 + rem / 172
            col = rem % 172
        }
        val bitInRow = if (col < 91) {
            32 + col * 16 + 8
        } else {
            32 + 91 * 16 + 32 + (col - 91) * 16 + 8
        }
        offsets[k] = row * 2976 + bitInRow
    }
    return offsets
} s: RenderSettings) {
