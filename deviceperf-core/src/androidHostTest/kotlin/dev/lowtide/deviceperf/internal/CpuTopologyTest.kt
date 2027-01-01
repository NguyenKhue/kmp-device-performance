package dev.lowtide.deviceperf.internal

import dev.lowtide.deviceperf.CpuCluster
import dev.lowtide.deviceperf.CpuFeature
import dev.lowtide.deviceperf.DeviceTier
import dev.lowtide.deviceperf.TierReason
import dev.lowtide.deviceperf.androidDevice
import dev.lowtide.deviceperf.profile
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

private val A53 = CoreId(0x41, 0xd03)
private val A55 = CoreId(0x41, 0xd05)
private val A73 = CoreId(0x41, 0xd09)
private val A510 = CoreId(0x41, 0xd46)
private val A710 = CoreId(0x41, 0xd47)

private const val TAB = "\t"

/** One core's block, as a Galaxy M21 (Exynos 9611) prints it. */
private fun block(core: Int, id: CoreId, features: String = "fp asimd evtstrm aes crc32 cpuid") = """
    processor$TAB: $core
    BogoMIPS$TAB: 52.00
    Features$TAB: $features
    CPU implementer$TAB: 0x${id.implementer.toString(16)}
    CPU architecture: 8
    CPU variant$TAB: 0x0
    CPU part$TAB: 0x${id.part.toString(16)}
    CPU revision$TAB: 4

""".trimIndent() + "\n\n"

private val M21_INFO = (0..3).joinToString("") { block(it, A53) } + (4..7).joinToString("") { block(it, A73) }

private val M21_FILES = mapOf(
    policyCoresPath("policy0") to "0 1 2 3\n",
    policyCoresPath("policy4") to "4 5 6 7\n",
    policyFreqPath("policy0") to "1742000\n",
    policyFreqPath("policy4") to "2314000\n",
)

private val M21_CLUSTERS = listOf(
    CpuCluster(4, 1_742_000, A53.implementer, A53.part),
    CpuCluster(4, 2_314_000, A73.implementer, A73.part),
)

class CpuTopologyTest {

    @Test
    fun cpuInfo_readsTheDesignOfEveryCore() {
        val info = parseCpuInfo(M21_INFO)
        assertEquals((0..7).associateWith { if (it < 4) A53 else A73 }, info.cores)
        // Features are listed, and none is one this library knows: that is "has none", not "unknown".
        assertEquals(emptySet(), info.features)
    }

    @Test
    fun cpuInfo_keepsOnlyFeaturesEveryCoreHas() {
        val text = block(0, A53, "fp asimddp i8mm") + block(1, A73, "fp asimddp i8mm bf16 sve2 sme2")
        assertEquals(setOf(CpuFeature.DotProd, CpuFeature.I8mm), parseCpuInfo(text).features)
    }

    @Test
    fun cpuInfo_withoutArmFields_isEmpty() {
        val x86 = parseCpuInfo("processor\t: 0\nvendor_id\t: GenuineIntel\nflags\t\t: fpu sse2\n")
        assertEquals(emptyMap(), x86.cores)
        assertNull(x86.features)
        assertEquals(emptyMap(), parseCpuInfo("").cores)
    }

    @Test
    fun clusters_comeFromThePolicyFilesAlone() {
        val clusters = cpuClusters(listOf("policy4", "policy0"), (0..7).toList(), parseCpuInfo(M21_INFO)) {
            // Any per-core read would fail here: one file per cluster is all it needs.
            M21_FILES[it] ?: throw AssertionError("unexpected path: $it")
        }
        assertEquals(M21_CLUSTERS, clusters)
    }

    @Test
    fun clusters_parkedCore_takesTheDesignOfItsSiblings() {
        // Core 4 is offline, so /proc/cpuinfo does not list it.
        val info = parseCpuInfo((0..7).filter { it != 4 }.joinToString("") { block(it, if (it < 4) A53 else A73) })
        assertEquals(M21_CLUSTERS, cpuClusters(listOf("policy0", "policy4"), emptyList(), info, M21_FILES::get))
    }

    @Test
    fun clusters_withoutPolicyFiles_groupTheCores() {
        val files = (0..7).associate { cpuFreqPath(it) to if (it < 4) "1742000" else "2314000" }
        assertEquals(
            M21_CLUSTERS,
            cpuClusters(emptyList(), (0..7).toList(), parseCpuInfo(M21_INFO), files::get),
        )
        // Policy directories that exist but cannot be read are no better than none.
        assertEquals(
            M21_CLUSTERS,
            cpuClusters(listOf("policy0"), (0..7).toList(), parseCpuInfo(M21_INFO), files::get),
        )
    }

    @Test
    fun clusters_withoutCpuInfo_stillHaveTheirClocks() {
        assertEquals(
            listOf(CpuCluster(4, 1_742_000), CpuCluster(4, 2_314_000)),
            cpuClusters(listOf("policy0", "policy4"), emptyList(), null, M21_FILES::get),
        )
    }

    @Test
    fun clusters_nothingReadable_isEmpty() {
        assertEquals(emptyList(), cpuClusters(listOf("policy0"), (0..7).toList(), null) { null })
    }

    @Test
    fun clusters_parkedCluster_isListedWithoutAClock() {
        val parked = listOf(CpuCluster(4, null), M21_CLUSTERS[0])
        val info = parseCpuInfo((0..3).joinToString("") { block(it, A53) })
        val cpus = (0..7).toList()
        // The kernel keeps the policy and refuses to read its clock.
        val busy = M21_FILES - policyFreqPath("policy4")
        assertEquals(parked, cpuClusters(listOf("policy0", "policy4"), cpus, info, busy::get))
        // An older kernel removes the policy.
        assertEquals(parked, cpuClusters(listOf("policy0"), cpus, info, M21_FILES::get))
        // And without policies, the files of each core.
        val perCore = (0..3).associate { cpuFreqPath(it) to "1742000" }
        assertEquals(parked, cpuClusters(emptyList(), cpus, info, perCore::get))
    }

    @Test
    fun clusters_parkedCluster_whoseClockCanStillBeRead_isListedWithoutAClock() {
        // Kernels before 6.1 keep answering for a cluster that is offline; only /proc/cpuinfo lacks it.
        val info = parseCpuInfo((0..3).joinToString("") { block(it, A53) })
        val parked = listOf(CpuCluster(4, null), M21_CLUSTERS[0])
        val cpus = (0..7).toList()
        assertEquals(parked, cpuClusters(listOf("policy0", "policy4"), cpus, info, M21_FILES::get))
        val perCore = cpus.associate { cpuFreqPath(it) to if (it < 4) "1742000" else "2314000" }
        assertEquals(parked, cpuClusters(emptyList(), cpus, info, perCore::get))
    }

    @Test
    fun parkedCluster_whoseClockCanStillBeRead_neverMakesTheDeviceSlower() {
        // Helio G99 with both A76 cores offline.
        assertEquals(DeviceTier.Mid to "cpu-unknown", tierWithParked(listOf(6 to 2_000_000, 2 to 2_200_000), A55))
        // Snapdragon 8 Gen 1 with its X2 core offline.
        assertEquals(
            DeviceTier.Mid to "cpu-unknown",
            tierWithParked(listOf(4 to 1_800_000, 3 to 2_500_000, 1 to 3_000_000), A510, A710),
        )
    }

    /** Rates an 8 GB phone with these clusters (cores, kHz); those without one of [awake] are offline. */
    private fun tierWithParked(layout: List<Pair<Int, Int>>, vararg awake: CoreId): Pair<DeviceTier, String?> {
        val starts = layout.runningFold(0) { start, (cores, _) -> start + cores }
        val files = layout.flatMapIndexed { i, (cores, khz) ->
            val policy = "policy${starts[i]}"
            val members = starts[i] until starts[i] + cores
            listOf(policyCoresPath(policy) to members.joinToString(" "), policyFreqPath(policy) to "$khz")
        }.toMap()
        val text = awake.withIndex().joinToString("") { (i, id) ->
            (starts[i] until starts[i + 1]).joinToString("") { block(it, id) }
        }
        val clusters = cpuClusters(
            layout.indices.map { "policy${starts[it]}" }, (0..7).toList(), parseCpuInfo(text), files::get,
        )
        val profile = androidDevice(clusters, ramGiB = 7.4).profile()
        return profile.tier to (profile.reason as TierReason.Heuristic).limitedBy
    }

    @Test
    fun clusters_coresListedWithoutTheirDesign_areNotTakenForOffline() {
        // Kernel 3.10 lists every core, then describes the design once, after the last of them.
        val once = (0..7).joinToString("") { "processor\t: $it\n" } + "CPU implementer\t: 0x41\nCPU part\t: 0xd09\n"
        assertEquals(
            listOf(CpuCluster(4, 1_742_000), M21_CLUSTERS[1]),
            cpuClusters(listOf("policy0", "policy4"), (0..7).toList(), parseCpuInfo(once), M21_FILES::get),
        )
        // And some never say it.
        val never = (0..7).joinToString("") { "processor\t: $it\n" }
        assertEquals(
            listOf(CpuCluster(4, 1_742_000), CpuCluster(4, 2_314_000)),
            cpuClusters(listOf("policy0", "policy4"), (0..7).toList(), parseCpuInfo(never), M21_FILES::get),
        )
    }

    @Test
    fun clusters_withoutPolicyFiles_aParkedCoreCountsWithItsSiblings() {
        // Eight A53 cores in two clusters, core 7 offline: its own files are gone.
        val cpus = (0..7).toList()
        val info = parseCpuInfo((0..6).joinToString("") { block(it, A53) })
        val gone = (0..6).flatMap {
            listOf(
                cpuFreqPath(it) to "2000000",
                cpuRelatedPath(it) to if (it < 4) "0 1 2 3" else "4 5 6 7",
            )
        }.toMap()
        val whole = listOf(CpuCluster(8, 2_000_000, A53.implementer, A53.part))
        assertEquals(whole, cpuClusters(emptyList(), cpus, info, gone::get))
        assertEquals(DeviceTier.Low, androidDevice(whole, ramGiB = 5.6).profile().tier)
        // Or they are still there and only its design is missing.
        val kept = gone + (cpuFreqPath(7) to "2000000")
        assertEquals(whole, cpuClusters(emptyList(), cpus, info, kept::get))
    }
}
