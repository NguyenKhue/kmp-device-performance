package dev.lowtide.deviceperf.internal

import dev.lowtide.deviceperf.AiEngine
import dev.lowtide.deviceperf.AiEngine.ExecuTorch
import dev.lowtide.deviceperf.AiEngine.LiteRt
import dev.lowtide.deviceperf.AiEngine.LlamaCpp
import dev.lowtide.deviceperf.GpuFamily
import dev.lowtide.deviceperf.GpuInfo
import dev.lowtide.deviceperf.NpuInfo

/** The GPU of each Android chip since 2015, by [socCode]. Chips sharing a design share a line. */
private val GPU_CHIPS: Map<String, String> = mapOf(
    "Adreno 308" to "MSM8917 MSM8920",
    "Adreno 418" to "MSM8992",
    "Adreno 430" to "MSM8994",
    "Adreno 504" to "SDM429",
    "Adreno 505" to "MSM8937 MSM8940 SDM439",
    "Adreno 506" to "MSM8953 SDM450 SDM632",
    "Adreno 508" to "SDM630",
    "Adreno 509" to "SDM636",
    "Adreno 510" to "MSM8956 MSM8976",
    "Adreno 512" to "SDM660",
    "Adreno 530" to "MSM8996",
    "Adreno 540" to "MSM8998",
    "Adreno 610" to "SM4250 SM6115 SM6125 SM6225",
    "Adreno 611" to "SM4635",
    "Adreno 612" to "SM6150",
    "Adreno 613" to "SM4450",
    "Adreno 615" to "SDM670",
    "Adreno 616" to "SDM710 SDM712",
    "Adreno 618" to "SM7125 SM7150",
    "Adreno 619" to "SM4350 SM4375 SM6375 SM7225",
    "Adreno 619L" to "SM6350",
    "Adreno 620" to "SM7250",
    "Adreno 629" to "SM4850",
    "Adreno 630" to "SDM845",
    "Adreno 640" to "SM8150",
    "Adreno 642" to "SM7350",
    "Adreno 642L" to "SM7325",
    "Adreno 643" to "QCM6490",
    "Adreno 644" to "SM7450",
    "Adreno 650" to "SM8250",
    "Adreno 660" to "SM8350",
    "Adreno 710" to "SM6435 SM6450 SM6475 SM7435",
    "Adreno 720" to "SM7550",
    "Adreno 722" to "SM7750",
    "Adreno 725" to "SM7475",
    "Adreno 730" to "SM8450 SM8475",
    "Adreno 732" to "SM7675",
    "Adreno 735" to "SM8635",
    "Adreno 740" to "SM8550",
    "Adreno 750" to "SM8650",
    "Adreno 810" to "SM6650 SM7635",
    "Adreno 812" to "SM6850",
    "Adreno 825" to "SM8735",
    "Adreno 829" to "SM8845",
    "Adreno 830" to "SM8750",
    "Adreno 840" to "SM8850",
    "Adreno 845" to "SM8950",
    "Adreno 850" to "SM8975",
    "Immortalis-G715" to "MT6985",
    "Immortalis-G720" to "MT6989 MT8796",
    "Immortalis-G925" to "MT6991 MT8799",
    "Maleoon 910" to "KIRIN9000S KIRIN9000SL KIRIN9000W KIRIN9000WE KIRIN9000WL KIRIN9000WM " +
        "KIRIN9010 KIRIN9010A KIRIN9010E KIRIN9010L KIRIN9010W",
    "Maleoon 920" to "KIRIN8020 KIRIN9020",
    "Maleoon 935" to "KIRIN9030 KIRIN9030PRO KIRIN9030S",
    "Maleoon 955" to "KIRIN9050",
    "Mali-G1-Ultra" to "MT6993",
    "Mali-G2-Ultra NX" to "MT6995",
    "Mali-G51" to "KIRIN710 KIRIN710A KIRIN710F",
    "Mali-G52" to "EXYNOS850 KIRIN810 MT6768 MT6769 S5E3830 T610 T618 T700 UMS512",
    "Mali-G57" to "MT6781 MT6789 MT6833 MT6835 MT6853 MT6873 MT6875 MT6883 MT8755 MT8781 " +
        "T606 T612 T615 T616 T619 T620 T750 T760 T765 T770 T820 T7200 T7225 T7250 T7255 T7280 T7300 " +
        "T8100 T8200 T8300 T9100 T9300 UMS9230 UMS9620 UMS9621 UMS9632",
    "Mali-G610" to "KIRIN8000 MT6858 MT6879 MT6886 MT6895 MT6896 MT8795",
    "Mali-G615" to "MT6878 MT6897 MT8775 MT8792",
    "Mali-G625" to "MT6881",
    "Mali-G68" to "EXYNOS1280 EXYNOS1330 EXYNOS1380 MT6877 S5E8535 S5E8825 S5E8835",
    "Mali-G71" to "EXYNOS7872 EXYNOS7884 EXYNOS7885 EXYNOS7904 EXYNOS8895 KIRIN960 MT6758 MT6763",
    "Mali-G710" to "MT6983 MT8798 TENSORG2 GS201",
    "Mali-G715" to "TENSORG3 TENSORG4",
    "Mali-G72" to "EXYNOS9609 EXYNOS9610 EXYNOS9611 EXYNOS9810 KIRIN970 MT6771 S5E9810",
    "Mali-G720" to "MT6899",
    "Mali-G76" to "EXYNOS880 EXYNOS980 EXYNOS9820 EXYNOS9825 KIRIN980 KIRIN990 KIRIN990E MT6785 " +
        "S5E8805 S5E9630 S5E9820 S5E9825",
    "Mali-G77" to "EXYNOS990 KIRIN985 MT6885 MT6889 MT6891 MT6893 S5E9830",
    "Mali-G78" to "EXYNOS1080 EXYNOS2100 KIRIN9000 KIRIN9000E KIRIN9000L S5E9815 S5E9840 TENSOR GS101",
    "Mali-T720" to "MT6735 MT6737 MT6753",
    "Mali-T760" to "MT6732 MT6752",
    "Mali-T830" to "EXYNOS7870 EXYNOS7880 KIRIN650 KIRIN655 KIRIN658 KIRIN659",
    "Mali-T860" to "MT6738 MT6750 MT6755",
    "Mali-T880" to "EXYNOS8890 KIRIN950 KIRIN955 MT6757 MT6797",
    "PowerVR 7XTP" to "MT6799",
    "PowerVR BXM-8-256" to "MT6855",
    "PowerVR CXTP-48-1536" to "TENSORG6",
    "PowerVR DXT-48-1536" to "TENSORG5",
    "PowerVR G6200" to "MT6795",
    "PowerVR GE8100" to "MT6739",
    "PowerVR GE8300" to "MT6761",
    "PowerVR GE8320" to "MT6762 MT6765",
    "PowerVR GE8322" to "SC9863 T603",
    "PowerVR GM9446" to "MT6779 T740",
    "Xclipse 530" to "EXYNOS1480 S5E8845",
    "Xclipse 540" to "EXYNOS1580 S5E8855",
    "Xclipse 550" to "EXYNOS1680 S5E8865",
    "Xclipse 920" to "EXYNOS2200 S5E9925",
    "Xclipse 940" to "EXYNOS2400 S5E9945",
    "Xclipse 950" to "EXYNOS2500 S5E9955",
    "Xclipse 960" to "EXYNOS2600 S5E9965",
    "Xclipse 970" to "EXYNOS2700 S5E9975",
)

private val GPU_BY_SOC: Map<String, GpuInfo> = byChip(GPU_CHIPS) { GpuInfo(it, gpuFamily(it)) }

private fun gpuFamily(name: String): GpuFamily = when (name.substringBefore(' ').substringBefore('-')) {
    "Adreno" -> GpuFamily.Adreno
    "PowerVR" -> GpuFamily.PowerVr
    "Xclipse" -> GpuFamily.Xclipse
    "Maleoon" -> GpuFamily.Maleoon
    else -> GpuFamily.Mali
}

/**
 * The chips each engine names, read from its source in December 2026: LiteRT's `target.py` files,
 * ExecuTorch's `qc_schema.py` and backend READMEs. llama.cpp names none; it needs a Hexagon of
 * version 73 or later, and only the flagships with one are listed, as no smaller chip was seen
 * working.
 */
private val ENGINE_CHIPS: Map<AiEngine, String> = mapOf(
    LiteRt to "SM8350 SM8450 SM8475 SM8550 SM8650 SM8750 SM8845 SM8850 " +
        "MT6853 MT6877 MT6878 MT6879 MT6886 MT6893 MT6895 MT6897 MT6983 MT6985 MT6989 MT6991 MT6993 " +
        "TENSORG3 TENSORG4 TENSORG5 TENSORG6 S5E9965 EXYNOS2600",
    ExecuTorch to "SM7675 SM8350 SM8450 SM8475 SM8550 SM8635 SM8650 SM8750 SM8845 SM8850 " +
        "MT6989 MT6991 S5E9955 EXYNOS2500 S5E9965 EXYNOS2600",
    LlamaCpp to "SM8550 SM8650 SM8750 SM8845 SM8850 SM8950 SM8975",
)

/** The chips whose NPU has a published language model, measurement or documented mode for one. */
private val LANGUAGE_MODEL_CHIPS: Set<String> = (
    "SM8550 SM8650 SM8750 SM8850 MT6989 MT6991 MT6993 TENSORG3 TENSORG4 TENSORG5 TENSORG6 " +
        "S5E9955 EXYNOS2500 S5E9965 EXYNOS2600"
    ).split(' ').toSet()

/** The GPU of the Android chip [socModel] names, or `null` when it is not in the table. */
internal fun socGpu(socModel: String?): GpuInfo? = socCode(socModel)?.let { GPU_BY_SOC[it] }

/** The NPU of the Android chip [socModel] names, or `null` when no engine lists the chip. */
internal fun socNpu(socModel: String?): NpuInfo? {
    val code = socCode(socModel) ?: return null
    val engines = ENGINE_CHIPS.filterValues { code in it.split(' ') }.keys
    if (engines.isEmpty()) return null
    val name = when {
        code.startsWith("SM") -> "Hexagon"
        code.startsWith("MT") -> "MediaTek NPU"
        code.startsWith("TENSOR") -> "Google TPU"
        else -> "Exynos NPU"
    }
    return NpuInfo(name, engines, runsLanguageModels = code in LANGUAGE_MODEL_CHIPS)
}

private val SOC_CODE = Regex(
    "(?:SDM|MSM|QCM|SM|MT|S5E|UMS|SC)\\d{3,4}|(?:EXYNOS|GS)\\d{3,4}|KIRIN\\d{3,4}[A-Z]*|TENSOR(?:G\\d)?|T\\d{3,4}",
)

/**
 * The part of a chip's name that identifies it. Vendors decorate it (`SM8650-AB`, `MT6878V/ZA`)
 * and spell it in several ways (`Tensor G5`, `Tensor_G5`).
 */
internal fun socCode(socModel: String?): String? {
    val name = socModel?.uppercase()?.filter { it.isLetterOrDigit() || it == '-' || it == '/' }
    return name?.let { SOC_CODE.find(it) }?.value
}

/** Turns "design to its chips" into "chip to its design". */
private fun <T> byChip(chips: Map<String, String>, create: (String) -> T): Map<String, T> = buildMap {
    for ((design, codes) in chips) {
        val value = create(design)
        for (code in codes.split(' ')) put(code, value)
    }
}

private val HARDWARE_SOC = Regex("(mt|exynos|s5e|kirin)(\\d{3,4}[a-z]*)")

/**
 * The chip from `Build.HARDWARE`, for Android 11 and older, which has no `Build.SOC_MODEL`.
 *
 * MediaTek, Samsung and Huawei put the chip there; Qualcomm only says `qcom`. The answer is spelled
 * as `SOC_MODEL` would.
 */
internal fun socFromHardware(hardware: String): String? {
    val (vendor, number) = HARDWARE_SOC.find(hardware.trim().lowercase())?.destructured ?: return null
    return when (vendor) {
        "mt" -> "MT$number"
        "exynos" -> "Exynos $number"
        "kirin" -> "Kirin $number"
        else -> "$vendor$number"
    }
}
