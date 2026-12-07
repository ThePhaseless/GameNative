package app.gamenative.ui.component.dialog

import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.gamenative.R
import app.gamenative.ui.component.focusRing
import app.gamenative.ui.theme.PluviaTheme
import app.gamenative.utils.ConfigCategory
import app.gamenative.utils.DefaultSettings
import com.winlator.container.Container
import com.winlator.container.ContainerData

/**
 * "Use defaults" of a game's config dialog: gives the config with that category reset to the defaults (and
 * flagged); the dialog shows it, and only Save persists it. Null in the defaults dialog and for a game opened
 * as html5, which have no default mode. Provided by ContainerConfigDialog, so the dialog body (at the dex
 * verifier's register limit) needs no extra local.
 */
val LocalUseDefaults = compositionLocalOf<((ConfigCategory, ContainerData) -> ContainerData)?> { null }

/** Says whether [category] follows the defaults for this game, with the button that switches mode. */
@Composable
fun DefaultModeBanner(state: ContainerConfigState, category: ConfigCategory, default: Boolean) {
    val config = state.config.value
    if (default || config.containerVariant.equals(Container.CONTAINER_VARIANT_HTML5, ignoreCase = true)) return
    // null: the dialog has no default mode (a game opened as html5 has none until it is saved as wine)
    val useDefaults = LocalUseDefaults.current ?: return
    val locked = DefaultSettings.isLocked(config, category, default)
    Surface(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
        shape = PluviaTheme.shape(12.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        contentColor = MaterialTheme.colorScheme.onSurface,
    ) {
        Column(modifier = Modifier.padding(start = 16.dp, top = 12.dp, end = 16.dp, bottom = 4.dp)) {
            Text(
                text = stringResource(
                    when {
                        locked -> R.string.container_config_default_mode_notice
                        category in DefaultSettings.parse(config.knownConfigCategories) -> R.string.container_config_known_config_notice
                        else -> R.string.container_config_custom_mode_notice
                    },
                ),
                style = MaterialTheme.typography.bodyMedium,
            )
            val interaction = remember { MutableInteractionSource() }
            TextButton(
                // the config is read at click time: other rows may have changed it since composition
                onClick = {
                    if (locked) {
                        state.config.value = DefaultSettings.toCustom(state.config.value, category)
                    } else {
                        state.show(useDefaults(category, state.config.value))
                    }
                },
                interactionSource = interaction,
                modifier = Modifier.focusRing(interaction, ButtonDefaults.textShape, width = 2.dp),
            ) {
                Text(
                    text = stringResource(
                        if (locked) R.string.container_config_switch_to_custom else R.string.container_config_use_defaults,
                    ),
                )
            }
        }
    }
}
