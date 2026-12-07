package app.gamenative.utils

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager

object IconSwitcher {
    // launcher activity-aliases in AndroidManifest.xml, in the order of the settings icon picker
    private val ALIASES = listOf("MainActivityAliasDefault", "MainActivityAliasAlt", "MainActivityAliasYou")

    /** Shows launcher icon [variant]: 0 default, 1 alternate, 2 Material You (Android 12+). */
    fun applyLauncherIcon(context: Context, variant: Int) {
        val packageManager = context.packageManager
        // the chosen alias first, so the app is never without a launcher entry
        (listOf(variant) + ALIASES.indices.filter { it != variant }).forEach { i ->
            packageManager.setComponentEnabledSetting(
                ComponentName(context, "app.gamenative.${ALIASES[i]}"),
                if (i == variant) PackageManager.COMPONENT_ENABLED_STATE_ENABLED else PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
                PackageManager.DONT_KILL_APP,
            )
        }
    }
}
