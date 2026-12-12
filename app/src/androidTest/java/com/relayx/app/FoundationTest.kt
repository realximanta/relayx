package com.relayx.app

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.relayx.app.transport.TdLibTransport
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class FoundationTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()

    @Test fun packagedNativeRevisionMatchesBuildPin() {
        assertEquals(BuildConfig.TDLIB_REVISION, TdLibTransport.libraryInfo().revision)
    }

    @Test fun diagnosticsSurviveRecreationAndReturnHome() {
        compose.onNodeWithText("Library diagnostics").performClick()
        compose.activityRule.scenario.recreate()
        compose.waitUntil(15_000) {
            compose.onAllNodes(androidx.compose.ui.test.hasText(BuildConfig.TDLIB_REVISION))
                .fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithText("Back").performClick()
        compose.onNodeWithText("RelayX").assertIsDisplayed()
    }
}
