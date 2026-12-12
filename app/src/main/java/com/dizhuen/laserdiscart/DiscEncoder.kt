package com.dizhuen.laserdiscart

import java.io.OutputStream
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

class DvdScrambler {
    private val keystreams = Array(16) { ByteArray(DVD_BYTES_PER_SECTOR) }

    init {
        val presets = intArrayOf(
            0x0001, 0x5500, 0x0002, 0x2A00, 0x0004, 0x5400, 0x0008, 0x2800,
            0x0010, 0x5000, 0x0020, 0x2001, 0x0040, 0x4002, 0x0080, 0x0005
        )
        for (p in presets.indices) {
            var reg = presets[p]
            val ks = keystreams[p]
            for (k in 0 until DVD_BYTES_PER_SECTOR) {
                ks[k] = (reg and 0xFF).toByte()
                for (b in 0 until 8) {
                    val fb = ((reg ushr 14) xor (reg ushr 10)) and 1
                    reg = ((reg shl 1) and 0x7FFF) or fb
                }
            }
        }
    }

    fun keystreamForLba(lba: Int): ByteArray = keystreams[(lba ushr 4) and 0x0F]
}

fun buildMinimalIso9660Header(volumeLabel: String, totalSectors: Int): ByteArray {
    val buf = ByteArray(ISO9660_HEADER_SECTORS * DVD_BYTES_PER_SECTOR)
    val cleaned = volumeLabel.uppercase().map { c ->
        if (c in 'A'..'Z' || c in '0'..'9' || c == '_') c else '_'
    }.joinToString("").take(32).ifEmpty { "LASER_DISC_ART" }

    fun fillAscii(off: Int, len: Int, text: String) {
        for (i in 0 until len) buf[off + i] = ' '.code.toByte()
        val bytes = text.toByteArray(Charsets.US_ASCII)
        val n = minOf(bytes.size, len)
        System.arraycopy(bytes, 0, buf, off, n)
    }

    fun wb16(o: Int, v: Int) {
        buf[o] = (v and 0xFF).toByte()
        buf[o + 1] = ((v ushr 8) and 0xFF).toByte()
        buf[o + 2] = ((v ushr 8) and 0xFF).toByte()
        buf[o + 3] = (v and 0xFF).toByte()
    }

    fun wb32(o: Int, v: Int) {
        buf[o] = (v and 0xFF).toByte()
        buf[o + 1] = ((v ushr 8) and 0xFF).toByte()
        buf[o + 2] = ((v ushr 16) and 0xFF).toByte()
        buf[o + 3] = ((v ushr 24) and 0xFF).toByte()
        buf[o + 4] = ((v ushr 24) and 0xFF).toByte()
        buf[o + 5] = ((v ushr 16) and 0xFF).toByte()
        buf[o + 6] = ((v ushr 8) and 0xFF).toByte()
        buf[o + 7] = (v and 0xFF).toByte()
    }

    val pvd = 16 * 2048
    buf[pvd] = 0x01
    "CD001".toByteArray(Charsets.US_ASCII).copyInto(buf, pvd + 1)
    buf[pvd + 6] = 0x01
    fillAscii(pvd + 8, 32, "LASERDISCART")
    fillAscii(pvd + 40, 32, cleaned)
    wb32(pvd + 80, totalSectors)
    wb16(pvd + 120, 1)
    wb16(pvd + 124, 1)
    wb16(pvd + 128, 2048)
    wb32(pvd + 132, 10)
    buf[pvd + 140] = 18
    buf[pvd + 151] = 19
    val root = pvd + 156
    buf[root] = 34
    wb32(root + 2, 20)
    wb32(root + 10, 2048)
    byteArrayOf(126, 12, 12, 0, 0, 0, 0).copyInto(buf, root + 18)
    buf[root + 25] = 0x02
    wb16(root + 28, 1)
    buf[root + 32] = 1
    fillAscii(pvd + 190, 128, cleaned)
    fillAscii(pvd + 318, 128, "LASERDISCART ANDROID ENGINE")
    fillAscii(pvd + 446, 128, "PLDS DU-8A5LH / IMGBURN")
    fillAscii(pvd + 574, 128, "LASERDISCART 4.1")
    "2026121200000000".toByteArray(Charsets.US_ASCII).copyInto(buf, pvd + 813)
    "2026121200000000".toByteArray(Charsets.US_ASCII).copyInto(buf, pvd + 830)
    buf[pvd + 881] = 0x01

    val term = 17 * 2048
    buf[term] = 0xFF.toByte()
    "CD001".toByteArray(Charsets.US_ASCII).copyInto(buf, term + 1)
    buf[term + 6] = 0x01

    val lp = 18 * 2048
    buf[lp] = 1; buf[lp + 2] = 20; buf[lp + 6] = 1
    val mp = 19 * 2048
    buf[mp] = 1; buf[mp + 5] = 20; buf[mp + 7] = 1

    val rd = 20 * 2048
    for ((idx, id) in listOf(0 to 0x00, 34 to 0x01)) {
        val o = rd + idx
        buf[o] = 34
        wb32(o + 2, 20)
        wb32(o + 10, 2048)
        byteArrayOf(126, 12, 12, 0, 0, 0, 0).copyInto(buf, o + 18)
        buf[o + 25] = 0x02
        wb16(o + 28, 1)
        buf[o + 32] = 1
        buf[o + 33] = id.toByte()
    }
    return buf
}

class CdCircPreCompensator {
    private val preDelays = intArrayOf(
        107, 102, 99, 94,
        45, 40, 37, 32,
        91, 86, 83, 78,
        29, 24, 21, 16,
        75, 70, 67, 62,
        13, 8, 5, 0
    )
    private val rings = Array(24) { ByteArray(128) { 0xAA.toByte() } }
    private var head = 0

    fun processFrame(desired: ByteArray, desiredOff: Int, out: ByteArray, outOff: Int) {
        for (lane in 0 until 24) {
            val d = preDelays[lane]
            if (d == 0) {
                out[outOff + lane] = desired[desiredOff + lane]
            } else {
                rings[lane][(head + d) and 127] = desired[desiredOff + lane]
                out[outOff + lane] = rings[lane][head]
            }
        }
        head = (head + 1) and 127
    }
}

data class SplitPlan(
    val formatTag: String,
    val baseFileName: String,
    val sectorSize: Int,
    val totalSectors: Int,
    val sectorsPerPart: Int,
    val totalParts: Int
) {
    fun partSectorRange(partIndex1Based: Int): IntRange {
        val start = (partIndex1Based - 1) * sectorsPerPart
        val endExcl = minOf(totalSectors, start + sectorsPerPart)
        return start until endExcl
    }

    fun partFileName(partIndex1Based: Int): String =
        if (totalParts == 1) baseFileName else "$baseFileName.part${partIndex1Based.toString().padStart(3, '0')}"
}

fun computeSplitPlan(mediaType: DiscMediaType, settings: RenderSettings, chunkOption: SplitChunkOption): SplitPlan {
    val isDvd = mediaType.isDvd()
    val sectorSize = if (isDvd) DVD_BYTES_PER_SECTOR else CD_BYTES_PER_SECTOR
    val maxSectors = minOf(settings.usableSectors, settings.totalSectors)
    val cov = settings.coveragePercent.coerceIn(10f, 100f).toDouble() / 100.0
    val targetSectors = if (isDvd) {
        (((maxSectors * cov).toInt() / 16) * 16).coerceAtLeast(64)
    } else {
        (maxSectors * cov).toInt().coerceAtLeast(150)
    }
    val sectorsPerPart = if (chunkOption == SplitChunkOption.Whole) {
        targetSectors
    } else {
        val raw = (chunkOption.bytes / sectorSize.toLong()).toInt().coerceAtLeast(64)
        if (isDvd) ((raw / 16) * 16).coerceAtLeast(64) else raw
    }
    val totalParts = (targetSectors + sectorsPerPart - 1) / sectorsPerPart
    val baseName = when {
        settings.calibrationMode && isDvd -> "calibration_dvd.iso"
        settings.calibrationMode && !isDvd -> "calibration_cd.bin"
        isDvd -> "laser_art_dvd.iso"
        else -> "laser_art_cd.bin"
    }
    return SplitPlan(
        formatTag = if (isDvd) "dvd_iso" else "cd_bin",
        baseFileName = baseName,
        sectorSize = sectorSize,
        totalSectors = targetSectors,
        sectorsPerPart = sectorsPerPart,
        totalParts = totalParts
    )
}

fun generatePartToStream(
    partIndex1Based: Int,
    plan: SplitPlan,
    toneGrid: ByteArray,
    gridSize: Int,
    mediaType: DiscMediaType,
    settings: RenderSettings,
    outputStream: OutputStream,
    progressNum: AtomicLong,
    progressDen: AtomicLong,
    cancelFlag: AtomicBoolean
): String {
    val range = plan.partSectorRange(partIndex1Based)
    val startLba = range.first
    val endLbaExcl = range.last + 1
    val partSectors = endLbaExcl - startLba
    progressDen.set(partSectors.toLong().coerceAtLeast(1L))
    progressNum.set(0L)

    val digest = MessageDigest.getInstance("SHA-256")
    val geometry = SpiralGeometry(mediaType, settings)
    val halfGrid = gridSize.toDouble() * 0.5
    val invOuterR = halfGrid / geometry.rOut
    val polar = DoubleArray(2)

    if (mediaType.isDvd()) {
        val scrambler = DvdScrambler()
        val bitOffsets = buildDvdPayloadBitOffsets()
        val sectorLengthMm = DVD_CHANNEL_BITS_PER_SECTOR.toDouble() * (settings.channelBitLengthNm * 1e-6)
        val isoHeader = if (settings.includeIso9660 && startLba < ISO9660_HEADER_SECTORS) {
            buildMinimalIso9660Header(settings.volumeLabel, plan.totalSectors)
        } else null
        val dsvMode = settings.dvdDsvMode
        val sub = 8
        val subLen = sectorLengthMm / sub.toDouble()
        val segR = DoubleArray(sub + 1)
        val segTh = DoubleArray(sub + 1)
        val sectorBuf = ByteArray(DVD_BYTES_PER_SECTOR)
        val chunkBuf = ByteArray(256 * DVD_BYTES_PER_SECTOR)
        var chunkPos = 0

        fun flushChunk() {
            if (chunkPos > 0) {
                digest.update(chunkBuf, 0, chunkPos)
                outputStream.write(chunkBuf, 0, chunkPos)
                chunkPos = 0
            }
        }

        for (lba in startLba until endLbaExcl) {
            if (((lba - startLba) and 63) == 0) {
                if (cancelFlag.get()) throw RuntimeException("Генерация отменена пользователем.")
                progressNum.set((lba - startLba).toLong())
            }
            if (isoHeader != null && lba < ISO9660_HEADER_SECTORS) {
                System.arraycopy(isoHeader, lba * DVD_BYTES_PER_SECTOR, sectorBuf, 0, DVD_BYTES_PER_SECTOR)
            } else {
                val ks = scrambler.keystreamForLba(lba)
                val sectorStartMm = lba.toDouble() * sectorLengthMm
                for (s in 0..sub) {
                    geometry.arcLengthToPolar(sectorStartMm + s.toDouble() * subLen, polar)
                    segR[s] = polar[0]
                    segTh[s] = polar[1]
                }
                for (k in 0 until DVD_BYTES_PER_SECTOR) {
                    val segPos = (bitOffsets[k].toDouble() / DVD_CHANNEL_BITS_PER_SECTOR.toDouble()) * sub.toDouble()
                    val idx = segPos.toInt().coerceAtMost(sub - 1)
                    val t = segPos - idx.toDouble()
                    val r = segR[idx] + t * (segR[idx + 1] - segR[idx])
                    val th = segTh[idx] + t * (segTh[idx + 1] - segTh[idx])
                    val px = (halfGrid + r * cos(th) * invOuterR).roundToInt()
                    val py = (halfGrid + r * sin(th) * invOuterR).roundToInt()
                    val tone = if (px in 0 until gridSize && py in 0 until gridSize) {
                        toneGrid[py * gridSize + px].toInt() and 0xFF
                    } else 0
                    val isBright = tone >= 128
                    val q = when (dsvMode) {
                        DvdDsvMode.Off -> if (isBright) DVD_CLUSTERED_BYTE else DVD_DISPERSED_BYTE
                        DvdDsvMode.WriteSafeL1 -> {
                            if ((k and 3) == 0) {
                                val ti = (lba + (k ushr 2)) and 3
                                if (isBright) DVD_WRITESAFE_BRIGHT[ti] else DVD_WRITESAFE_DARK_L1[ti]
                            } else if (isBright) DVD_CLUSTERED_BYTE else DVD_DISPERSED_BYTE
                        }
                        DvdDsvMode.WriteSafeL2 -> {
                            if (isBright) {
                                if ((k and 3) == 0) DVD_WRITESAFE_BRIGHT[(lba + (k ushr 2)) and 3]
                                else DVD_CLUSTERED_BYTE
                            } else if ((k and 1) == 0) {
                                DVD_WRITESAFE_DARK_L2[(lba + (k ushr 1)) and 3]
                            } else DVD_DISPERSED_BYTE
                        }
                    }
                    sectorBuf[k] = (q xor (ks[k].toInt() and 0xFF)).toByte()
                }
            }
            System.arraycopy(sectorBuf, 0, chunkBuf, chunkPos, DVD_BYTES_PER_SECTOR)
            chunkPos += DVD_BYTES_PER_SECTOR
            if (chunkPos == chunkBuf.size) flushChunk()
        }
        flushChunk()
    } else {
        val two = byteArrayOf(0xAA.toByte(), 0x0D)
        val four = byteArrayOf(0xAA.toByte(), 0x63, 0x10, 0x0D)
        val sectorLengthMm = settings.linearVelocityMmS / CD_SECTORS_PER_SECOND
        val circ = if (settings.useCircPrecomp) CdCircPreCompensator() else null
        val sectorRaw = ByteArray(CD_BYTES_PER_SECTOR)
        val sectorOut = ByteArray(CD_BYTES_PER_SECTOR)
        val warmupStart = if (circ != null) (startLba - 2).coerceAtLeast(0) else startLba
        val p0 = DoubleArray(2)
        val p1 = DoubleArray(2)

        for (lba in warmupStart until endLbaExcl) {
            if (lba >= startLba && ((lba - startLba) and 63) == 0) {
                if (cancelFlag.get()) throw RuntimeException("Генерация отменена пользователем.")
                progressNum.set((lba - startLba).toLong())
            }
            val startMm = lba.toDouble() * sectorLengthMm
            geometry.arcLengthToPolar(startMm, p0)
            geometry.arcLengthToPolar(startMm + sectorLengthMm, p1)
            for (k in 0 until CD_BYTES_PER_SECTOR) {
                val frac = (k.toDouble() + 0.5) / CD_BYTES_PER_SECTOR.toDouble()
                val r = p0[0] + frac * (p1[0] - p0[0])
                val th = p0[1] + frac * (p1[1] - p0[1])
                val px = (halfGrid + r * cos(th) * invOuterR).roundToInt()
                val py = (halfGrid + r * sin(th) * invOuterR).roundToInt()
                val tone = if (px in 0 until gridSize && py in 0 until gridSize) {
                    toneGrid[py * gridSize + px].toInt() and 0xFF
                } else 0
                sectorRaw[k] = if (settings.cdFourLevel) {
                    four[((tone * 3) / 255).coerceIn(0, 3)]
                } else {
                    two[if (tone >= 128) 1 else 0]
                }
            }
            val emit = if (circ != null) {
                var off = 0
                while (off < CD_BYTES_PER_SECTOR) {
                    circ.processFrame(sectorRaw, off, sectorOut, off)
                    off += 24
                }
                sectorOut
            } else sectorRaw

            if (lba >= startLba) {
                digest.update(emit, 0, CD_BYTES_PER_SECTOR)
                outputStream.write(emit, 0, CD_BYTES_PER_SECTOR)
            }
        }
    }

    outputStream.flush()
    progressNum.set(partSectors.toLong())
    return digest.digest().joinToString("") { "%02x".format(it) }
}

fun buildJoinManifestText(plan: SplitPlan, partSha256Map: Map<Int, String>): String {
    val sb = StringBuilder()
    sb.append("format=").append(plan.formatTag).append('\n')
    sb.append("base_name=").append(plan.baseFileName).append('\n')
    sb.append("total_parts=").append(plan.totalParts).append('\n')
    sb.append("total_sectors=").append(plan.totalSectors).append('\n')
    for (i in 1..plan.totalParts) {
        sb.append("part_").append(i).append("_file=").append(plan.partFileName(i)).append('\n')
        partSha256Map[i]?.let { sha ->
            sb.append("part_").append(i).append("_sha256=").append(sha).append('\n')
        }
    }
    return sb.toString()
}
