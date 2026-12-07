package app.gamenative.ui.component.dialog

import android.app.Application
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.test.core.app.ApplicationProvider
import app.gamenative.R
import app.gamenative.utils.LatestVersions
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [29])
class LatestFamilyInfoTest {
    @get:Rule val compose = createComposeRule()

    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val ids = listOf("2.7.1", "async-1.10.3", "1.10.9-sarek", "2.4.1-gplasync", "2.6.1-gplasync")

    private fun render(family: String, ids: List<String> = this.ids) {
        // guards against parser changes the cases below rely on
        assertEquals(":async", LatestVersions.family("async-1.10.3"))
        assertEquals(":foo", LatestVersions.family("2.5-foo"))
        compose.setContent {
            MaterialTheme {
                Column(Modifier.verticalScroll(rememberScrollState())) { LatestFamilyInfo(LatestVersions.DXVK, family, ids) }
            }
        }
    }

    @Test fun selectedAndRecommendedFamiliesAreMarked() {
        render(":async")
        compose.onNodeWithText(app.getString(R.string.latest_family_intro_dxvk)).assertIsDisplayed()
        compose.onNodeWithText("DXVK Async", substring = true).assertIsSelected()
        compose.onNodeWithText(app.getString(R.string.latest_family_recommended, "DXVK GPLAsync"), substring = true).assertIsNotSelected()
        compose.onNodeWithText(app.getString(R.string.latest_family_any), substring = true).assertIsNotSelected()
        compose.onNodeWithText(app.getString(R.string.latest_family_desc_generic), substring = true).assertDoesNotExist()
        compose.onAllNodesWithContentDescription(app.getString(R.string.selected)).assertCountEquals(1)
    }

    @Test fun familyWithoutOwnTextMarksTheOtherCard() {
        render(":foo", ids + "2.5-foo")
        compose.onNode(
            hasText(app.getString(R.string.latest_family_desc_generic), substring = true) and
                hasContentDescription(app.getString(R.string.selected)),
        ).assertIsSelected()
        compose.onNodeWithText("DXVK Async", substring = true).assertIsNotSelected()
    }
}
