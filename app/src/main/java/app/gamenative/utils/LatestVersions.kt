package app.gamenative.utils

import android.content.Context
import app.gamenative.R
import com.winlator.container.Container
import com.winlator.container.ContainerData
import com.winlator.contents.ContentProfile
import com.winlator.core.KeyValueSet
import java.math.BigInteger
import java.util.concurrent.TimeUnit
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import okhttp3.Request
import timber.log.Timber

/**
 * "Always use latest": which version line (family) a picker follows, and which id is its newest.
 * A family is computed from the id itself (arch + the letters left after the numbers are removed),
 * so no registry of families is needed.
 */
object LatestVersions {
    // picker keys
    const val WINE = "wine"
    const val DRIVER = "driver" // glibc graphicsDriverVersion
    const val WRAPPER = "wrapper" // bionic graphicsDriverConfig "version"
    const val DXVK = "dxvk"
    const val VKD3D = "vkd3d"
    const val BOX64 = "box64"
    const val FEXCORE = "fexcore"

    /** The family value meaning "any family". */
    const val ANY = "*"

    // ---- the stored map: "key=family" pairs joined by ",", sorted by key; a missing key means off ----

    fun parse(s: String): Map<String, String> = s.split(',').mapNotNull {
        val i = it.indexOf('=')
        if (i <= 0) null else it.substring(0, i) to it.substring(i + 1)
    }.toMap()

    fun format(map: Map<String, String>): String =
        map.toSortedMap().entries.joinToString(",") { "${it.key}=${it.value}" }

    fun familyOf(s: String, key: String): String? = parse(s)[key]

    /** Sets [key] to [family]; null removes the key. */
    fun with(s: String, key: String, family: String?): String =
        format(if (family == null) parse(s) - key else parse(s) + (key to family))

    /** Any is hidden on the two driver pickers: numbers of driver lines for different GPUs are not comparable. */
    fun allowsAny(key: String): Boolean = key != DRIVER && key != WRAPPER

    // ---- the family rule ----

    private class Parsed(val norm: String, val arch: String, val family: String, val version: List<BigInteger>)

    private val LABEL = Regex(" *\\([^)]+\\)$") // as StringUtils.parseIdentifier
    private val ARCH = Regex("arm64ec|x86[_-]64|arm64")
    private val SEPARATORS = Regex("[-_ .]+")
    private val HASH = Regex("^[0-9a-f]{7,}$")
    private val VERSION_PREFIX = Regex("(?<![a-z])[a-z](?=\\d)") // v27 -> 27, r8 -> 8
    private val DIGITS = Regex("\\d+")

    private fun parseId(id: String): Parsed {
        val norm = id.lowercase().replace(LABEL, "")
        val archMatch = ARCH.find(norm)
        val arch = archMatch?.value?.replace('-', '_').orEmpty()
        val rest = if (archMatch == null) norm else norm.replaceRange(archMatch.range, " ")
        // a commit hash is neither a family name nor a version number
        val tokens = rest.split(SEPARATORS).filter { t ->
            t.isNotEmpty() && !(HASH.matches(t) && t.any { it.isLetter() } && t.any { it.isDigit() })
        }
        val letters = tokens.joinToString("") { t -> VERSION_PREFIX.replace(t, "").filter { it in 'a'..'z' } }
        val version = tokens.flatMap { t -> DIGITS.findAll(t).map { BigInteger(it.value) } }
        return Parsed(norm, arch, "$arch:$letters", version)
    }

    /** "arm64ec", "x86_64", "arm64" or "". */
    fun arch(id: String): String = parseId(id).arch

    /** arch + ":" + the id's letters, e.g. "arm64ec:proton", ":gplasync", ":" for a plain version number. */
    fun family(id: String): String = parseId(id).family

    /** Compares the numbers of two ids, element by element; with an equal common prefix the longer one is newer. */
    fun compareVersions(a: String, b: String): Int = compareKeys(parseId(a).version, parseId(b).version)

    private fun compareKeys(a: List<BigInteger>, b: List<BigInteger>): Int {
        for (i in 0 until minOf(a.size, b.size)) {
            val c = a[i].compareTo(b[i])
            if (c != 0) return c
        }
        return a.size.compareTo(b.size)
    }

    /** The distinct families of [ids], in order of first appearance. */
    fun families(ids: List<String>): List<String> = ids.map(::family).distinct()

    // ---- choosing the newest ----

    /**
     * The id [family] resolves to: the newest of that family among [candidates]. For [ANY] it is the
     * highest version number among the candidates of [current]'s arch (at launch, [newestByDate]
     * picks among [familyWinners] instead). Returns [current] when it is already the newest or when
     * no candidate is in the family; on a tie, prefers [current], then an id in [installed].
     */
    fun newest(current: String, candidates: List<String>, family: String, installed: Set<String> = emptySet()): String {
        val pool = if (family == ANY) anyPool(current, candidates) else candidates.filter { LatestVersions.family(it) == family }
        return best(current, pool, installed)
    }

    /** For Any: the newest id of each family among the candidates of [current]'s arch, in order of first appearance. */
    fun familyWinners(current: String, candidates: List<String>, installed: Set<String> = emptySet()): List<String> =
        anyPool(current, candidates).groupBy(::family).values.map { best(current, it, installed) }

    /**
     * For Any: the winner with the newest release date. [dates] maps an id to its release time; a winner
     * without a date loses to any dated one, and with no dates at all the result is [fallback].
     */
    fun newestByDate(winners: List<String>, dates: Map<String, Long>, fallback: String): String =
        winners.filter { it in dates }.maxByOrNull { dates.getValue(it) } ?: fallback

    // Any never crosses arm64ec and x86_64
    private fun anyPool(current: String, candidates: List<String>): List<String> {
        val currentArch = arch(current)
        return candidates.filter { arch(it) == currentArch }
    }

    private fun best(current: String, pool: List<String>, installed: Set<String>): String {
        val parsed = pool.map(::parseId)
        val max = parsed.maxWithOrNull { a, b -> compareKeys(a.version, b.version) } ?: return current
        val cur = parseId(current)
        // compared without the label, so a stored "0.3.7" matches the listed "0.3.7 (Default)"
        if (parsed.any { it.norm == cur.norm } && compareKeys(cur.version, max.version) >= 0) return current
        val top = pool.filterIndexed { i, _ -> compareKeys(parsed[i].version, max.version) == 0 }
        return top.firstOrNull { it in installed } ?: top.first()
    }

    // ---- the version a picker stores ----

    /** The version picker [key] stores in [data], as written ("" when unset). */
    fun version(data: ContainerData, key: String): String = when (key) {
        WINE -> data.wineVersion
        DRIVER -> data.graphicsDriverVersion
        WRAPPER -> configValue(data.graphicsDriverConfig, "version")
        DXVK -> configValue(data.dxwrapperConfig, "version")
        VKD3D -> configValue(data.dxwrapperConfig, "vkd3dVersion")
        BOX64 -> data.box64Version
        FEXCORE -> data.fexcoreVersion
        else -> ""
    }

    // not KeyValueSet.get: its iterator throws on an entry without "=", and this runs on every container read
    private fun configValue(config: String, key: String): String =
        config.split(',').firstOrNull { it.startsWith("$key=") }?.substringAfter('=').orEmpty()

    /** [data] with picker [key] set to [version]. */
    fun withVersion(data: ContainerData, key: String, version: String): ContainerData = when (key) {
        WINE -> data.copy(wineVersion = version)
        DRIVER -> data.copy(graphicsDriverVersion = version)
        WRAPPER -> data.copy(graphicsDriverConfig = KeyValueSet(data.graphicsDriverConfig).put("version", version).toString())
        // async flags as the DXVK picker in GraphicsTab sets them
        DXVK -> data.copy(
            dxwrapperConfig = KeyValueSet(data.dxwrapperConfig).put("version", version)
                .also { ManifestComponentHelper.putAsyncFlags(it, version) }
                .toString(),
        )
        VKD3D -> data.copy(dxwrapperConfig = KeyValueSet(data.dxwrapperConfig).put("vkd3dVersion", version).toString())
        BOX64 -> data.copy(box64Version = version)
        FEXCORE -> data.copy(fexcoreVersion = version)
        else -> data
    }

    // ---- the picker lists ----

    /** What the pickers are built from. [base] holds the bundled arrays, keyed by R.array name. */
    data class Sources(
        val base: Map<String, List<String>>,
        val installed: ManifestComponentHelper.InstalledContentLists,
        val installedDrivers: List<String>,
        val manifest: ManifestData,
    )

    /** The ids picker [key] offers for [data], each with whether it is installed. Mirrors ContainerConfigDialog's lists. */
    fun candidates(key: String, data: ContainerData, sources: Sources): List<Pair<String, Boolean>> {
        fun base(name: String) = sources.base[name].orEmpty()
        fun manifest(type: String) = sources.manifest.items[type].orEmpty()
        fun allInstalled(ids: List<String>) = ids.map { it to true }
        fun options(base: List<String>, installed: List<String>, manifest: List<ManifestEntry>) =
            ManifestComponentHelper.buildVersionOptionList(base, installed, manifest, data.wineVersion).let { o ->
                o.ids.mapIndexed { i, id -> id to !o.muted[i] }
            }
        fun wineManifest(variant: String) =
            ManifestComponentHelper.filterManifestByVariant(manifest(ManifestContentTypes.WINE), variant) +
                ManifestComponentHelper.filterManifestByVariant(manifest(ManifestContentTypes.PROTON), variant)

        val installed = sources.installed
        val isBionic = data.containerVariant.equals(Container.BIONIC, ignoreCase = true)
        val isGlibc = data.containerVariant.equals(Container.GLIBC, ignoreCase = true)
        return when (key) {
            WINE ->
                if (isBionic) options(base("bionic_wine_entries"), installed.wine + installed.proton, wineManifest("bionic"))
                else options(base("glibc_wine_entries"), emptyList(), wineManifest("glibc"))
            DRIVER -> allInstalled(
                base(
                    when (data.graphicsDriver) {
                        "turnip" -> "turnip_version_entries"
                        "virgl" -> "virgl_version_entries"
                        "vortek" -> "vortek_version_entries"
                        "adreno" -> "adreno_version_entries"
                        "sd-8-elite" -> "sd8elite_version_entries"
                        else -> "zink_version_entries"
                    },
                ),
            )
            WRAPPER -> options(
                ManifestComponentHelper.bundledGraphicsDriverBase(base("wrapper_graphics_driver_version_entries")),
                sources.installedDrivers,
                manifest(ManifestContentTypes.DRIVER),
            )
            DXVK -> {
                val dxvkBase = ManifestComponentHelper.bundledDxWrapperBase(base("dxvk_version_entries"))
                val context = ManifestComponentHelper.buildDxvkContext(
                    containerVariant = data.containerVariant,
                    graphicsDrivers = listOf(data.graphicsDriver),
                    graphicsDriverIndex = 0,
                    inspectionMode = false,
                    isBionicVariant = isBionic,
                    dxvkVersionsBase = dxvkBase,
                    dxvkOptions = ManifestComponentHelper.buildVersionOptionList(dxvkBase, installed.dxvk, manifest(ManifestContentTypes.DXVK), data.wineVersion),
                )
                // glibc lists carry no muted flags: everything there is bundled
                context.ids.mapIndexed { i, id -> id to (context.muted.getOrNull(i) != true) }
            }
            VKD3D -> {
                val vkd3dBase = ManifestComponentHelper.bundledDxWrapperBase(base("vkd3d_version_entries"))
                if (isBionic) options(vkd3dBase, installed.vkd3d, manifest(ManifestContentTypes.VKD3D)) else allInstalled(vkd3dBase)
            }
            BOX64 -> when {
                isGlibc -> options(base("box64_version_entries"), installed.box64, manifest(ManifestContentTypes.BOX64))
                data.wineVersion.contains("x86_64", ignoreCase = true) ->
                    options(base("box64_bionic_version_entries"), installed.box64, manifest(ManifestContentTypes.BOX64))
                data.wineVersion.contains("arm64ec", ignoreCase = true) ->
                    options(base("wowbox64_version_entries"), installed.wowBox64, manifest(ManifestContentTypes.WOWBOX64))
                else -> options(base("box64_version_entries"), installed.box64, manifest(ManifestContentTypes.BOX64))
            }
            FEXCORE -> options(base("fexcore_version_entries"), installed.fexcore, manifest(ManifestContentTypes.FEXCORE))
            else -> emptyList()
        }
    }

    // ---- launch ----

    // Wine first: the Box64 list and whether FEXCore is in use depend on the wine version
    private val LAUNCH_ORDER = listOf(WINE, DRIVER, WRAPPER, DXVK, VKD3D, BOX64, FEXCORE)

    /**
     * [data] with every "always use latest" picker moved to the newest version of its family. A version
     * that is not installed is downloaded first ([onDownload]: id, then progress, -1 = unknown) and
     * committed only when the install succeeded; otherwise the newest installed one of the family is
     * used. One picker failing never blocks the launch.
     */
    suspend fun resolveForLaunch(context: Context, data: ContainerData, onDownload: (String, Float) -> Unit): ContainerData {
        val following = parse(data.latestVersions)
        if (following.isEmpty()) return data
        val availability = ManifestComponentHelper.loadComponentAvailability(context)
        val arrays = mapOf(
            "bionic_wine_entries" to R.array.bionic_wine_entries,
            "glibc_wine_entries" to R.array.glibc_wine_entries,
            "turnip_version_entries" to R.array.turnip_version_entries,
            "virgl_version_entries" to R.array.virgl_version_entries,
            "vortek_version_entries" to R.array.vortek_version_entries,
            "adreno_version_entries" to R.array.adreno_version_entries,
            "sd8elite_version_entries" to R.array.sd8elite_version_entries,
            "zink_version_entries" to R.array.zink_version_entries,
            "wrapper_graphics_driver_version_entries" to R.array.wrapper_graphics_driver_version_entries,
            "dxvk_version_entries" to R.array.dxvk_version_entries,
            "vkd3d_version_entries" to R.array.vkd3d_version_entries,
            "box64_version_entries" to R.array.box64_version_entries,
            "box64_bionic_version_entries" to R.array.box64_bionic_version_entries,
            "wowbox64_version_entries" to R.array.wowbox64_version_entries,
            "fexcore_version_entries" to R.array.fexcore_version_entries,
        )
        val sources = Sources(
            base = arrays.mapValues { context.resources.getStringArray(it.value).toList() },
            installed = availability.installed,
            installedDrivers = availability.installedDrivers,
            manifest = availability.manifest,
        )
        var result = data
        for (key in LAUNCH_ORDER) {
            val family = following[key] ?: continue
            try {
                result = resolveKey(context, result, key, family, sources, onDownload)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Timber.tag("LatestVersions").w(e, "could not resolve the latest %s", key)
            }
        }
        return result
    }

    // internal for tests: one picker against given lists
    internal suspend fun resolveKey(
        context: Context,
        data: ContainerData,
        key: String,
        family: String,
        sources: Sources,
        onDownload: (String, Float) -> Unit,
    ): ContainerData {
        val isBionic = data.containerVariant.equals(Container.BIONIC, ignoreCase = true)
        val isGlibc = data.containerVariant.equals(Container.GLIBC, ignoreCase = true)
        val options = candidates(key, data, sources)
        val ids = options.map { it.first }
        // the stored version, or null when this picker is not in use for the container
        val current = when (key) {
            WINE -> data.wineVersion.takeIf { isBionic || isGlibc }
            DRIVER -> data.graphicsDriverVersion.ifEmpty { ids.firstOrNull().orEmpty() }.takeIf { isGlibc } // "" = the first entry
            WRAPPER -> KeyValueSet(data.graphicsDriverConfig).get("version").takeIf { isBionic }
            // the combined DXVK + VKD3D wrapper: a stored "vkd3d" always loads VKD3D, "dxvk" when its DXVK carries it
            DXVK -> KeyValueSet(data.dxwrapperConfig).get("version").takeIf { DxWrapperSelection.isCombined(data.dxwrapper) }
            VKD3D -> KeyValueSet(data.dxwrapperConfig).get("vkd3dVersion").takeIf {
                data.dxwrapper == DxWrapperSelection.VKD3D ||
                    (data.dxwrapper == DxWrapperSelection.DXVK && DxWrapperSelection.dxvkCarriesVkd3d(version(data, DXVK)))
            }
            BOX64 -> data.box64Version.takeIf {
                BestConfigService.usesNativeBox64(data.wineVersion) || BestConfigService.usesWowBox64(data.wineVersion, data.emulator)
            }
            FEXCORE -> data.fexcoreVersion.takeIf { isBionic && data.wineVersion.contains("arm64ec", ignoreCase = true) }
            else -> null
        } ?: return data

        val installed = options.filter { it.second }.map { it.first }
        fun manifestEntry(id: String): Pair<ManifestEntry, ContentProfile.ContentType?>? {
            fun find(type: String, contentType: ContentProfile.ContentType?) =
                ManifestComponentHelper.findManifestEntryForVersion(id, sources.manifest.items[type].orEmpty())?.let { it to contentType }
            return when (key) {
                WINE -> find(ManifestContentTypes.WINE, ContentProfile.ContentType.CONTENT_TYPE_WINE)
                    ?: find(ManifestContentTypes.PROTON, ContentProfile.ContentType.CONTENT_TYPE_PROTON)
                WRAPPER -> find(ManifestContentTypes.DRIVER, null)
                DXVK -> find(ManifestContentTypes.DXVK, ContentProfile.ContentType.CONTENT_TYPE_DXVK)
                VKD3D -> find(ManifestContentTypes.VKD3D, ContentProfile.ContentType.CONTENT_TYPE_VKD3D)
                // the same split as the picker list in candidates()
                BOX64 -> if (!isGlibc && data.wineVersion.contains("arm64ec", ignoreCase = true)) {
                    find(ManifestContentTypes.WOWBOX64, ContentProfile.ContentType.CONTENT_TYPE_WOWBOX64)
                } else {
                    find(ManifestContentTypes.BOX64, ContentProfile.ContentType.CONTENT_TYPE_BOX64)
                }
                FEXCORE -> find(ManifestContentTypes.FEXCORE, ContentProfile.ContentType.CONTENT_TYPE_FEXCORE)
                else -> null // the glibc driver lists are bundled
            }
        }

        var target = newest(current, ids, family, installed.toSet())
        if (family == ANY) {
            // Any follows the release date: the newest of each family, then the one uploaded last
            val winners = familyWinners(current, ids, installed.toSet())
            val urls = winners.mapNotNull { id -> manifestEntry(id)?.let { id to it.first.url } }.toMap()
            if (winners.size > 1 && urls.isNotEmpty()) target = newestByDate(winners, releaseDates(urls), target)
        }
        if (target != current && target !in installed) {
            val entry = manifestEntry(target)
            val ok = entry != null && run {
                onDownload(entry.first.id, -1f)
                // the ARM64EC build on ARM64EC Proton, as the pickers install it
                ManifestInstaller.installManifestEntry(context, ManifestComponentHelper.packageForProton(entry.first, data.wineVersion), isDriver = key == WRAPPER, contentType = entry.second) {
                    onDownload(entry.first.id, it)
                }.success
            }
            // never commit a version whose install failed: stay on what is on the device
            if (!ok) target = newest(current, installed, family)
        }
        if (target == current) return data
        Timber.tag("LatestVersions").i("%s: %s -> %s (family %s)", key, current, target, family)
        // the glibc driver stores "" for the first entry
        return withVersion(data, key, if (key == DRIVER && target == ids.firstOrNull()) "" else target)
    }

    /** Release time of each download ([urls]: id to URL) from its Last-Modified header; ids whose lookup fails are left out. */
    private suspend fun releaseDates(urls: Map<String, String>): Map<String, Long> = coroutineScope {
        // a launch waits for this: 3 s per lookup, all at once
        val client = Net.http.newBuilder().callTimeout(3, TimeUnit.SECONDS).build()
        urls.map { (id, url) ->
            async {
                try {
                    client.newCall(Request.Builder().url(url).head().build()).executeCancellable { response ->
                        response.headers.getDate("Last-Modified")?.takeIf { response.isSuccessful }?.let { id to it.time }
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    null
                }
            }
        }.awaitAll().filterNotNull().toMap()
    }
}
