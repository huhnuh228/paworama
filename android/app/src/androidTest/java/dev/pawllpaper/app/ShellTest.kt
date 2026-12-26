package dev.pawllpaper.app

import androidx.compose.ui.test.*
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import org.junit.Rule
import org.junit.Test

class ShellTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()
    @org.junit.Before
    fun skipSetupIfShown() {
        compose.waitUntil(10_000) {
            compose.activity.getSharedPreferences("first_setup", 0).getBoolean("complete", false) ||
                compose.onAllNodesWithText("Skip for now").fetchSemanticsNodes().isNotEmpty()
        }
        val setup = compose.onAllNodesWithText("Skip for now")
        if (setup.fetchSemanticsNodes().isNotEmpty()) setup.onFirst().performClick()
    }

    @Test fun smartyStartsOffAndCanBeEnabled() {
        compose.onNode(hasText("Settings") and hasClickAction()).performClick()
        compose.onNodeWithText("Library and previews").performScrollTo().performClick()
        compose.onNodeWithText("Smarty group size limit").assertDoesNotExist()
        compose.onNodeWithText("Enable Smarty").performScrollTo().performClick()
        compose.onNodeWithText("Smarty group size limit").performScrollTo().assertIsDisplayed()
        compose.activityRule.scenario.recreate()
        compose.onNodeWithText("Smarty group size limit").assertExists()
        compose.onNodeWithText("Enable Smarty").performScrollTo().performClick()
        compose.onNodeWithText("Smarty group size limit").assertDoesNotExist()
    }
    @Test fun guideCanBeExploredWithoutImporting() {
        compose.onNode(hasText("Settings") and hasClickAction()).performClick()
        compose.onNodeWithText("Open setup guide").performScrollTo().performClick()
        compose.onNodeWithText("Continue").performClick()
        compose.onNodeWithText("Find your frame").assertIsDisplayed()
        compose.onNodeWithContentDescription("Try zooming").performSemanticsAction(SemanticsActions.SetProgress) { it(1.5f) }
        compose.onNodeWithText("Continue").performClick()
        compose.onNodeWithText("Make a playlist").assertIsDisplayed()
        compose.onNodeWithText("Back").performClick()
        compose.onNodeWithText("Find your frame").assertIsDisplayed()
        compose.onNodeWithText("Skip for now").performClick()
        compose.onNodeWithText("Playback").assertExists()
    }

    @Test fun skippedSetupCanBeReopenedFromSettings() {
        compose.onNode(hasText("Settings") and hasClickAction()).performClick()
        compose.onNodeWithText("Open setup guide").performScrollTo().performClick()
        compose.onNodeWithText("Welcome to Paworama").assertIsDisplayed()
        compose.onNodeWithText("Skip for now").performClick()
        compose.activityRule.scenario.recreate()
        compose.onNodeWithText("Welcome to Paworama").assertDoesNotExist()
        compose.onNodeWithText("Playback").assertExists()
    }

    @Test fun settingsPagesKeepTheOverviewAndRestoreTheOpenPage() {
        compose.onNode(hasText("Settings") and hasClickAction()).performClick()
        compose.onNodeWithText("Wallpaper behavior").assertDoesNotExist()
        for ((link, content) in listOf(
            "Playback" to "Play before first unlock",
            "Library and previews" to "Compact Library grid",
            "Quick Settings tiles" to "Control an active playlist",
            "Storage" to "Storage Manager",
            "Backups" to "Include wallpapers",
            "Updates" to "Installed version",
            "Help" to "Preview diagnostics",
        )) {
            compose.onNodeWithText(link).performScrollTo().assertIsDisplayed()
                .performSemanticsAction(SemanticsActions.OnClick) { it() }
            compose.onNodeWithText(content, substring = true).assertExists()
            if (link == "Quick Settings tiles") {
                compose.onNodeWithText("Random wallpaper").performScrollTo().assertIsDisplayed()
                compose.onNodeWithText("Open playlists").performScrollTo().assertIsDisplayed()
            }
            if (link == "Playback") {
                compose.activityRule.scenario.recreate()
                compose.onNodeWithText(content).assertIsDisplayed()
                val activity = compose.activity
                compose.runOnIdle { activity.onBackPressedDispatcher.onBackPressed() }
            } else compose.onNodeWithContentDescription("Back to settings").performClick()
            compose.onNodeWithText("System").assertExists()
        }
    }

    @Test fun appearanceChoicesPersistAcrossRecreation() {
        val preferences = compose.activity.getSharedPreferences("appearance", 0)
        val originalSystem = preferences.getBoolean("system", true)
        val originalDark = preferences.getBoolean("dark", false)
        val originalDynamic = preferences.getBoolean("dynamic", android.os.Build.VERSION.SDK_INT >= 31)
        try {
            compose.onNode(hasText("Settings") and hasClickAction()).performSemanticsAction(SemanticsActions.OnClick) { it() }
            compose.onNodeWithText(if (originalDark && !originalSystem) "Light" else "Dark").performClick()
            compose.onNodeWithText("Use wallpaper colors").performClick()
            compose.activityRule.scenario.recreate()
            compose.onNodeWithText("System").assertIsNotSelected()
            if (originalDark && !originalSystem) compose.onNodeWithText("Light").assertIsSelected()
            else compose.onNodeWithText("Dark").assertIsSelected()
            if (originalDynamic) compose.onNodeWithText("Use wallpaper colors").assertIsOff()
            else compose.onNodeWithText("Use wallpaper colors").assertIsOn()
        } finally {
            preferences.edit().putBoolean("system", originalSystem).putBoolean("dark", originalDark).putBoolean("dynamic", originalDynamic).commit()
            compose.activityRule.scenario.recreate()
        }
    }
    @Test fun destinationsBackAndSearchRestoration() {
        compose.onNode(hasText("Library") and hasClickAction()).performSemanticsAction(SemanticsActions.OnClick) { it() }
        compose.onNode(hasSetTextAction()).performTextClearance()
        compose.onNode(hasSetTextAction()).performTextInput("restoration-check")
        compose.onNode(hasText("Devices") and hasClickAction()).performSemanticsAction(SemanticsActions.OnClick) { it() }
        compose.onNodeWithText("Connect your desktop").assertIsDisplayed()
        compose.onNodeWithText("Desktop IP address").assertDoesNotExist()
        compose.onNodeWithText("Enter address manually").performClick()
        compose.onNodeWithText("Desktop IP address").assertExists()
        compose.onNode(hasText("Playlists") and hasClickAction()).performSemanticsAction(SemanticsActions.OnClick) { it() }
        compose.onNodeWithText("Make room for a collection").assertIsDisplayed()
        compose.onNode(hasText("Settings") and hasClickAction()).performSemanticsAction(SemanticsActions.OnClick) { it() }
        compose.onNodeWithText("System").assertExists()
        val activity = compose.activity
        compose.runOnIdle { activity.onBackPressedDispatcher.onBackPressed() }
        compose.onNode(hasText("Library") and hasClickAction()).assertIsSelected()
        compose.onNode(hasSetTextAction()).assertTextContains("restoration-check")
        compose.activityRule.scenario.recreate()
        compose.onNode(hasSetTextAction()).assertTextContains("restoration-check")
        compose.onNodeWithText("Clear filters").performClick()
        compose.onNode(hasSetTextAction()).assert(hasText("", substring = false))
    }
}
