package tv.zumros.app.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import tv.zumros.app.ui.brand.BrandSplash
import tv.zumros.app.ui.brand.TAG_BRAND_MARK
import tv.zumros.app.ui.brand.TAG_SPLASH
import tv.zumros.app.ui.theme.ZumrosTheme

/**
 * The brand intro at launch. Its exact timing is not asserted: the emulator runs with
 * animations off, which shortens it. What holds either way: it never leaves before the app
 * knows its first screen, and it leaves once it does.
 */
@RunWith(AndroidJUnit4::class)
class BrandSplashTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun theSplashWaitsForStartupThenGoesOnce() {
        var ready by mutableStateOf(false)
        var finished = 0
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent { ZumrosTheme { BrandSplash(ready = ready, onFinished = { finished++ }) } }

        composeRule.mainClock.advanceTimeBy(SLOW_STARTUP_MS)
        composeRule.onNodeWithTag(TAG_SPLASH).assertExists()
        composeRule.onNodeWithTag(TAG_BRAND_MARK).assertContentDescriptionEquals("ZUMROS TV")
        assertEquals(0, finished)

        ready = true
        composeRule.mainClock.advanceTimeBy(AFTER_READY_MS)

        assertEquals(1, finished)
    }

    @Test
    fun aQuickStartupStillEndsTheSplashWithoutWaitingLong() {
        var finished = 0
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent { ZumrosTheme { BrandSplash(ready = true, onFinished = { finished++ }) } }

        composeRule.mainClock.advanceTimeBy(MAX_INTRO_MS)

        assertEquals(1, finished)
    }

    private companion object {
        const val SLOW_STARTUP_MS = 5_000L
        const val AFTER_READY_MS = 1_000L

        /** The intro and its fade together stay well under this. */
        const val MAX_INTRO_MS = 1_500L
    }
}
