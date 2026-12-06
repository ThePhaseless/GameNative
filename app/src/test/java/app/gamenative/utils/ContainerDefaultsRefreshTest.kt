package app.gamenative.utils

import app.gamenative.PrefManager
import com.winlator.container.Container
import com.winlator.core.DefaultVersion
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

// a worker or the sticky service can load Container before setContainerDefaults applies the GPU tweaks;
// the fallback defaults must follow DefaultVersion afterwards instead of staying frozen at class init.
@RunWith(RobolectricTestRunner::class)
class ContainerDefaultsRefreshTest {

    @Test
    fun defaultsFollowDefaultVersionAfterRefresh() {
        val variant = DefaultVersion.VARIANT
        val wrapper = DefaultVersion.WRAPPER
        try {
            Container("STEAM_1") // Container is loaded with the untweaked values, as a worker would do
            DefaultVersion.VARIANT = "variant-test"
            DefaultVersion.WRAPPER = "wrapper-test"
            Container.refreshDefaults()
            assertEquals("variant-test", Container.DEFAULT_VARIANT)
            assertTrue(Container.DEFAULT_GRAPHICSDRIVERCONFIG.contains("version=wrapper-test"))
            installFakePrefManager(FakeDataStore()).use {
                assertEquals("variant-test", PrefManager.containerVariant)
            }
        } finally {
            DefaultVersion.VARIANT = variant
            DefaultVersion.WRAPPER = wrapper
            Container.refreshDefaults() // the statics are shared by every test in this JVM
        }
    }
}
