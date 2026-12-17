package io.celox.leitstand.ui.iterm

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.text.TextStyle

/** One cycle: the sweep over the word, then a rest with the word plain. */
internal const val SHIMMER_CYCLE_MS = 2000

/** Share of the cycle the band spends crossing the word; the rest it waits off to the right. */
internal const val SHIMMER_SWEEP_SHARE = 0.7f

/** Half-width of the soft light band, relative to the word's width (but at least [SHIMMER_MIN_HALF]). */
private const val SHIMMER_HALF_SHARE = 0.32f
private val SHIMMER_MIN_HALF = 14.dp

/**
 * Where the band stands in a cycle at [t] (0..1): eased across the word during the sweep (slow
 * entry and exit, so it glides instead of starting and stopping hard), then parked at 1.
 */
internal fun shimmerProgress(t: Float): Float {
    if (t >= SHIMMER_SWEEP_SHARE) return 1f
    val x = (t / SHIMMER_SWEEP_SHARE).coerceIn(0f, 1f)
    return x * x * (3 - 2 * x)
}

/** The band's centre in pixels: [half] left of the word at 0, [half] right of it at 1. */
internal fun shimmerBandCentre(progress: Float, width: Float, half: Float): Float =
    -half + (width + 2 * half) * progress

/**
 * [text] with a soft light band gliding over it, again and again — the way coding agents show that
 * they are working. The word is laid out once; the band is painted on top in the draw phase only
 * (the animated value is read there), so nothing is measured or recomposed per frame and the
 * letters never move. With animations off (system setting) the word stays at its normal colour.
 */
@Composable
internal fun ShimmerText(
    text: String,
    color: Color,
    style: TextStyle,
    modifier: Modifier = Modifier,
    onLayout: () -> Unit = {},
) {
    val cycle = rememberInfiniteTransition(label = "shimmer").animateFloat(
        initialValue = 0f, targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(SHIMMER_CYCLE_MS, easing = LinearEasing), RepeatMode.Restart),
        label = "shimmerCycle",
    )
    // Brighter: towards white, more so on light text, where a small step would not show.
    val peak = if (color.luminance() > 0.5f) lerp(color, Color.White, 0.9f) else lerp(color, Color.White, 0.7f)
    Text(
        text, style = style, color = color, maxLines = 1, softWrap = false,
        onTextLayout = { onLayout() },
        modifier = modifier
            // Its own layer, so the band only colours the letters (SrcAtop) and nothing behind them.
            .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
            .drawWithContent {
                drawContent()
                val half = maxOf(size.width * SHIMMER_HALF_SHARE, SHIMMER_MIN_HALF.toPx())
                val centre = shimmerBandCentre(shimmerProgress(cycle.value), size.width, half)
                if (centre - half >= size.width || centre + half <= 0f) return@drawWithContent
                drawRect(
                    brush = Brush.horizontalGradient(
                        0f to Color.Transparent, 0.5f to peak, 1f to Color.Transparent,
                        startX = centre - half, endX = centre + half,
                    ),
                    blendMode = BlendMode.SrcAtop,
                )
            },
    )
}
