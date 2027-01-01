package dev.lowtide.deviceperf.internal

import dev.lowtide.deviceperf.CpuCluster
import dev.lowtide.deviceperf.CpuFeature
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

private val A53 = CoreId(0x41, 0xd03)
private val A73 = CoreId(0x41, 0xd09)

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
}
