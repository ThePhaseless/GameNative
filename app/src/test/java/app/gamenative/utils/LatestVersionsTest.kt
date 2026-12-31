package app.gamenative.utils

import app.gamenative.utils.LatestVersions.ANY
import app.gamenative.utils.LatestVersions.family
import app.gamenative.utils.LatestVersions.newest
import com.winlator.container.ContainerData
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** The repo's real manifest.json plus the bundled arrays of values/arrays.xml. */
abstract class LatestVersionsFixture {
    protected val manifest: ManifestData by lazy {
        val dir = File(System.getProperty("user.dir") ?: ".")
        val file = listOfNotNull(File(dir, "manifest.json"), dir.parentFile?.let { File(it, "manifest.json") })
            .firstOrNull { it.exists() } ?: error("manifest.json not found from ${dir.absolutePath}")
        ManifestRepository.parseManifest(file.readText()) ?: error("manifest.json did not parse")
    }

    protected fun manifestIds(type: String) = manifest.items[type].orEmpty().map { it.id }

    // values/arrays.xml
    protected val base = mapOf(
        "bionic_wine_entries" to listOf("proton-9.0-arm64ec", "proton-9.0-x86_64"),
        "glibc_wine_entries" to listOf("wine-9.2-x86_64"),
        "turnip_version_entries" to listOf("25.1.0", "25.2.0", "25.3.0", "25.0.0", "24.1.0"),
        "zink_version_entries" to listOf("22.2.5"),
        "wrapper_graphics_driver_version_entries" to listOf(
            "System", "v762", "v805", "Turnip_Gen8_V25", "turnip25.1.0", "turnip25.3.0_R3_Auto", "turnip25.3.0_R3_Gmem",
            "turnip25.3.0_R6_Gmem", "turnip25.3.0_R11", "turnip26.0.0_R4", "turnip26.0.0_R8",
        ),
        "dxvk_version_entries" to listOf(
            "async-1.10.3", "2.7.1", "1.10.3", "1.10.1", "1.10.9-sarek", "1.11.1-sarek", "1.9.2", "2.4.1", "2.4.1-gplasync", "2.6.1-gplasync",
        ),
        "vkd3d_version_entries" to listOf("2.6", "2.12", "2.13", "2.14.1", "3.0b"),
        "box64_version_entries" to listOf("0.3.6 (Default)", "0.3.4", "0.3.8"),
        "box64_bionic_version_entries" to listOf("0.3.7 (Default)", "0.4.2", "0.4.0", "0.3.8", "0.3.6", "0.3.2"),
        "wowbox64_version_entries" to listOf("0.4.2", "0.4.0", "0.3.7", "0.3.6", "0.3.4"),
        "fexcore_version_entries" to listOf("2507", "2508", "2511", "2512", "2601", "2603", "2604", "2605"),
    )

}

/** The family rule; plain JUnit. */
class LatestVersionsTest : LatestVersionsFixture() {
    private val wine get() = base.getValue("bionic_wine_entries") + manifestIds(ManifestContentTypes.PROTON)
    private val drivers get() = base.getValue("wrapper_graphics_driver_version_entries") + manifestIds(ManifestContentTypes.DRIVER)
    private val dxvk get() = base.getValue("dxvk_version_entries") + manifestIds(ManifestContentTypes.DXVK)
    private val vkd3d get() = base.getValue("vkd3d_version_entries") + manifestIds(ManifestContentTypes.VKD3D)
    private val fexcore get() = base.getValue("fexcore_version_entries") + manifestIds(ManifestContentTypes.FEXCORE)

    @Test
    fun protonStaysOnItsArch() {
        assertEquals("proton-11.0-3-arm64ec-12", newest("proton-11.0-2-arm64ec-13", wine, "arm64ec:proton"))
        assertEquals("proton-11.0-3-arm64ec-12", newest("proton-10.0-arm64ec-2", wine, "arm64ec:proton"))
        assertEquals("proton-11.0-3-x86_64-4", newest("proton-9.0-x86_64", wine, "x86_64:proton"))
        assertEquals("proton-11.0-3-arm64ec-12", newest("proton-10.0-arm64ec-2", wine, ANY))
        assertEquals("proton-11.0-3-x86_64-4", newest("proton-9.0-x86_64", wine, ANY))
    }

    @Test
    fun dxvkFamilies() {
        assertEquals("2.7.1-1-gplasync-0", newest("2.4.1-1-gplasync-0", dxvk, ":gplasync"))
        assertEquals("3.1.1-0", newest("2.4.1-0", dxvk, ":"))
        assertEquals("1.12.0-sarek-0", newest("1.10.9-sarek", dxvk, ":sarek"))
        assertEquals("2.4.1-1-gplasync-pre-reg-0", newest("2.4.1-1-gplasync-pre-reg-0", dxvk, family("2.4.1-1-gplasync-pre-reg-0")))
        assertEquals("3.2.1-gn2-1", newest("2.4.1-1-gplasync-0", dxvk, ANY))
        // switching family
        assertEquals("2.7.1-1-gplasync-0", newest("2.7.1-0", dxvk, ":gplasync"))
    }

    @Test
    fun fexcoreFamilies() {
        assertEquals("2611-gn-15", newest("2611-gn-6", fexcore, ":gn"))
        assertEquals("2609-0", newest("2605", fexcore, ":"))
        assertEquals(":", family("2601-217d039-0"))
        assertEquals("2611-gn-15", newest("2605", fexcore, ANY))
    }

    @Test
    fun vkd3dFamilies() {
        assertEquals("3.2-0", newest("2.14.1", vkd3d, ":"))
        assertEquals(":", family("3.0.1-4559a01d"))
        assertEquals("3.2-0", newest("2.14.1", vkd3d, ANY))
    }

    @Test
    fun driverFamilies() {
        assertEquals("Turnip v27.0.0-R4", newest("turnip26.0.0_R8", drivers, ":turnip"))
        assertEquals("Turnip Gen8 V41", newest("Turnip Gen8 V30", drivers, ":turnipgen"))
        assertEquals("turnip_v26.0.0_R8_mem", newest("turnip_v26.0.0_R1_mem", drivers, ":turnipmem"))
        assertEquals("Turnip v26.2.0_R4_OneUI", newest("Turnip v26.2.0_R4_OneUI", drivers, family("Turnip v26.2.0_R4_OneUI")))
        assertEquals("System", newest("System", drivers, family("System")))
        assertEquals("qcom-849", newest("qcom-837", drivers, ":qcom"))
        assertFalse(LatestVersions.allowsAny(LatestVersions.WRAPPER))
        assertFalse(LatestVersions.allowsAny(LatestVersions.DRIVER))
        assertTrue(LatestVersions.allowsAny(LatestVersions.DXVK))
    }

    @Test
    fun familyKeysOfTheRealLists() {
        assertEquals(
            setOf(
                ":turnip", ":turnipgen", ":turnipmem", ":qcom", ":e", ":elite", ":egen", ":adreno", ":rutabaga",
                ":turniponeui", ":turniponeuifix", ":turnipfix", ":turnipgmem", ":turnipauto", ":turnipadrenodriver",
                ":xxmr", ":xxgen", ":", ":system", ":turnipgn", ":radvxclipse",
            ),
            LatestVersions.families(drivers).toSet(),
        )
        assertEquals(
            setOf(":", ":gplasync", ":sarek", ":async", ":wowfix", ":gplasyncprereg", ":prereg", ":gn"),
            LatestVersions.families(dxvk).toSet(),
        )
        assertEquals(setOf(":", ":gn", ":b"), LatestVersions.families(vkd3d).toSet())
        assertEquals(setOf(":", ":gn"), LatestVersions.families(fexcore).toSet())
        assertEquals(setOf("arm64ec:proton", "x86_64:proton"), LatestVersions.families(wine).toSet())
        assertEquals(listOf(":async", ":", ":sarek", ":gplasync"), LatestVersions.families(base.getValue("dxvk_version_entries")))
    }

    @Test
    fun archAndVersionRules() {
        assertEquals("arm64ec", LatestVersions.arch("proton-11.0-3-arm64ec-1"))
        assertEquals("x86_64", LatestVersions.arch("wine-9.2-x86-64"))
        assertEquals("", LatestVersions.arch("2.7.1"))
        // v27 / R8 / _v26 are version prefixes, not family names
        assertEquals(family("turnip26.0.0_R8"), family("Turnip v27.0.0-R1"))
        assertEquals(family("turnip26.0.0_R8"), family("turnip_v26.0.0_R8_b12"))
        assertEquals(0, LatestVersions.compareVersions("0.3.7 (Default)", "0.3.7"))
        assertTrue(LatestVersions.compareVersions("3.0.1-0", "3.0.1-4559a01d") > 0) // the hash is no number; longer is newer
        assertTrue(LatestVersions.compareVersions("2.10", "2.9") > 0)
        assertTrue(LatestVersions.compareVersions("99999999999999999999.1", "99999999999999999999.0") > 0)
    }

    @Test
    fun newestEdgeCases() {
        val box64 = base.getValue("box64_bionic_version_entries")
        assertEquals("0.4.2", newest("0.3.7", box64, ":"))
        // the label is not part of the id: a stored "0.3.7" is the listed "0.3.7 (Default)"
        assertEquals("0.3.7", newest("0.3.7", listOf("0.3.7 (Default)", "0.3.6"), ":"))
        // a family missing from the candidates
        assertEquals("2.4.1", newest("2.4.1", dxvk, ":nosuchfamily"))
        assertEquals("2.4.1", newest("2.4.1", emptyList(), ANY))
        // a tie prefers current, then installed, then the first listed
        val tie = listOf("2.0", "v2.0")
        assertEquals("v2.0", newest("v2.0", tie, ":", installed = setOf("2.0")))
        assertEquals("v2.0", newest("1.0", tie, ":", installed = setOf("v2.0")))
        assertEquals("2.0", newest("1.0", tie, ":"))
        // current is newer than everything listed
        assertEquals("9.9", newest("9.9", tie + "9.9", ":"))
    }

    @Test
    fun anyTakesTheNewestOfEachFamilyThenTheNewestDate() {
        val winners = LatestVersions.familyWinners("2.4.1-0", dxvk)
        assertEquals(LatestVersions.families(dxvk).size, winners.size)
        assertTrue(winners.containsAll(listOf("3.1.1-0", "2.7.1-1-gplasync-0", "1.12.0-sarek-0")))
        // arch filter: no x86_64 winner for an arm64ec id
        assertEquals(listOf("proton-11.0-3-arm64ec-12"), LatestVersions.familyWinners("proton-10.0-arm64ec-2", wine))

        val fallback = newest("2.4.1-0", dxvk, ANY)
        // newest date wins, whatever the numbers say
        assertEquals(
            "2.7.1-1-gplasync-0",
            LatestVersions.newestByDate(winners, mapOf("3.1.1-0" to 100L, "2.7.1-1-gplasync-0" to 200L), fallback),
        )
        // dated beats undated
        assertEquals("1.12.0-sarek-0", LatestVersions.newestByDate(winners, mapOf("1.12.0-sarek-0" to 1L), fallback))
        // no dates: the version-number result
        assertEquals("3.2.1-gn2-1", LatestVersions.newestByDate(winners, emptyMap(), fallback))
        // a date for an id that is no winner is ignored
        assertEquals("3.2.1-gn2-1", LatestVersions.newestByDate(winners, mapOf("2.4.1" to 999L), fallback))
    }

    @Test
    fun storedMap() {
        assertEquals("dxvk=:gplasync", LatestVersions.with("", "dxvk", ":gplasync"))
        assertEquals("", LatestVersions.with("dxvk=:gplasync", "dxvk", null))
        assertEquals("dxvk=:,wine=arm64ec:proton", LatestVersions.format(mapOf("wine" to "arm64ec:proton", "dxvk" to ":")))
        assertEquals("dxvk=*,wine=arm64ec:proton", LatestVersions.with("wine=arm64ec:proton", "dxvk", ANY))
        assertEquals(mapOf("dxvk" to ":gplasync", "wine" to "arm64ec:proton"), LatestVersions.parse("dxvk=:gplasync,wine=arm64ec:proton"))
        assertEquals(emptyMap<String, String>(), LatestVersions.parse(""))
        assertEquals("arm64ec:proton", LatestVersions.familyOf("dxvk=:gplasync,wine=arm64ec:proton", "wine"))
        assertNull(LatestVersions.familyOf("dxvk=:gplasync", "wine"))
    }

}

/** Robolectric, because ContainerData's defaults load Container, whose static init touches android.os.Environment. */
@RunWith(RobolectricTestRunner::class)
class LatestVersionsCandidatesTest : LatestVersionsFixture() {
    @Test
    fun candidatesMirrorThePickerLists() {
        val sources = LatestVersions.Sources(
            base = base,
            installed = ManifestComponentHelper.InstalledContentLists(
                dxvk = listOf("2.7.1"), vkd3d = emptyList(), box64 = emptyList(), wowBox64 = emptyList(),
                fexcore = emptyList(), wine = emptyList(), proton = emptyList(),
            ),
            installedDrivers = listOf("qcom-837"),
            manifest = manifest,
        )
        val bionic = ContainerData(containerVariant = "bionic", wineVersion = "proton-9.0-arm64ec", dxwrapper = "dxvk")
        fun ids(key: String, data: ContainerData = bionic) = LatestVersions.candidates(key, data, sources).map { it.first }
        fun installed(key: String, data: ContainerData = bionic) = LatestVersions.candidates(key, data, sources).toMap()

        // wine: bundled ids are installed, manifest-only ids are not
        assertEquals(true, installed(LatestVersions.WINE)["proton-9.0-arm64ec"])
        assertEquals(false, installed(LatestVersions.WINE)["proton-11.0-3-arm64ec-12"])
        assertEquals(listOf("wine-9.2-x86_64"), ids(LatestVersions.WINE, bionic.copy(containerVariant = "glibc")))

        // dxvk: the installed flag; no DXVK 2.1 floor under VKD3D, a "vkd3d" launch swaps an older DXVK itself
        assertEquals(true, installed(LatestVersions.DXVK)["2.7.1"])
        assertEquals(false, installed(LatestVersions.DXVK)["3.1.1-0"])
        assertTrue("1.10.3" in ids(LatestVersions.DXVK))
        assertEquals(ids(LatestVersions.DXVK), ids(LatestVersions.DXVK, bionic.copy(dxwrapper = "vkd3d")))

        assertTrue("3.0.1-0" in ids(LatestVersions.VKD3D))
        assertTrue("2611-gn-13" in ids(LatestVersions.FEXCORE))

        // box64 follows the variant and the wine arch
        assertTrue("0.3.6-0" in ids(LatestVersions.BOX64)) // wowbox64 only
        assertEquals("0.3.7 (Default)", ids(LatestVersions.BOX64, bionic.copy(wineVersion = "proton-9.0-x86_64")).first())
        assertEquals("0.3.6 (Default)", ids(LatestVersions.BOX64, bionic.copy(containerVariant = "glibc")).first())

        // drivers
        assertEquals(base.getValue("turnip_version_entries").map { it to true }, LatestVersions.candidates(LatestVersions.DRIVER, bionic.copy(graphicsDriver = "turnip"), sources))
        assertEquals(listOf("22.2.5"), ids(LatestVersions.DRIVER, bionic.copy(graphicsDriver = "zink")))
        assertEquals(true, installed(LatestVersions.WRAPPER)["System"])
        assertEquals(true, installed(LatestVersions.WRAPPER)["qcom-837"])
        assertEquals(false, installed(LatestVersions.WRAPPER)["qcom-849"])

        assertEquals(emptyList<Pair<String, Boolean>>(), LatestVersions.candidates("nope", bionic, sources))
    }
}
