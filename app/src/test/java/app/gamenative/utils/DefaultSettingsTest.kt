package app.gamenative.utils

import com.winlator.container.Container
import com.winlator.container.ContainerData
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class DefaultSettingsTest {
    // every value that feeds a rule is pinned: the Container.DEFAULT_* statics are shared across the test JVM
    private val defaults = ContainerData(
        containerVariant = Container.BIONIC,
        wineVersion = "proton-10.0-arm64ec-2",
        screenSize = "1280x720",
        graphicsDriver = "wrapper",
        graphicsDriverConfig = "vulkanVersion=1.3,version=turnip26.0.0_R8,gpuName=Device",
        dxwrapper = "dxvk",
        dxwrapperConfig = "version=2.4.1-0,async=0,asyncCache=0,vkd3dVersion=2.14.1",
        wincomponents = "direct3d=1,opengl=0",
        envVars = "A=1 B=2",
        box64Version = "0.3.7",
        cpuList = "0,1",
    )
    private val all = DefaultSettings.ALL
    private fun set(vararg c: ConfigCategory) = DefaultSettings.format(c.toSet())

    @Test
    fun setRoundTripsInTabOrder() {
        assertEquals(ConfigCategory.entries.toSet(), DefaultSettings.parse(all))
        assertEquals("general,graphics", set(ConfigCategory.GRAPHICS, ConfigCategory.GENERAL))
        assertEquals(emptySet<ConfigCategory>(), DefaultSettings.parse(""))
    }

    @Test
    fun withDefaults_copiesFlaggedCategoriesOnly() {
        val game = defaults.copy(
            defaultCategories = set(ConfigCategory.GENERAL, ConfigCategory.ENVIRONMENT),
            screenSize = "800x600",
            envVars = "X=1",
            cpuList = "3",
            executablePath = "game.exe",
            execArgs = "-windowed",
            drives = "D:/games",
            dxwrapperAutoPick = "vkd3d",
            lsfgEnabled = true,
        )
        // the defaults changed after the game was flagged: the change propagates
        val result = DefaultSettings.withDefaults(game, defaults.copy(screenSize = "1920x1080", latestVersions = "dxvk=:,wine=arm64ec:proton"))

        assertEquals("1920x1080", result.screenSize)
        assertEquals("A=1 B=2", result.envVars)
        assertEquals("3", result.cpuList) // Advanced is custom
        assertEquals("wine=arm64ec:proton", result.latestVersions) // only the flagged category's pickers
        assertEquals("game.exe", result.executablePath)
        assertEquals("-windowed", result.execArgs)
        assertEquals("D:/games", result.drives)
        assertEquals("vkd3d", result.dxwrapperAutoPick)
        assertTrue(result.lsfgEnabled)
        assertEquals(game.defaultCategories, result.defaultCategories)
    }

    @Test
    fun withDefaults_splitsGpuNameBetweenGraphicsAndWine() {
        val game = defaults.copy(graphicsDriverConfig = "vulkanVersion=1.1,version=old,gpuName=Mine")

        assertEquals(
            "vulkanVersion=1.3,version=turnip26.0.0_R8,gpuName=Mine",
            DefaultSettings.withDefaults(game.copy(defaultCategories = set(ConfigCategory.GRAPHICS)), defaults).graphicsDriverConfig,
        )
        assertEquals(
            "vulkanVersion=1.1,version=old,gpuName=Device",
            DefaultSettings.withDefaults(game.copy(defaultCategories = set(ConfigCategory.WINE)), defaults).graphicsDriverConfig,
        )
        // a gpuName of its own does not make Graphics custom, but it does make Wine custom
        assertEquals(
            set(ConfigCategory.GRAPHICS),
            DefaultSettings.stillDefault(
                defaults.copy(graphicsDriverConfig = "vulkanVersion=1.3,version=turnip26.0.0_R8,gpuName=Mine", defaultCategories = set(ConfigCategory.GRAPHICS, ConfigCategory.WINE)),
                defaults,
            ),
        )
    }

    @Test
    fun withDefaults_shapeGuard() {
        val glibcGame = defaults.copy(
            containerVariant = Container.GLIBC,
            wineVersion = "wine-9.2-x86_64",
            graphicsDriver = "vortek",
            box64Version = "0.3.2",
            screenSize = "800x600",
        )

        // Graphics and Emulation flagged on another variant: values kept, still flagged
        val flagged = glibcGame.copy(defaultCategories = set(ConfigCategory.GRAPHICS, ConfigCategory.EMULATION))
        assertEquals(flagged, DefaultSettings.withDefaults(flagged, defaults))
        assertEquals(flagged.defaultCategories, DefaultSettings.stillDefault(flagged, defaults))

        // General flagged with custom Graphics: General follows, but not onto another variant or wine arch
        val general = glibcGame.copy(defaultCategories = set(ConfigCategory.GENERAL, ConfigCategory.EMULATION), latestVersions = "wine=x86_64:proton")
        val kept = DefaultSettings.withDefaults(general, defaults.copy(latestVersions = "wine=arm64ec:proton"))
        assertEquals("1280x720", kept.screenSize)
        assertEquals(Container.GLIBC, kept.containerVariant)
        assertEquals("wine-9.2-x86_64", kept.wineVersion)
        assertEquals("wine=x86_64:proton", kept.latestVersions)
        assertEquals("0.3.2", kept.box64Version)

        // all three flagged: the variant follows and the other two with it
        val moved = DefaultSettings.withDefaults(glibcGame.copy(defaultCategories = all), defaults)
        assertEquals(Container.BIONIC, moved.containerVariant)
        assertEquals("wrapper", moved.graphicsDriver)
        assertEquals("0.3.7", moved.box64Version)
    }

    @Test
    fun useDefaults_followsTheShapeGuard() {
        val glibcGame = defaults.copy(
            containerVariant = Container.GLIBC,
            wineVersion = "wine-9.2-x86_64",
            graphicsDriver = "vortek",
            box64Version = "0.3.2",
            screenSize = "800x600",
        )

        // Graphics of another variant: flagged, but the bionic driver is not written into the glibc game
        val graphics = DefaultSettings.useDefaults(glibcGame, ConfigCategory.GRAPHICS, defaults)
        assertEquals(glibcGame.copy(defaultCategories = set(ConfigCategory.GRAPHICS)), graphics)
        assertEquals(graphics, DefaultSettings.withDefaults(graphics, defaults))

        // General with custom Graphics and Emulation: follows, but stays on the game's variant and wine
        val general = DefaultSettings.useDefaults(glibcGame, ConfigCategory.GENERAL, defaults)
        assertEquals("1280x720", general.screenSize)
        assertEquals(Container.GLIBC, general.containerVariant)
        assertEquals("wine-9.2-x86_64", general.wineVersion)
        assertEquals(general, DefaultSettings.withDefaults(general, defaults))

        // General when the other two already follow: the variant moves
        val flagged = glibcGame.copy(defaultCategories = set(ConfigCategory.GRAPHICS, ConfigCategory.EMULATION))
        assertEquals(Container.BIONIC, DefaultSettings.useDefaults(flagged, ConfigCategory.GENERAL, defaults).containerVariant)
    }

    @Test
    fun withDefaults_keepsTheNewerVersionOfAFollowedFamily() {
        val following = defaults.copy(latestVersions = "dxvk=:")
        fun dxvk(version: String) = DefaultSettings.withDefaults(
            defaults.copy(defaultCategories = all, dxwrapperConfig = "version=$version,async=0,asyncCache=0,vkd3dVersion=2.14.1"),
            following,
        ).dxwrapperConfig

        // the launch moved the game ahead of the version stored in the defaults
        assertEquals("version=2.6.1-0,async=0,asyncCache=0,vkd3dVersion=2.14.1", dxvk("2.6.1-0"))
        // older, or of another family: the defaults' version
        assertEquals(following.dxwrapperConfig, dxvk("2.3.1-0"))
        assertEquals(following.dxwrapperConfig, dxvk("2.6.1-gplasync"))
        // not followed: the defaults' version
        assertEquals(
            defaults.dxwrapperConfig,
            DefaultSettings.withDefaults(defaults.copy(defaultCategories = all, dxwrapperConfig = "version=2.6.1-0"), defaults).dxwrapperConfig,
        )
    }

    @Test
    fun stillDefault_dropsOnlyTheEditedCategory() {
        val edited = defaults.copy(
            defaultCategories = all,
            envVars = "A=1 B=3",
            wincomponents = "opengl=0,direct3d=1", // same set, another order
            dxwrapperConfig = "vkd3dVersion=2.14.1,asyncCache=0,async=0,version=2.4.1-0",
        )
        assertEquals(
            DefaultSettings.format(ConfigCategory.entries.toSet() - ConfigCategory.ENVIRONMENT),
            DefaultSettings.stillDefault(edited, defaults),
        )
        assertEquals(all, DefaultSettings.stillDefault(edited.copy(envVars = "B=2 A=1"), defaults))
        // never adds a category
        assertEquals(set(ConfigCategory.WINE), DefaultSettings.stillDefault(defaults.copy(defaultCategories = set(ConfigCategory.WINE)), defaults))
    }

    @Test
    fun stillDefault_ignoresVersionUnderAFollowedFamily() {
        val following = defaults.copy(latestVersions = "dxvk=:")
        val game = following.copy(defaultCategories = all, dxwrapperConfig = "version=3.1.1-0,async=1,asyncCache=0,vkd3dVersion=2.14.1")

        assertEquals(all, DefaultSettings.stillDefault(game, following))
        // without the family the version counts
        val pinned = DefaultSettings.stillDefault(game.copy(latestVersions = ""), defaults)
        assertFalse(ConfigCategory.GRAPHICS in DefaultSettings.parse(pinned))
        // another family is another setting
        val otherFamily = DefaultSettings.stillDefault(defaults.copy(defaultCategories = all, latestVersions = "dxvk=:gplasync"), following)
        assertEquals(DefaultSettings.format(ConfigCategory.entries.toSet() - ConfigCategory.GRAPHICS), otherFamily)
        // the vkd3d version is not covered by the dxvk family
        val vkd3d = DefaultSettings.stillDefault(game.copy(dxwrapperConfig = "version=3.1.1-0,async=1,asyncCache=0,vkd3dVersion=3.0.1-0"), following)
        assertFalse(ConfigCategory.GRAPHICS in DefaultSettings.parse(vkd3d))
    }

    @Test
    fun stillDefault_emptySetStaysEmpty() {
        assertEquals("", DefaultSettings.stillDefault(defaults, defaults))
    }

    @Test
    fun matchingCategories_migratesEverythingThatEqualsTheDefaults() {
        assertEquals(
            DefaultSettings.format(ConfigCategory.entries.toSet() - ConfigCategory.ENVIRONMENT),
            DefaultSettings.matchingCategories(defaults.copy(envVars = "A=1"), defaults),
        )
    }

    @Test
    fun html5HasNoDefaultMode() {
        val html5 = defaults.copy(containerVariant = Container.CONTAINER_VARIANT_HTML5, screenSize = "640x480", defaultCategories = all)

        assertSame(html5, DefaultSettings.withDefaults(html5, defaults))
        assertEquals("", DefaultSettings.stillDefault(html5, defaults))
        assertEquals("", DefaultSettings.matchingCategories(html5, defaults))
        assertFalse(DefaultSettings.isLocked(html5, ConfigCategory.GENERAL, defaultDialog = false))
    }

    @Test
    fun useDefaults_toCustom_isLocked() {
        val game = defaults.copy(cpuList = "3", screenSize = "800x600", defaultCategories = set(ConfigCategory.GENERAL))

        val advanced = DefaultSettings.useDefaults(game, ConfigCategory.ADVANCED, defaults)
        assertEquals("0,1", advanced.cpuList)
        assertEquals("800x600", advanced.screenSize) // only the named category is reset
        assertEquals(set(ConfigCategory.GENERAL, ConfigCategory.ADVANCED), advanced.defaultCategories)

        val custom = DefaultSettings.toCustom(advanced, ConfigCategory.GENERAL)
        assertEquals(set(ConfigCategory.ADVANCED), custom.defaultCategories)
        assertEquals(advanced.copy(defaultCategories = custom.defaultCategories), custom) // values stay

        assertTrue(DefaultSettings.isLocked(custom, ConfigCategory.ADVANCED, defaultDialog = false))
        assertFalse(DefaultSettings.isLocked(custom, ConfigCategory.GENERAL, defaultDialog = false))
        assertFalse(DefaultSettings.isLocked(custom, ConfigCategory.ADVANCED, defaultDialog = true))
    }

    @Test
    fun auto_resolvesWithTheGamesOwnPick() {
        val autoDefaults = defaults.copy(dxwrapperAuto = true)
        val dx12 = defaults.copy(defaultCategories = all, dxwrapperAutoPick = "vkd3d")

        val resolved = DefaultSettings.withDefaults(dx12, autoDefaults)
        assertTrue(resolved.dxwrapperAuto)
        assertEquals("vkd3d", resolved.dxwrapper)
        assertEquals(all, DefaultSettings.stillDefault(resolved, autoDefaults))

        assertEquals("dxvk", DefaultSettings.withDefaults(defaults.copy(defaultCategories = all, dxwrapper = "wined3d"), autoDefaults).dxwrapper)

        val reset = DefaultSettings.useDefaults(dx12.copy(defaultCategories = "", dxwrapper = "wined3d"), ConfigCategory.GRAPHICS, autoDefaults)
        assertEquals("vkd3d", reset.dxwrapper)
        assertTrue(reset.dxwrapperAuto)
    }

    @Test
    fun auto_isDroppedWhenAnotherWrapperIsWritten() {
        val autoDefaults = defaults.copy(dxwrapperAuto = true)
        val dx12 = defaults.copy(defaultCategories = all, dxwrapperAuto = true, dxwrapperAutoPick = "vkd3d", dxwrapper = "vkd3d")

        // best config writes dxvk and knows nothing about Auto
        val overridden = dx12.copy(dxwrapper = "dxvk")
        assertFalse(DefaultSettings.normalized(overridden).dxwrapperAuto)
        assertFalse(ConfigCategory.GRAPHICS in DefaultSettings.parse(DefaultSettings.stillDefault(overridden, autoDefaults)))

        // writing the pick's own wrapper keeps Auto
        assertSame(dx12, DefaultSettings.normalized(dx12))
        assertEquals(all, DefaultSettings.stillDefault(dx12, autoDefaults))
    }

    @Test
    fun auto_migrationOfOlderContainers() {
        assertFalse(DefaultSettings.migratedDxAuto("cnc-ddraw", true))
        assertFalse(DefaultSettings.migratedDxAuto("vkd3d", false))
        assertTrue(DefaultSettings.migratedDxAuto("vkd3d", true))
        assertEquals("", DefaultSettings.migratedDxAutoPick("dxvk"))
        assertEquals("vkd3d", DefaultSettings.migratedDxAutoPick("vkd3d"))
    }

    @Test
    fun useDefaults_dropsTheKnownConfigRecordOfThatCategory() {
        val game = defaults.copy(defaultCategories = "", knownConfigCategories = "general,advanced")

        assertEquals("general", DefaultSettings.useDefaults(game, ConfigCategory.ADVANCED, defaults).knownConfigCategories)
    }
}
