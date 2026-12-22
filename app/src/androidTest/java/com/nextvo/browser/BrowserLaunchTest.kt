package com.nextvo.browser

import androidx.compose.ui.test.assertExists
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Emulator smoke coverage: launches the actual Activity and verifies that Compose renders Home. */
@RunWith(AndroidJUnit4::class)
class BrowserLaunchTest {
    @get:Rule val composeRule = createAndroidComposeRule<MainActivity>()

    @Test fun activityLaunchesAndRendersHome() {
        composeRule.onNodeWithText("Source smarter.").assertExists()
    }
}
