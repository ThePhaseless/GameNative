package app.gamenative.utils

import com.winlator.container.Container
import com.winlator.container.ContainerData
import com.winlator.core.envvars.EnvVars

private const val GPU_NAME = "gpuName"

// "k=v,k=v" config strings as ordered maps. Not KeyValueSet: it cannot remove a key and its iterator
// throws on an entry without "=".
private fun kv(s: String): Map<String, String> =
    s.split(',').filter { it.isNotEmpty() }.associate { it.substringBefore('=') to it.substringAfter('=', "") }

private fun Map<String, String>.kvString(): String = entries.joinToString(",") { "${it.key}=${it.value}" }

/** [base] with [key] taken from [other] (removed when [other] lacks it); an existing key keeps its position. */
private fun withKeyFrom(base: String, key: String, other: String): String {
    val value = kv(other)[key]
    return (if (value == null) kv(base) - key else kv(base) + (key to value)).kvString()
}

/**
 * A settings tab that can follow the global defaults (Drives has no default mode); [latestKeys] are
 * the [LatestVersions] pickers on that tab.
 * [fields] copies the fields the category follows; game-specific fields belong to no category.
 */
enum class ConfigCategory(
    val key: String,
    val latestKeys: Set<String>,
    private val fields: (from: ContainerData, to: ContainerData) -> ContainerData,
) {
    GENERAL("general", setOf(LatestVersions.WINE), { from, to ->
        to.copy(
            containerVariant = from.containerVariant,
            wineVersion = from.wineVersion,
            language = from.language,
            screenSize = from.screenSize,
            portraitMode = from.portraitMode,
            portraitBelowCutout = from.portraitBelowCutout,
            audioDriver = from.audioDriver,
            pulseaudioLowLatency = from.pulseaudioLowLatency,
            gnaudioLowLatency = from.gnaudioLowLatency,
            micEnabled = from.micEnabled,
            forceDlc = from.forceDlc,
            useLegacyDRM = from.useLegacyDRM,
            unpackFiles = from.unpackFiles,
            loadMods = from.loadMods,
            steamOfflineMode = from.steamOfflineMode,
            epicOfflineMode = from.epicOfflineMode,
            launchRealSteam = from.launchRealSteam,
            launchBionicSteam = from.launchBionicSteam,
            fasterExternalLoading = from.fasterExternalLoading,
            suspendPolicy = from.suspendPolicy,
        )
    }),
    GRAPHICS(
        "graphics",
        setOf(LatestVersions.DRIVER, LatestVersions.WRAPPER, LatestVersions.DXVK, LatestVersions.VKD3D),
        { from, to ->
            to.copy(
                graphicsDriver = from.graphicsDriver,
                graphicsDriverVersion = from.graphicsDriverVersion,
                // gpuName is edited on the Wine tab: the target keeps its own
                graphicsDriverConfig = withKeyFrom(from.graphicsDriverConfig, GPU_NAME, to.graphicsDriverConfig),
                rendererPresentMode = from.rendererPresentMode,
                displayRenderer = from.displayRenderer,
                displayServer = from.displayServer,
                sfCompatMode = from.sfCompatMode,
                dxwrapperAuto = from.dxwrapperAuto,
                dxwrapper = from.dxwrapper,
                dxwrapperConfig = from.dxwrapperConfig,
                useDRI3 = from.useDRI3,
                hdrEnabled = from.hdrEnabled,
                gamescopeOutputResolution = from.gamescopeOutputResolution,
                gamescopeGuestGl = from.gamescopeGuestGl,
                neuralscaleBackend = from.neuralscaleBackend,
                neuralscaleSync = from.neuralscaleSync,
                neuralscaleSharpness = from.neuralscaleSharpness,
                neuralscaleSpoof = from.neuralscaleSpoof,
                neuralscalePower = from.neuralscalePower,
                neuralscaleUltraPerf = from.neuralscaleUltraPerf,
                sharpnessEffect = from.sharpnessEffect,
                sharpnessLevel = from.sharpnessLevel,
                sharpnessDenoise = from.sharpnessDenoise,
            )
        },
    ),
    EMULATION("emulation", setOf(LatestVersions.BOX64, LatestVersions.FEXCORE), { from, to ->
        to.copy(
            emulator = from.emulator,
            fexcoreVersion = from.fexcoreVersion,
            fexcorePreset = from.fexcorePreset,
            box64Version = from.box64Version,
            box64Preset = from.box64Preset,
            box86Version = from.box86Version,
            box86Preset = from.box86Preset,
        )
    }),
    CONTROLLER("controller", emptySet(), { from, to ->
        to.copy(
            useSteamInput = from.useSteamInput,
            enableXInput = from.enableXInput,
            enableDInput = from.enableDInput,
            dinputMapperType = from.dinputMapperType,
            externalDisplayMode = from.externalDisplayMode,
            externalDisplaySwap = from.externalDisplaySwap,
            vibrationIntensity = from.vibrationIntensity,
        )
    }),
    WINE("wine", emptySet(), { from, to ->
        to.copy(
            videoPciDeviceID = from.videoPciDeviceID,
            offScreenRenderingMode = from.offScreenRenderingMode,
            videoMemorySize = from.videoMemorySize,
            csmt = from.csmt,
            strictShaderMath = from.strictShaderMath,
            mouseWarpOverride = from.mouseWarpOverride,
            graphicsDriverConfig = withKeyFrom(to.graphicsDriverConfig, GPU_NAME, from.graphicsDriverConfig),
        )
    }),
    WIN_COMPONENTS("wincomponents", emptySet(), { from, to -> to.copy(wincomponents = from.wincomponents) }),
    ENVIRONMENT("environment", emptySet(), { from, to -> to.copy(envVars = from.envVars) }),
    ADVANCED("advanced", emptySet(), { from, to ->
        to.copy(startupSelection = from.startupSelection, cpuList = from.cpuList, cpuListWoW64 = from.cpuListWoW64)
    }),
    ;

    /** [to] with this category's fields and "always use latest" entries taken from [from]. Auto resolves with [to]'s own pick. */
    fun copy(from: ContainerData, to: ContainerData): ContainerData {
        val latest = LatestVersions.parse(to.latestVersions).filterKeys { it !in latestKeys } +
            LatestVersions.parse(from.latestVersions).filterKeys { it in latestKeys }
        val result = fields(from, to).copy(latestVersions = LatestVersions.format(latest))
        return if (this == GRAPHICS) DefaultSettings.resolveDxAuto(result) else result
    }
}

/**
 * Default mode: a category flagged in [ContainerData.defaultCategories] follows the global defaults.
 * Pure rules; the callers pass the defaults in.
 */
object DefaultSettings {
    /** Every category in default mode. */
    val ALL: String = format(ConfigCategory.entries.toSet())

    fun parse(s: String): Set<ConfigCategory> {
        val keys = s.split(',')
        return ConfigCategory.entries.filterTo(mutableSetOf()) { it.key in keys }
    }

    fun format(categories: Set<ConfigCategory>): String =
        ConfigCategory.entries.filter { it in categories }.joinToString(",") { it.key }

    // ---- the Auto DX wrapper: dxwrapper stays concrete, Auto is a marker that holds only while
    // dxwrapper is the wrapper Auto gives this game ----

    fun autoDxWrapper(data: ContainerData): String = data.dxwrapperAutoPick.ifEmpty { Container.DEFAULT_DXWRAPPER }

    fun resolveDxAuto(data: ContainerData): ContainerData =
        if (data.dxwrapperAuto) data.copy(dxwrapper = autoDxWrapper(data)) else data

    /** Drops the Auto marker when a writer that knows nothing about Auto set another wrapper. */
    fun normalized(data: ContainerData): ContainerData =
        if (data.dxwrapperAuto && data.dxwrapper != autoDxWrapper(data)) data.copy(dxwrapperAuto = false) else data

    /** The Auto pick of a container saved before the feature: its wrapper, when Auto could have chosen it. */
    fun migratedDxAutoPick(wrapper: String): String = if (wrapper == "vkd3d" || wrapper == "wined3d") wrapper else ""

    fun migratedDxAuto(wrapper: String, defaultsAuto: Boolean): Boolean =
        defaultsAuto && wrapper in setOf("dxvk", "vkd3d", "wined3d")

    // ---- overlay ----

    private fun isHtml5(data: ContainerData) =
        data.containerVariant.equals(Container.CONTAINER_VARIANT_HTML5, ignoreCase = true)

    // Graphics and Emulation values only make sense for one runtime variant and wine arch
    private fun shape(data: ContainerData) = data.containerVariant.lowercase() to LatestVersions.arch(data.wineVersion)

    /** [data] with the fields of its default-mode categories taken from [defaults]. */
    fun withDefaults(data: ContainerData, defaults: ContainerData): ContainerData {
        val set = parse(data.defaultCategories)
        return if (isHtml5(data) || set.isEmpty()) data else overlay(data, set, set, defaults)
    }

    // [copy]: the categories to take from [defaults]; [set]: every category in default mode
    private fun overlay(data: ContainerData, set: Set<ConfigCategory>, copy: Set<ConfigCategory>, defaults: ContainerData): ContainerData {
        var result = data
        if (ConfigCategory.GENERAL in copy) {
            result = ConfigCategory.GENERAL.copy(defaults, result)
            // a custom Graphics or Emulation tab was set up for the game's own variant and arch: keep those
            if (shape(result) != shape(data) && !(ConfigCategory.GRAPHICS in set && ConfigCategory.EMULATION in set)) {
                result = result.copy(
                    containerVariant = data.containerVariant,
                    wineVersion = data.wineVersion,
                    latestVersions = LatestVersions.with(
                        result.latestVersions,
                        LatestVersions.WINE,
                        LatestVersions.familyOf(data.latestVersions, LatestVersions.WINE),
                    ),
                )
            }
        }
        val shapeMatches = shape(result) == shape(defaults)
        for (c in copy) {
            when (c) {
                ConfigCategory.GENERAL -> Unit
                // on another shape they keep their values and stay flagged
                ConfigCategory.GRAPHICS, ConfigCategory.EMULATION -> if (shapeMatches) result = c.copy(defaults, result)
                else -> result = c.copy(defaults, result)
            }
        }
        // A picker the defaults follow keeps the newer version of the same family that a launch already moved
        // the game to; the version lists depend on the variant, the arch and the graphics driver.
        // shortcut: a game that "Any" moved to another family gets the defaults' version back until the next launch.
        if (shape(result) == shape(data) && result.graphicsDriver == data.graphicsDriver) {
            val followed = LatestVersions.parse(result.latestVersions).keys
            for (key in copy.flatMap { it.latestKeys }.filter { it in followed }) {
                val own = LatestVersions.version(data, key)
                val theirs = LatestVersions.version(result, key)
                if (own.isNotEmpty() && theirs.isNotEmpty() && LatestVersions.family(own) == LatestVersions.family(theirs) &&
                    LatestVersions.compareVersions(own, theirs) > 0
                ) {
                    // a malformed config string keeps the defaults' version
                    result = runCatching { LatestVersions.withVersion(result, key, own) }.getOrDefault(result)
                }
            }
        }
        return result
    }

    // ---- keeping the flags honest ----

    /**
     * The default-mode set of [data] after a write: a category stays in it only while its values equal
     * what the defaults resolve to. Never adds a category.
     */
    fun stillDefault(data: ContainerData, defaults: ContainerData): String {
        if (isHtml5(data)) return ""
        val d = normalized(data)
        val set = parse(d.defaultCategories)
        if (set.isEmpty()) return ""
        val resolved = withDefaults(d, defaults)
        // a followed "latest" family moves the version by itself, so the version does not count
        val following = LatestVersions.parse(d.latestVersions).keys
        val expected = comparable(resolved, following)
        // c.copy is the one list of what a category holds, so the comparison cannot drift from the overlay
        return format(set.filterTo(mutableSetOf()) { c -> comparable(c.copy(d, resolved), following) == expected })
    }

    /**
     * The categories of [candidates] a writer may flag again for [stillDefault] to confirm. Graphics and
     * Emulation are left out on another variant or arch: the overlay never copies them there, so
     * [stillDefault] would compare them with themselves.
     */
    fun judgeable(data: ContainerData, candidates: Set<ConfigCategory>, defaults: () -> ContainerData): Set<ConfigCategory> {
        val shaped = setOf(ConfigCategory.GRAPHICS, ConfigCategory.EMULATION)
        if (candidates.none { it in shaped }) return candidates
        val flagged = normalized(data.copy(defaultCategories = format(parse(data.defaultCategories) + candidates)))
        val d = defaults()
        // the resolved shape: General, Graphics and Emulation flagged together take the defaults' variant
        return if (shape(withDefaults(flagged, d)) == shape(d)) candidates else candidates - shaped
    }

    // order-insensitive config strings; versions of the pickers in [following] blanked
    private fun comparable(data: ContainerData, following: Set<String>): ContainerData {
        fun version(key: String, value: String) = if (key in following) "" else value
        val driverConfig = kv(data.graphicsDriverConfig) - (if (LatestVersions.WRAPPER in following) setOf("version") else emptySet())
        val dxConfig = kv(data.dxwrapperConfig) -
            (if (LatestVersions.DXVK in following) setOf("version", "async", "asyncCache") else emptySet()) -
            (if (LatestVersions.VKD3D in following) setOf("vkd3dVersion") else emptySet())
        val env = EnvVars(data.envVars)
        return data.copy(
            graphicsDriverConfig = driverConfig.toSortedMap().kvString(),
            dxwrapperConfig = dxConfig.toSortedMap().kvString(),
            wincomponents = kv(data.wincomponents).toSortedMap().kvString(),
            envVars = env.associateWith { env.get(it) }.toSortedMap().toString(),
            latestVersions = LatestVersions.format(LatestVersions.parse(data.latestVersions)),
            wineVersion = version(LatestVersions.WINE, data.wineVersion),
            graphicsDriverVersion = version(LatestVersions.DRIVER, data.graphicsDriverVersion),
            box64Version = version(LatestVersions.BOX64, data.box64Version),
            fexcoreVersion = version(LatestVersions.FEXCORE, data.fexcoreVersion),
        )
    }

    /** For a container saved before the feature: the categories whose values equal the defaults. */
    fun matchingCategories(data: ContainerData, defaults: ContainerData): String =
        stillDefault(data.copy(defaultCategories = ALL), defaults)

    // ---- dialog actions ----

    /** [category] reset to the defaults and flagged, under the overlay's variant and arch rules. */
    fun useDefaults(data: ContainerData, category: ConfigCategory, defaults: ContainerData): ContainerData {
        val set = parse(data.defaultCategories) + category
        // back in default mode: the known config no longer explains this category
        val flagged = data.copy(defaultCategories = format(set), knownConfigCategories = format(parse(data.knownConfigCategories) - category))
        return overlay(flagged, set, setOf(category), defaults)
    }

    fun toCustom(data: ContainerData, category: ConfigCategory): ContainerData =
        data.copy(defaultCategories = format(parse(data.defaultCategories) - category))

    /** Whether [category]'s rows are read-only in the dialog. The defaults dialog and html5 have no default mode. */
    fun isLocked(data: ContainerData, category: ConfigCategory, defaultDialog: Boolean): Boolean =
        !defaultDialog && !isHtml5(data) && category in parse(data.defaultCategories)
}
