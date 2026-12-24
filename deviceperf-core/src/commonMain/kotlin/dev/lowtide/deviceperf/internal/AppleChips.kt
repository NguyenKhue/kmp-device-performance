package dev.lowtide.deviceperf.internal

import dev.lowtide.deviceperf.CpuEstimate
import dev.lowtide.deviceperf.EstimateBasis

/** An Apple chip and its average Geekbench 6 scores. */
internal class AppleChip(val name: String, singleCore: Int, multiCore: Int) {
    val estimate: CpuEstimate = CpuEstimate(singleCore, multiCore, EstimateBasis.Chip)
}

private val A10 = AppleChip("A10", 860, 1270)
private val A10X = AppleChip("A10X", 960, 2320)
private val A11 = AppleChip("A11", 1075, 2100)
private val A12 = AppleChip("A12", 1290, 2700)
private val A12X = AppleChip("A12X", 1325, 4540)
private val A12Z = AppleChip("A12Z", 1335, 4645)
private val A13 = AppleChip("A13", 1715, 3770)
private val A14 = AppleChip("A14", 2070, 4720)
private val A15 = AppleChip("A15", 2260, 5480)
private val A16 = AppleChip("A16", 2565, 6480)
private val A17_PRO = AppleChip("A17 Pro", 2870, 7080)
private val A18 = AppleChip("A18", 3230, 7860)
private val A18_PRO = AppleChip("A18 Pro", 3305, 8065)
private val A19 = AppleChip("A19", 3565, 9015)
private val A19_PRO = AppleChip("A19 Pro", 3720, 9565)
private val A20_PRO = AppleChip("A20 Pro", 4690, 12440)
private val M1 = AppleChip("M1", 2305, 8360)
private val M2 = AppleChip("M2", 2600, 9900)
private val M3 = AppleChip("M3", 3035, 11600)
private val M4 = AppleChip("M4", 3730, 13300)
private val M5 = AppleChip("M5", 4205, 15750)

/** What [appleChip] is asked for an iOS app running on a Mac, whose identifier is not its own. */
internal const val MAC_MODEL: String = "Mac"

/** The newest generation this table knows; a later identifier is at least this fast. */
private const val NEWEST_MAJOR = 19

/**
 * The chip of an Apple device from its identifier (`iPhone17,1`), or `null` when unknown.
 *
 * An iPhone's chip generation is its major number plus one, without exception from iPhone10 to
 * iPhone19; only the "Pro" variants need the minor number. iPads mix A and M chips under one major
 * number, so they are listed. A device newer than the table is rated as the newest known chip
 * rather than as unknown: a new phone must not fall to a lower tier because a library is old.
 */
internal fun appleChip(model: String): AppleChip? {
    if (model == MAC_MODEL) return AppleChip("Apple silicon", 2305, 8360) // every one is M1 or later
    val family = model.takeWhile { !it.isDigit() }
    val numbers = model.drop(family.length).split(',')
    if (numbers.size != 2) return null
    val major = numbers[0].toIntOrNull() ?: return null
    val minor = numbers[1].toIntOrNull() ?: return null
    return when (family) {
        "iPhone" -> iPhoneChip(major, minor)
        "iPad" -> iPadChip(major, minor)
        else -> null
    }
}

private fun iPhoneChip(major: Int, minor: Int): AppleChip? = when (major) {
    9 -> A10
    10 -> A11
    11 -> A12
    12 -> A13
    13 -> A14
    14 -> A15
    15 -> A16
    16 -> A17_PRO
    17 -> if (minor <= 2) A18_PRO else A18
    18 -> if (minor == 3 || minor == 5) A19 else A19_PRO
    NEWEST_MAJOR -> A20_PRO
    else -> newerThanTable(major)
}

private fun iPadChip(major: Int, minor: Int): AppleChip? = when (major) {
    7 -> if (minor <= 4) A10X else A10
    8 -> if (minor <= 8) A12X else A12Z
    11 -> A12
    12 -> A13
    13 -> if (minor <= 2 || minor in 18..19) A14 else M1
    14 -> if (minor <= 2) A15 else M2
    15 -> if (minor in 7..8) A16 else M3
    16 -> if (minor <= 2) A17_PRO else M4
    17 -> M5
    NEWEST_MAJOR -> A20_PRO
    // iPad18 was skipped as far as this table knows; whatever it is, it is no older than an M5.
    18 -> M5
    else -> newerThanTable(major)
}

private fun newerThanTable(major: Int): AppleChip? =
    if (major > NEWEST_MAJOR) AppleChip("newer than A20 Pro", 4690, 12440) else null
