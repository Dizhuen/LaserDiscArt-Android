package com.dizhuen.laserdiscart

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tanh

private val BAYER_4X4 = arrayOf(
    floatArrayOf(0f, 8f, 2f, 10f),
    floatArrayOf(12f, 4f, 14f, 6f),
    floatArrayOf(3f, 11f, 1f, 9f),
    floatArrayOf(15f, 7f, 13f, 5f)
)

private val BAYER_8X8 = arrayOf(
    floatArrayOf(0f, 32f, 8f, 40f, 2f, 34f, 10f, 42f),
    floatArrayOf(48f, 16f, 56f, 24f, 50f, 18f, 58f, 26f),
    floatArrayOf(12f, 44f, 4f, 36f, 14f, 46f, 6f, 38f),
    floatArrayOf(60f, 28f, 52f, 20f, 62f, 30f, 54f, 22f),
    floatArrayOf(3f, 35f, 11f, 43f, 1f, 33f, 9f, 41f),
    floatArrayOf(51f, 19f, 59f, 27f, 49f, 17f, 57f, 25f),
    floatArrayOf(15f, 47f, 7f, 39f, 13f, 45f, 5f, 37f),
    floatArrayOf(63f, 31f, 55f, 23f, 61f, 29f, 53f, 21f)
)

class SourcePhoto(val width: Int, val height: Int, val argb: IntArray)

data class ImageLayer(
    val id: Long,
    val name: String,
    val photo: SourcePhoto,
    val visible: Boolean = true,
    val scale: Float = 1f,
    val offsetX: Float = 0f,
    val offsetY: Float = 0f,
    val rotationDeg: Float = 0f,
    val mirrorHorizontal: Boolean = false,
    val opacity: Float = 1f
)

class DiscMaskLut(
    val size: Int,
    val mediaType: DiscMediaType,
    val rIn: Double,
    val rOut: Double,
    val cov: Float,
    private val kinds: ByteArray,
    private val gridIdx: IntArray,
    private val sheen: ByteArray
) {
    fun matches(size: Int, mediaType: DiscMediaType, s: RenderSettings): Boolean =
        this.size == size &&
            this.mediaType == mediaType &&
            abs(this.rIn - s.innerRadiusMm) < 1e-6 &&
            abs(this.rOut - s.outerRadiusMm) < 1e-6 &&
            abs(this.cov - s.coveragePercent) < 1e-3f

    fun renderArgb(toneGrid: ByteArray, previewMode: PreviewMode): IntArray {
        val out = IntArray(size * size)
        val isCd = mediaType == DiscMediaType.CdR
        val binary = previewMode == PreviewMode.BinaryMask
        for (i in 0 until size * size) {
            val sVal = sheen[i].toInt() and 0xFF
            out[i] = when (kinds[i].toInt()) {
                0 -> 0x00000000
                1 -> (215 shl 24) or (sVal shl 16) or ((sVal + 6).coerceAtMost(255) shl 8) or (sVal + 12).coerceAtMost(255)
                4 -> (0xFF shl 24) or (120 shl 16) or (190 shl 8) or 255
                2 -> if (binary) {
                    (0xFF shl 24) or (48 shl 16) or (38 shl 8) or 35
                } else if (isCd) {
                    val r = 46 + (sVal * 24) / 255
                    val g = 96 + (sVal * 24) / 255
                    val b = 115 + (sVal * 32) / 255
                    (0xFF shl 24) or (r shl 16) or (g shl 8) or b
                } else {
                    val r = 68 + (sVal * 24) / 255
                    val g = 44 + (sVal * 24) / 255
                    val b = 112 + (sVal * 32) / 255
                    (0xFF shl 24) or (r shl 16) or (g shl 8) or b
                }
                else -> {
                    val t = toneGrid[gridIdx[i]].toInt() and 0xFF
                    if (binary) {
                        (0xFF shl 24) or (t shl 16) or (t shl 8) or t
                    } else if (isCd) {
                        val r = (34 + (t * 92) / 255 + (sVal * 32) / 255).coerceAtMost(255)
                        val g = (86 + (t * 104) / 255 + (sVal * 34) / 255).coerceAtMost(255)
                        val b = (112 + (t * 98) / 255 + (sVal * 30) / 255).coerceAtMost(255)
                        (0xFF shl 24) or (r shl 16) or (g shl 8) or b
                    } else {
                        val r = (58 + (t * 118) / 255 + (sVal * 28) / 255).coerceAtMost(255)
                        val g = (34 + (t * 102) / 255 + (sVal * 26) / 255).coerceAtMost(255)
                        val b = (108 + (t * 108) / 255 + (sVal * 36) / 255).coerceAtMost(255)
                        (0xFF shl 24) or (r shl 16) or (g shl 8) or b
                    }
                }
            }
        }
        return out
    }

    companion object {
        fun build(size: Int, mediaType: DiscMediaType, s: RenderSettings): DiscMaskLut {
            val total = size * size
            val kinds = ByteArray(total)
            val gridIdx = IntArray(total)
            val sheen = ByteArray(total)
            val half = size.toDouble() * 0.5
            val mmPerPx = 60.0 / half
            val dataIn = s.innerRadiusMm
            val dataOut = s.outerRadiusMm
            val covR = sqrt(dataIn * dataIn + (dataOut * dataOut - dataIn * dataIn) * (s.coveragePercent.toDouble() / 100.0))

            for (y in 0 until size) {
                val yMm = (half - y.toDouble()) * mmPerPx
                val rowOff = y * size
                for (x in 0 until size) {
                    val xMm = (x.toDouble() - half) * mmPerPx
                    val r = sqrt(xMm * xMm + yMm * yMm)
                    val idx = rowOff + x
                    if (r > 60.0 || r < 7.5) continue
                    if (r < 22.0) {
                        kinds[idx] = 1
                        sheen[idx] = (if (r in 16.5..17.3) 110 else 42).toByte()
                        continue
                    }
                    val sh = ((0.5 + 0.5 * cos(2.0 * atan2(yMm, xMm) - 0.8)) * 255.0).toInt().coerceIn(0, 255)
                    sheen[idx] = sh.toByte()
                    if (abs(r - dataIn) < 0.3 || abs(r - dataOut) < 0.3) {
                        kinds[idx] = 4
                        continue
                    }
                    val gx = (half + (xMm / dataOut) * half).roundToInt()
                    val gy = (half - (yMm / dataOut) * half).roundToInt()
                    if (r >= dataIn && r <= covR && gx in 0 until size && gy in 0 until size) {
                        kinds[idx] = 3
                        gridIdx[idx] = gy * size + gx
                    } else {
                        kinds[idx] = 2
                    }
                }
            }
            return DiscMaskLut(size, mediaType, dataIn, dataOut, s.coveragePercent, kinds, gridIdx, sheen)
        }
    }
}

fun buildCalibrationPattern(size: Int, s: RenderSettings): ByteArray {
    val grid = ByteArray(size * size)
    val half = size.toDouble() * 0.5
    val outerR = max(s.outerRadiusMm, s.innerRadiusMm + 2.0)
    val innerR = s.innerRadiusMm
    val span = outerR - innerR
    val mmPerPx = outerR / half
    val seps = doubleArrayOf(0.18, 0.36, 0.46, 0.54, 0.64, 0.82)

    for (y in 0 until size) {
        val dyMm = (y.toDouble() - half) * mmPerPx
        val rowOff = y * size
        for (x in 0 until size) {
            val dxMm = (x.toDouble() - half) * mmPerPx
            val r = sqrt(dxMm * dxMm + dyMm * dyMm)
            if (r < innerR || r > outerR) continue
            val u = (r - innerR) / span
            var ang = Math.toDegrees(atan2(dyMm, dxMm))
            if (ang < 0.0) ang += 360.0

            var v = when {
                u < 0.035 || u > 0.965 -> if (((ang / 90.0).toInt() and 1) == 0) 0 else 1
                u < 0.18 || u > 0.82 -> {
                    var q = if (((ang / 90.0).toInt() and 1) == 0) 1 else 0
                    if (u in 0.065..0.155) {
                        val onShaft = u in 0.095..0.125 && ang in 5.0..16.0
                        val onHead = ang in 16.0..24.0 && abs(u - 0.11) <= 0.045 * (1.0 - (ang - 16.0) / 8.0)
                        if (onShaft || onHead) q = q xor 1
                    }
                    if (u in 0.845..0.935 && ang in 4.0..12.0) q = q xor 1
                    q
                }
                u < 0.36 || u > 0.64 -> if (((ang / 30.0).toInt() and 1) == 0) 1 else 0
                u < 0.46 -> if (((ang / 10.0).toInt() and 1) == 0) 1 else 0
                u < 0.54 -> {
                    var q = if (((ang / 90.0).toInt() and 1) == 0) 1 else 0
                    if (abs(u - 0.50) < 0.008) q = q xor 1
                    q
                }
                else -> if (((ang / 6.0).toInt() and 1) == 0) 1 else 0
            }
            for (b in seps) {
                if (abs(r - (innerR + b * span)) < 0.20) {
                    v = v xor 1
                    break
                }
            }
            if (v != 0) grid[rowOff + x] = 255.toByte()
        }
    }
    return grid
}

private val SRGB_TO_LIN = FloatArray(256) { i ->
    val x = i / 255f
    if (x <= 0.04045f) x / 12.92f else ((x + 0.055f) / 1.055f).pow(2.4f)
}

private fun linearToSrgb(x: Float): Float {
    val c = x.coerceIn(0f, 1f)
    return if (c <= 0.0031308f) c * 12.92f else 1.055f * c.pow(1f / 2.4f) - 0.055f
}

private fun sampleBilinear(src: SourcePhoto, fx: Float, fy: Float, outLa: FloatArray) {
    val sw = src.width
    val sh = src.height
    if (fx < -0.5f || fy < -0.5f || fx > sw - 0.5f || fy > sh - 0.5f) {
        outLa[0] = 0f; outLa[1] = 0f; return
    }
    val cx = fx.coerceIn(0f, (sw - 1).toFloat())
    val cy = fy.coerceIn(0f, (sh - 1).toFloat())
    val x0 = floor(cx).toInt()
    val y0 = floor(cy).toInt()
    val x1 = min(x0 + 1, sw - 1)
    val y1 = min(y0 + 1, sh - 1)
    val tx = cx - x0
    val ty = cy - y0

    fun pxLum(c: Int): Float {
        val r = (c ushr 16) and 0xFF
        val g = (c ushr 8) and 0xFF
        val b = c and 0xFF
        return 0.2126f * SRGB_TO_LIN[r] + 0.7152f * SRGB_TO_LIN[g] + 0.0722f * SRGB_TO_LIN[b]
    }
    fun pxA(c: Int): Float = ((c ushr 24) and 0xFF) * (1f / 255f)

    val c00 = src.argb[y0 * sw + x0]; val a00 = pxA(c00); val l00 = pxLum(c00) * a00
    val c10 = src.argb[y0 * sw + x1]; val a10 = pxA(c10); val l10 = pxLum(c10) * a10
    val c01 = src.argb[y1 * sw + x0]; val a01 = pxA(c01); val l01 = pxLum(c01) * a01
    val c11 = src.argb[y1 * sw + x1]; val a11 = pxA(c11); val l11 = pxLum(c11) * a11

    val l0 = l00 + tx * (l10 - l00)
    val l1 = l01 + tx * (l11 - l01)
    val a0 = a00 + tx * (a10 - a00)
    val a1 = a01 + tx * (a11 - a01)
    val a = a0 + ty * (a1 - a0)
    val premulL = l0 + ty * (l1 - l0)
    if (a > 1e-4f) {
        outLa[0] = linearToSrgb(premulL / a)
        outLa[1] = a
    } else {
        outLa[0] = 0f; outLa[1] = 0f
    }
}

private data class CompositeBuffers(val gray: FloatArray, val alpha: FloatArray, val mask: ByteArray)

private fun compositeLayersGrayscale(
    layers: List<ImageLayer>,
    size: Int,
    s: RenderSettings,
    highQuality: Boolean
): CompositeBuffers {
    val total = size * size
    val comp = FloatArray(total)
    val alphaMap = FloatArray(total)
    val mask = ByteArray(total)
    val half = size * 0.5f
    val rInRatio = (s.innerRadiusMm / s.outerRadiusMm).toFloat()
    val rInSq = rInRatio * rInRatio

    for (y in 0 until size) {
        val ny = (y - half) / half
        val nySq = ny * ny
        val rowOff = y * size
        for (x in 0 until size) {
            val nx = (x - half) / half
            val rSq = nx * nx + nySq
            if (rSq in rInSq..1f) mask[rowOff + x] = 1
        }
    }

    val tmpLa = FloatArray(2)
    val ssOffs = floatArrayOf(-0.25f, 0.25f)
    for (layer in layers) {
        if (!layer.visible || layer.opacity <= 0.001f) continue
        val src = layer.photo
        if (src.width == 0 || src.height == 0) continue
        val invScale = (min(src.width, src.height).toFloat() / size.toFloat()) / max(layer.scale, 0.05f)
        val rad = (-layer.rotationDeg * PI / 180.0)
        val cosA = (cos(rad) * invScale).toFloat()
        val sinA = (sin(rad) * invScale).toFloat()
        val offX = layer.offsetX * half
        val offY = layer.offsetY * half
        val halfSw = src.width * 0.5f - 0.5f
        val halfSh = src.height * 0.5f - 0.5f
        val useSs = highQuality && invScale > 1.4f

        for (y in 0 until size) {
            val dy = (y - half) - offY
            val rowOff = y * size
            for (x in 0 until size) {
                val i = rowOff + x
                if (mask[i].toInt() == 0) continue
                var dx = (x - half) - offX
                if (layer.mirrorHorizontal) dx = -dx
                val lum: Float
                val alphaRaw: Float
                if (useSs) {
                    var accL = 0f
                    var accA = 0f
                    for (oy in ssOffs) {
                        val sy = dy + oy
                        for (ox in ssOffs) {
                            val sx = dx + ox
                            sampleBilinear(src, sx * cosA - sy * sinA + halfSw, sx * sinA + sy * cosA + halfSh, tmpLa)
                            accL += tmpLa[0] * tmpLa[1]
                            accA += tmpLa[1]
                        }
                    }
                    if (accA > 1e-4f) {
                        lum = accL / accA
                        alphaRaw = accA * 0.25f
                    } else {
                        lum = 0f; alphaRaw = 0f
                    }
                } else if (highQuality) {
                    sampleBilinear(src, dx * cosA - dy * sinA + halfSw, dx * sinA + dy * cosA + halfSh, tmpLa)
                    lum = tmpLa[0]; alphaRaw = tmpLa[1]
                } else {
                    val ix = (dx * cosA - dy * sinA + halfSw).roundToInt()
                    val iy = (dx * sinA + dy * cosA + halfSh).roundToInt()
                    if (ix !in 0 until src.width || iy !in 0 until src.height) {
                        lum = 0f; alphaRaw = 0f
                    } else {
                        val c = src.argb[iy * src.width + ix]
                        alphaRaw = ((c ushr 24) and 0xFF) * (1f / 255f)
                        val r = (c ushr 16) and 0xFF
                        val g = (c ushr 8) and 0xFF
                        val b = c and 0xFF
                        lum = (0.2126f * r + 0.7152f * g + 0.0722f * b) * (1f / 255f)
                    }
                }
                val alpha = alphaRaw * layer.opacity
                if (alpha <= 0.001f) continue
                comp[i] = lum * alpha + comp[i] * (1f - alpha)
                alphaMap[i] = alpha + alphaMap[i] * (1f - alpha)
            }
        }
    }
    return CompositeBuffers(comp, alphaMap, mask)
}

private fun boxBlur1dH(src: FloatArray, dst: FloatArray, size: Int, radius: Int) {
    if (radius <= 0) { System.arraycopy(src, 0, dst, 0, src.size); return }
    val r = min(radius, size - 1)
    val inv = 1f / (2 * r + 1).toFloat()
    for (y in 0 until size) {
        val row = y * size
        var acc = src[row] * (r + 1)
        for (k in 1..r) acc += src[row + min(k, size - 1)]
        for (x in 0 until size) {
            dst[row + x] = acc * inv
            val rem = max(0, x - r)
            val add = min(size - 1, x + r + 1)
            acc += src[row + add] - src[row + rem]
        }
    }
}

private fun boxBlur1dV(src: FloatArray, dst: FloatArray, size: Int, radius: Int) {
    if (radius <= 0) { System.arraycopy(src, 0, dst, 0, src.size); return }
    val r = min(radius, size - 1)
    val inv = 1f / (2 * r + 1).toFloat()
    for (x in 0 until size) {
        var acc = src[x] * (r + 1)
        for (k in 1..r) acc += src[min(k, size - 1) * size + x]
        for (y in 0 until size) {
            dst[y * size + x] = acc * inv
            val rem = max(0, y - r)
            val add = min(size - 1, y + r + 1)
            acc += src[add * size + x] - src[rem * size + x]
        }
    }
}

private fun gaussianBlurFast(src: FloatArray, size: Int, sigmaPx: Float): FloatArray {
    if (sigmaPx <= 0.35f || size < 4) return src.copyOf()
    val r = (sigmaPx * 1.15f).roundToInt().coerceIn(1, max(1, size / 6))
    val a = src.copyOf()
    val b = FloatArray(size * size)
    repeat(3) {
        boxBlur1dH(a, b, size, r)
        boxBlur1dV(b, a, size, r)
    }
    return a
}

private fun applyBilateralSmooth(img: FloatArray, mask: ByteArray, size: Int, strength: Float, scale: Float) {
    val r = (2f * scale * (0.5f + strength)).roundToInt().coerceIn(1, 5)
    val sigmaS = r * 0.75f + 0.5f
    val inv2s2 = 0.5f / (sigmaS * sigmaS)
    val sigmaR = 0.08f + 0.16f * strength
    val inv2r2 = 0.5f / (sigmaR * sigmaR)
    val tmp = img.copyOf()
    for (y in 0 until size) {
        val row = y * size
        for (x in 0 until size) {
            val idx = row + x
            if (mask[idx].toInt() == 0) continue
            val center = img[idx]
            var sum = center
            var wsum = 1f
            for (d in -r..r) {
                if (d == 0) continue
                val nidx = row + (x + d).coerceIn(0, size - 1)
                if (mask[nidx].toInt() == 0) continue
                val diff = img[nidx] - center
                val w = exp(-(d * d) * inv2s2 - diff * diff * inv2r2)
                sum += img[nidx] * w
                wsum += w
            }
            tmp[idx] = sum / wsum
        }
    }
    for (y in 0 until size) {
        val row = y * size
        for (x in 0 until size) {
            val idx = row + x
            if (mask[idx].toInt() == 0) continue
            val center = tmp[idx]
            var sum = center
            var wsum = 1f
            for (d in -r..r) {
                if (d == 0) continue
                val nidx = (y + d).coerceIn(0, size - 1) * size + x
                if (mask[nidx].toInt() == 0) continue
                val diff = tmp[nidx] - center
                val w = exp(-(d * d) * inv2s2 - diff * diff * inv2r2)
                sum += tmp[nidx] * w
                wsum += w
            }
            img[idx] = img[idx] * (1f - strength) + (sum / wsum) * strength
        }
    }
}

private fun applyMedian3x3(img: FloatArray, mask: ByteArray, size: Int) {
    if (size < 3) return
    val src = img.copyOf()
    val win = FloatArray(9)
    for (y in 1 until size - 1) {
        val row = y * size
        for (x in 1 until size - 1) {
            val idx = row + x
            if (mask[idx].toInt() == 0) continue
            win[0] = src[idx - size - 1]; win[1] = src[idx - size]; win[2] = src[idx - size + 1]
            win[3] = src[idx - 1]; win[4] = src[idx]; win[5] = src[idx + 1]
            win[6] = src[idx + size - 1]; win[7] = src[idx + size]; win[8] = src[idx + size + 1]
            win.sort()
            img[idx] = win[4]
        }
    }
}

private fun applyAutoLevels(img: FloatArray, mask: ByteArray) {
    val hist = IntArray(256)
    var total = 0
    for (i in img.indices) {
        if (mask[i].toInt() != 0) {
            hist[(img[i].coerceIn(0f, 1f) * 255f).roundToInt().coerceIn(0, 255)]++
            total++
        }
    }
    if (total < 64) return
    val loT = (total * 0.01f).toInt()
    val hiT = (total * 0.99f).toInt()
    var acc = 0; var loBin = 0; var hiBin = 255
    for (i in 0 until 256) { acc += hist[i]; if (acc >= loT) { loBin = i; break } }
    acc = 0
    for (i in 0 until 256) { acc += hist[i]; if (acc >= hiT) { hiBin = i; break } }
    if (hiBin <= loBin + 4) return
    val lo = loBin / 255f
    val invSpan = 1f / ((hiBin - loBin) / 255f)
    for (i in img.indices) {
        if (mask[i].toInt() != 0) img[i] = ((img[i] - lo) * invSpan).coerceIn(0f, 1f)
    }
}

private fun applyClahe(img: FloatArray, mask: ByteArray, size: Int, strength: Float) {
    val tiles = 8
    val bins = 64
    if (size < tiles * 2) return
    val tileW = size.toFloat() / tiles
    val cdfs = Array(tiles) { Array(tiles) { FloatArray(bins) } }
    for (ty in 0 until tiles) {
        val y0 = (ty * tileW).toInt()
        val y1 = min(size, ((ty + 1) * tileW).roundToInt())
        for (tx in 0 until tiles) {
            val x0 = (tx * tileW).toInt()
            val x1 = min(size, ((tx + 1) * tileW).roundToInt())
            val hist = IntArray(bins)
            var cnt = 0
            for (y in y0 until y1) {
                val row = y * size
                for (x in x0 until x1) {
                    val idx = row + x
                    if (mask[idx].toInt() != 0) {
                        hist[(img[idx].coerceIn(0f, 1f) * (bins - 1)).roundToInt().coerceIn(0, bins - 1)]++
                        cnt++
                    }
                }
            }
            if (cnt < 16) {
                for (b in 0 until bins) cdfs[ty][tx][b] = b.toFloat() / (bins - 1)
                continue
            }
            val clip = max(2f, (cnt.toFloat() / bins) * (1.8f + 3.2f * strength)).toInt()
            var excess = 0
            for (b in 0 until bins) {
                if (hist[b] > clip) { excess += hist[b] - clip; hist[b] = clip }
            }
            val redist = excess / bins
            val rem = excess % bins
            for (b in 0 until bins) hist[b] += redist + if (b < rem) 1 else 0
            var acc = 0
            val invCnt = 1f / cnt.toFloat()
            for (b in 0 until bins) {
                acc += hist[b]
                cdfs[ty][tx][b] = (acc * invCnt).coerceIn(0f, 1f)
            }
        }
    }
    for (y in 0 until size) {
        val fy = (y + 0.5f) / tileW - 0.5f
        val ty0 = floor(fy).toInt().coerceIn(0, tiles - 1)
        val ty1 = min(tiles - 1, ty0 + 1)
        val wy = (fy - ty0).coerceIn(0f, 1f)
        val row = y * size
        for (x in 0 until size) {
            val idx = row + x
            if (mask[idx].toInt() == 0) continue
            val fx = (x + 0.5f) / tileW - 0.5f
            val tx0 = floor(fx).toInt().coerceIn(0, tiles - 1)
            val tx1 = min(tiles - 1, tx0 + 1)
            val wx = (fx - tx0).coerceIn(0f, 1f)
            val v = img[idx].coerceIn(0f, 1f)
            val b = (v * (bins - 1)).roundToInt().coerceIn(0, bins - 1)
            val eq = (cdfs[ty0][tx0][b] + wx * (cdfs[ty0][tx1][b] - cdfs[ty0][tx0][b])) * (1f - wy) +
                (cdfs[ty1][tx0][b] + wx * (cdfs[ty1][tx1][b] - cdfs[ty1][tx0][b])) * wy
            img[idx] = (v * (1f - strength) + eq * strength).coerceIn(0f, 1f)
        }
    }
}

private fun morph1dPass(src: FloatArray, size: Int, r: Int, isDilate: Boolean): FloatArray {
    if (r <= 0) return src.copyOf()
    val tmp = FloatArray(size * size)
    val out = FloatArray(size * size)
    for (y in 0 until size) {
        val row = y * size
        for (x in 0 until size) {
            var best = src[row + x]
            for (d in -r..r) {
                val v = src[row + (x + d).coerceIn(0, size - 1)]
                best = if (isDilate) max(best, v) else min(best, v)
            }
            tmp[row + x] = best
        }
    }
    for (y in 0 until size) {
        val row = y * size
        for (x in 0 until size) {
            var best = tmp[row + x]
            for (d in -r..r) {
                val v = tmp[(y + d).coerceIn(0, size - 1) * size + x]
                best = if (isDilate) max(best, v) else min(best, v)
            }
            out[row + x] = best
        }
    }
    return out
}

private fun computeScharrEdges(img: FloatArray, mask: ByteArray, size: Int): FloatArray {
    val edges = FloatArray(size * size)
    if (size < 3) return edges
    for (y in 1 until size - 1) {
        val row = y * size
        for (x in 1 until size - 1) {
            val i = row + x
            if (mask[i].toInt() == 0) continue
            val gx = (3f * img[i - size + 1] + 10f * img[i + 1] + 3f * img[i + size + 1]) -
                (3f * img[i - size - 1] + 10f * img[i - 1] + 3f * img[i + size - 1])
            val gy = (3f * img[i + size - 1] + 10f * img[i + size] + 3f * img[i + size + 1]) -
                (3f * img[i - size - 1] + 10f * img[i - size] + 3f * img[i - size + 1])
            edges[i] = (sqrt(gx * gx + gy * gy) * (1f / 16f)).coerceIn(0f, 1f)
        }
    }
    return edges
}

private fun remEuclid(a: Float, b: Float): Float {
    val r = a % b
    return if (r < 0f) r + b else r
}

fun applyImageEffects(
    img: FloatArray,
    alphaMap: FloatArray,
    mask: ByteArray,
    size: Int,
    s: RenderSettings,
    highQuality: Boolean
) {
    val fx = s.effects
    val scale = max(0.5f, size / 720f)

    if (fx.medianDenoise) applyMedian3x3(img, mask, size)
    if (fx.bilateralSmooth > 0.01f && highQuality) applyBilateralSmooth(img, mask, size, fx.bilateralSmooth.coerceIn(0f, 1f), scale)
    if (fx.gaussianBlur > 0.05f) {
        val blurred = gaussianBlurFast(img, size, fx.gaussianBlur * scale)
        for (i in img.indices) if (mask[i].toInt() != 0) img[i] = blurred[i]
    }

    if (fx.autoLevels) applyAutoLevels(img, mask)
    if (fx.claheStrength > 0.01f && highQuality) applyClahe(img, mask, size, fx.claheStrength.coerceIn(0f, 1f))
    if (abs(fx.clarityAmount) > 0.01f) {
        val blurWide = gaussianBlurFast(img, size, 12f * scale)
        val amt = fx.clarityAmount
        for (i in img.indices) {
            if (mask[i].toInt() != 0) {
                val v = img[i]
                val midW = 1f - (2f * v - 1f) * (2f * v - 1f)
                img[i] = (v + (v - blurWide[i]) * amt * (0.35f + 0.65f * midW)).coerceIn(0f, 1f)
            }
        }
    }
    if (fx.unsharpAmount > 0.01f) {
        val blurTight = gaussianBlurFast(img, size, 1.6f * scale)
        val amt = fx.unsharpAmount
        for (i in img.indices) {
            if (mask[i].toInt() != 0) img[i] = (img[i] + (img[i] - blurTight[i]) * amt).coerceIn(0f, 1f)
        }
    }
    if (fx.sCurveStrength > 0.01f) {
        val k = fx.sCurveStrength.coerceIn(0f, 1f)
        for (i in img.indices) {
            if (mask[i].toInt() != 0) {
                val x = img[i].coerceIn(0f, 1f)
                img[i] = x * (1f - k) + (x * x * (3f - 2f * x)) * k
            }
        }
    }

    val brightness = s.brightness / 100f
    val cBase = (100f + s.contrast) / 100f
    val contrast = cBase * cBase
    val invGamma = 1f / s.gamma.coerceIn(0.2f, 4f)
    for (i in img.indices) {
        if (mask[i].toInt() == 0) { img[i] = 0f; continue }
        var lum = ((img[i] - 0.5f) * contrast + 0.5f + brightness).coerceIn(0f, 1f).pow(invGamma)
        if (s.invert) lum = 1f - lum
        img[i] = lum
    }

    if (fx.morphologyDelta != 0) {
        val r = (abs(fx.morphologyDelta) * scale).roundToInt().coerceIn(1, 4)
        val res = morph1dPass(img, size, r, fx.morphologyDelta > 0)
        for (i in img.indices) if (mask[i].toInt() != 0) img[i] = res[i]
    }
    if (fx.posterizeLevels >= 2) {
        val steps = (min(fx.posterizeLevels, 8) - 1).toFloat()
        for (i in img.indices) if (mask[i].toInt() != 0) img[i] = ((img[i] * steps).roundToInt() / steps).coerceIn(0f, 1f)
    }
    if (fx.solarizeThreshold > 0.05f) {
        val thr = fx.solarizeThreshold.coerceIn(0.05f, 0.95f)
        for (i in img.indices) {
            if (mask[i].toInt() != 0 && img[i] > thr) {
                img[i] = (1f - (img[i] - thr) / max(0.05f, 1f - thr)).coerceIn(0f, 1f)
            }
        }
    }
    if (fx.embossStrength > 0.01f && size >= 3) {
        val src = img.copyOf()
        val k = fx.embossStrength.coerceIn(0f, 1f)
        for (y in 1 until size - 1) {
            val row = y * size
            for (x in 1 until size - 1) {
                val i = row + x
                if (mask[i].toInt() == 0) continue
                val diff = (src[i + size + 1] - src[i - size - 1]) + 0.5f * (src[i + 1] - src[i - 1]) + 0.5f * (src[i + size] - src[i - size])
                img[i] = img[i] * (1f - k) + (0.5f + diff * 1.4f).coerceIn(0f, 1f) * k
            }
        }
    }
    if (fx.engravingStrength > 0.01f) {
        val k = fx.engravingStrength.coerceIn(0f, 1f)
        val period = max(3f, 6f * scale)
        for (y in 0 until size) {
            val row = y * size
            val fy = y.toFloat()
            for (x in 0 until size) {
                val i = row + x
                if (mask[i].toInt() == 0) continue
                val fxC = x.toFloat()
                val lum = img[i]
                var hatch = 1f
                if (lum < 0.78f && remEuclid((fxC + fy) / period, 1f) < 0.28f) hatch = 0f
                if (lum < 0.52f && remEuclid((fxC - fy) / period, 1f) < 0.28f) hatch = 0f
                if (lum < 0.28f && remEuclid(fy / period, 1f) < 0.32f) hatch = 0f
                img[i] = img[i] * (1f - k) + hatch * k
            }
        }
    }
    if (fx.concentricHalftone > 0.01f) {
        val k = fx.concentricHalftone.coerceIn(0f, 1f)
        val half = size * 0.5f
        val ringPeriod = max(3f, 5.5f * scale)
        for (y in 0 until size) {
            val dy = y - half
            val row = y * size
            for (x in 0 until size) {
                val i = row + x
                if (mask[i].toInt() == 0) continue
                val dx = x - half
                val r = sqrt(dx * dx + dy * dy)
                val dist = abs(remEuclid(r / ringPeriod, 1f) - 0.5f) * 2f
                img[i] = img[i] * (1f - k) + (if (img[i] > dist) 1f else 0f) * k
            }
        }
    }
    if (fx.popArtDots > 0.01f) {
        val k = fx.popArtDots.coerceIn(0f, 1f)
        val cell = max(4f, 7.5f * scale)
        val c45 = 0.70710677f
        for (y in 0 until size) {
            val row = y * size
            val fy = y.toFloat()
            for (x in 0 until size) {
                val i = row + x
                if (mask[i].toInt() == 0) continue
                val fxC = x.toFloat()
                val u = remEuclid((fxC * c45 - fy * c45) / cell, 1f) - 0.5f
                val v = remEuclid((fxC * c45 + fy * c45) / cell, 1f) - 0.5f
                val dNorm = (sqrt(u * u + v * v) * 1.45f).coerceIn(0f, 1f)
                img[i] = img[i] * (1f - k) + (if (img[i] > dNorm) 1f else 0f) * k
            }
        }
    }
    if (abs(fx.ringVignette) > 0.01f) {
        val half = size * 0.5f
        val rInN = (s.innerRadiusMm / s.outerRadiusMm).toFloat()
        val span = max(0.05f, 1f - rInN)
        val vig = fx.ringVignette.coerceIn(-1f, 1f)
        for (y in 0 until size) {
            val ny = (y - half) / half
            val row = y * size
            for (x in 0 until size) {
                val i = row + x
                if (mask[i].toInt() == 0) continue
                val nx = (x - half) / half
                val u = ((sqrt(nx * nx + ny * ny) - rInN) / span).coerceIn(0f, 1f)
                val ed = (abs(u - 0.5f) * 2f).let { it * it }
                if (vig > 0f) img[i] *= (1f - vig * ed).coerceIn(0f, 1f)
                else img[i] = (img[i] + (-vig) * ed * (1f - img[i])).coerceIn(0f, 1f)
            }
        }
    }

    var glowSource: FloatArray? = null
    if (fx.detailOutlineStrength > 0.01f || fx.edgeGlowStrength > 0.01f) {
        val edges = computeScharrEdges(img, mask, size)
        val thr = fx.detailOutlineThreshold.coerceIn(0.02f, 0.50f)
        val cleanEdges = FloatArray(size * size)
        val invDen = 1f / max(0.1f, 1f - thr)
        for (i in edges.indices) {
            if (mask[i].toInt() != 0 && edges[i] > thr) {
                cleanEdges[i] = ((edges[i] - thr) * invDen).pow(0.65f).coerceIn(0f, 1f)
            }
        }
        if (fx.detailOutlineStrength > 0.01f) {
            val st = fx.detailOutlineStrength.coerceIn(0f, 1.5f)
            if (fx.detailOutlineOnly) {
                for (i in img.indices) if (mask[i].toInt() != 0) img[i] = (cleanEdges[i] * st).coerceIn(0f, 1f)
            } else {
                for (i in img.indices) if (mask[i].toInt() != 0) img[i] = (img[i] * (1f - min(1f, cleanEdges[i] * st))).coerceIn(0f, 1f)
            }
        }
        if (fx.edgeGlowStrength > 0.01f) glowSource = cleanEdges
    }
    if (fx.dogInkStrength > 0.01f) {
        val g1 = gaussianBlurFast(img, size, 1.0f * scale)
        val g2 = gaussianBlurFast(img, size, 2.4f * scale)
        val k = fx.dogInkStrength.coerceIn(0f, 1f)
        for (i in img.indices) {
            if (mask[i].toInt() == 0) continue
            val diff = g1[i] - g2[i]
            val ink = if (diff < -0.012f) (1.0 + tanh(diff * 28.0)).toFloat().coerceIn(0f, 1f) else 1f
            img[i] = (img[i] * (1f - k) + ink * k).coerceIn(0f, 1f)
        }
    }
    if (fx.edgeGlowStrength > 0.01f && glowSource != null) {
        val halo = gaussianBlurFast(glowSource, size, 4.5f * scale)
        val gAmt = fx.edgeGlowStrength.coerceIn(0f, 1f)
        for (i in img.indices) if (mask[i].toInt() != 0) img[i] = (img[i] + halo[i] * gAmt * 1.35f).coerceIn(0f, 1f)
    }
    if (fx.silhouetteOutlinePx > 0.2f) {
        val fg = FloatArray(size * size)
        var opaqueCnt = 0; var emptyCnt = 0
        for (i in alphaMap.indices) {
            if (mask[i].toInt() != 0) {
                if (alphaMap[i] >= 0.5f) opaqueCnt++ else emptyCnt++
            }
        }
        val hasTrans = opaqueCnt > 16 && emptyCnt > 16
        for (i in fg.indices) {
            if (mask[i].toInt() != 0 && (if (hasTrans) alphaMap[i] >= 0.35f else img[i] > 0.12f)) fg[i] = 1f
        }
        val rPx = (fx.silhouetteOutlinePx * scale).roundToInt().coerceIn(1, 24)
        val dilated = morph1dPass(fg, size, rPx, true)
        val outVal = if (fx.silhouetteOutlineLight) 1f else 0f
        for (i in img.indices) {
            if (mask[i].toInt() != 0 && dilated[i] > 0.5f && fg[i] < 0.5f) img[i] = outVal
        }
    }
    if (abs(fx.dotGainComp) > 0.005f) {
        val exp = (1f + fx.dotGainComp * 1.4f).coerceIn(0.45f, 1.85f)
        for (i in img.indices) if (mask[i].toInt() != 0) img[i] = img[i].coerceIn(0f, 1f).pow(exp)
    }
}

private fun quantizeVal(v: Float, step: Float): Byte =
    ((v.coerceIn(0f, 255f) / step).roundToInt() * step).coerceIn(0f, 255f).toInt().toByte()

private fun blueNoiseThreshold(x: Int, y: Int): Float {
    val a = 0.06711056f * x + 0.00583715f * y
    val b = 52.9829189f * (a - floor(a))
    return b - floor(b)
}

private fun quantizeAndDither(gray: FloatArray, mask: ByteArray, size: Int, mode: DitheringMode, levels: Int): ByteArray {
    val out = ByteArray(size * size)
    val step = 255f / (levels - 1).toFloat()
    when (mode) {
        DitheringMode.Threshold -> {
            for (i in out.indices) if (mask[i].toInt() != 0) out[i] = quantizeVal(gray[i], step)
            return out
        }
        DitheringMode.Bayer4x4 -> {
            for (y in 0 until size) for (x in 0 until size) {
                val i = y * size + x
                if (mask[i].toInt() != 0) out[i] = quantizeVal(gray[i] + ((BAYER_4X4[y and 3][x and 3] + 0.5f) / 16f - 0.5f) * step, step)
            }
            return out
        }
        DitheringMode.Bayer8x8 -> {
            for (y in 0 until size) for (x in 0 until size) {
                val i = y * size + x
                if (mask[i].toInt() != 0) out[i] = quantizeVal(gray[i] + ((BAYER_8X8[y and 7][x and 7] + 0.5f) / 64f - 0.5f) * step, step)
            }
            return out
        }
        DitheringMode.BlueNoise -> {
            for (y in 0 until size) for (x in 0 until size) {
                val i = y * size + x
                if (mask[i].toInt() != 0) out[i] = quantizeVal(gray[i] + (blueNoiseThreshold(x, y) - 0.5f) * step, step)
            }
            return out
        }
        else -> {}
    }

    val buf = gray.copyOf()
    fun add(x: Int, y: Int, d: Float) {
        if (x in 0 until size && y in 0 until size) {
            val idx = y * size + x
            if (mask[idx].toInt() != 0) buf[idx] += d
        }
    }

    for (y in 0 until size) {
        val rev = (y and 1) == 1
        val dx = if (rev) -1 else 1
        var x = if (rev) size - 1 else 0
        val end = if (rev) -1 else size
        while (x != end) {
            val idx = y * size + x
            if (mask[idx].toInt() != 0) {
                val old = buf[idx].coerceIn(0f, 255f)
                val q = quantizeVal(old, step)
                out[idx] = q
                val err = old - (q.toInt() and 0xFF).toFloat()
                when (mode) {
                    DitheringMode.Atkinson -> {
                        val e = err * (1f / 8f)
                        add(x + dx, y, e); add(x + 2 * dx, y, e)
                        add(x - dx, y + 1, e); add(x, y + 1, e); add(x + dx, y + 1, e)
                        add(x, y + 2, e)
                    }
                    DitheringMode.Stucki -> {
                        val e = err * (1f / 42f)
                        add(x + dx, y, e * 8f); add(x + 2 * dx, y, e * 4f)
                        add(x - 2 * dx, y + 1, e * 2f); add(x - dx, y + 1, e * 4f); add(x, y + 1, e * 8f); add(x + dx, y + 1, e * 4f); add(x + 2 * dx, y + 1, e * 2f)
                        add(x - 2 * dx, y + 2, e); add(x - dx, y + 2, e * 2f); add(x, y + 2, e * 4f); add(x + dx, y + 2, e * 2f); add(x + 2 * dx, y + 2, e)
                    }
                    DitheringMode.JarvisJudiceNinke -> {
                        val e = err * (1f / 48f)
                        add(x + dx, y, e * 7f); add(x + 2 * dx, y, e * 5f)
                        add(x - 2 * dx, y + 1, e * 3f); add(x - dx, y + 1, e * 5f); add(x, y + 1, e * 7f); add(x + dx, y + 1, e * 5f); add(x + 2 * dx, y + 1, e * 3f)
                        add(x - 2 * dx, y + 2, e); add(x - dx, y + 2, e * 3f); add(x, y + 2, e * 5f); add(x + dx, y + 2, e * 3f); add(x + 2 * dx, y + 2, e)
                    }
                    DitheringMode.Sierra -> {
                        val e = err * (1f / 32f)
                        add(x + dx, y, e * 5f); add(x + 2 * dx, y, e * 3f)
                        add(x - 2 * dx, y + 1, e * 2f); add(x - dx, y + 1, e * 4f); add(x, y + 1, e * 5f); add(x + dx, y + 1, e * 4f); add(x + 2 * dx, y + 1, e * 2f)
                        add(x - dx, y + 2, e * 2f); add(x, y + 2, e * 3f); add(x + dx, y + 2, e * 2f)
                    }
                    DitheringMode.Burkes -> {
                        val e = err * (1f / 32f)
                        add(x + dx, y, e * 8f); add(x + 2 * dx, y, e * 4f)
                        add(x - 2 * dx, y + 1, e * 2f); add(x - dx, y + 1, e * 4f); add(x, y + 1, e * 8f); add(x + dx, y + 1, e * 4f); add(x + 2 * dx, y + 1, e * 2f)
                    }
                    else -> {
                        add(x + dx, y, err * (7f / 16f))
                        add(x - dx, y + 1, err * (3f / 16f))
                        add(x, y + 1, err * (5f / 16f))
                        add(x + dx, y + 1, err * (1f / 16f))
                    }
                }
            }
            x += dx
        }
    }
    return out
}

fun buildToneGrid(layers: List<ImageLayer>, gridSize: Int, mediaType: DiscMediaType, s: RenderSettings, highQuality: Boolean = true): ByteArray {
    if (s.calibrationMode) return buildCalibrationPattern(gridSize, s)
    val (gray, alpha, mask) = compositeLayersGrayscale(layers, gridSize, s, highQuality)
    applyImageEffects(gray, alpha, mask, gridSize, s, highQuality)
    if (!highQuality) {
        return ByteArray(gray.size) { i -> (gray[i].coerceIn(0f, 1f) * 255f).roundToInt().toByte() }
    }
    for (i in gray.indices) gray[i] = gray[i].coerceIn(0f, 1f) * 255f
    val levels = if (mediaType == DiscMediaType.CdR && s.cdFourLevel) 4 else 2
    return quantizeAndDither(gray, mask, gridSize, s.dithering, levels)
}
