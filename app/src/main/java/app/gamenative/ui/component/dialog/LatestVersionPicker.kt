package app.gamenative.ui.component.dialog

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ThumbUp
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.gamenative.R
import app.gamenative.ui.component.RingTextButton
import app.gamenative.ui.component.settings.SettingsListDropdown
import app.gamenative.ui.component.settings.SettingsMenuLink
import app.gamenative.ui.component.settings.SettingsSwitch
import app.gamenative.ui.theme.PluviaTheme
import app.gamenative.ui.theme.ThemedAlertDialog
import app.gamenative.ui.theme.settingsTileColors
import app.gamenative.ui.theme.settingsTileColorsAlt
import app.gamenative.ui.util.DialogSound
import app.gamenative.utils.LatestVersions
import com.alorma.compose.settings.ui.base.internal.LocalSettingsGroupEnabled
import com.winlator.core.DefaultVersion

// brand names, not translated; the pairs are (picker key, family)
private val KNOWN_NAMES = mapOf(
    (LatestVersions.DXVK to ":gplasync") to "DXVK GPLAsync",
    (LatestVersions.DXVK to ":async") to "DXVK Async",
    (LatestVersions.DXVK to ":sarek") to "DXVK Sarek",
    (LatestVersions.WINE to "arm64ec:proton") to "Proton ARM64EC",
    (LatestVersions.WINE to "x86_64:proton") to "Proton x86_64",
    (LatestVersions.WRAPPER to ":turnip") to "Turnip",
    (LatestVersions.WRAPPER to ":turnipgen") to "Turnip Gen8",
    (LatestVersions.WRAPPER to ":qcom") to "Qualcomm (qcom)",
    (LatestVersions.WRAPPER to ":system") to "System",
    (LatestVersions.WRAPPER to ":rutabaga") to "Rutabaga",
    (LatestVersions.WRAPPER to ":turniponeui") to "Turnip OneUI",
    (LatestVersions.WRAPPER to ":turniponeuifix") to "Turnip OneUI Fix",
    (LatestVersions.VKD3D to ":gn") to "VKD3D GameNative",
    (LatestVersions.FEXCORE to ":gn") to "FEXCore GameNative",
)

/** The "right when ..." text of a family among the others of its picker; null for a family the app has no text for. */
private fun familyDescription(key: String, family: String): Int? = when {
    family == LatestVersions.ANY -> R.string.latest_family_desc_any
    key == LatestVersions.DXVK && family == ":" -> R.string.latest_family_desc_dxvk_main
    key == LatestVersions.DXVK && family == ":gplasync" -> R.string.latest_family_desc_gplasync
    key == LatestVersions.DXVK && family == ":async" -> R.string.latest_family_desc_dxvk_async
    key == LatestVersions.DXVK && family == ":sarek" -> R.string.latest_family_desc_sarek
    key == LatestVersions.WINE && family == "arm64ec:proton" -> R.string.latest_family_desc_proton_arm64ec
    key == LatestVersions.WINE && family == "x86_64:proton" -> R.string.latest_family_desc_proton_x86_64
    key == LatestVersions.WRAPPER && family == ":turnip" -> R.string.latest_family_desc_turnip
    key == LatestVersions.WRAPPER && family == ":turnipgen" -> R.string.latest_family_desc_turnip_gen8
    key == LatestVersions.WRAPPER && family == ":qcom" -> R.string.latest_family_desc_qcom
    key == LatestVersions.WRAPPER && family == ":system" -> R.string.latest_family_desc_system
    key == LatestVersions.WRAPPER && family == ":rutabaga" -> R.string.latest_family_desc_rutabaga
    key == LatestVersions.WRAPPER && family.startsWith(":turniponeui") -> R.string.latest_family_desc_oneui
    key == LatestVersions.VKD3D && family == ":gn" -> R.string.latest_family_desc_vkd3d_gn
    key == LatestVersions.VKD3D && family == ":" -> R.string.latest_family_desc_vkd3d_main
    key == LatestVersions.FEXCORE && family == ":gn" -> R.string.latest_family_desc_fexcore_gn
    key == LatestVersions.FEXCORE && family == ":" -> R.string.latest_family_desc_fexcore_main
    else -> null
}

/** One sentence on what the component of picker [key] does; null for a picker without one. */
private fun componentIntro(key: String): Int? = when (key) {
    LatestVersions.WRAPPER, LatestVersions.DRIVER -> R.string.latest_family_intro_driver
    LatestVersions.DXVK -> R.string.latest_family_intro_dxvk
    LatestVersions.VKD3D -> R.string.latest_family_intro_vkd3d
    LatestVersions.WINE -> R.string.latest_family_intro_wine
    LatestVersions.FEXCORE -> R.string.latest_family_intro_fexcore
    else -> null
}

/**
 * The family of the version a fresh install uses on this device, or null when it is not offered.
 * Read at call time: MainActivity changes the DefaultVersion statics for the GPU.
 */
private fun recommendedFamily(key: String, ids: List<String>): String? {
    val default = when (key) {
        LatestVersions.WINE -> DefaultVersion.WINE_VERSION
        LatestVersions.WRAPPER -> DefaultVersion.WRAPPER
        LatestVersions.DXVK -> DefaultVersion.DXVK
        LatestVersions.VKD3D -> DefaultVersion.VKD3D
        LatestVersions.BOX64 -> DefaultVersion.BOX64
        LatestVersions.FEXCORE -> DefaultVersion.FEXCORE
        else -> ids.firstOrNull() // the glibc driver lists start with their default
    } ?: return null
    return LatestVersions.family(default).takeIf { it in LatestVersions.families(ids) }
}

/** The families picker [key] offers: the recommended one, the ones with a description, the rest, then Any. */
private fun familyOptions(key: String, ids: List<String>): List<String> {
    val recommended = recommendedFamily(key, ids)
    val (known, unknown) = LatestVersions.families(ids).filter { it != recommended }
        .partition { familyDescription(key, it) != null }
    return listOfNotNull(recommended) + known + unknown + listOfNotNull(LatestVersions.ANY.takeIf { LatestVersions.allowsAny(key) })
}

@Composable
private fun familyLabel(key: String, family: String, ids: List<String>): String {
    val name = when {
        family == LatestVersions.ANY -> return stringResource(R.string.latest_family_any)
        KNOWN_NAMES[key to family] != null -> KNOWN_NAMES.getValue(key to family)
        family == ":" && key != LatestVersions.WRAPPER -> stringResource(R.string.latest_family_main)
        // a family without a name is shown as its newest member; a stored one that left the list as its key
        else -> ids.filter { LatestVersions.family(it) == family }.maxWithOrNull(LatestVersions::compareVersions) ?: family
    }
    return if (family == recommendedFamily(key, ids)) stringResource(R.string.latest_family_recommended, name) else name
}

/** The ids of a picker list that are on the device; a list without flags is bundled, so all of it is. */
fun installedIds(ids: List<String>, muted: List<Boolean>?): Set<String> =
    ids.filterIndexed { i, _ -> muted?.getOrNull(i) != true }.toSet()

/**
 * A version picker with its "Always use latest" switch. Off: [picker], unchanged. On: a family picker
 * and an info tile instead, and [apply] moves the stored version ([current]) to the newest of the
 * family that is on the device. Nothing downloads here; a newer version is installed at launch.
 */
@Composable
fun LatestVersionRows(
    state: ContainerConfigState,
    key: String,
    ids: List<String>,
    installed: Set<String>,
    current: String,
    apply: (String) -> Unit,
    picker: @Composable () -> Unit,
) {
    val family = LatestVersions.familyOf(state.config.value.latestVersions, key)
    if (family == null) picker() else LatestFamilyPicker(state, key, family, ids, installed, current)
    SettingsSwitch(
        colors = settingsTileColorsAlt(),
        title = { Text(text = stringResource(R.string.always_use_latest_version)) },
        subtitle = { Text(text = stringResource(R.string.always_use_latest_version_description)) },
        state = family != null,
        onCheckedChange = { on ->
            val config = state.config.value
            // starts on the family of the version in use
            val next = if (on) LatestVersions.family(current.ifEmpty { ids.firstOrNull().orEmpty() }) else null
            state.config.value = config.copy(latestVersions = LatestVersions.with(config.latestVersions, key, next))
        },
    )
    LaunchedEffect(family, ids, installed, current) {
        if (family == null) return@LaunchedEffect
        // installed ids only: a version stored here is used as it is, the launch installs only newer ones
        val target = LatestVersions.newest(current, ids.filter { it in installed }, family)
        val sameLine = family == LatestVersions.ANY || LatestVersions.family(current) == family
        // never a step back: the lists are short until the online list has loaded
        if (target != current && (!sameLine || LatestVersions.compareVersions(target, current) > 0)) apply(target)
    }
}

@Composable
private fun LatestFamilyPicker(
    state: ContainerConfigState,
    key: String,
    family: String,
    ids: List<String>,
    installed: Set<String>,
    current: String,
) {
    val options = familyOptions(key, ids)
    val labels = options.map { familyLabel(key, it, ids) }
    SettingsListDropdown(
        colors = settingsTileColors(),
        title = { Text(text = stringResource(R.string.latest_family_title)) },
        subtitle = {
            Text(text = stringResource(R.string.latest_family_current, LatestVersions.newest(current, ids, family, installed)))
        },
        value = options.indexOf(family),
        items = labels,
        fallbackDisplay = familyLabel(key, family, ids),
        onItemSelected = { idx ->
            val config = state.config.value
            state.config.value = config.copy(latestVersions = LatestVersions.with(config.latestVersions, key, options[idx]))
        },
    )

    var showInfo by remember { mutableStateOf(false) }
    // readable in a default-mode category too: it changes nothing
    CompositionLocalProvider(LocalSettingsGroupEnabled provides true) {
        SettingsMenuLink(
            colors = settingsTileColorsAlt(),
            title = { Text(text = stringResource(R.string.latest_family_info_title)) },
            subtitle = { Text(text = stringResource(R.string.latest_family_info_subtitle)) },
            onClick = { showInfo = true },
        )
    }
    if (showInfo) {
        DialogSound()
        val scroll = rememberScrollState()
        ThemedAlertDialog(
            onDismissRequest = { showInfo = false },
            modifier = Modifier.dialogScrollKeys(scroll),
            title = { Text(stringResource(R.string.latest_family_info_title)) },
            text = { Column(Modifier.verticalScroll(scroll)) { LatestFamilyInfo(key, family, ids) } },
            confirmButton = { RingTextButton(onClick = { showInfo = false }) { Text(stringResource(R.string.close)) } },
            containerColor = PluviaTheme.dialogContainerColor,
            titleContentColor = PluviaTheme.dialogTitleColor,
            textContentColor = PluviaTheme.dialogTextColor,
        )
    }
}

/** The body of "How do the families differ?": the component's lead, a card per family with a text, one for the rest, then Any. */
@Composable
internal fun LatestFamilyInfo(key: String, family: String, ids: List<String>) {
    val options = familyOptions(key, ids)
    val recommended = recommendedFamily(key, ids)

    // the families without a text of their own share one card, except the regular release line: "Main releases" are not special builds
    fun isOther(f: String) = f != LatestVersions.ANY && !(f == ":" && key != LatestVersions.WRAPPER) && familyDescription(key, f) == null
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        componentIntro(key)?.let {
            Text(
                stringResource(it),
                style = MaterialTheme.typography.bodyLarge,
                color = PluviaTheme.dialogTitleColor,
                modifier = Modifier.padding(bottom = 4.dp),
            )
        }
        options.filter { it != LatestVersions.ANY }.forEach { f ->
            familyDescription(key, f)?.let {
                FamilyCard(familyLabel(key, f, ids), stringResource(it), selected = f == family, recommended = f == recommended)
            }
        }
        if (options.any(::isOther)) FamilyCard(null, stringResource(R.string.latest_family_desc_generic), selected = isOther(family))
        if (LatestVersions.ANY in options) {
            FamilyCard(
                stringResource(R.string.latest_family_any),
                stringResource(R.string.latest_family_desc_any),
                selected = family == LatestVersions.ANY,
                caution = true,
            )
        }
    }
}

/** One family in the info dialog: an optional header ([name] with its marker), the text, and a check when [selected]. */
@Composable
private fun FamilyCard(name: String?, text: String, selected: Boolean, recommended: Boolean = false, caution: Boolean = false) {
    val colors = PluviaTheme.colors
    val shape = PluviaTheme.shape(12.dp)
    val fill = if (caution) colors.accentWarning.copy(alpha = 0.12f) else PluviaTheme.dialogTitleColor.copy(alpha = 0.06f)
    val border = when {
        selected -> BorderStroke(2.dp, colors.accentPurple)
        caution -> BorderStroke(1.dp, colors.accentWarning.copy(alpha = 0.5f))
        else -> null
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(fill)
            .then(if (border != null) Modifier.border(border, shape) else Modifier)
            .semantics(mergeDescendants = true) { this.selected = selected }
            .padding(12.dp),
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Column(Modifier.weight(1f)) {
            if (name != null) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    when {
                        caution -> Icon(Icons.Rounded.Warning, null, tint = colors.accentWarning, modifier = Modifier.size(18.dp))
                        recommended -> Icon(Icons.Filled.ThumbUp, null, tint = colors.accentSuccess, modifier = Modifier.size(18.dp))
                    }
                    Text(name, style = MaterialTheme.typography.titleSmall, color = PluviaTheme.dialogTitleColor)
                }
            }
            Text(text, style = MaterialTheme.typography.bodyMedium, modifier = if (name != null) Modifier.padding(top = 2.dp) else Modifier)
        }
        if (selected) {
            Icon(
                Icons.Filled.CheckCircle,
                contentDescription = stringResource(R.string.selected),
                tint = colors.accentPurple,
                modifier = Modifier.size(18.dp),
            )
        }
    }
}
