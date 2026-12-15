package io.celox.leitstand.ui.iterm

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import kotlin.math.abs
import kotlin.math.max

/** Half-width of the bright band, in characters. */
internal const val SHIMMER_HALF_WIDTH = 1.6f

/** One pass over the word, start to end, plus the pause off either edge. */
private const val SHIMMER_PASS_MS = 1400

/**
 * How bright character [index] is while the band's centre stands at [position]:
 * 1 at the centre, falling linearly to 0 at [halfWidth] characters away.
 */
internal fun shimmerWeight(index: Int, position: Float, halfWidth: Float = SHIMMER_HALF_WIDTH): Float =
    max(0f, 1f - abs(index + 0.5f - position) / halfWidth)

/**
 * The band starts this far left of the first character and ends this far right of the last one, so
 * that every pass begins and ends with the whole word at its normal brightness.
 */
internal fun shimmerRange(length: Int, halfWidth: Float = SHIMMER_HALF_WIDTH): ClosedFloatingPointRange<Float> =
    -halfWidth..(length + halfWidth)

/**
 * [text] with a bright band running over it from start to end, again and again — the way coding
 * agents show that they are working. With animations off (system setting) the transition does not
 * run and the text stays at its normal colour.
 */
@Composable
internal fun ShimmerText(text: String, color: Color, style: TextStyle, modifier: Modifier = Modifier) {
    val range = shimmerRange(text.length)
    val position by rememberInfiniteTransition(label = "shimmer").animateFloat(
        initialValue = range.start, targetValue = range.endInclusive,
        animationSpec = infiniteRepeatable(tween(SHIMMER_PASS_MS, easing = LinearEasing), RepeatMode.Restart),
        label = "shimmerPosition",
    )
    // Brighter means towards white on light text and towards the background on dark text.
    val peak = if (color.luminance() > 0.5f) lerp(color, Color.White, 0.85f) else lerp(color, Color.White, 0.55f)
    Text(shimmered(text, position, color, peak), style = style, maxLines = 1, softWrap = false, modifier = modifier)
}

internal fun shimmered(text: String, position: Float, base: Color, peak: Color): AnnotatedString =
    buildAnnotatedString {
        text.forEachIndexed { i, c ->
            withStyle(SpanStyle(color = lerp(base, peak, shimmerWeight(i, position)))) { append(c) }
        }
    }
