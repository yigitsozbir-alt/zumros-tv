package tv.zumros.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import tv.zumros.app.ui.components.FocusCard
import tv.zumros.app.ui.components.ZumrosButton
import tv.zumros.app.ui.components.ZumrosCheckbox
import tv.zumros.app.ui.components.ZumrosTab
import tv.zumros.app.ui.theme.ZumrosColors
import tv.zumros.app.ui.theme.ZumrosDimens
import tv.zumros.app.ui.theme.ZumrosTheme

/**
 * Focus is drawn whenever an element holds it: the pixels of the rose-gold border, not only
 * the focus the system reports. The case that matters is an element that takes focus in the
 * recomposition that brings it to the screen, as the first row of a dialog's next step does.
 */
@OptIn(ExperimentalTestApi::class)
@RunWith(AndroidJUnit4::class)
class FocusVisualTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val element = "element"

    private fun canvas(content: @Composable () -> Unit) {
        composeRule.setContent {
            ZumrosTheme {
                Box(
                    modifier = Modifier
                        .requiredSize(TV_CANVAS_WIDTH, TV_CANVAS_HEIGHT)
                        .background(ZumrosColors.Background)
                        .testTag(TV_CANVAS),
                    contentAlignment = Alignment.Center,
                ) { content() }
            }
        }
        composeRule.waitForIdle()
    }

    /** Shows [content] on a screen that is already up, and hands it focus before its own effects start. */
    private fun showFocusedAsItAppears(content: @Composable (Modifier) -> Unit) {
        var shown by mutableStateOf(false)
        canvas {
            if (shown) {
                val requester = remember { FocusRequester() }
                // An effect declared before the element runs before the element's own effects are
                // started: focus is there first, as when the system moves it off a row that the
                // same recomposition removed.
                DisposableEffect(Unit) {
                    requester.requestFocus()
                    onDispose {}
                }
                content(Modifier.focusRequester(requester).testTag(element))
            }
        }
        shown = true
        composeRule.waitForIdle()
        composeRule.onNodeWithTag(element).assertIsFocused()
    }

    private fun focusDrawn() = composeRule.drawsFocusBorder(element)

    @Test
    fun aCardAtRestDrawsNoFocusBorder() {
        canvas { FocusCard(onClick = {}, modifier = Modifier.size(CARD_WIDTH, CARD_HEIGHT).testTag(element)) {} }

        assertFalse("a card nobody focused draws the focus border", focusDrawn())
    }

    @Test
    fun aCardFocusedOnceItIsOnTheScreenDrawsItsBorder() {
        val requester = FocusRequester()
        canvas {
            FocusCard(onClick = {}, modifier = Modifier.size(CARD_WIDTH, CARD_HEIGHT).focusRequester(requester).testTag(element)) {}
        }

        composeRule.runOnIdle { requester.requestFocus() }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag(element).assertIsFocused()
        assertTrue("the focused card draws no focus border", focusDrawn())
    }

    @Test
    fun aCardFocusedAsItAppearsDrawsItsBorder() {
        showFocusedAsItAppears { modifier -> FocusCard(onClick = {}, modifier = modifier.size(CARD_WIDTH, CARD_HEIGHT)) {} }

        assertTrue("the card holds focus and draws no focus border", focusDrawn())
    }

    @Test
    fun aButtonFocusedAsItAppearsDrawsItsBorder() {
        showFocusedAsItAppears { modifier -> ZumrosButton(text = "Kapat", onClick = {}, modifier = modifier) }

        assertTrue("the button holds focus and draws no focus border", focusDrawn())
    }

    /** The update screen's GÜNCELLE: a primary button shows focus by filling with rose gold. */
    @Test
    fun aLargePrimaryButtonFocusedAsItAppearsFillsWithRoseGold() {
        showFocusedAsItAppears { modifier ->
            ZumrosButton(text = "GÜNCELLE", onClick = {}, modifier = modifier, primary = true, large = true)
        }

        assertTrue("the large button holds focus and is not filled", composeRule.fillsWithRoseGold(element))
    }

    @Test
    fun aLargePrimaryButtonAtRestIsNotFilled() {
        canvas {
            ZumrosButton(text = "GÜNCELLE", onClick = {}, modifier = Modifier.testTag(element), primary = true, large = true)
        }

        assertFalse("a large button nobody focused is filled", composeRule.fillsWithRoseGold(element))
    }

    @Test
    fun aButtonThatCannotBePressedStillDrawsTheFocusItHolds() {
        showFocusedAsItAppears { modifier -> ZumrosButton(text = "Kapat", onClick = {}, modifier = modifier, enabled = false) }

        assertTrue("the disabled button holds focus and draws no focus border", focusDrawn())
    }

    @Test
    fun aTabFocusedAsItAppearsDrawsItsBorder() {
        showFocusedAsItAppears { modifier -> ZumrosTab(text = "Kod", selected = false, onClick = {}, modifier = modifier) }

        assertTrue("the tab holds focus and draws no focus border", focusDrawn())
    }

    @Test
    fun aCheckboxFocusedAsItAppearsDrawsItsBorder() {
        showFocusedAsItAppears { modifier -> ZumrosCheckbox(text = "Beni hatırla", checked = true, onToggle = {}, modifier = modifier) }

        assertTrue("the checkbox holds focus and draws no focus border", focusDrawn())
    }

    @Test
    fun aCheckboxThatCannotBeChangedStillDrawsTheFocusItHolds() {
        showFocusedAsItAppears { modifier ->
            ZumrosCheckbox(text = "Beni hatırla", checked = true, onToggle = {}, modifier = modifier, enabled = false)
        }

        assertTrue("the disabled checkbox holds focus and draws no focus border", focusDrawn())
    }

    private companion object {
        val CARD_WIDTH = ZumrosDimens.ButtonMinHeight * 4
        val CARD_HEIGHT = ZumrosDimens.ButtonMinHeight
    }
}
