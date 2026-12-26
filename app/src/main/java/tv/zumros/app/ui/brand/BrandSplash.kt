package tv.zumros.app.ui.brand

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.util.lerp
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import tv.zumros.app.ui.components.LoadingIndicator
import tv.zumros.app.ui.components.blockTouchesBelow
import tv.zumros.app.ui.theme.ZumrosColors
import tv.zumros.app.ui.theme.ZumrosDimens
import tv.zumros.app.ui.theme.ZumrosMotion

/**
 * The brand intro at launch: the mark settles in and a line of light grows from its middle
 * under it, once, in about a second. It goes away with a short fade when the intro has played
 * and [ready] is true (the session is checked and the first screen known), then calls
 * [onFinished]. The app starts underneath meanwhile, the last channel included, so the intro
 * adds almost no wait.
 *
 * Every animated value is read in the draw phase, so the intro never recomposes per frame.
 */
@Composable
fun BrandSplash(ready: Boolean, onFinished: () -> Unit, modifier: Modifier = Modifier) {
    val mark = remember { Animatable(0f) }
    val line = remember { Animatable(0f) }
    val visibility = remember { Animatable(1f) }
    var introPlayed by remember { mutableStateOf(false) }
    val finished by rememberUpdatedState(onFinished)

    LaunchedEffect(Unit) {
        coroutineScope {
            launch { mark.animateTo(1f, tween(ZumrosMotion.SPLASH_MARK_IN_MS, easing = FastOutSlowInEasing)) }
            launch {
                line.animateTo(
                    1f,
                    tween(ZumrosMotion.SPLASH_LINE_MS, delayMillis = ZumrosMotion.SPLASH_LINE_DELAY_MS, easing = LinearOutSlowInEasing),
                )
            }
        }
        introPlayed = true
    }
    LaunchedEffect(introPlayed, ready) {
        if (introPlayed && ready) {
            visibility.animateTo(0f, tween(ZumrosMotion.SPLASH_FADE_OUT_MS))
            finished()
        }
    }

    Box(
        modifier = modifier
            .testTag(TAG_SPLASH)
            .fillMaxSize()
            .graphicsLayer { alpha = visibility.value }
            .blockTouchesBelow()
            .background(ZumrosColors.Background),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(ZumrosDimens.SpaceM),
        ) {
            // As tall as the progress below, so the mark and its line stay centred on the screen.
            Box(Modifier.size(ZumrosDimens.ProgressSizeSmall))
            BrandMark(
                size = BrandMarkSize.Large,
                stacked = true,
                modifier = Modifier.graphicsLayer {
                    alpha = mark.value
                    val scale = lerp(ZumrosMotion.SPLASH_MARK_START_SCALE, 1f, mark.value)
                    scaleX = scale
                    scaleY = scale
                },
            )
            val lineColor = ZumrosColors.Accent
            Box(
                Modifier
                    .width(ZumrosDimens.SplashLineWidth)
                    .height(ZumrosDimens.SplashGlowHeight)
                    .drawWithCache {
                        val core = Brush.horizontalGradient(
                            listOf(ZumrosColors.Transparent, lineColor, ZumrosColors.Transparent),
                        )
                        val glowRadius = size.height / 2
                        val glow = Brush.radialGradient(
                            colors = listOf(ZumrosColors.SplashGlow, ZumrosColors.Transparent),
                            center = Offset(size.width / 2, size.height / 2),
                            radius = glowRadius,
                        )
                        val lineHeight = ZumrosDimens.SplashLineHeight.toPx()
                        onDrawBehind {
                            val grown = line.value
                            if (grown > 0f) {
                                // A circle of light stretched sideways about the middle: it fades
                                // out upward, downward and toward both ends of the line.
                                scale(scaleX = size.width * grown / size.height, scaleY = 1f) {
                                    drawCircle(glow, radius = glowRadius)
                                }
                                // Scaled, not cropped, so the line keeps its soft ends as it grows.
                                scale(scaleX = grown, scaleY = 1f) {
                                    drawRect(
                                        brush = core,
                                        topLeft = Offset(0f, (size.height - lineHeight) / 2),
                                        size = Size(size.width, lineHeight),
                                    )
                                }
                            }
                        }
                    },
            )
            // Only if starting takes longer than the intro: then progress shows, never a frozen mark.
            Box(Modifier.size(ZumrosDimens.ProgressSizeSmall)) {
                if (introPlayed && !ready) {
                    LoadingIndicator(size = ZumrosDimens.ProgressSizeSmall, strokeWidth = ZumrosDimens.ProgressStrokeSmall)
                }
            }
        }
    }
}

const val TAG_SPLASH = "splash"
