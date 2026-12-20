package io.celox.leitstand.ui.usage

import android.animation.ValueAnimator
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.PowerManager
import androidx.compose.foundation.BorderStroke
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import io.celox.leitstand.iterm.ProviderUsage
import io.celox.leitstand.iterm.Tool
import io.celox.leitstand.iterm.UsageBucket
import io.celox.leitstand.iterm.UsageState
import io.celox.leitstand.usage.Availability
import io.celox.leitstand.usage.UsageMath
import kotlinx.coroutines.delay
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.random.Random

/**
 * One coding agent's live usage reading for the stocks-style atmospheric backdrop:
 * [free] remaining share (0..1) of its tightest active limit, [pace] burn rate (0..1) over the last hour,
 * and [fresh] whether the reading was measured within [Availability.FRESH_MS].
 */
data class BackdropBlob(
    val tool: Tool,
    val free: Float,
    val pace: Float,
    val fresh: Boolean,
)

/**
 * Exact stocks atmospheric moods (`MarketBackdrop.tsx`):
 * - [Bloom] (`bull` in stocks): comfortable reserve (> 20 % free) — emerald-mint top wash, radial emerald &
 *   warm-gold glows, volumetric golden light rays, rising mint/gold bokeh sparks, and pulsing emerald/gold edge.
 * - [Fire] (`fire` in stocks): scarce or exhausted (<= 20 % free) — blazing crimson/orange bottom glow,
 *   flickering flame tongues, crimson top heat reflection, gust-blown embers with trails, and pulsing red edge.
 */
enum class BackdropMood { Bloom, Fire }

/** Target mood parameters of a world ([intensity] 0..1 and [speed] > 0 driven by burn pace). */
data class ZoneMood(
    val mood: BackdropMood,
    val intensity: Float,
    val speed: Float,
)

/**
 * The stocks 1-world or 2-world scene layout (`MarketBackdrop.tsx` `left`, `right`, `split`):
 * - Unsplit (`split == false`): one full-screen [left] world when a single agent is active, all agents are burning,
 *   or all healthy agents sit at a similar reserve level.
 * - Split (`split == true`): two worlds separated along stocks' breathing centre S-wave `seamX(y, t)` —
 *   [left] shows your best remaining headroom (`Bloom`), [right] shows your tightest / burning limit (`Fire`,
 *   or a noticeably tighter `Bloom` reserve).
 */
data class BackdropLayout(
    val left: ZoneMood,
    val right: ZoneMood,
    val split: Boolean,
)

object UsageBackdrop {
    /** A limit growing by 20 percentage points per hour (or faster) drives maximum flow speed. */
    const val FULL_PACE_PER_HOUR = 0.20f

    /** At or below 20 % remaining reserve, an agent transitions from [BackdropMood.Bloom] into [BackdropMood.Fire]. */
    const val SCARCE = 0.20f

    /** Minimum reserve gap between two healthy agents to show a calm `Bloom | Bloom` split seam. */
    const val SPLIT_GAP = 0.25f

    private const val PACE_WINDOW_MS = 3_600_000L
    private const val PACE_MIN_SPAN_MS = 10 * 60_000L

    /** Aggregates readings across all hosts: one reading per tool, picking the newest measurement. */
    fun blobs(usage: Map<Long, List<ProviderUsage>>, now: Long): List<BackdropBlob> =
        fromProviders(usage.values.flatten(), now)

    /** Aggregates readings for a single host (e.g. inside the quota bottom sheet). */
    fun fromProviders(providers: List<ProviderUsage>, now: Long): List<BackdropBlob> =
        providers
            .filter { it.state == UsageState.Ok && UsageMath.active(it).isNotEmpty() }
            .groupBy { it.tool }
            .mapNotNull { (_, readings) -> readings.maxByOrNull { it.measuredAt ?: 0L }?.let { toBlob(it, now) } }
            .sortedBy { it.tool.ordinal }

    private fun toBlob(p: ProviderUsage, now: Long): BackdropBlob {
        val usableGroup = Availability(p, now).groups
            .map { it.limits }
            .filter { it.isNotEmpty() }
            .minByOrNull { limits -> limits.maxOf { stripUsed(it, now) } }
            ?: UsageMath.active(p)
        val bottleneck = usableGroup.maxBy { stripUsed(it, now) }
        val fresh = p.measuredAt?.let { now - it in -60_000L..Availability.FRESH_MS } == true
        val free = (1f - stripUsed(bottleneck, now)).coerceIn(0f, 1f)
        val pace = if (fresh) computePace(bottleneck, now) else 0f
        return BackdropBlob(p.tool, free, pace, fresh)
    }

    private fun computePace(bucket: UsageBucket, now: Long): Float {
        var pts = bucket.history.filter { it.time in (now - PACE_WINDOW_MS)..now }.sortedBy { it.time }
        val resetIdx = pts.indices.drop(1).lastOrNull { pts[it].used < pts[it - 1].used }
        if (resetIdx != null) pts = pts.drop(resetIdx)
        if (pts.size < 2) return 0f
        val spanMs = pts.last().time - pts.first().time
        if (spanMs < PACE_MIN_SPAN_MS) return 0f
        val perHour = (pts.last().used - pts.first().used) / (spanMs / 3_600_000f)
        return (perHour / FULL_PACE_PER_HOUR).coerceIn(0f, 1f)
    }

    /** Maps an agent's [BackdropBlob] to its stocks-style [ZoneMood] via Hermite smoothstep. */
    fun mood(b: BackdropBlob): ZoneMood {
        val speed = 0.65f + 1.45f * b.pace.coerceIn(0f, 1f)
        return if (b.free <= SCARCE) {
            val u = ((SCARCE - b.free) / SCARCE).coerceIn(0f, 1f)
            ZoneMood(BackdropMood.Fire, 0.36f + 0.64f * hermite(u), speed)
        } else {
            val u = ((b.free - SCARCE) / (1f - SCARCE)).coerceIn(0f, 1f)
            val staleScale = if (b.fresh) 1f else 0.80f
            ZoneMood(BackdropMood.Bloom, (0.35f + 0.65f * hermite(u)) * staleScale, speed)
        }
    }

    /**
     * Resolves active agent readings into stocks' 1-world or 2-world split layout (`MarketBackdrop.tsx`):
     * - 1 reading -> full-screen [BackdropMood.Bloom] or [BackdropMood.Fire].
     * - Mixed healthy + scarce readings -> stocks' iconic 2-world split: left = best free reserve (`Bloom`),
     *   right = tightest burning limit (`Fire`), divided by the golden energy seam.
     * - All burning -> unified full-screen `Fire` at the most critical intensity & fastest pace.
     * - All healthy -> 2-world `Bloom | Bloom` split if the spread between best and tightest is >= [SPLIT_GAP],
     *   otherwise unified full-screen `Bloom`.
     */
    fun layout(blobs: List<BackdropBlob>): BackdropLayout? {
        if (blobs.isEmpty()) return null
        if (blobs.size == 1) {
            val m = mood(blobs.single())
            return BackdropLayout(left = m, right = m, split = false)
        }
        val best = blobs.maxBy { it.free }
        val tightest = blobs.minBy { it.free }
        val bestMood = mood(best)
        val tightMood = mood(tightest)
        val fastestSpeed = blobs.maxOf { mood(it).speed }

        return when {
            bestMood.mood == BackdropMood.Fire -> {
                // Every active tool is scarce/empty: full-screen Fire driven by the worst scarcity.
                val full = tightMood.copy(speed = fastestSpeed)
                BackdropLayout(left = full, right = full, split = false)
            }
            tightMood.mood == BackdropMood.Fire -> {
                // Healthy capacity on the left, burning limit on the right — exact stocks Bull | Fire split.
                val healthySpeed = blobs.filter { it.free > SCARCE }.maxOf { mood(it).speed }
                val fireSpeed = blobs.filter { it.free <= SCARCE }.maxOf { mood(it).speed }
                BackdropLayout(
                    left = bestMood.copy(speed = healthySpeed),
                    right = tightMood.copy(speed = fireSpeed),
                    split = true,
                )
            }
            best.free - tightest.free >= SPLIT_GAP -> {
                BackdropLayout(left = bestMood, right = tightMood, split = true)
            }
            else -> {
                val avgIntensity = blobs.map { mood(it).intensity }.average().toFloat()
                val unified = ZoneMood(BackdropMood.Bloom, avgIntensity, fastestSpeed)
                BackdropLayout(left = unified, right = unified, split = false)
            }
        }
    }

    /**
     * Exact stocks `.s-card` mood-reactive 1 dp hairline border (`app.css` lines 209 & 217):
     * - `fire`: `rgba(236, 86, 48, 0.16 + intensity * 0.22)`
     * - `bull`: `rgba(44, 206, 142, 0.16 + intensity * 0.20)`
     */
    fun cardBorder(blobs: List<BackdropBlob>, dark: Boolean): BorderStroke? {
        if (blobs.isEmpty()) return null
        val moods = blobs.map(::mood)
        val maxFire = moods.filter { it.mood == BackdropMood.Fire }.maxOfOrNull { it.intensity }
        if (maxFire != null) {
            val a = (0.16f + maxFire * 0.22f) * (if (dark) 1f else 0.88f)
            return BorderStroke(1.dp, Color(0xFFEC5630).a(a))
        }
        val maxBloom = moods.maxOf { it.intensity }
        val emerald = if (dark) Color(0xFF2CCE8E) else Color(0xFF009460)
        val a = (0.16f + maxBloom * 0.20f) * (if (dark) 1f else 0.85f)
        return BorderStroke(1.dp, emerald.a(a))
    }

    private fun hermite(x: Float): Float {
        val u = x.coerceIn(0f, 1f)
        return u * u * (3f - 2f * u)
    }
}

private const val SEAM_STEPS = 28

private fun Color.a(alpha: Float): Color = copy(alpha = alpha.coerceIn(0f, 1f))

/**
 * Exact colour stops from `stocks/web/src/components/MarketBackdrop.tsx` (dark & light themes),
 * pre-compiled into unit brushes (`center = Offset.Zero, radius = 1f` / `0..1` vertical) so the
 * 60 fps draw loop performs zero `Shader` / `RadialGradient` allocations per frame.
 */
private class StocksBrushes(val dark: Boolean) {
    // Bull (emerald-mint + warm gold) — MarketBackdrop.tsx lines 166-263
    val bullTopWash: Brush = if (dark) {
        Brush.verticalGradient(
            0f to Color(26, 198, 128).a(1f),
            0.45f to Color(110, 230, 175).a(0.44f),
            1f to Color.Transparent,
            startY = 0f,
            endY = 1f,
        )
    } else {
        Brush.verticalGradient(
            0f to Color(0, 148, 96).a(1f),
            0.45f to Color(0, 134, 128).a(0.50f),
            1f to Color.Transparent,
            startY = 0f,
            endY = 1f,
        )
    }

    val bullGlow1: Brush = if (dark) {
        unitRadial(0f to Color(38, 224, 148).a(1f), 0.50f to Color(22, 178, 118).a(0.41f), 1f to Color.Transparent)
    } else {
        unitRadial(0f to Color(0, 152, 108).a(1f), 0.50f to Color(0, 128, 118).a(0.44f), 1f to Color.Transparent)
    }

    val bullGlow2: Brush = if (dark) {
        unitRadial(0f to Color(246, 204, 96).a(1f), 0.55f to Color(230, 180, 72).a(0.38f), 1f to Color.Transparent)
    } else {
        unitRadial(0f to Color(218, 134, 12).a(1f), 0.55f to Color(204, 122, 18).a(0.40f), 1f to Color.Transparent)
    }

    val bullRayColor: Color = if (dark) Color(245, 226, 150) else Color(208, 128, 16)

    val bullSpark0: Brush = unitRadial(
        0f to (if (dark) Color(74, 232, 164) else Color(0, 148, 92)),
        1f to Color.Transparent,
    )
    val bullSpark1: Brush = unitRadial(
        0f to (if (dark) Color(248, 212, 112) else Color(0, 126, 128)),
        1f to Color.Transparent,
    )
    val bullSpark2: Brush = if (dark) {
        unitRadial(0f to Color(255, 244, 194), 0.35f to Color(246, 206, 94).a(0.48f), 1f to Color.Transparent)
    } else {
        unitRadial(0f to Color(198, 114, 6), 0.40f to Color(218, 140, 18).a(0.50f), 1f to Color.Transparent)
    }
    val bullGlint: Color = if (dark) Color(255, 248, 214) else Color(196, 112, 6)

    // Fire (crimson-orange + molten gold) — MarketBackdrop.tsx lines 289-378
    val fireBottomGlow: Brush = Brush.verticalGradient(
        0f to Color.Transparent,
        0.38f to Color(235, 146, 44).a(0.30f),
        0.72f to Color(242, 102, 28).a(0.68f),
        1f to Color(220, 44, 32).a(1f),
        startY = 0f,
        endY = 1f,
    )

    val fireTopGlow: Brush = Brush.verticalGradient(
        0f to Color(195, 28, 34).a(1f),
        1f to Color.Transparent,
        startY = 0f,
        endY = 1f,
    )

    val fireTongueEven: Brush = unitRadial(
        0f to Color(255, 198, 72).a(1f),
        0.38f to Color(242, 86, 26).a(0.76f),
        1f to Color.Transparent,
    )

    val fireTongueOdd: Brush = unitRadial(
        0f to Color(248, 72, 32).a(1f),
        0.45f to Color(218, 38, 30).a(0.56f),
        1f to Color.Transparent,
    )

    val fireEmber0: Brush = unitRadial(
        0f to (if (dark) Color(245, 76, 36) else Color(196, 36, 28)),
        1f to Color.Transparent,
    )
    val fireEmber1: Brush = if (dark) {
        unitRadial(0f to Color(255, 192, 68), 0.45f to Color(244, 92, 28).a(0.50f), 1f to Color.Transparent)
    } else {
        unitRadial(0f to Color(196, 36, 28), 1f to Color.Transparent)
    }
    val fireEmber2: Brush = if (dark) {
        unitRadial(0f to Color(255, 246, 206), 0.35f to Color(255, 166, 48).a(0.58f), 1f to Color.Transparent)
    } else {
        unitRadial(0f to Color(208, 52, 18), 0.35f to Color(226, 98, 20).a(0.60f), 1f to Color.Transparent)
    }

    private fun unitRadial(vararg stops: Pair<Float, Color>): Brush =
        Brush.radialGradient(colorStops = stops, center = Offset.Zero, radius = 1f)
}

private class StocksParticle(
    var x: Float,
    var y: Float,
    val vx: Float,
    val vy: Float,
    val size: Float,
    val phase: Float,
    val alpha: Float,
    val tier: Int,
)

private class WorldSlot(val seed: Int) {
    var mood: BackdropMood = BackdropMood.Bloom
    var intensity: Float = 0f
    var speed: Float = 1f
    var t: Float = seed * 2.4f
    var particles: List<StocksParticle> = emptyList()
    var particlesKey: String? = null
}

private class StocksSceneState {
    val left = WorldSlot(seed = 1)
    val right = WorldSlot(seed = 2)
    var split: Boolean = false
    var active: Boolean = false
    var clock by mutableFloatStateOf(2.4f) // starts at a rich wave phase even on frame 0 / still mode
    var version by mutableIntStateOf(0)
    var simulatedAt: Float = 2.4f
    val leftClip = Path()
    val rightClip = Path()
    val seamPath = Path()
    val rayPath = Path()
}

/**
 * Authentic stocks `MarketBackdrop` for Leitstand:
 * - Reproduces stocks' emerald-mint & warm-gold `Bull` atmosphere, crimson-orange `Fire` magma atmosphere,
 *   bokeh sparks with 4-point star glints, rising embers with motion streaks, clipped centre S-wave split
 *   with the three-layer glowing energy seam, and split/full pulsing screen-edge vignettes.
 */
fun Modifier.usageBackdrop(
    blobs: List<BackdropBlob>,
    base: Color,
    dark: Boolean,
    animate: Boolean,
): Modifier = composed {
    val state = remember { StocksSceneState() }
    val brushes = remember(dark) { StocksBrushes(dark) }
    val owner = LocalLifecycleOwner.current
    val targetLayout = remember(blobs) { UsageBackdrop.layout(blobs) }

    if (!animate || !state.active) {
        if (settleScene(state, targetLayout)) state.version++
    }

    LaunchedEffect(owner, animate, targetLayout) {
        if (!animate || (targetLayout == null && !state.active)) return@LaunchedEffect
        owner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            var lastNanos = withFrameNanos { it }
            while (targetLayout != null || state.active) {
                delay(16)
                withFrameNanos { nowNanos ->
                    val dt = ((nowNanos - lastNanos) / 1e9f).coerceIn(0f, 0.05f)
                    lastNanos = nowNanos
                    stepScene(state, targetLayout, dt)
                    state.clock += dt
                }
            }
        }
    }

    val density = LocalContext.current.resources.displayMetrics.density

    clipToBounds().drawBehind {
        state.clock; state.version
        val hasLeft = state.left.intensity > 0.002f
        val hasRight = state.split && state.right.intensity > 0.002f
        if (!hasLeft && !hasRight) {
            drawRect(base)
            return@drawBehind
        }

        val dt = if (animate) (state.clock - state.simulatedAt).coerceIn(0f, 0.05f) else 0f
        state.simulatedAt = state.clock
        val still = !animate
        val (w, h) = size

        // 1. Stocks `html[data-mood] body` subtle ambient surface tint (app.css lines 198-203)
        val dominant = if (state.split && state.right.intensity > state.left.intensity) state.right else state.left
        drawRect(stocksBodyBase(base, dominant.mood, dominant.intensity, dark))

        if (!state.split) {
            // Single full-screen world (`MarketBackdrop.tsx` line 561)
            ensureWorldParticles(state.left, full = true, xMin = 0f, xMax = w, h = h, still = still)
            drawStocksMoodLayer(state.left, 0f, w, dt, still, brushes, state.rayPath, density)
        } else {
            // Two-world split clipped cleanly along the living centre S-wave (`MarketBackdrop.tsx` lines 563-715)
            buildSplitPaths(w, h, state.clock, still, density, state.leftClip, state.rightClip, state.seamPath)

            if (hasLeft) {
                ensureWorldParticles(state.left, full = false, xMin = 0f, xMax = w * 0.56f, h = h, still = still)
                clipPath(state.leftClip) {
                    drawStocksMoodLayer(state.left, 0f, w * 0.58f, dt, still, brushes, state.rayPath, density)
                }
            }
            if (hasRight) {
                ensureWorldParticles(state.right, full = false, xMin = w * 0.44f, xMax = w, h = h, still = still)
                clipPath(state.rightClip) {
                    drawStocksMoodLayer(state.right, w * 0.42f, w, dt, still, brushes, state.rayPath, density)
                }
            }

            // Stocks' signature 3-layer glowing energy seam wave (`MarketBackdrop.tsx` lines 669-715)
            drawStocksSeam(
                seamPath = state.seamPath,
                left = state.left,
                right = state.right,
                clock = state.clock,
                still = still,
                dark = dark,
                d = density,
            )
        }
    }.drawWithContent {
        drawContent()
        val hasLeft = state.left.intensity > 0.002f
        val hasRight = state.split && state.right.intensity > 0.002f
        if (!hasLeft && !hasRight) return@drawWithContent

        val clock = if (animate) state.clock else null
        if (!state.split) {
            drawStocksEdge(state.left.mood, state.left.intensity, clock, density)
        } else {
            // Split edge vignette: left 50 % and right 50 % (`MarketBackdrop.tsx` lines 736-752)
            val halfW = size.width * 0.5f
            if (hasLeft) {
                clipRect(left = 0f, top = 0f, right = halfW, bottom = size.height) {
                    drawStocksEdge(state.left.mood, state.left.intensity, clock, density)
                }
            }
            if (hasRight) {
                clipRect(left = halfW, top = 0f, right = size.width, bottom = size.height) {
                    drawStocksEdge(state.right.mood, state.right.intensity, clock, density)
                }
            }
        }
    }
}

private fun settleScene(state: StocksSceneState, target: BackdropLayout?): Boolean {
    val before = listOf(
        state.active,
        state.split,
        state.left.mood,
        state.left.intensity,
        state.right.mood,
        state.right.intensity,
    )
    if (target == null) {
        state.active = false
        state.split = false
        state.left.intensity = 0f
        state.right.intensity = 0f
    } else {
        state.active = true
        state.split = target.split
        state.left.mood = target.left.mood
        state.left.intensity = target.left.intensity
        state.left.speed = target.left.speed
        state.right.mood = target.right.mood
        state.right.intensity = target.right.intensity
        state.right.speed = target.right.speed
    }
    val after = listOf(
        state.active,
        state.split,
        state.left.mood,
        state.left.intensity,
        state.right.mood,
        state.right.intensity,
    )
    return before != after
}

private fun stepScene(state: StocksSceneState, target: BackdropLayout?, dt: Float) {
    val ease = min(1f, dt * 1.6f)
    if (target == null) {
        state.left.intensity += (0f - state.left.intensity) * ease
        state.right.intensity += (0f - state.right.intensity) * ease
        state.left.t += dt * state.left.speed
        state.right.t += dt * state.right.speed
        if (state.left.intensity < 0.005f && state.right.intensity < 0.005f) {
            state.left.intensity = 0f
            state.right.intensity = 0f
            state.active = false
        }
        return
    }
    state.active = true
    state.split = target.split
    stepSlot(state.left, target.left, ease, dt)
    stepSlot(state.right, target.right, ease, dt)
}

private fun stepSlot(slot: WorldSlot, target: ZoneMood, ease: Float, dt: Float) {
    slot.speed = target.speed
    val want = if (slot.mood != target.mood) 0f else target.intensity
    slot.intensity += (want - slot.intensity) * ease
    if (slot.mood != target.mood && slot.intensity < 0.025f) {
        slot.mood = target.mood
    }
    slot.t += dt * target.speed
}

/** Stocks `app.css` lines 198-203: `color-mix(in srgb, var(--c-loss) 14%*i, var(--c-surface))` / `var(--c-gain) 10%*i`. */
private fun stocksBodyBase(base: Color, mood: BackdropMood, intensity: Float, dark: Boolean): Color {
    return if (mood == BackdropMood.Fire) {
        val loss = if (dark) Color(0xFFFFB4A9) else Color(0xFFBA1A1A)
        lerp(base, loss, (intensity * (if (dark) 0.10f else 0.08f)).coerceIn(0f, 0.14f))
    } else {
        val gain = if (dark) Color(0xFF73DC82) else Color(0xFF006E2B)
        lerp(base, gain, (intensity * (if (dark) 0.08f else 0.06f)).coerceIn(0f, 0.10f))
    }
}

/** Exact `seamX` curve from `MarketBackdrop.tsx` lines 389-395. */
private fun stocksSeamX(y: Float, w: Float, h: Float, t: Float, still: Boolean): Float {
    val ny = y / max(1f, h)
    if (still) {
        return w * 0.5f +
            sin(ny * 4.2f + 2.04f) * w * 0.048f +
            cos(ny * 8.1f - 1.32f) * w * 0.022f
    }
    return w * 0.5f +
        sin(ny * 4.2f + t * 0.85f) * w * 0.048f +
        cos(ny * 8.1f - t * 0.55f) * w * 0.022f
}

private fun buildSplitPaths(
    w: Float,
    h: Float,
    t: Float,
    still: Boolean,
    d: Float,
    leftClip: Path,
    rightClip: Path,
    seamPath: Path,
) {
    leftClip.reset()
    rightClip.reset()
    seamPath.reset()

    leftClip.moveTo(0f, 0f)
    rightClip.moveTo(w, 0f)
    for (s in 0..SEAM_STEPS) {
        val y = (s.toFloat() / SEAM_STEPS) * h
        val x = stocksSeamX(y, w, h, t, still)
        leftClip.lineTo(x, y)
        rightClip.lineTo(x, y)
    }
    leftClip.lineTo(0f, h)
    leftClip.close()
    rightClip.lineTo(w, h)
    rightClip.close()

    // Extend seam stroke slightly past top/bottom so round caps sit cleanly outside the clipped viewport
    val pad = 32f * d
    val totalH = h + pad * 2f
    for (s in 0..(SEAM_STEPS + 4)) {
        val y = -pad + (s.toFloat() / (SEAM_STEPS + 4)) * totalH
        val x = stocksSeamX(y, w, h, t, still)
        if (s == 0) seamPath.moveTo(x, y) else seamPath.lineTo(x, y)
    }
}

/** Exact 3-layer glowing energy seam from `MarketBackdrop.tsx` lines 669-715. */
private fun DrawScope.drawStocksSeam(
    seamPath: Path,
    left: WorldSlot,
    right: WorldSlot,
    clock: Float,
    still: Boolean,
    dark: Boolean,
    d: Float,
) {
    val seamStrength = max(left.intensity, right.intensity)
    val pulse = if (still) 0.92f else 0.76f + 0.24f * sin(clock * 1.4f)
    val seamAlpha = min(1f, max(0.5f, seamStrength.pow(0.60f))) * pulse
    val clash = left.mood != right.mood

    val outerColor = if (!dark) {
        if (clash) Color(214, 128, 14).a(0.22f * seamAlpha) else Color(0, 126, 134).a(0.18f * seamAlpha)
    } else {
        if (clash) Color(255, 224, 148).a(0.18f * seamAlpha) else Color(180, 240, 230).a(0.15f * seamAlpha)
    }
    val midColor = if (!dark) {
        if (clash) Color(218, 132, 16).a(0.36f * seamAlpha) else Color(0, 132, 136).a(0.30f * seamAlpha)
    } else {
        if (clash) Color(255, 238, 186).a(0.34f * seamAlpha) else Color(216, 250, 244).a(0.30f * seamAlpha)
    }
    val coreColor = if (!dark) {
        if (clash) Color(196, 108, 8).a(0.65f * seamAlpha) else Color(0, 105, 107).a(0.58f * seamAlpha)
    } else {
        if (clash) Color(255, 250, 230).a(0.65f * seamAlpha) else Color(244, 255, 252).a(0.56f * seamAlpha)
    }

    drawPath(seamPath, outerColor, style = Stroke(width = max(44f * d, size.width * 0.055f), cap = StrokeCap.Round, join = StrokeJoin.Round))
    drawPath(seamPath, midColor, style = Stroke(width = 12f * d, cap = StrokeCap.Round, join = StrokeJoin.Round))
    drawPath(seamPath, coreColor, style = Stroke(width = 2.6f * d, cap = StrokeCap.Round, join = StrokeJoin.Round))
}

private fun DrawScope.drawUnitCircle(brush: Brush, cx: Float, cy: Float, radius: Float, alpha: Float) {
    val a = alpha.coerceIn(0f, 1f)
    if (a <= 0.003f || radius <= 1f) return
    withTransform({
        translate(cx, cy)
        scale(radius, radius, Offset.Zero)
    }) {
        drawCircle(brush = brush, radius = 1f, center = Offset.Zero, alpha = a)
    }
}

private fun DrawScope.drawUnitRect(brush: Brush, x: Float, y: Float, w: Float, h: Float, alpha: Float) {
    val a = alpha.coerceIn(0f, 1f)
    if (a <= 0.003f || w <= 1f || h <= 1f) return
    withTransform({
        translate(x, y)
        scale(w, h, Offset.Zero)
    }) {
        drawRect(brush = brush, topLeft = Offset.Zero, size = Size(1f, 1f), alpha = a)
    }
}

/** Exact `drawMoodLayer` from `MarketBackdrop.tsx` lines 141-386. */
private fun DrawScope.drawStocksMoodLayer(
    slot: WorldSlot,
    xMin: Float,
    xMax: Float,
    dt: Float,
    still: Boolean,
    brushes: StocksBrushes,
    rayPath: Path,
    d: Float,
) {
    val i = slot.intensity
    if (i <= 0.001f) return
    val (w, h) = size
    val span = max(1f, xMax - xMin)
    val alphaScale = min(1f, i.pow(0.72f))
    val t = slot.t
    val light = !brushes.dark

    if (slot.mood == BackdropMood.Bloom) {
        val sway1 = sin(t * 0.42f) * span * 0.09f
        val sway2 = cos(t * 0.33f) * span * 0.08f
        val breath = 0.92f + sin(t * 0.9f) * 0.08f
        val reach = max(span, h)

        // 1. Top emerald wash
        val washH = h * (0.55f + i * 0.25f)
        val washAlpha = ((if (light) 0.22f else 0.18f) + i * 0.22f) * breath * alphaScale
        drawUnitRect(brushes.bullTopWash, xMin, 0f, span, washH, washAlpha)

        // 2. Primary emerald radial glow `g1`
        val g1x = xMin + span * 0.28f + sway1
        val g1r = reach * (0.52f + i * 0.16f)
        val g1a = ((if (light) 0.26f + i * 0.24f else 0.22f + i * 0.26f)) * alphaScale
        drawUnitCircle(brushes.bullGlow1, g1x, h * 0.10f, g1r, g1a)

        // 3. Secondary warm-gold radial glow `g2`
        val g2x = xMin + span * 0.76f - sway2
        val g2r = reach * (0.44f + i * 0.15f)
        val g2a = ((if (light) 0.22f + i * 0.22f else 0.18f + i * 0.24f)) * alphaScale
        drawUnitCircle(brushes.bullGlow2, g2x, h * 0.18f, g2r, g2a)

        // 4. Two slow golden volumetric light rays from above
        for (r in 0 until 2) {
            val rx = xMin + span * (0.25f + r * 0.45f) + sin(t * (0.28f + r * 0.09f) + r) * span * 0.06f
            val rw = span * (0.14f + i * 0.06f)
            val drift = span * 0.14f
            rayPath.reset()
            rayPath.moveTo(rx - rw * 0.5f, 0f)
            rayPath.lineTo(rx + rw * 0.5f, 0f)
            rayPath.lineTo(rx + rw * 0.9f + drift, h * 0.85f)
            rayPath.lineTo(rx - rw * 0.2f + drift, h * 0.85f)
            rayPath.close()
            val rayAlpha = ((if (light) 0.07f + i * 0.09f else 0.04f + i * 0.07f)) *
                (0.7f + 0.3f * sin(t * 0.8f + r * 2f)) * alphaScale
            drawPath(
                path = rayPath,
                brush = Brush.linearGradient(
                    colors = listOf(brushes.bullRayColor.a(rayAlpha), Color.Transparent),
                    start = Offset(rx, 0f),
                    end = Offset(rx + drift, h * 0.82f),
                ),
            )
        }

        // 5. Rising emerald & gold bokeh particles + 4-point star glints
        val move = dt * 60f * d * slot.speed
        for (p in slot.particles) {
            if (!still) {
                p.x += (p.vx + sin(t * 0.9f + p.phase) * 0.28f) * move
                p.y += p.vy * move
                if (p.y < -20f * d) {
                    p.y = h + 14f * d
                    p.x = xMin + Random.nextFloat() * span
                }
                if (p.x < xMin - 16f * d) p.x = xMax + 10f * d
                if (p.x > xMax + 16f * d) p.x = xMin - 10f * d
            }
            val twinkle = 0.45f + 0.55f * sin(t * (1.8f + p.tier) + p.phase)
            val a = (p.alpha * twinkle * (0.45f + i * 0.55f) * alphaScale * (if (light) 1.25f else 1f)).coerceIn(0f, 1f)
            if (a <= 0.005f) continue

            val rad = p.size * 3.4f * d
            val brush = when (p.tier) {
                2 -> brushes.bullSpark2
                1 -> brushes.bullSpark1
                else -> brushes.bullSpark0
            }
            drawUnitCircle(brush, p.x, p.y, rad, if (p.tier == 2) min(1f, a * 1.15f) else a)

            if (p.tier == 2 && twinkle > 0.72f) {
                val sp = p.size * 2.8f * d
                val glint = brushes.bullGlint.a(min(0.90f, a * 0.90f))
                drawLine(glint, Offset(p.x - sp, p.y), Offset(p.x + sp, p.y), strokeWidth = d)
                drawLine(glint, Offset(p.x, p.y - sp), Offset(p.x, p.y + sp), strokeWidth = d)
            }
        }
    } else {
        val pulse = 1f + sin(t * (2.1f + i * 1.6f)) * 0.09f
        val baseH = h * (0.44f + i * 0.36f) * pulse

        // 1. Bottom crimson-orange linear glow
        drawUnitRect(brushes.fireBottomGlow, xMin, h - baseH, span, baseH, (0.28f + i * 0.34f) * alphaScale)

        // 2. Top crimson heat reflection when intensity > 0.3
        if (i > 0.30f) {
            val topA = (i - 0.30f) / 0.70f
            val topAlpha = (0.10f + topA * 0.20f) * (0.85f + 0.15f * sin(t * 2.4f)) * alphaScale
            drawUnitRect(brushes.fireTopGlow, xMin, 0f, span, h * 0.32f, topAlpha)
        }

        // 3. 3 or 5 flickering radial flame tongues rising from y = H + 16*d
        val tongues = if (span > w * 0.70f) 5 else 3
        val reach = max(span, h)
        for (k in 0 until tongues) {
            val frac = (k + 0.5f) / tongues
            val cx = xMin + span * frac + sin(t * (1.1f + k * 0.27f) + k * 1.7f) * span * 0.09f
            val flickerH = 0.85f + 0.25f * sin(t * (3.1f + k * 0.6f) + k * 2.1f)
            val r = reach * (0.24f + i * 0.22f) * flickerH
            val brush = if (k % 2 == 0) brushes.fireTongueEven else brushes.fireTongueOdd
            val tongueAlpha = (if (k % 2 == 0) 0.22f + i * 0.24f else 0.24f + i * 0.26f) * alphaScale
            drawUnitCircle(brush, cx, h + 16f * d, r, tongueAlpha)
        }

        // 4. Gust-blown rising embers + tier-2 motion trails
        val move = dt * 60f * d * slot.speed
        for (p in slot.particles) {
            val prevX = p.x
            val prevY = p.y
            if (!still) {
                val gust = sin(t * (2.4f + i * 1.2f) + p.phase) * (0.55f + i * 0.95f)
                p.x += (p.vx + gust) * move
                p.y += p.vy * move
                val resetY = h * (0.28f - i * 0.32f)
                if (p.y < resetY) {
                    p.y = h + 8f * d + Random.nextFloat() * 28f * d
                    p.x = xMin + Random.nextFloat() * span
                }
                if (p.x < xMin - 16f * d) p.x = xMax + 10f * d
                if (p.x > xMax + 16f * d) p.x = xMin - 10f * d
            }
            val heightFade = ((p.y + h * 0.10f) / (h * 1.05f)).coerceIn(0f, 1f)
            val flicker = 0.55f + 0.45f * sin(t * (8.5f + p.tier * 3f) + p.phase)
            val a = (p.alpha * heightFade * flicker * (0.55f + i * 0.45f) * alphaScale * (if (light) 1.15f else 1f)).coerceIn(0f, 1f)
            if (a <= 0.005f) continue

            val rad = p.size * (0.65f + heightFade * 0.55f) * d
            if (!still && p.tier == 2 && abs(p.y - prevY) < 40f * d) {
                drawLine(
                    color = Color(255, 186, 74).a(a * 0.70f),
                    start = Offset(p.x, p.y),
                    end = Offset(prevX - (p.x - prevX) * 2.2f, prevY - (p.y - prevY) * 2.6f),
                    strokeWidth = max(d, rad * 0.55f),
                    cap = StrokeCap.Round,
                )
            }
            val brush = when (p.tier) {
                2 -> brushes.fireEmber2
                1 -> brushes.fireEmber1
                else -> brushes.fireEmber0
            }
            drawUnitCircle(brush, p.x, p.y, rad * 3.1f, if (p.tier == 2) min(1f, a * 1.20f) else a)
        }
    }
}

private fun ensureWorldParticles(
    slot: WorldSlot,
    full: Boolean,
    xMin: Float,
    xMax: Float,
    h: Float,
    still: Boolean,
) {
    val i = slot.intensity
    val key = "${slot.mood}|${(i * 10).roundToInt()}|$full|${xMin.roundToInt()}..${xMax.roundToInt()}x${h.roundToInt()}"
    if (slot.particlesKey == key) return
    slot.particlesKey = key

    val fire = slot.mood == BackdropMood.Fire
    val factor = if (full) 1f else 0.58f
    val count = ((if (fire) 36f + i * 105f else 26f + i * 70f) * factor).roundToInt().coerceAtLeast(10)
    val span = max(1f, xMax - xMin)
    val rng = if (still) Random(slot.seed * 41 + slot.mood.ordinal * 13) else Random.Default

    slot.particles = List(count) { idx ->
        StocksParticle(
            x = xMin + rng.nextFloat() * span,
            y = if (fire) h - rng.nextFloat() * h * (0.65f + i * 0.35f) else rng.nextFloat() * h,
            vx = (rng.nextFloat() - 0.5f) * (if (fire) 0.90f else 0.35f),
            vy = -(if (fire) 0.75f + rng.nextFloat() * (1.40f + i * 2.40f) else 0.22f + rng.nextFloat() * (0.45f + i * 0.65f)),
            size = if (fire) 1.4f + rng.nextFloat() * (2.6f + i * 2.2f) else 1.8f + rng.nextFloat() * (3.4f + i * 2.4f),
            phase = idx * 0.73f + rng.nextFloat() * 6.283f,
            alpha = 0.32f + rng.nextFloat() * (0.38f + i * 0.30f),
            tier = when {
                idx % 5 == 0 -> 2
                idx % 2 == 0 -> 1
                else -> 0
            },
        )
    }
}

/**
 * Exact `.s-mood-edge--fire` and `.s-mood-edge--bull` inset vignettes from `stocks/web/src/styles/app.css`
 * lines 176-195 (drawn per-half when `split` is active).
 */
private fun DrawScope.drawStocksEdge(mood: BackdropMood, intensity: Float, clock: Float?, d: Float) {
    val (w, h) = size
    val edgeScale = min(1f, intensity.pow(0.72f))
    if (mood == BackdropMood.Fire) {
        val pulse = if (clock == null) 1f else 0.78f + 0.22f * (0.5f + 0.5f * sin(clock * 2f * PI.toFloat() / 7.2f))
        val k = edgeScale * pulse
        val red = Color(218, 42, 28).a((0.16f + intensity * 0.28f) * k)
        val e = (70f + intensity * 90f) * d * 0.5f
        drawRect(Brush.horizontalGradient(listOf(red, Color.Transparent), 0f, e), size = Size(e, h))
        drawRect(Brush.horizontalGradient(listOf(Color.Transparent, red), w - e, w), Offset(w - e, 0f), Size(e, h))
        drawRect(Brush.verticalGradient(listOf(red, Color.Transparent), 0f, e), size = Size(w, e))

        val b = (116f + intensity * 124f) * d * 0.6f
        val orange = Color(246, 114, 32).a((0.14f + intensity * 0.24f) * k)
        drawRect(Brush.verticalGradient(listOf(Color.Transparent, orange), h - b, h), Offset(0f, h - b), Size(w, b))
    } else {
        val pulse = if (clock == null) 1f else 0.75f + 0.25f * (0.5f + 0.5f * sin(clock * 2f * PI.toFloat() / 10.4f))
        val k = edgeScale * pulse
        val emerald = Color(28, 198, 132).a((0.10f + intensity * 0.18f) * k)
        val e = (60f + intensity * 80f) * d * 0.5f
        drawRect(Brush.horizontalGradient(listOf(emerald, Color.Transparent), 0f, e), size = Size(e, h))
        drawRect(Brush.horizontalGradient(listOf(Color.Transparent, emerald), w - e, w), Offset(w - e, 0f), Size(e, h))
        drawRect(Brush.verticalGradient(listOf(emerald, Color.Transparent), 0f, e), size = Size(w, e))

        val topGoldH = (94f + intensity * 92f) * d * 0.55f
        val gold = Color(244, 202, 88).a((0.08f + intensity * 0.16f) * k)
        drawRect(Brush.verticalGradient(listOf(gold, Color.Transparent), 0f, topGoldH), size = Size(w, topGoldH))
    }
}

/** False when system animations are disabled or Battery Saver is active — draws one live-updating still frame. */
@Composable
fun rememberBackdropMotion(): Boolean {
    val context = LocalContext.current
    val power = remember { context.getSystemService(PowerManager::class.java) }
    fun allowed(): Boolean = ValueAnimator.areAnimatorsEnabled() && power?.isPowerSaveMode != true
    var motion by remember { mutableStateOf(allowed()) }
    DisposableEffect(context) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(c: Context?, i: Intent?) {
                motion = allowed()
            }
        }
        ContextCompat.registerReceiver(
            context,
            receiver,
            IntentFilter(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED),
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        onDispose { context.unregisterReceiver(receiver) }
    }
    return motion
}
