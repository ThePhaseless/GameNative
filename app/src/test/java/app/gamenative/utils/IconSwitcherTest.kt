package app.gamenative.utils

import android.app.Application
import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager.COMPONENT_ENABLED_STATE_DISABLED
import android.content.pm.PackageManager.COMPONENT_ENABLED_STATE_ENABLED
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class IconSwitcherTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val names = listOf("Default", "Alt", "You")

    private fun assertOnlyEnabled(variant: Int) {
        names.forEachIndexed { i, name ->
            val state = context.packageManager.getComponentEnabledSetting(ComponentName(context, "app.gamenative.MainActivityAlias$name"))
            val expected = if (i == variant) COMPONENT_ENABLED_STATE_ENABLED else COMPONENT_ENABLED_STATE_DISABLED
            assertEquals("variant $variant, alias $name", expected, state)
        }
    }

    @Test
    fun eachVariantEnablesExactlyItsAlias() {
        for (variant in 0..2) {
            IconSwitcher.applyLauncherIcon(context, variant)
            assertOnlyEnabled(variant)
        }
    }

    @Test
    fun switchingBackFromMaterialYouDisablesIt() {
        IconSwitcher.applyLauncherIcon(context, 2)
        IconSwitcher.applyLauncherIcon(context, 0)
        assertOnlyEnabled(0)
    }
}
