package com.dizhuen.laserdiscart
const val DVD_CHANNEL_BITS_PER_SECTOR = 38_688
const val DVD_BYTES_PER_SECTOR = 2048
const val CD_BYTES_PER_SECTOR = 2352
const val CD_SECTORS_PER_SECOND = 75.0
const val DVD_CLUSTERED_BYTE: Int = 0x92
const val DVD_DISPERSED_BYTE: Int = 0xA5
val DVD_WRITESAFE_BRIGHT = intArrayOf(0x90, 0x94, 0x98, 0x9D)
val DVD_WRITESAFE_DARK_L1 = intArrayOf(0x3B, 0x3C, 0x63, 0x64)
val DVD_WRITESAFE_DARK_L2 = intArrayOf(0x58, 0x5D, 0xB0, 0xB7)
const val ISO9660_HEADER_SECTORS = 32
enum class DvdDsvMode(val label: String) {
    WriteSafeL1("WriteSafe 1 (баланс DVD+RW)"),
    Off("Выкл. (макс. контраст 0x92/0xA5)"),
    WriteSafeL2("WriteSafe 2 (макс. читаемость)")
}
enum class DiscMediaType {
    DvdMinusR, DvdPlusR, CdR;
    fun isDvd(): Boolean = this != CdR
}
enum class DitheringMode(val label: String) {
    Atkinson("Atkinson (макс. чёткость DVD+RW)"),
    Stucki("Stucki (плавные фотополутона)"),
    JarvisJudiceNinke("Jarvis-Judice-Ninke (фотоградиенты)"),
    FloydSteinberg("Floyd-Steinberg (классический)"),
    Sierra("Sierra (баланс резкости)"),
    Burkes("Burkes (низкий шум)"),
    BlueNoise("Blue Noise (синий шум без решётки)"),
    Bayer8x8("Bayer 8×8 (64 градации)"),
    Bayer4x4("Bayer 4×4 (регулярный растр)"),
    Threshold("Бинарный порог (логотипы/контуры)")
}
enum class PreviewMode { RealisticSurface, BinaryMask }
enum class SplitChunkOption(val label: String, val bytes: Long) {
    Mb256("256 МБ", 256L * 1024L * 1024L),
    Mb512("512 МБ", 512L * 1024L * 1024L),
    Gb1("1 ГБ", 1024L * 1024L * 1024L),
    Gb2("2 ГБ", 2048L * 1024L * 1024L),
    Whole("Целиком (1 файл)", Long.MAX_VALUE)
}
data class ImageEffects(
    val autoLevels: Boolean = false,
    val claheStrength: Float = 0f,
    val unsharpAmount: Float = 0f,
    val clarityAmount: Float = 0f,
    val dotGainComp: Float = 0f,
    val sCurveStrength: Float = 0f,
    val silhouetteOutlinePx: Float = 0f,
    val silhouetteOutlineLight: Boolean = true,
    val detailOutlineStrength: Float = 0f,
    val detailOutlineThreshold: Float = 0.14f,
    val detailOutlineOnly: Boolean = false,
    val dogInkStrength: Float = 0f,
    val edgeGlowStrength: Float = 0f,
    val bilateralSmooth: Float = 0f,
    val gaussianBlur: Float = 0f,
    val medianDenoise: Boolean = false,
    val posterizeLevels: Int = 0,
    val embossStrength: Float = 0f,
    val engravingStrength: Float = 0f,
    val concentricHalftone: Float = 0f,
    val popArtDots: Float = 0f,
    val solarizeThreshold: Float = 0f,
    val ringVignette: Float = 0f,
    val morphologyDelta: Int = 0
) {
    companion object {
        fun presetDvdPhotoMaster() = ImageEffects(autoLevels = true, claheStrength = 0.45f, unsharpAmount = 0.85f, clarityAmount = 0.35f, dotGainComp = 0.16f, sCurveStrength = 0.28f, bilateralSmooth = 0.25f)
        fun presetAnimeOutline() = ImageEffects(autoLevels = true, unsharpAmount = 0.55f, bilateralSmooth = 0.55f, silhouetteOutlinePx = 3.0f, silhouetteOutlineLight = true, detailOutlineStrength = 0.65f, detailOutlineThreshold = 0.12f, dotGainComp = 0.12f)
        fun presetEngravingSketch() = ImageEffects(autoLevels = true, bilateralSmooth = 0.35f, dogInkStrength = 0.85f, engravingStrength = 0.45f)
    }
}
data class DiscPreset(
    val id: String, val name: String, val mediaType: DiscMediaType,
    val totalSectors: Int, val usableSectors: Int, val innerRadiusMm: Double, val outerRadiusMm: Double,
    val channelBitLengthNm: Double, val linearVelocityMmS: Double,
    val pitchLinear: Double, val pitchQuadratic: Double, val pitchCubic: Double, val notes: String
)
fun builtinPresets(): List<DiscPreset> = listOf(
    DiscPreset("arita-dvdrw-ricohjpn-w11-01", "Arita 4X DVD+RW (Ritek / RICOHJPN-W11-01)", DiscMediaType.DvdPlusR, 2_295_104, 2_295_104, 24.0, 58.005291, 133.33, 0.0, 0.0, 0.0, 0.0, "Arita 4X DVD+RW (Ritek, 2 295 104 сектора, 2.4x/4x CLV)."),
    DiscPreset("verbatim-dvdr-azo-43533", "Verbatim DVD-R AZO (43533) — лучший контраст", DiscMediaType.DvdMinusR, 2_297_888, 2_297_888, 23.9914606277, 57.9648936579, 133.33, 0.0, -3.9256854319227684e-5, 6.964795915429915e-5, -4.670918950137523e-5, "Откалиброванный профиль AZO."),
    DiscPreset("standard-dvdr-12cm", "Стандартный DVD-R 12 см (ECMA-359, 4.7 ГБ)", DiscMediaType.DvdMinusR, 2_298_496, 2_297_888, 24.0, 58.0, 133.33, 0.0, 0.0, 0.0, 0.0, "Номинальная геометрия ECMA-359."),
    DiscPreset("standard-dvdplusr-12cm", "Стандартный DVD+R 12 см (ECMA-349, 4.7 ГБ)", DiscMediaType.DvdPlusR, 2_295_104, 2_295_104, 24.0, 57.95, 133.33, 0.0, 0.0, 0.0, 0.0, "Точный лимит секторов DVD+R."),
    DiscPreset("ritek-dvdr-eseries", "Ritek DVD-R E-Series (RITEKF1)", DiscMediaType.DvdMinusR, 2_298_496, 2_297_888, 23.98, 57.92, 133.33, 0.0, 0.0, 0.0, 0.0, "Носители Ritek F1."),
    DiscPreset("verbatim-cdr-azo-80", "Verbatim CD-R 80 мин AZO (700 МБ, Audio DAO)", DiscMediaType.CdR, 359_849, 359_849, 24.8, 57.8, 0.0, 1200.0, 0.0, 0.0, 0.0, "Экспорт BIN+CUE с CIRC."),
    DiscPreset("standard-cdr-80", "Стандартный CD-R 80 мин (700 МБ, Audio DAO)", DiscMediaType.CdR, 359_849, 359_849, 24.8, 58.0, 0.0, 1200.0, 0.0, 0.0, 0.0, "Режим DAO/SAO.")
)
data class RenderSettings(
    val brightness: Float = 0f, val contrast: Float = 10f, val gamma: Float = 1f, val invert: Boolean = false,
    val dithering: DitheringMode = DitheringMode.Atkinson, val cdFourLevel: Boolean = false, val calibrationMode: Boolean = false,
    val effects: ImageEffects = ImageEffects.presetDvdPhotoMaster(), val exportResolution: Int = 2048,
    val innerRadiusMm: Double = 24.0, val outerRadiusMm: Double = 58.005291, val totalSectors: Int = 2_295_104, val usableSectors: Int = 2_295_104,
    val channelBitLengthNm: Double = 133.33, val linearVelocityMmS: Double = 0.0,
    val pitchLinear: Double = 0.0, val pitchQuadratic: Double = 0.0, val pitchCubic: Double = 0.0,
    val coveragePercent: Float = 100f, val dvdDsvMode: DvdDsvMode = DvdDsvMode.WriteSafeL1, val includeIso9660: Boolean = true,
    val volumeLabel: String = "ARITA_DISC_ART", val useCircPrecomp: Boolean = true
) {
    fun applyPreset(p: DiscPreset): RenderSettings = copy(
        innerRadiusMm = p.innerRadiusMm, outerRadiusMm = p.outerRadiusMm, totalSectors = p.totalSectors,
        usableSectors = p.usableSectors, channelBitLengthNm = p.channelBitLengthNm, linearVelocityMmS = p.linearVelocityMmS,
        pitchLinear = p.pitchLinear, pitchQuadratic = p.pitchQuadratic, pitchCubic = p.pitchCubic
    )
    fun applyCalibrationCfg(text: String): RenderSettings? {
        val map = mutableMapOf<String, String>()
        for (line in text.lineSequence()) {
            val idx = line.indexOf('=')
            if (idx > 0) map[line.substring(0, idx).trim()] = line.substring(idx + 1).trim()
        }
        val rIn = map["inner_radius_mm"]?.toDoubleOrNull() ?: return null
        val rOut = map["outer_radius_mm"]?.toDoubleOrNull() ?: return null
        val secs = map["total_sectors"]?.toIntOrNull()?.takeIf { it >= 200_000 } ?: totalSectors
        return copy(
            innerRadiusMm = rIn, outerRadiusMm = rOut, totalSectors = secs, usableSectors = secs,
            channelBitLengthNm = 133.33,
            pitchLinear = map["pitch_linear"]?.toDoubleOrNull() ?: 0.0,
            pitchQuadratic = map["pitch_quadratic"]?.toDoubleOrNull() ?: 0.0,
            pitchCubic = map["pitch_cubic"]?.toDoubleOrNull() ?: 0.0
        )
    }
    companion object { fun fromPreset(p: DiscPreset): RenderSettings = RenderSettings().applyPreset(p) }
}
