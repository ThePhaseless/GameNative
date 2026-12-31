package app.gamenative.utils

import android.content.Context
import androidx.compose.runtime.saveable.SaverScope
import androidx.test.core.app.ApplicationProvider
import app.gamenative.PrefManager
import app.gamenative.data.LaunchInfo
import app.gamenative.enums.OS
import app.gamenative.enums.OSArch
import app.gamenative.gamefixes.BionicSteamClientFix
import app.gamenative.neuralscale.NeuralscaleSettings
import app.gamenative.neuralscale.persist as persistQuickMenu
import app.gamenative.optimize.ApplyOutcome
import app.gamenative.optimize.Lever
import app.gamenative.optimize.OptimizeApplier
import app.gamenative.optimize.OptimizeReverter
import app.gamenative.optimize.PathRoots
import app.gamenative.optimize.Rung
import app.gamenative.service.SteamService
import app.gamenative.ui.screen.support.SupportSuggestionApplier
import com.winlator.container.Container
import com.winlator.container.ContainerData
import com.winlator.core.KeyValueSet
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.unmockkObject
import java.io.File
import java.util.EnumSet
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Default mode and the Auto DX wrapper through the container and the defaults in PrefManager. */
@RunWith(RobolectricTestRunner::class)
class ContainerUtilsDefaultModeTest {
    private lateinit var context: Context
    private lateinit var prefs: PrefManagerTestScope
    private val dirs = mutableListOf<File>()

    private val extras = listOf(
        ContainerUtils.EXTRA_DEFAULT_CATEGORIES,
        ContainerUtils.EXTRA_LATEST_VERSIONS,
        ContainerUtils.EXTRA_DXWRAPPER_AUTO,
        ContainerUtils.EXTRA_DXWRAPPER_AUTO_PICK,
    )

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        prefs = installFakePrefManager(FakeDataStore())
    }

    @After
    fun tearDown() {
        prefs.close()
        dirs.forEach { it.deleteRecursively() }
    }

    private fun newContainer(id: String = "STEAM_1"): Container {
        val dir = File.createTempFile("default_mode_", null).apply { delete(); mkdirs() }
        dirs += dir
        File(dir, ".wine").mkdirs()
        File(dir, ".wine/user.reg").writeText("REGEDIT4\n")
        return Container(id).apply { rootDir = dir }
    }

    private fun write(container: Container, data: ContainerData) =
        ContainerUtils.applyToContainer(context, container, data, saveToDisk = false)

    private fun hasExtra(container: Container, name: String) = container.getExtra(name, "<none>") != "<none>"

    /** A container holding the current defaults, in default mode everywhere. */
    private fun defaultContainer(id: String = "STEAM_1"): Container = newContainer(id).also {
        write(it, ContainerUtils.getDefaultContainerData().copy(defaultCategories = DefaultSettings.ALL))
    }

    /** The same, as a version without the feature left it: no extras. */
    private fun preFeatureContainer(id: String): Container = defaultContainer(id).also { c ->
        extras.forEach { c.putExtra(it, null) }
    }

    private fun categories(data: ContainerData) = DefaultSettings.parse(data.defaultCategories)

    // ---- the defaults bridge ----

    @Test
    fun defaults_roundTripLatestVersionsAndAuto() {
        ContainerUtils.setDefaultContainerData(
            context,
            ContainerUtils.getDefaultContainerData().copy(
                latestVersions = "dxvk=:gplasync,wine=arm64ec:proton",
                dxwrapperAuto = true,
                dxwrapper = "dxvk",
            ),
        )
        awaitUntil { PrefManager.latestVersions == "dxvk=:gplasync,wine=arm64ec:proton" }

        val defaults = ContainerUtils.getDefaultContainerData()
        assertEquals("dxvk=:gplasync,wine=arm64ec:proton", defaults.latestVersions)
        assertTrue(defaults.dxwrapperAuto)
        assertEquals("dxvk", defaults.dxwrapper)
        assertEquals("", defaults.defaultCategories)
        assertEquals("", defaults.dxwrapperAutoPick)
    }

    @Test
    fun defaults_autoIsDroppedWhenAnotherWrapperIsSaved() {
        ContainerUtils.setDefaultContainerData(
            context,
            ContainerUtils.getDefaultContainerData().copy(dxwrapperAuto = true, dxwrapper = "vkd3d"),
        )
        awaitUntil { PrefManager.dxWrapper == "vkd3d" }
        assertFalse(PrefManager.dxWrapperAuto)
    }

    @Test
    fun dxWrapperAuto_unset_followsTheStoredWrapper() {
        assertTrue(PrefManager.dxWrapperAuto) // nothing stored: the default wrapper is DXVK
        PrefManager.dxWrapper = "vkd3d"
        awaitUntil { PrefManager.dxWrapper == "vkd3d" }
        assertFalse(PrefManager.dxWrapperAuto)
        PrefManager.dxWrapper = "dxvk"
        awaitUntil { PrefManager.dxWrapper == "dxvk" }
        assertTrue(PrefManager.dxWrapperAuto)
    }

    @Test
    fun saver_keepsTheNewFields() {
        val data = ContainerData(
            defaultCategories = "general,graphics",
            latestVersions = "dxvk=:gplasync",
            dxwrapperAuto = true,
            dxwrapperAutoPick = "vkd3d",
            knownConfigCategories = "graphics",
        )
        val saved = with(ContainerData.Saver) { SaverScope { true }.save(data) }!!
        val restored = ContainerData.Saver.restore(saved)!!

        assertEquals("general,graphics", restored.defaultCategories)
        assertEquals("dxvk=:gplasync", restored.latestVersions)
        assertTrue(restored.dxwrapperAuto)
        assertEquals("vkd3d", restored.dxwrapperAutoPick)
        assertEquals("graphics", restored.knownConfigCategories)
    }

    // ---- the container extras ----

    @Test
    fun container_writtenWithTheDefaults_followsEveryCategory() {
        val container = defaultContainer()
        // every field a category follows survives the write and the read back
        assertEquals(DefaultSettings.ALL, container.getExtra(ContainerUtils.EXTRA_DEFAULT_CATEGORIES, ""))
        assertEquals(DefaultSettings.ALL, ContainerUtils.toContainerData(container).defaultCategories)
    }

    @Test
    fun container_latestVersionsRoundTrip() {
        val container = newContainer()
        write(container, ContainerUtils.getDefaultContainerData().copy(latestVersions = "dxvk=:gplasync"))
        assertEquals("dxvk=:gplasync", ContainerUtils.toContainerData(container).latestVersions)
    }

    @Test
    fun auto_keepsTheGamesPickAndDropsOnAnotherWrapper() {
        val container = newContainer()
        val auto = DefaultSettings.resolveDxAuto(
            ContainerUtils.getDefaultContainerData().copy(dxwrapperAuto = true, dxwrapperAutoPick = "vkd3d"),
        )
        write(container, auto)

        assertEquals("vkd3d", container.dxWrapper)
        val read = ContainerUtils.toContainerData(container)
        assertTrue(read.dxwrapperAuto)
        assertEquals("vkd3d", read.dxwrapperAutoPick)

        // a data built from the defaults knows no pick: the game's stays
        write(container, ContainerUtils.getDefaultContainerData().copy(dxwrapperAuto = true, dxwrapper = "dxvk"))
        assertEquals("vkd3d", container.getExtra(ContainerUtils.EXTRA_DXWRAPPER_AUTO_PICK, ""))
        assertEquals("vkd3d", ContainerUtils.dxAutoPick(container))

        // a writer that knows nothing about Auto sets another wrapper: Auto goes off
        write(container, read.copy(dxwrapper = "dxvk"))
        assertEquals("0", container.getExtra(ContainerUtils.EXTRA_DXWRAPPER_AUTO, ""))
        assertEquals("dxvk", container.dxWrapper)
    }

    @Test
    fun onReadMigration_ofTheAutoMarker() {
        awaitUntil { PrefManager.dxWrapperAuto } // the defaults are Auto
        val dx12 = preFeatureContainer("STEAM_1").apply { dxWrapper = "vkd3d" }
        val read = ContainerUtils.toContainerData(dx12)
        assertTrue(read.dxwrapperAuto)
        assertEquals("vkd3d", read.dxwrapperAutoPick)
        assertEquals("vkd3d", read.dxwrapper)

        val ddraw = preFeatureContainer("STEAM_2").apply { dxWrapper = "cnc-ddraw" }
        assertFalse(ContainerUtils.toContainerData(ddraw).dxwrapperAuto)
    }

    // ---- the defaults are read only when needed ----

    @Test
    fun toContainerData_skipsTheDefaultsWhenNothingFollowsThem() {
        val boom: () -> ContainerData = { error("defaults were read") }

        val custom = newContainer()
        write(custom, ContainerUtils.getDefaultContainerData()) // no category flagged
        assertEquals("", custom.getExtra(ContainerUtils.EXTRA_DEFAULT_CATEGORIES, "<none>"))
        assertEquals("", ContainerUtils.toContainerData(custom, defaults = boom).defaultCategories)

        val html5 = newContainer("STEAM_2").apply { containerVariant = Container.CONTAINER_VARIANT_HTML5 }
        assertFalse(hasExtra(html5, ContainerUtils.EXTRA_DEFAULT_CATEGORIES))
        assertEquals("", ContainerUtils.toContainerData(html5, defaults = boom).defaultCategories)
    }

    @Test
    fun toContainerData_readsTheDefaultsOnce() {
        var reads = 0
        val counting: () -> ContainerData = { reads++; ContainerUtils.getDefaultContainerData() }

        ContainerUtils.toContainerData(defaultContainer("STEAM_1"), defaults = counting)
        assertEquals(1, reads)

        // also on the migration path, which needs them for the Auto marker, the set and the overlay
        reads = 0
        ContainerUtils.toContainerData(preFeatureContainer("STEAM_2"), defaults = counting)
        assertEquals(1, reads)
    }

    // ---- the migration pass ----

    @Test
    fun migrationPass_storesTheFlagsSoALaterDefaultsChangeIsFollowed() {
        val defaults = ContainerUtils.getDefaultContainerData()
        val newSize = if (defaults.screenSize == "800x600") "1024x768" else "800x600"
        val migrated = preFeatureContainer("STEAM_1")
        val missed = preFeatureContainer("STEAM_2") // control: the pass never saw it

        ContainerUtils.migrateDefaultMode(listOf(migrated), defaults)

        assertEquals(DefaultSettings.ALL, migrated.getExtra(ContainerUtils.EXTRA_DEFAULT_CATEGORIES, "<none>"))
        assertTrue(hasExtra(migrated, ContainerUtils.EXTRA_DXWRAPPER_AUTO))
        assertTrue(hasExtra(migrated, ContainerUtils.EXTRA_DXWRAPPER_AUTO_PICK))

        ContainerUtils.setDefaultContainerData(context, defaults.copy(screenSize = newSize))
        awaitUntil { PrefManager.screenSize == newSize }

        val followed = ContainerUtils.toContainerData(migrated)
        assertEquals(newSize, followed.screenSize)
        assertTrue(ConfigCategory.GENERAL in categories(followed))

        // what the on-read fallback cannot do: the old size now differs from the defaults, so General is custom
        val fallback = ContainerUtils.toContainerData(missed)
        assertEquals(defaults.screenSize, fallback.screenSize)
        assertFalse(ConfigCategory.GENERAL in categories(fallback))
        assertTrue(ConfigCategory.GRAPHICS in categories(fallback))
    }

    @Test
    fun migrationPass_leavesContainersThatHaveTheFlags() {
        val defaults = ContainerUtils.getDefaultContainerData()
        val custom = newContainer()
        write(custom, defaults) // equals the defaults, but the user made every category custom

        ContainerUtils.migrateDefaultMode(listOf(custom), defaults)

        assertEquals("", custom.getExtra(ContainerUtils.EXTRA_DEFAULT_CATEGORIES, "<none>"))
    }

    @Test
    fun migrationPass_givesHtml5AnEmptySet() {
        val html5 = newContainer().apply { containerVariant = Container.CONTAINER_VARIANT_HTML5 }

        ContainerUtils.migrateDefaultMode(listOf(html5), ContainerUtils.getDefaultContainerData())

        assertEquals("", html5.getExtra(ContainerUtils.EXTRA_DEFAULT_CATEGORIES, "<none>"))
    }

    // ---- "always use latest" at launch ----

    private fun sources(base: Map<String, List<String>> = emptyMap(), dxvk: List<String> = emptyList()) = LatestVersions.Sources(
        base = base,
        installed = ManifestComponentHelper.InstalledContentLists(
            dxvk = dxvk, vkd3d = emptyList(), box64 = emptyList(), wowBox64 = emptyList(),
            fexcore = emptyList(), wine = emptyList(), proton = emptyList(),
        ),
        installedDrivers = emptyList(),
        manifest = ManifestData(version = 1, updatedAt = null, items = emptyMap()),
    )

    private fun resolve(data: ContainerData, key: String, family: String, sources: LatestVersions.Sources) = runBlocking {
        LatestVersions.resolveKey(context, data, key, family, sources) { _, _ -> error("nothing to download") }
    }

    @Test
    fun launch_movesAPickerToTheNewestInstalledOfItsFamily() {
        val glibc = ContainerData(containerVariant = Container.GLIBC, wineVersion = "wine-9.2-x86_64", graphicsDriver = "turnip")

        val box64 = sources(base = mapOf("box64_version_entries" to listOf("0.3.2", "0.3.6")))
        assertEquals("0.3.6", resolve(glibc.copy(box64Version = "0.3.2"), LatestVersions.BOX64, ":", box64).box64Version)

        // the glibc driver stores "" for the first list entry
        val drivers = sources(base = mapOf("turnip_version_entries" to listOf("25.1.0", "25.2.0", "24.1.0")))
        assertEquals("25.2.0", resolve(glibc.copy(graphicsDriverVersion = ""), LatestVersions.DRIVER, ":", drivers).graphicsDriverVersion)
        val newestFirst = sources(base = mapOf("turnip_version_entries" to listOf("25.2.0", "24.1.0")))
        assertEquals("", resolve(glibc.copy(graphicsDriverVersion = "24.1.0"), LatestVersions.DRIVER, ":", newestFirst).graphicsDriverVersion)
    }

    @Test
    fun launch_dxvkSetsTheAsyncFlagsAndSkipsAPickerThatIsNotInUse() {
        val bionic = ContainerData(
            containerVariant = Container.BIONIC,
            wineVersion = "proton-10.0-arm64ec-2",
            graphicsDriver = "wrapper",
            dxwrapper = "dxvk",
            dxwrapperConfig = "version=2.4.1-0,async=0,asyncCache=0,vkd3dVersion=2.14.1",
        )
        val installed = sources(dxvk = listOf("2.4.1-0", "2.4.1-gplasync", "2.6.1-gplasync"))

        // the family was switched to GPLAsync: its newest installed build, with the flags the picker would set
        val resolved = resolve(bionic, LatestVersions.DXVK, ":gplasync", installed)
        assertEquals("version=2.6.1-gplasync,async=1,asyncCache=1,vkd3dVersion=2.14.1", resolved.dxwrapperConfig)

        // VKD3D is not the wrapper in use, and a family with no installed build keeps the version
        assertEquals(bionic, resolve(bionic, LatestVersions.VKD3D, ":", installed))
        assertEquals(bionic, resolve(bionic, LatestVersions.DXVK, ":sarek", installed))
    }

    // ---- writers ----

    @Test
    fun write_dropsOnlyTheEditedCategory() {
        val container = defaultContainer()
        val size = if (container.screenSize == "800x600") "1024x768" else "800x600"

        write(container, ContainerUtils.toContainerData(container).copy(screenSize = size))

        val read = ContainerUtils.toContainerData(container)
        assertEquals(size, read.screenSize)
        assertEquals(ConfigCategory.entries.toSet() - ConfigCategory.GENERAL, categories(read))
    }

    @Test
    fun leaveDefaultMode_keepsADirectWrite() {
        val container = defaultContainer()
        val size = if (container.screenSize == "800x600") "1024x768" else "800x600"

        container.screenSize = size // as OptimizeApplier does, past applyToContainer
        ContainerUtils.leaveDefaultMode(container, ConfigCategory.GENERAL)

        val read = ContainerUtils.toContainerData(container)
        assertEquals(size, read.screenSize)
        assertEquals(ConfigCategory.entries.toSet() - ConfigCategory.GENERAL, categories(read))
    }

    // ---- direct writers at launch ----

    private fun sync(container: Container) = runBlocking { ContainerUtils.syncFollowedSettings(context, container) { _, _ -> } }

    private fun bionicDefaultContainer(id: String): Container {
        PrefManager.containerVariant = Container.BIONIC
        awaitUntil { PrefManager.containerVariant == Container.BIONIC }
        return defaultContainer(id)
    }

    private fun applyBionicSteamFix(container: Container) = ContainerUtils.keepDirectWrites(container) {
        BionicSteamClientFix().apply(context, "3602270", "", "", container)
    }

    @Test
    fun keepDirectWrites_gameFixSurvivesTheNextLaunchSync() {
        val container = bionicDefaultContainer("STEAM_3602270")
        sync(container) // launch 1
        applyBionicSteamFix(container)
        assertEquals(ConfigCategory.entries.toSet() - ConfigCategory.GENERAL, categories(ContainerUtils.toContainerData(container)))
        container.setNeedsUnpacking(false) // the end of the first boot
        container.saveData()

        sync(container) // launch 2
        applyBionicSteamFix(container)

        assertTrue(container.isLaunchBionicSteamSetting)
        assertFalse(container.isNeedsUnpacking)
    }

    @Test
    fun componentUpdate_survivesTheNextLaunchSync() {
        val container = bionicDefaultContainer("STEAM_6")
        sync(container) // launch 1
        val newer = "2699-gn-1"
        val updates = listOf(ComponentUpdates.PendingUpdate(ComponentUpdates.Component.FEXCORE, container.getFEXCoreVersion(), newer))

        assertEquals(updates, ComponentUpdates.write(container, updates, running = false))
        sync(container) // launch 2

        assertEquals(newer, container.getFEXCoreVersion())
        assertEquals(ConfigCategory.entries.toSet() - ConfigCategory.EMULATION, categories(ContainerUtils.toContainerData(container)))
    }

    @Test
    fun keepDirectWrites_leavesAnUntouchedContainerInDefaultMode() {
        val container = defaultContainer()
        ContainerUtils.keepDirectWrites(container) {}
        assertEquals(DefaultSettings.ALL, container.getExtra(ContainerUtils.EXTRA_DEFAULT_CATEGORIES, ""))
    }

    @Test
    fun keepDirectWrites_versionAFixPinsStopsFollowingLatest() {
        PrefManager.latestVersions = "dxvk=:"
        awaitUntil { PrefManager.latestVersions == "dxvk=:" }
        val container = bionicDefaultContainer("STEAM_5")
        assertEquals("dxvk=:", container.getExtra(ContainerUtils.EXTRA_LATEST_VERSIONS, ""))

        ContainerUtils.keepDirectWrites(container) {
            container.dxWrapperConfig = KeyValueSet(container.dxWrapperConfig).put("version", "2.4.1-wowfix-1").toString()
        }

        assertEquals("", container.getExtra(ContainerUtils.EXTRA_LATEST_VERSIONS, "<none>"))
        sync(container) // the next launch
        assertEquals("2.4.1-wowfix-1", KeyValueSet(container.dxWrapperConfig).get("version"))
    }

    @Test
    fun keepDirectWrites_seesAWrapperSetWhileAutoIsOn() {
        val container = defaultContainer()
        assertEquals("1", container.getExtra(ContainerUtils.EXTRA_DXWRAPPER_AUTO, ""))

        ContainerUtils.keepDirectWrites(container) { container.dxWrapper = "wined3d" }

        assertEquals("0", container.getExtra(ContainerUtils.EXTRA_DXWRAPPER_AUTO, ""))
        assertFalse(ConfigCategory.GRAPHICS in categories(ContainerUtils.toContainerData(container, followDefaults = false)))
    }

    @Test
    fun keepDirectWrites_dropsTheAutoMarkerOfACustomGraphicsTab() {
        val container = defaultContainer()
        ContainerUtils.leaveDefaultMode(container, ConfigCategory.GRAPHICS)
        assertEquals("1", container.getExtra(ContainerUtils.EXTRA_DXWRAPPER_AUTO, ""))

        ContainerUtils.keepDirectWrites(container) { container.dxWrapper = "wined3d" }

        assertEquals("0", container.getExtra(ContainerUtils.EXTRA_DXWRAPPER_AUTO, ""))
    }

    @Test
    fun quickMenuNeuralscaleWrite_survivesTheNextLaunchSync() {
        val container = bionicDefaultContainer("STEAM_4")
        sync(container) // launch 1

        persistQuickMenu(container, NeuralscaleSettings.EXTRA_ANTI_THROTTLE, "true") // belongs to no category
        assertEquals(DefaultSettings.ALL, container.getExtra(ContainerUtils.EXTRA_DEFAULT_CATEGORIES, ""))
        persistQuickMenu(container, NeuralscaleSettings.EXTRA_BACKEND, NeuralscaleSettings.BACKEND_AUTO)
        sync(container) // launch 2

        assertEquals(NeuralscaleSettings.BACKEND_AUTO, container.getExtra(NeuralscaleSettings.EXTRA_BACKEND, ""))
        assertEquals(
            ConfigCategory.entries.toSet() - ConfigCategory.GRAPHICS,
            categories(ContainerUtils.toContainerData(container, followDefaults = false)),
        )
    }

    // ---- a config that pins a version ----

    @Test
    fun knownConfig_pinnedVersionStopsFollowingLatest() {
        val container = newContainer()
        write(
            container,
            ContainerUtils.getDefaultContainerData().copy(
                containerVariant = Container.BIONIC,
                wineVersion = "proton-10.0-arm64ec-2",
                graphicsDriver = "wrapper",
                dxwrapper = "dxvk",
                dxwrapperConfig = "version=3.1.1-0,async=0,asyncCache=0,vkd3dVersion=2.14.1",
                latestVersions = "dxvk=:,vkd3d=:",
            ),
        )
        val known = ContainerUtils.applyBestConfigMapToContainerData(
            ContainerUtils.toContainerData(container),
            mapOf("dxwrapperConfig" to "version=2.4.1-gplasync,async=1,asyncCache=1,vkd3dVersion=2.14.1"),
        )
        write(container, known)

        // the version the config left alone still follows
        assertEquals("vkd3d=:", ContainerUtils.toContainerData(container, followDefaults = false).latestVersions)
    }

    @Test
    fun knownConfig_pinnedVersionSurvivesInDefaultMode() {
        PrefManager.latestVersions = "dxvk=:"
        awaitUntil { PrefManager.latestVersions == "dxvk=:" }
        val container = bionicDefaultContainer("STEAM_2")
        val current = ContainerUtils.toContainerData(container)
        val pinned = KeyValueSet(current.dxwrapperConfig).put("version", "1.10.3").put("async", "0").put("asyncCache", "0").toString()
        write(container, ContainerUtils.applyBestConfigMapToContainerData(current, mapOf("dxwrapperConfig" to pinned)))

        val read = ContainerUtils.toContainerData(container)
        assertEquals("1.10.3", KeyValueSet(read.dxwrapperConfig).get("version"))
        assertFalse(ConfigCategory.GRAPHICS in categories(read))
    }

    private fun known(c: Container): String = ContainerUtils.toContainerData(c).knownConfigCategories

    /** A default container with a known config applied that changes only Advanced's startup selection. */
    private fun knownConfigContainer(tweak: (ContainerData) -> ContainerData = { it }): Container = defaultContainer().also { c ->
        val data = ContainerUtils.toContainerData(c)
        val other = (data.startupSelection.toInt() + 1) % 3
        write(c, tweak(ContainerUtils.applyKnownConfigToContainerData(data, mapOf("startupSelection" to other))))
    }

    @Test
    fun knownConfig_recordsTheCategoriesItChanged() {
        val c = knownConfigContainer()

        assertEquals("advanced", known(c))
        assertFalse(ConfigCategory.ADVANCED in categories(ContainerUtils.toContainerData(c)))
    }

    @Test
    fun knownConfig_recordIsClearedWhenTheCategoryFollowsTheDefaultsAgain() {
        val c = knownConfigContainer()
        write(c, DefaultSettings.useDefaults(ContainerUtils.toContainerData(c), ConfigCategory.ADVANCED, ContainerUtils.getDefaultContainerData()))

        assertFalse(hasExtra(c, ContainerUtils.EXTRA_KNOWN_CONFIG_CATEGORIES))
        assertEquals("", known(c))
    }

    @Test
    fun knownConfig_recordSurvivesAHandEditAndAPlainConfigApply() {
        val c = knownConfigContainer()
        val data = ContainerUtils.toContainerData(c)
        write(c, data.copy(cpuList = if (data.cpuList == "0") "1" else "0"))
        val third = (ContainerUtils.toContainerData(c).startupSelection.toInt() + 1) % 3
        write(c, ContainerUtils.applyBestConfigMapToContainerData(ContainerUtils.toContainerData(c), mapOf("startupSelection" to third)))

        assertEquals("advanced", known(c))
    }

    @Test
    fun knownConfig_aTweakAfterTheConfigIsNotCredited() {
        // as the Samsung tweak in createNewContainer
        val c = knownConfigContainer { it.copy(envVars = (it.envVars + " FD_DEV_FEATURES=x").trim()) }

        assertEquals("advanced", known(c))
        assertFalse(ConfigCategory.ENVIRONMENT in categories(ContainerUtils.toContainerData(c)))
    }

    @Test
    fun mergeConfigurations_keepsTheKnownConfigRecord() {
        val merged = IntentLaunchManager.mergeConfigurations(ContainerData(knownConfigCategories = "graphics"), ContainerData(language = "japanese"))

        assertEquals("graphics", merged.knownConfigCategories)
    }

    @Test
    fun suggestionRestore_followsLatestAgain() {
        val before = ContainerUtils.getDefaultContainerData().copy(
            dxwrapperConfig = "version=3.1.1-0,async=0,asyncCache=0,vkd3dVersion=2.14.1",
            latestVersions = "dxvk=:,vkd3d=:",
        )
        val applied = ContainerUtils.applyBestConfigMapToContainerData(
            before,
            mapOf("dxwrapperConfig" to "version=2.4.1,async=0,asyncCache=0,vkd3dVersion=2.14.1"),
        )
        assertEquals("vkd3d=:", applied.latestVersions)
        // the user turns VKD3D's "latest" off between apply and restore: that stays off
        val live = applied.copy(latestVersions = "")
        val restored = ContainerUtils.applyBestConfigMapToContainerData(live, mapOf("dxwrapperConfig" to before.dxwrapperConfig))

        assertEquals("dxvk=:", SupportSuggestionApplier.withRestoredLatest(live, restored, before.latestVersions).latestVersions)
        // a snapshot written before the field existed
        assertEquals("", SupportSuggestionApplier.withRestoredLatest(live, restored, null).latestVersions)
    }

    // applyEdits as every restore calls it (suggestion, component, optimizer), on a real container
    @Test
    fun restore_followsLatestAndTheDefaultsAgain() = runBlocking {
        // not a Vortek-like driver: applying the config asks the GPU's Vulkan version through a native library
        PrefManager.graphicsDriver = "turnip"
        awaitUntil { PrefManager.graphicsDriver == "turnip" }
        PrefManager.latestVersions = "dxvk=:"
        awaitUntil { PrefManager.latestVersions == "dxvk=:" }
        // versions the app ships: applyEdits refuses a config whose components are not installed
        PrefManager.box64Version = "0.3.6"
        PrefManager.fexcoreVersion = "2605"
        awaitUntil { PrefManager.box64Version == "0.3.6" && PrefManager.fexcoreVersion == "2605" }
        val container = defaultContainer()
        // custom with the defaults' values, and not touched by the restore: stays custom
        ContainerUtils.leaveDefaultMode(container, ConfigCategory.CONTROLLER)
        val before = ContainerUtils.toContainerData(container)
        val version = KeyValueSet(before.dxwrapperConfig).get("version")
        val pinned = KeyValueSet(before.dxwrapperConfig).put("version", "1.10.3").toString()
        write(container, ContainerUtils.applyBestConfigMapToContainerData(before, mapOf("dxwrapperConfig" to pinned)))
        val applied = ContainerUtils.toContainerData(container)
        assertEquals("", applied.latestVersions)
        assertFalse(ConfigCategory.GRAPHICS in categories(applied))

        val result = SupportSuggestionApplier.applyEdits(
            context = context,
            container = container,
            live = applied,
            edits = listOf(SupportSuggestionApplier.Edit("dxwrapperConfig.version", null, version)),
            onProgress = { _, _ -> },
            beforeSave = {},
            source = "test",
            latestBefore = before.latestVersions,
            categoriesBefore = before.defaultCategories,
        )

        assertEquals(SupportSuggestionApplier.Result.Done, result)
        val read = ContainerUtils.toContainerData(container, followDefaults = false)
        assertEquals("dxvk=:", read.latestVersions)
        assertEquals(ConfigCategory.entries.toSet() - ConfigCategory.CONTROLLER, categories(read))
    }

    // the two data steps of applyEdits; a wrapper edit is what a VKD3D support component writes
    private fun edit(container: Container, wrapper: String, before: ContainerData? = null, autoBefore: Boolean? = null) {
        val live = ContainerUtils.toContainerData(container)
        val edits = listOf(SupportSuggestionApplier.Edit("dxwrapper", null, wrapper))
        write(
            container,
            SupportSuggestionApplier.withRestoredLatest(
                live,
                ContainerUtils.applyBestConfigMapToContainerData(live, SupportSuggestionApplier.updatesFor(live, edits)),
                before?.latestVersions,
                before?.defaultCategories,
                autoBefore,
            ),
        )
    }

    @Test
    fun restore_ofAWrapperEdit_bringsBackAutoAndTheDefaults() {
        val container = defaultContainer()
        val before = ContainerUtils.toContainerData(container)
        assertTrue(before.dxwrapperAuto)
        assertEquals("dxvk", before.dxwrapper)

        edit(container, "vkd3d")
        val applied = ContainerUtils.toContainerData(container, followDefaults = false)
        assertFalse(applied.dxwrapperAuto)
        assertFalse(ConfigCategory.GRAPHICS in categories(applied))

        // a snapshot written before the marker was stored restores the value only
        edit(container, before.dxwrapper, before)
        val old = ContainerUtils.toContainerData(container, followDefaults = false)
        assertEquals("dxvk", old.dxwrapper)
        assertFalse(old.dxwrapperAuto)

        edit(container, "vkd3d")
        edit(container, before.dxwrapper, before, autoBefore = true)
        val restored = ContainerUtils.toContainerData(container, followDefaults = false)
        assertEquals("dxvk", restored.dxwrapper)
        assertTrue(restored.dxwrapperAuto)
        assertEquals(ConfigCategory.entries.toSet(), categories(restored))

        // Auto was off before the apply: it stays off
        edit(container, "vkd3d")
        edit(container, before.dxwrapper, before, autoBefore = false)
        assertFalse(ContainerUtils.toContainerData(container, followDefaults = false).dxwrapperAuto)
    }

    private fun leverRecord(before: ContainerData, vararg entries: Pair<String, String>) = JSONObject().apply {
        put("type", Lever.TYPE_CONTAINER)
        put("index", 0)
        put("before", JSONArray().apply { entries.forEach { (key, value) -> put(JSONObject().put("key", key).put("value", value)) } })
        put("latestVersions", before.latestVersions)
        put("defaultCategories", before.defaultCategories)
        put("dxwrapperAuto", before.dxwrapperAuto)
    }

    // the optimizer's direct write as OptimizeApplier.applyContainer does it, reverted through revertLevers
    @Test
    fun optimizerRevert_ofScreenSize_followsTheDefaultsAgain() = runBlocking {
        val container = defaultContainer()
        // custom with the defaults' values, and not touched by the revert: stays custom
        ContainerUtils.leaveDefaultMode(container, ConfigCategory.CONTROLLER)
        val before = ContainerUtils.toContainerData(container)
        val record = leverRecord(before, "screenSize" to before.screenSize)
        container.screenSize = if (before.screenSize == "800x600") "1024x768" else "800x600"
        ContainerUtils.leaveDefaultMode(container, ConfigCategory.GENERAL)
        container.saveData()
        assertFalse(ConfigCategory.GENERAL in categories(ContainerUtils.toContainerData(container, followDefaults = false)))

        assertTrue(OptimizeReverter.revertLevers(context, container, listOf(record)))

        val read = ContainerUtils.toContainerData(container, followDefaults = false)
        assertEquals(before.screenSize, read.screenSize)
        assertEquals(ConfigCategory.entries.toSet() - ConfigCategory.CONTROLLER, categories(read))
    }

    @Test
    fun optimizerRevert_ofScreenSize_staysCustomWhenTheValueIsNotTheDefaults() = runBlocking {
        val container = defaultContainer()
        val before = ContainerUtils.toContainerData(container)
        // the user changed the General defaults after the apply
        val record = leverRecord(before, "screenSize" to "1024x768")
        PrefManager.screenSize = "800x600"
        awaitUntil { PrefManager.screenSize == "800x600" }
        ContainerUtils.leaveDefaultMode(container, ConfigCategory.GENERAL)
        container.saveData()

        assertTrue(OptimizeReverter.revertLevers(context, container, listOf(record)))

        val read = ContainerUtils.toContainerData(container, followDefaults = false)
        assertEquals("1024x768", read.screenSize)
        assertFalse(ConfigCategory.GENERAL in categories(read))
    }

    // a config edit and a direct write in one category: the edit is restored while the extra still differs
    @Test
    fun optimizerRevert_ofPresentModeAndOutputResolution_followsTheDefaultsAgain() = runBlocking {
        // not a Vortek-like driver: applying the config asks the GPU's Vulkan version through a native library
        PrefManager.graphicsDriver = "turnip"
        awaitUntil { PrefManager.graphicsDriver == "turnip" }
        PrefManager.box64Version = "0.3.6"
        PrefManager.fexcoreVersion = "2605"
        awaitUntil { PrefManager.box64Version == "0.3.6" && PrefManager.fexcoreVersion == "2605" }
        val container = defaultContainer()
        val before = ContainerUtils.toContainerData(container)
        val mode = KeyValueSet(before.graphicsDriverConfig).get("presentMode")
        val record = leverRecord(
            before,
            OptimizeApplier.PRESENT_MODE_KEY to mode,
            OptimizeApplier.OUTPUT_RESOLUTION_KEY to before.gamescopeOutputResolution,
        )
        val applied = SupportSuggestionApplier.applyEdits(
            context = context,
            container = container,
            live = before,
            edits = listOf(SupportSuggestionApplier.Edit(OptimizeApplier.PRESENT_MODE_KEY, null, if (mode == "fifo") "mailbox" else "fifo")),
            onProgress = { _, _ -> },
            beforeSave = {},
            source = "test",
        )
        assertEquals(SupportSuggestionApplier.Result.Done, applied)
        container.putExtra(
            OptimizeApplier.OUTPUT_RESOLUTION_KEY,
            if (before.gamescopeOutputResolution == "device") "off" else "device",
        )
        ContainerUtils.leaveDefaultMode(container, ConfigCategory.GRAPHICS)
        container.saveData()
        assertFalse(ConfigCategory.GRAPHICS in categories(ContainerUtils.toContainerData(container, followDefaults = false)))

        assertTrue(OptimizeReverter.revertLevers(context, container, listOf(record)))

        val read = ContainerUtils.toContainerData(container, followDefaults = false)
        assertEquals(before.gamescopeOutputResolution, read.gamescopeOutputResolution)
        assertEquals(mode, KeyValueSet(read.graphicsDriverConfig).get("presentMode"))
        assertEquals(ConfigCategory.entries.toSet(), categories(read))
    }

    // as parseContainerConfig builds it: a version the intent does not name is ""
    private fun intentOverride(base: ContainerData) =
        base.copy(dxwrapperConfig = "", box64Version = "", graphicsDriverVersion = "")

    @Test
    fun intentOverride_namedVersionStopsFollowingLatest() {
        PrefManager.latestVersions = "dxvk=:"
        awaitUntil { PrefManager.latestVersions == "dxvk=:" }
        val container = bionicDefaultContainer("STEAM_6")
        val base = ContainerUtils.toContainerData(container)

        write(container, IntentLaunchManager.mergeConfigurations(base, intentOverride(base).copy(dxwrapperConfig = "version=1.10.3")))

        val read = ContainerUtils.toContainerData(container, followDefaults = false)
        assertEquals("", read.latestVersions)
        assertEquals("1.10.3", KeyValueSet(read.dxwrapperConfig).get("version"))
    }

    @Test
    fun intentOverride_savedKeepsDefaultModeAndLatest() {
        PrefManager.latestVersions = "dxvk=:"
        awaitUntil { PrefManager.latestVersions == "dxvk=:" }
        val container = bionicDefaultContainer("STEAM_3")
        val base = ContainerUtils.toContainerData(container)
        val size = if (base.screenSize == "800x600") "1024x768" else "800x600"

        write(container, IntentLaunchManager.mergeConfigurations(base, intentOverride(base).copy(screenSize = size)))

        val read = ContainerUtils.toContainerData(container)
        assertEquals("dxvk=:", read.latestVersions)
        // the merge itself does not carry graphicsDriverConfig, so Graphics and Wine turn custom with General
        assertFalse(ConfigCategory.GENERAL in categories(read))
        assertTrue(ConfigCategory.EMULATION in categories(read))
    }

    // ---- an Optimize lever applied outside a launch: the stored fields can be older than the defaults ----

    /** The real apply of one container lever; the records as they are persisted between apply and revert. */
    private suspend fun applyLever(container: Container, vararg set: Pair<String, String>): List<JSONObject> {
        PrefManager.box64Version = "0.3.6"
        PrefManager.fexcoreVersion = "2605"
        awaitUntil { PrefManager.box64Version == "0.3.6" && PrefManager.fexcoreVersion == "2605" }
        val rungDir = File.createTempFile("rung_", null).apply { delete() }.also { dirs += it }
        val rung = Rung(
            raw = JSONObject(), rungId = "r", version = "1", profile = "p", cls = null, leverClasses = emptyList(),
            order = 0, remaining = 0, isFpsCap = false, outcome = null, visualCostId = null, visualCostEn = null,
            levers = listOf(Lever.ContainerSet(set.toList())), expiresAtMillis = null,
        )
        val outcome = OptimizeApplier.apply(context, container, PathRoots(null, null, null), rungDir, rung)
        assertTrue("applied: $outcome", outcome is ApplyOutcome.Applied)
        return (outcome as ApplyOutcome.Applied).levers.map { JSONObject(it.toString()) }
    }

    @Test
    fun optimizeScreenSizeLever_afterTheDefaultsChanged_keepsAndRestoresTheFollowedValues() = runBlocking {
        val container = defaultContainer()
        val stored = ContainerUtils.toContainerData(container)
        val audio = if (stored.audioDriver == "alsa") "pulseaudio" else "alsa"
        val size = if (stored.screenSize == "1024x768") "1920x1080" else "1024x768"
        // no launch since: the container still stores the old defaults
        PrefManager.audioDriver = audio
        PrefManager.screenSize = size
        awaitUntil { PrefManager.audioDriver == audio && PrefManager.screenSize == size }

        val records = applyLever(container, "screenSize" to "800x600")

        val applied = ContainerUtils.toContainerData(container, followDefaults = false)
        assertEquals("800x600", applied.screenSize)
        assertEquals(audio, applied.audioDriver)
        assertEquals(ConfigCategory.entries.toSet() - ConfigCategory.GENERAL, categories(applied))

        assertTrue(OptimizeReverter.revertLevers(context, container, records))

        val read = ContainerUtils.toContainerData(container, followDefaults = false)
        assertEquals(size, read.screenSize)
        assertEquals(audio, read.audioDriver)
        assertEquals(ConfigCategory.entries.toSet(), categories(read))
    }

    @Test
    fun optimizeOutputResolutionLever_afterTheDefaultsChanged_keepsAndRestoresTheFollowedValues() = runBlocking {
        val container = defaultContainer()
        val stored = ContainerUtils.toContainerData(container)
        val output = if (stored.gamescopeOutputResolution == "device") "off" else "device"
        val sharpness = if (stored.sharpnessLevel == 37) 38 else 37
        PrefManager.gamescopeOutputResolution = output
        PrefManager.sharpnessLevel = sharpness
        awaitUntil { PrefManager.gamescopeOutputResolution == output && PrefManager.sharpnessLevel == sharpness }

        val records = applyLever(container, "extras.${OptimizeApplier.OUTPUT_RESOLUTION_KEY}" to "800x600")

        val applied = ContainerUtils.toContainerData(container, followDefaults = false)
        assertEquals("800x600", applied.gamescopeOutputResolution)
        assertEquals(sharpness, applied.sharpnessLevel)
        assertEquals(ConfigCategory.entries.toSet() - ConfigCategory.GRAPHICS, categories(applied))

        assertTrue(OptimizeReverter.revertLevers(context, container, records))

        val read = ContainerUtils.toContainerData(container, followDefaults = false)
        assertEquals(output, read.gamescopeOutputResolution)
        assertEquals(sharpness, read.sharpnessLevel)
        assertEquals(ConfigCategory.entries.toSet(), categories(read))
    }

    // ---- Graphics and Emulation on another variant or arch: the defaults have nothing to compare them with ----

    private fun otherVariant(defaults: ContainerData) =
        if (defaults.containerVariant.equals(Container.GLIBC, ignoreCase = true)) Container.BIONIC else Container.GLIBC

    /** General custom on the other variant; every other category follows the defaults. */
    private fun otherVariantContainer(defaults: ContainerData): Container = newContainer().also {
        write(
            it,
            defaults.copy(
                containerVariant = otherVariant(defaults),
                defaultCategories = DefaultSettings.format(ConfigCategory.entries.toSet() - ConfigCategory.GENERAL),
            ),
        )
    }

    @Test
    fun optimizeRevert_onAnotherVariant_leavesGraphicsCustom() = runBlocking {
        val defaults = ContainerUtils.getDefaultContainerData()
        val container = otherVariantContainer(defaults)
        val before = ContainerUtils.toContainerData(container)
        assertTrue(ConfigCategory.GRAPHICS in categories(before))

        val records = applyLever(
            container,
            "extras.${OptimizeApplier.OUTPUT_RESOLUTION_KEY}" to if (before.gamescopeOutputResolution == "device") "off" else "device",
        )
        // the Graphics tab is custom now: the user changes a setting in it and saves the dialog
        write(container, ContainerUtils.toContainerData(container).copy(sharpnessLevel = 37))

        assertTrue(OptimizeReverter.revertLevers(context, container, records))

        val reverted = ContainerUtils.toContainerData(container, followDefaults = false)
        assertEquals(before.gamescopeOutputResolution, reverted.gamescopeOutputResolution)
        assertFalse(ConfigCategory.GRAPHICS in categories(reverted))
        // the defaults move to the game's variant: the user's value is still the game's
        PrefManager.containerVariant = otherVariant(defaults)
        awaitUntil { PrefManager.containerVariant == otherVariant(defaults) }
        assertEquals(37, ContainerUtils.toContainerData(container).sharpnessLevel)
    }

    @Test
    fun suggestionRestore_onAnotherVariant_leavesGraphicsCustom() {
        val defaults = ContainerUtils.getDefaultContainerData()
        val container = otherVariantContainer(defaults)
        val before = ContainerUtils.toContainerData(container)
        fun setWrapper(wrapper: String, snapshot: ContainerData?) {
            val live = ContainerUtils.toContainerData(container)
            val edits = listOf(SupportSuggestionApplier.Edit("dxwrapper", null, wrapper))
            write(
                container,
                SupportSuggestionApplier.withRestoredLatest(
                    live,
                    ContainerUtils.applyBestConfigMapToContainerData(live, SupportSuggestionApplier.updatesFor(live, edits)),
                    snapshot?.latestVersions,
                    snapshot?.defaultCategories,
                    snapshot?.dxwrapperAuto,
                ),
            )
        }
        setWrapper(if (before.dxwrapper == "vkd3d") "dxvk" else "vkd3d", null)
        // the user changes a Graphics setting in the dialog and saves
        write(container, DefaultSettings.toCustom(ContainerUtils.toContainerData(container), ConfigCategory.GRAPHICS).copy(sharpnessLevel = 37))

        setWrapper(before.dxwrapper, before)

        val restored = ContainerUtils.toContainerData(container, followDefaults = false)
        assertEquals(before.dxwrapper, restored.dxwrapper)
        assertEquals(37, restored.sharpnessLevel)
        assertFalse(ConfigCategory.GRAPHICS in categories(restored))
    }

    @Test
    fun rejoinDefaultMode_withGeneralFollowingTheDefaults_comparesGraphicsOnTheDefaultsVariant() {
        val container = defaultContainer()
        // the defaults moved to another variant since the last launch: the container still stores the old one,
        // but General, Graphics and Emulation together take the defaults'
        val variant = otherVariant(ContainerUtils.getDefaultContainerData())
        PrefManager.containerVariant = variant
        awaitUntil { PrefManager.containerVariant == variant }
        val defaults = ContainerUtils.getDefaultContainerData()
        ContainerUtils.leaveDefaultMode(container, ConfigCategory.GRAPHICS)
        assertFalse(ConfigCategory.GRAPHICS in categories(ContainerUtils.toContainerData(container, followDefaults = false)))

        ContainerUtils.rejoinDefaultMode(container, setOf(ConfigCategory.GRAPHICS))

        assertTrue(ConfigCategory.GRAPHICS in categories(ContainerUtils.toContainerData(container, followDefaults = false)))
        assertEquals(defaults.containerVariant, ContainerUtils.toContainerData(container).containerVariant)

        // values that differ from the defaults stay custom
        ContainerUtils.leaveDefaultMode(container, ConfigCategory.GRAPHICS)
        container.putExtra(OptimizeApplier.OUTPUT_RESOLUTION_KEY, if (defaults.gamescopeOutputResolution == "device") "off" else "device")
        ContainerUtils.rejoinDefaultMode(container, setOf(ConfigCategory.GRAPHICS))
        assertFalse(ConfigCategory.GRAPHICS in categories(ContainerUtils.toContainerData(container, followDefaults = false)))
    }

    // ---- Auto DX detection at launch ----

    private fun gameDir(): File = File.createTempFile("game_", null).apply { delete(); mkdirs() }.also { dirs += it }

    private fun exe(dir: File, path: String, vararg imports: String) = File(dir, path).run {
        parentFile!!.mkdirs()
        writeBytes(SyntheticPe.build(PeVersionReader.MACHINE_AMD64, imports = imports.toList()))
    }

    /** A custom game's container on the defaults. */
    private fun customContainer(dir: File, exe: String): Container = defaultContainer("CUSTOM_GAME_1").apply {
        drives = "A:${dir.path}"
        executablePath = exe
    }

    /** A: is the game folder, as getOrCreateContainer maps it before detection runs. */
    private fun steamContainer(dir: File, gui: Boolean): Container = defaultContainer("STEAM_1").apply {
        drives = "A:${dir.path}"
        executablePath = ""
        setLaunchBionicSteam(false)
        setLaunchRealSteam(true)
        setSteamType(if (gui) Container.STEAM_TYPE_NORMAL else Container.STEAM_TYPE_HEADLESS)
    }

    /** Witcher 3 on Steam: the default launch option is the DX12 exe, getInstalledExe the DX11 one. */
    private fun withWitcherSteam(block: (File) -> Unit) {
        val dir = witcherSteamDir()
        mockkObject(SteamService.Companion)
        try {
            every { SteamService.getAppDirPath(1) } returns dir.path
            every { SteamService.getWindowsLaunchInfos(1) } returns listOf(
                LaunchInfo(
                    executable = "bin\\x64_dx12\\witcher3.exe",
                    workingDir = "",
                    description = "",
                    type = "default",
                    configOS = EnumSet.of(OS.windows),
                    configArch = OSArch.Arch64,
                ),
            )
            every { SteamService.getInstalledExe(1) } returns "bin/x64/witcher3.exe"
            every { SteamService.getAppInfoOf(1) } returns mockk(relaxed = true)
            block(dir)
        } finally {
            unmockkObject(SteamService.Companion)
        }
    }

    private fun detect(c: Container) = runBlocking { ContainerUtils.detectDxAutoPick(c, c.id) }

    private fun pick(c: Container) = c.getExtra(ContainerUtils.EXTRA_DXWRAPPER_AUTO_PICK, "<none>")

    @Test
    fun detect_movesAutoToVkd3dAndGraphicsStaysDefault() {
        awaitUntil { PrefManager.dxWrapperAuto }
        val dir = gameDir()
        exe(dir, "bin/x64_dx12/game.exe", "kernel32.dll", "d3d12.dll")
        val container = customContainer(dir, "bin/x64_dx12/game.exe")

        detect(container)
        sync(container)

        assertEquals("vkd3d", container.dxWrapper)
        assertEquals("vkd3d", ContainerUtils.dxAutoPick(container))
        val read = ContainerUtils.toContainerData(container)
        assertTrue(read.dxwrapperAuto)
        assertEquals("vkd3d", read.dxwrapper)
        assertTrue(ConfigCategory.GRAPHICS in categories(read))
    }

    @Test
    fun detect_keepsAnExplicitWrapper() {
        awaitUntil { PrefManager.dxWrapperAuto }
        val dir = gameDir()
        exe(dir, "bin/x64_dx12/game.exe", "d3d12.dll")
        val container = customContainer(dir, "bin/x64_dx12/game.exe")
        write(container, ContainerUtils.toContainerData(container).copy(dxwrapper = "wined3d"))

        detect(container)

        assertEquals("wined3d", container.dxWrapper)
        assertEquals("vkd3d", pick(container))
        assertFalse(ContainerUtils.toContainerData(container).dxwrapperAuto)
        assertTrue(hasExtra(container, ContainerUtils.EXTRA_DXWRAPPER_AUTO_DETECT))
    }

    @Test
    fun detect_keepsAMigratedWined3dPick() {
        awaitUntil { PrefManager.dxWrapperAuto }
        val dir = gameDir()
        exe(dir, "game.exe", "d3d12.dll")
        val c = preFeatureContainer("CUSTOM_GAME_1").apply {
            dxWrapper = "wined3d"
            drives = "A:${dir.path}"
            executablePath = "game.exe"
        }
        ContainerUtils.migrateDefaultMode(listOf(c), ContainerUtils.getDefaultContainerData())
        assertEquals("wined3d", pick(c))
        assertEquals("1", c.getExtra(ContainerUtils.EXTRA_DXWRAPPER_AUTO, ""))

        detect(c)

        assertEquals("wined3d", c.dxWrapper)
        assertEquals("wined3d", pick(c))
    }

    @Test
    fun detect_customGraphicsOnAutoMovesAndStaysAuto() {
        awaitUntil { PrefManager.dxWrapperAuto }
        val dir = gameDir()
        exe(dir, "game.exe", "d3d12.dll")
        val container = customContainer(dir, "game.exe")
        write(container, DefaultSettings.toCustom(ContainerUtils.toContainerData(container), ConfigCategory.GRAPHICS))

        detect(container)
        write(container, ContainerUtils.toContainerData(container, followDefaults = false))

        assertEquals("vkd3d", container.dxWrapper)
        assertEquals("1", container.getExtra(ContainerUtils.EXTRA_DXWRAPPER_AUTO, ""))
    }

    @Test
    fun detect_aD3D11ExeDecidesAlone() {
        awaitUntil { PrefManager.dxWrapperAuto }
        val dir = gameDir()
        exe(dir, "game.exe", "d3d11.dll")
        exe(dir, "bin/x64_dx12/other.exe", "d3d12.dll")
        val container = customContainer(dir, "game.exe")

        detect(container)

        assertEquals("", pick(container))
        assertEquals("dxvk", container.dxWrapper)
        assertTrue(hasExtra(container, ContainerUtils.EXTRA_DXWRAPPER_AUTO_DETECT))
    }

    @Test
    fun detect_aStubLauncherFindsTheD3D12ExeBelow() {
        awaitUntil { PrefManager.dxWrapperAuto }
        val dir = gameDir()
        exe(dir, "launcher.exe", "kernel32.dll")
        exe(dir, "bin/x64_dx12/witcher3.exe", "d3d12.dll")
        val container = customContainer(dir, "launcher.exe")

        detect(container)

        assertEquals("vkd3d", pick(container))
    }

    @Test
    fun detect_aStubLauncherReDetectsWhenAnExeBelowItChanges() {
        awaitUntil { PrefManager.dxWrapperAuto }
        val dir = gameDir()
        exe(dir, "launcher.exe", "kernel32.dll")
        exe(dir, "bin/game.exe", "d3d11.dll")
        val child = File(dir, "bin/game.exe")
        val t = child.lastModified()
        val c = customContainer(dir, "launcher.exe")

        detect(c)
        assertEquals("", pick(c))

        // nothing below changed: the record still matches, so the imports are not read again
        exe(dir, "bin/game.exe", "d3d12.dll")
        child.setLastModified(t)
        detect(c)
        assertEquals("", pick(c))

        // an update rewrites only the exe below; the launcher keeps its mtime
        child.setLastModified(t + 10_000)
        detect(c)
        assertEquals("vkd3d", pick(c))
        assertEquals("vkd3d", c.dxWrapper)
    }

    @Test
    fun detect_anUnresolvedExeChangesNothing() {
        awaitUntil { PrefManager.dxWrapperAuto }
        val container = customContainer(gameDir(), "missing.exe")

        detect(container)

        assertEquals("", pick(container))
        assertEquals("dxvk", container.dxWrapper)
        assertFalse(hasExtra(container, ContainerUtils.EXTRA_DXWRAPPER_AUTO_DETECT))
    }

    @Test
    fun detect_movesAnUpstreamDxvkContainerToVkd3d() {
        awaitUntil { PrefManager.dxWrapperAuto }
        val dir = gameDir()
        exe(dir, "game.exe", "d3d11.dll", "d3d12.dll")
        val c = preFeatureContainer("CUSTOM_GAME_1").apply {
            dxWrapper = "dxvk"
            drives = "A:${dir.path}"
            executablePath = "game.exe"
        }
        ContainerUtils.migrateDefaultMode(listOf(c), ContainerUtils.getDefaultContainerData())

        detect(c)

        assertEquals("vkd3d", c.dxWrapper)
        assertEquals("vkd3d", pick(c))
    }

    @Test
    fun detect_keepsAHandSetVkd3dPick() {
        awaitUntil { PrefManager.dxWrapperAuto }
        val dir = gameDir()
        exe(dir, "game.exe", "d3d11.dll")
        val c = preFeatureContainer("CUSTOM_GAME_1").apply {
            dxWrapper = "vkd3d"
            drives = "A:${dir.path}"
            executablePath = "game.exe"
        }
        ContainerUtils.migrateDefaultMode(listOf(c), ContainerUtils.getDefaultContainerData())
        assertEquals("vkd3d", pick(c))
        assertEquals("1", c.getExtra(ContainerUtils.EXTRA_DXWRAPPER_AUTO, ""))

        detect(c)

        assertEquals("vkd3d", c.dxWrapper)
        assertEquals("vkd3d", pick(c))
        assertFalse(hasExtra(c, ContainerUtils.EXTRA_DXWRAPPER_AUTO_DETECT))
    }

    @Test
    fun detect_reRunsOnlyWhenWhatItRanAgainstChanged() {
        awaitUntil { PrefManager.dxWrapperAuto }
        val dir = gameDir()
        exe(dir, "game.exe", "d3d12.dll")
        val f = File(dir, "game.exe")
        val t = f.lastModified()
        val c = customContainer(dir, "game.exe")

        detect(c)
        assertEquals("vkd3d", pick(c))
        assertEquals("vkd3d", c.dxWrapper)

        // same rules, path and mtime: the imports are not read again
        exe(dir, "game.exe", "d3d11.dll")
        f.setLastModified(t)
        detect(c)
        assertEquals("vkd3d", pick(c))

        // a rules change can undo a pick, and Auto stays on
        c.putExtra(ContainerUtils.EXTRA_DXWRAPPER_AUTO_DETECT, "0|stale")
        detect(c)
        assertEquals("", pick(c))
        assertEquals("dxvk", c.dxWrapper)
        assertEquals("1", c.getExtra(ContainerUtils.EXTRA_DXWRAPPER_AUTO, ""))

        // the exe changed on disk
        exe(dir, "game.exe", "d3d12.dll")
        f.setLastModified(t + 10_000)
        detect(c)
        assertEquals("vkd3d", pick(c))
    }

    @Test
    fun detect_guiSteamWithoutAppInfoKeepsItsPick() = withWitcherSteam { dir ->
        awaitUntil { PrefManager.dxWrapperAuto }
        val c = steamContainer(dir, gui = true)

        detect(c)
        assertEquals("vkd3d", pick(c))
        val record = c.getExtra(ContainerUtils.EXTRA_DXWRAPPER_AUTO_DETECT, "")
        assertTrue(record.isNotEmpty())

        // cold offline launch with a leftover D3D11 exe: no app info, so no launch infos either
        c.executablePath = "bin/x64/witcher3.exe"
        every { SteamService.getAppInfoOf(1) } returns null
        every { SteamService.getWindowsLaunchInfos(1) } returns emptyList()
        detect(c)

        assertEquals("vkd3d", pick(c))
        assertEquals("vkd3d", c.dxWrapper)
        assertEquals(record, c.getExtra(ContainerUtils.EXTRA_DXWRAPPER_AUTO_DETECT, ""))
    }

    @Test
    fun detect_storesThePickWhileAutoIsOffSoTurningItOnUsesIt() {
        PrefManager.dxWrapperAuto = false
        awaitUntil { !PrefManager.dxWrapperAuto }
        val dir = gameDir()
        exe(dir, "game.exe", "d3d12.dll")
        val c = customContainer(dir, "game.exe")
        assertEquals("0", c.getExtra(ContainerUtils.EXTRA_DXWRAPPER_AUTO, ""))

        detect(c)
        assertEquals("dxvk", c.dxWrapper)
        assertEquals("vkd3d", pick(c))

        PrefManager.dxWrapperAuto = true
        awaitUntil { PrefManager.dxWrapperAuto }
        sync(c)
        assertEquals("vkd3d", c.dxWrapper)
        assertEquals("1", c.getExtra(ContainerUtils.EXTRA_DXWRAPPER_AUTO, ""))
    }

    private fun witcherSteamDir(): File = gameDir().also {
        exe(it, "bin/x64/witcher3.exe", "d3d11.dll")
        exe(it, "bin/x64_dx12/witcher3.exe", "d3d12.dll")
    }

    @Test
    fun detect_headlessSteamReadsTheExeTheLaunchPersists() = withWitcherSteam { dir ->
        awaitUntil { PrefManager.dxWrapperAuto }
        val c = steamContainer(dir, gui = false)

        detect(c)

        assertEquals("", pick(c))
        assertEquals("dxvk", c.dxWrapper)
    }

    @Test
    fun detect_guiSteamReadsTheLaunchConfigExe() = withWitcherSteam { dir ->
        awaitUntil { PrefManager.dxWrapperAuto }
        val c = steamContainer(dir, gui = true)

        detect(c)

        assertEquals("vkd3d", pick(c))
        assertEquals("vkd3d", c.dxWrapper)
    }

    @Test
    fun knownConfigAtCreation_aWrapperItNamesTurnsAutoOffAndDetectionKeepsIt() {
        awaitUntil { PrefManager.dxWrapperAuto }
        val dir = gameDir()
        exe(dir, "game.exe", "d3d12.dll")
        val c = customContainer(dir, "game.exe")
        val data = ContainerUtils.toContainerData(c)
        assertTrue(ContainerUtils.applyKnownConfigAtCreation(data, mapOf("execArgs" to "-dx12")).dxwrapperAuto)

        write(c, ContainerUtils.applyKnownConfigAtCreation(data, mapOf("dxwrapper" to "dxvk")))
        detect(c)
        sync(c)

        assertEquals("dxvk", c.dxWrapper)
        assertEquals("0", c.getExtra(ContainerUtils.EXTRA_DXWRAPPER_AUTO, ""))
        assertEquals("vkd3d", pick(c))
        assertTrue(ConfigCategory.GRAPHICS in DefaultSettings.parse(known(c)))
        assertFalse(ConfigCategory.GRAPHICS in categories(ContainerUtils.toContainerData(c)))
    }
}
