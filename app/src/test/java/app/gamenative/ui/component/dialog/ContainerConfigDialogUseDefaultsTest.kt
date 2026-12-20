package app.gamenative.ui.component.dialog

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import app.gamenative.PrefManager
import app.gamenative.R
import com.winlator.container.ContainerData
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

// "Use defaults" resets the tab inside the open dialog; only Save persists.
@RunWith(RobolectricTestRunner::class)
// landscape: a portrait screen shows the side tabs as icons only
@Config(application = Application::class, sdk = [29], qualifiers = "w1280dp-h720dp-land")
class ContainerConfigDialogUseDefaultsTest {
    @get:Rule val compose = createComposeRule()
    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val saved = mutableListOf<ContainerData>()

    @Before fun setUp() {
        PrefManager.init(app)
        // the defaults the tests reset to
        PrefManager.containerLanguage = "english"
        PrefManager.mouseWarpOverride = "disable"
        PrefManager.dxWrapper = "dxvk"
        PrefManager.dxWrapperAuto = false // with Auto on, the wrapper row reads config and skips dxWrapperIndex
    }

    // inspection mode: the body skips the native GPU extension query
    private fun open(initial: ContainerData) = compose.setContent {
        CompositionLocalProvider(LocalInspectionMode provides true) {
            MaterialTheme {
                ContainerConfigDialog(title = "Game", initialConfig = initial, onDismissRequest = {}, onSave = { saved += it })
            }
        }
    }

    private fun useDefaults() {
        compose.onNodeWithText(app.getString(R.string.container_config_use_defaults)).performClick()
        compose.waitForIdle()
        assertEquals("Use defaults must not save", 0, saved.size)
    }

    @Test fun generalTabSwitchesToDefaultModeAndMarksTheDialogUnsaved() {
        open(ContainerData(language = "japanese", defaultCategories = ""))
        compose.onNodeWithText("Japanese").assertExists()
        useDefaults()
        compose.onNodeWithText(app.getString(R.string.container_config_switch_to_custom)).assertIsDisplayed()
        compose.onNodeWithText("English").assertExists()
        // same initialConfig != config check as the close prompt
        compose.onNodeWithText(app.getString(R.string.save) + " *").assertIsDisplayed()
    }

    @Test fun knownConfigTextShowsUntilUseDefaults() {
        val known = app.getString(R.string.container_config_known_config_notice)
        val custom = app.getString(R.string.container_config_custom_mode_notice)
        open(ContainerData(language = "japanese", defaultCategories = "", knownConfigCategories = "general"))
        compose.onNodeWithText(known).assertIsDisplayed()
        compose.onNodeWithText(custom).assertDoesNotExist()
        useDefaults()
        compose.onNodeWithText(app.getString(R.string.container_config_switch_to_custom)).performClick()
        compose.waitForIdle()
        compose.onNodeWithText(custom).assertIsDisplayed()
        compose.onNodeWithText(known).assertDoesNotExist()
    }

    @Test fun wineTabStaysOpenAndShowsTheDefaults() {
        open(ContainerData(mouseWarpOverride = "force", defaultCategories = ""))
        compose.onNodeWithText(app.getString(R.string.container_config_tab_wine)).performScrollTo().performClick()
        compose.onNodeWithText("Force").assertExists()
        useDefaults()
        compose.onNodeWithText(app.getString(R.string.mouse_warp_override)).assertExists()
        compose.onNodeWithText("Disable").assertExists()
        compose.onNodeWithText("Force").assertDoesNotExist()
    }

    @Test fun graphicsTabShowsTheDefaultWrapper() {
        // not a Vortek-like driver: the DX wrapper rows would query the GPU's Vulkan version through a native library
        PrefManager.graphicsDriver = "turnip"
        open(ContainerData(dxwrapper = "wined3d", dxwrapperAuto = false, graphicsDriver = "turnip", defaultCategories = ""))
        compose.onNodeWithText(app.getString(R.string.container_config_tab_graphics)).performScrollTo().performClick()
        compose.onNodeWithText("WineD3D").assertExists()
        useDefaults()
        // the stored "dxvk" shows as the combined entry
        compose.onNodeWithText("DXVK + VKD3D").assertExists()
        compose.onNodeWithText("WineD3D").assertDoesNotExist()
    }
}
