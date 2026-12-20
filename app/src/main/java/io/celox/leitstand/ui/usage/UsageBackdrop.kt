package io.celox.leitstand.ui.usage

import android.animation.ValueAnimator
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.BlurMaskFilter
import android.graphics.Canvas as NativeCanvas
import android.graphics.Color as AndroidColor
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path as NativePath
import android.graphics.RadialGradient
import android.graphics.Shader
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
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
 * Atmospheric moods (`MarketBackdrop.tsx` from stocks):
 * - [Bloom] (`bull`): comfortable reserve (> 20 % free) — deep OLED obsidian with sculpted emerald-jade
 *   and warm sunlight-gold viscous pools, volumetric golden sunbeams, pinpoint bokeh sparks, and emerald/gold aura.
 * - [Fire] (`fire`): scarce or exhausted (<= 20 % free) — blazing crimson-orange magma, flickering flame tongues,
 *   crimson top heat reflection, gust-blown embers with trails, and pulsing red edge vignette.
 */
enum class BackdropMood { Bloom, Fire }

/** Target mood parameters of a world ([intensity] 0..1 and [speed] > 0 driven by burn pace). */
data class ZoneMood(
    val mood: BackdropMood,
    val intensity: Float,
    val speed: Float,
)

/**
 * Scene layout:
 * - Unsplit (`split == false`): one full-width seamless world when a single agent is active, all agents are
 *   healthy (`Bloom`), or all agents are scarce (`Fire`).
 * - Split (`split == true`): two contrasting worlds (`Bloom` headroom on the left vs `Fire` scarcity on the
 *   right) separated along a silky 96-step quadratic S-wave with a true Gaussian-blurred golden energy seam.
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

    /** Maps an agent's [BackdropBlob] to its [ZoneMood] via Hermite smoothstep. */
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
     * Resolves active agent readings into a seamless 1-world or contrasting 2-world split layout:
     * - 1 reading -> full-screen [BackdropMood.Bloom] or [BackdropMood.Fire].
     * - Mixed healthy (`> 20 %`) + scarce (`<= 20 %`) readings -> 2-world `Bloom | Fire` split:
     *   left = best free reserve (`Bloom`), right = tightest burning limit (`Fire`).
     * - All burning -> unified full-screen `Fire` at the most critical intensity & fastest pace.
     * - All healthy -> unified full-screen `Bloom` (never splits two green halves with an artificial middle line).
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
                val full = tightMood.copy(speed = fastestSpeed)
                BackdropLayout(left = full, right = full, split = false)
            }
            tightMood.mood == BackdropMood.Fire -> {
                val healthySpeed = blobs.filter { it.free > SCARCE }.maxOf { mood(it).speed }
                val fireSpeed = blobs.filter { it.free <= SCARCE }.maxOf { mood(it).speed }
                BackdropLayout(
                    left = bestMood.copy(speed = healthySpeed),
                    right = tightMood.copy(speed = fireSpeed),
                    split = true,
                )
            }
            else -> {
                val avgIntensity = blobs.map { mood(it).intensity }.average().toFloat()
                val peakBoost = (bestMood.intensity * 0.45f + avgIntensity * 0.55f).coerceIn(0f, 1f)
                val unified = ZoneMood(BackdropMood.Bloom, peakBoost, fastestSpeed)
                BackdropLayout(left = unified, right = unified, split = false)
            }
        }
    }

    /** Mood-reactive 1 dp hairline border for host cards and quota sheet cards. */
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

private const val SEAM_STEPS = 96
private const val PARTICLE_SHADER_R = 64f

private fun Color.a(alpha: Float): Color = copy(alpha = alpha.coerceIn(0f, 1f))

private fun argb(alpha: Float, r: Int, g: Int, b: Int): Int =
    AndroidColor.argb((alpha.coerceIn(0f, 1f) * 255f).roundToInt(), r, g, b)

/**
 * Native pixel-space dithered Skia paints and pre-built 64 px particle shaders.
 * Every gradient fades to the *exact same RGB* at alpha 0 (`argb(0, r, g, b)` instead of `0x00000000`),
 * preventing Skia's unpremultiplied sRGB interpolator from mixing dark grey mud into midtones,
 * and `Paint.DITHER_FLAG` eliminates 8-bit banding on QHD+ AMOLED screens.
 */
private class HighResPaintKit(val dark: Boolean, density: Float) {
    val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG).apply {
        style = Paint.Style.FILL
        isFilterBitmap = true
    }
    val particlePaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG).apply {
        style = Paint.Style.FILL
    }
    val linePaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    val seamOuterPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        maskFilter = BlurMaskFilter(max(1f, 20f * density), BlurMaskFilter.Blur.NORMAL)
    }
    val seamMidPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        maskFilter = BlurMaskFilter(max(1f, 5.5f * density), BlurMaskFilter.Blur.NORMAL)
    }
    val seamCorePaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }

    val matrix = Matrix()

    // Crisp pinpoint-core + luminous-halo 64 px radial shaders (downscaled per particle — never upscaled from 1 px)
    val bullSpark0: RadialGradient = if (dark) {
        pinpointShader(148, 252, 206, 62, 228, 158)
    } else {
        pinpointShader(0, 156, 98, 0, 144, 92)
    }
    val bullSpark1: RadialGradient = if (dark) {
        pinpointShader(255, 236, 168, 246, 204, 96)
    } else {
        pinpointShader(0, 138, 136, 0, 124, 128)
    }
    val bullSpark2: RadialGradient = if (dark) {
        pinpointShader(255, 250, 224, 248, 206, 88)
    } else {
        pinpointShader(214, 126, 10, 218, 140, 18)
    }

    val fireEmber0: RadialGradient = if (dark) {
        pinpointShader(255, 118, 56, 242, 68, 32)
    } else {
        pinpointShader(204, 42, 28, 192, 32, 26)
    }
    val fireEmber1: RadialGradient = if (dark) {
        pinpointShader(255, 224, 120, 246, 92, 28)
    } else {
        pinpointShader(212, 54, 22, 196, 36, 28)
    }
    val fireEmber2: RadialGradient = if (dark) {
        pinpointShader(255, 252, 228, 255, 164, 44)
    } else {
        pinpointShader(224, 68, 18, 226, 98, 20)
    }

    private fun pinpointShader(cr: Int, cg: Int, cb: Int, hr: Int, hg: Int, hb: Int): RadialGradient =
        RadialGradient(
            0f,
            0f,
            PARTICLE_SHADER_R,
            intArrayOf(
                argb(1f, cr, cg, cb),
                argb(0.72f, hr, hg, hb),
                argb(0.24f, hr, hg, hb),
                argb(0f, hr, hg, hb),
            ),
            floatArrayOf(0f, 0.18f, 0.52f, 1f),
            Shader.TileMode.CLAMP,
        )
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
    var clock by mutableFloatStateOf(2.4f)
    var version by mutableIntStateOf(0)
    var simulatedAt: Float = 2.4f
    val leftClip = NativePath()
    val rightClip = NativePath()
    val seamPath = NativePath()
    val rayPath = NativePath()
}

/**
 * True native-pixel stocks `MarketBackdrop` for Leitstand:
 * - Hardware-dithered QHD+ gradients with RGB-preserving alpha stops (zero colour banding, zero muddy grey wash).
 * - Sculpted viscous emerald-jade & warm sunlight-gold domains in `Bloom`, molten crimson-orange magma in `Fire`,
 *   and a smooth 96-step Gaussian-glowing energy seam when `Bloom` clashes against `Fire`.
 * - Instant 0 ms appearance on initial reading (no fade-from-grey lag) and locked 60 fps pacing on 120 Hz LTPO screens.
 */
fun Modifier.usageBackdrop(
    blobs: List<BackdropBlob>,
    base: Color,
    dark: Boolean,
    animate: Boolean,
): Modifier = composed {
    val state = remember { StocksSceneState() }
    val density = LocalContext.current.resources.displayMetrics.density
    val kit = remember(dark, density) { HighResPaintKit(dark, density) }
    val owner = LocalLifecycleOwner.current
    val targetLayout = remember(blobs) { UsageBackdrop.layout(blobs) }

    // Snap immediately when animations are off OR on the very first reading so opening the app has 0 ms fade delay.
    if (!animate || (!state.active && targetLayout != null)) {
        if (settleScene(state, targetLayout)) state.version++
    } else if (!state.active && targetLayout == null) {
        if (settleScene(state, null)) state.version++
    }

    LaunchedEffect(owner, animate, targetLayout) {
        if (!animate || (targetLayout == null && !state.active)) return@LaunchedEffect
        owner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            var lastNanos = withFrameNanos { it }
            while (targetLayout != null || state.active) {
                // 12 ms wakes cleanly before the 16.67 ms 60 fps VSYNC boundary on both 60 Hz and 120 Hz displays
                // (avoiding 2:3 judder from delay(16)) while still letting Compose/Espresso waitForIdle() settle.
                delay(12)
                withFrameNanos { nowNanos ->
                    val dt = ((nowNanos - lastNanos) / 1e9f).coerceIn(0f, 0.05f)
                    lastNanos = nowNanos
                    stepScene(state, targetLayout, dt)
                    state.clock += dt
                }
            }
        }
    }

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
        val w = size.width
        val h = size.height
        if (w <= 1f || h <= 1f) return@drawBehind

        // Deep OLED base surface (subtle 3 % mood undertone in dark mode so light pools keep rich contrast)
        val dominant = if (state.split && state.right.intensity > state.left.intensity) state.right else state.left
        val bodyColor = stocksBodyBase(base, dominant.mood, dominant.intensity, dark)

        drawIntoCanvas { canvas ->
            val nc = canvas.nativeCanvas
            nc.drawColor(bodyColor.toArgb())

            if (!state.split) {
                ensureWorldParticles(state.left, full = true, xMin = 0f, xMax = w, h = h, still = still)
                drawHighResMoodLayer(nc, state.left, 0f, w, w, h, dt, still, kit, state.rayPath, density)
            } else {
                buildSmoothSplitPaths(w, h, state.clock, still, density, state.leftClip, state.rightClip, state.seamPath)

                if (hasLeft) {
                    ensureWorldParticles(state.left, full = false, xMin = 0f, xMax = w * 0.56f, h = h, still = still)
                    val save = nc.save()
                    nc.clipPath(state.leftClip)
                    drawHighResMoodLayer(nc, state.left, 0f, w * 0.58f, w, h, dt, still, kit, state.rayPath, density)
                    nc.restoreToCount(save)
                }
                if (hasRight) {
                    ensureWorldParticles(state.right, full = false, xMin = w * 0.44f, xMax = w, h = h, still = still)
                    val save = nc.save()
                    nc.clipPath(state.rightClip)
                    drawHighResMoodLayer(nc, state.right, w * 0.42f, w, w, h, dt, still, kit, state.rayPath, density)
                    nc.restoreToCount(save)
                }

                drawGaussianSeam(nc, state.seamPath, state.left, state.right, w, state.clock, still, dark, density, kit)
            }
        }
    }.drawWithContent {
        drawContent()
        val hasLeft = state.left.intensity > 0.002f
        val hasRight = state.split && state.right.intensity > 0.002f
        if (!hasLeft && !hasRight) return@drawWithContent

        val clock = if (animate) state.clock else null
        val w = size.width
        val h = size.height
        if (w <= 1f || h <= 1f) return@drawWithContent

        drawIntoCanvas { canvas ->
            val nc = canvas.nativeCanvas
            if (!state.split) {
                drawHighResEdge(nc, state.left.mood, state.left.intensity, w, h, clock, density, kit)
            } else {
                val halfW = w * 0.5f
                if (hasLeft) {
                    val s1 = nc.save()
                    nc.clipRect(0f, 0f, halfW, h)
                    drawHighResEdge(nc, state.left.mood, state.left.intensity, w, h, clock, density, kit)
                    nc.restoreToCount(s1)
                }
                if (hasRight) {
                    val s2 = nc.save()
                    nc.clipRect(halfW, 0f, w, h)
                    drawHighResEdge(nc, state.right.mood, state.right.intensity, w, h, clock, density, kit)
                    nc.restoreToCount(s2)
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
    val ease = min(1f, dt * 2.4f)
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
    if (!state.active) {
        settleScene(state, target)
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

/** Keeps dark OLED surfaces deep obsidian (`<= 3.5 %` tint) so glowing domains pop with crisp contrast. */
private fun stocksBodyBase(base: Color, mood: BackdropMood, intensity: Float, dark: Boolean): Color {
    return if (mood == BackdropMood.Fire) {
        val loss = if (dark) Color(0xFF9E221B) else Color(0xFFBA1A1A)
        lerp(base, loss, (intensity * (if (dark) 0.045f else 0.055f)).coerceIn(0f, 0.07f))
    } else {
        val gain = if (dark) Color(0xFF0E7A50) else Color(0xFF006E2B)
        lerp(base, gain, (intensity * (if (dark) 0.035f else 0.045f)).coerceIn(0f, 0.06f))
    }
}

/** Smooth S-wave curve `seamX(y, t)` from `MarketBackdrop.tsx`. */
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

/** Builds quadratic-smoothed 96-segment clip and seam paths (zero polygonal kinks on QHD+ screens). */
private fun buildSmoothSplitPaths(
    w: Float,
    h: Float,
    t: Float,
    still: Boolean,
    d: Float,
    leftClip: NativePath,
    rightClip: NativePath,
    seamPath: NativePath,
) {
    leftClip.reset()
    rightClip.reset()
    seamPath.reset()

    val pad = 36f * d
    val totalH = h + pad * 2f
    var prevX = stocksSeamX(-pad, w, h, t, still)
    var prevY = -pad

    seamPath.moveTo(prevX, prevY)
    leftClip.moveTo(0f, -pad)
    leftClip.lineTo(prevX, prevY)
    rightClip.moveTo(w, -pad)
    rightClip.lineTo(prevX, prevY)

    for (s in 1..SEAM_STEPS) {
        val curY = -pad + (s.toFloat() / SEAM_STEPS) * totalH
        val curX = stocksSeamX(curY, w, h, t, still)
        val midX = (prevX + curX) * 0.5f
        val midY = (prevY + curY) * 0.5f
        seamPath.quadTo(prevX, prevY, midX, midY)
        leftClip.quadTo(prevX, prevY, midX, midY)
        rightClip.quadTo(prevX, prevY, midX, midY)
        prevX = curX
        prevY = curY
    }
    seamPath.lineTo(prevX, prevY)
    leftClip.lineTo(prevX, prevY)
    leftClip.lineTo(0f, h + pad)
    leftClip.close()

    rightClip.lineTo(prevX, prevY)
    rightClip.lineTo(w, h + pad)
    rightClip.close()
}

/** True optical Gaussian-blurred 3-layer energy seam (zero HWUI polyline join-overlap bands). */
private fun drawGaussianSeam(
    nc: NativeCanvas,
    seamPath: NativePath,
    left: WorldSlot,
    right: WorldSlot,
    w: Float,
    clock: Float,
    still: Boolean,
    dark: Boolean,
    d: Float,
    kit: HighResPaintKit,
) {
    val seamStrength = max(left.intensity, right.intensity)
    val pulse = if (still) 0.92f else 0.76f + 0.24f * sin(clock * 1.4f)
    val seamAlpha = min(1f, max(0.5f, seamStrength.pow(0.60f))) * pulse
    val clash = left.mood != right.mood

    kit.seamOuterPaint.strokeWidth = max(26f * d, w * 0.036f)
    kit.seamOuterPaint.color = if (!dark) {
        if (clash) argb(0.24f * seamAlpha, 214, 128, 14) else argb(0.18f * seamAlpha, 0, 126, 134)
    } else {
        if (clash) argb(0.22f * seamAlpha, 255, 214, 128) else argb(0.16f * seamAlpha, 160, 240, 224)
    }
    nc.drawPath(seamPath, kit.seamOuterPaint)

    kit.seamMidPaint.strokeWidth = 8.5f * d
    kit.seamMidPaint.color = if (!dark) {
        if (clash) argb(0.38f * seamAlpha, 218, 132, 16) else argb(0.30f * seamAlpha, 0, 132, 136)
    } else {
        if (clash) argb(0.36f * seamAlpha, 255, 236, 180) else argb(0.30f * seamAlpha, 216, 250, 244)
    }
    nc.drawPath(seamPath, kit.seamMidPaint)

    kit.seamCorePaint.strokeWidth = 2.1f * d
    kit.seamCorePaint.color = if (!dark) {
        if (clash) argb(0.68f * seamAlpha, 196, 108, 8) else argb(0.58f * seamAlpha, 0, 105, 107)
    } else {
        if (clash) argb(0.72f * seamAlpha, 255, 250, 232) else argb(0.60f * seamAlpha, 244, 255, 252)
    }
    nc.drawPath(seamPath, kit.seamCorePaint)
}

private fun drawViscousPool(
    nc: NativeCanvas,
    kit: HighResPaintKit,
    cx: Float,
    cy: Float,
    radius: Float,
    scaleX: Float,
    scaleY: Float,
    colors: IntArray,
    stops: FloatArray,
) {
    if (radius <= 2f) return
    val shader = RadialGradient(0f, 0f, radius, colors, stops, Shader.TileMode.CLAMP)
    kit.matrix.reset()
    kit.matrix.postScale(scaleX, scaleY)
    kit.matrix.postTranslate(cx, cy)
    shader.setLocalMatrix(kit.matrix)
    kit.fillPaint.shader = shader
    val save = nc.save()
    nc.translate(cx, cy)
    nc.scale(scaleX, scaleY)
    nc.drawCircle(0f, 0f, radius, kit.fillPaint)
    nc.restoreToCount(save)
    kit.fillPaint.shader = null
}

private fun drawParticleHalo(
    nc: NativeCanvas,
    kit: HighResPaintKit,
    shader: RadialGradient,
    cx: Float,
    cy: Float,
    radius: Float,
    alpha: Float,
) {
    val a = (alpha.coerceIn(0f, 1f) * 255f).roundToInt()
    if (a <= 1 || radius <= 0.5f) return
    val s = radius / PARTICLE_SHADER_R
    kit.matrix.reset()
    kit.matrix.postScale(s, s)
    kit.matrix.postTranslate(cx, cy)
    shader.setLocalMatrix(kit.matrix)
    kit.particlePaint.shader = shader
    kit.particlePaint.alpha = a
    nc.drawCircle(cx, cy, radius, kit.particlePaint)
}

/** High-resolution native-pixel `drawMoodLayer` calibrated for both portrait OLED phones and square viewports. */
private fun drawHighResMoodLayer(
    nc: NativeCanvas,
    slot: WorldSlot,
    xMin: Float,
    xMax: Float,
    w: Float,
    h: Float,
    dt: Float,
    still: Boolean,
    kit: HighResPaintKit,
    rayPath: NativePath,
    d: Float,
) {
    val i = slot.intensity
    if (i <= 0.001f) return
    val span = max(1f, xMax - xMin)
    val alphaScale = min(1f, i.pow(0.72f))
    val t = slot.t
    val light = !kit.dark
    // Calibrated portrait reach: avoids 4200 px blobs washing out a 1440 px tall portrait display
    val reach = min(h, max(span * 1.36f, w * 0.90f))

    if (slot.mood == BackdropMood.Bloom) {
        val sway1 = sin(t * 0.44f) * span * 0.12f
        val sway2 = cos(t * 0.35f) * span * 0.11f
        val sway3 = sin(t * 0.29f + 1.4f) * span * 0.14f
        val breath = 0.92f + sin(t * 0.85f) * 0.08f

        // 1. Top emerald-mint atmospheric canopy (clean RGB-preserving fade so bottom stays deep obsidian)
        val washH = h * (0.48f + i * 0.20f)
        val wA0 = ((if (light) 0.20f else 0.16f) + i * 0.20f) * breath * alphaScale
        val wA1 = ((if (light) 0.09f else 0.06f) + i * 0.10f) * breath * alphaScale
        kit.fillPaint.shader = LinearGradient(
            0f,
            0f,
            0f,
            washH,
            if (light) {
                intArrayOf(argb(wA0, 0, 148, 96), argb(wA1, 0, 134, 128), argb(0f, 0, 134, 128))
            } else {
                intArrayOf(argb(wA0, 22, 198, 128), argb(wA1, 72, 226, 166), argb(0f, 22, 198, 128))
            },
            floatArrayOf(0f, 0.46f, 1f),
            Shader.TileMode.CLAMP,
        )
        nc.drawRect(xMin, 0f, xMax, washH, kit.fillPaint)
        kit.fillPaint.shader = null

        // 2. Primary viscous emerald-jade pool (upper-left, elliptically breathing)
        val g1x = xMin + span * 0.26f + sway1
        val g1y = h * (0.13f + sin(t * 0.31f) * 0.03f)
        val g1r = reach * (0.52f + i * 0.15f)
        val g1a0 = ((if (light) 0.24f + i * 0.22f else 0.22f + i * 0.26f)) * alphaScale
        val g1a1 = ((if (light) 0.10f + i * 0.11f else 0.08f + i * 0.12f)) * alphaScale
        drawViscousPool(
            nc = nc,
            kit = kit,
            cx = g1x,
            cy = g1y,
            radius = g1r,
            scaleX = 1.04f + 0.07f * sin(t * 0.52f),
            scaleY = 1.14f - 0.06f * sin(t * 0.52f),
            colors = if (light) {
                intArrayOf(argb(g1a0, 0, 152, 108), argb(g1a1, 0, 128, 118), argb(0f, 0, 128, 118))
            } else {
                intArrayOf(argb(g1a0, 38, 228, 150), argb(g1a1, 18, 172, 116), argb(0f, 18, 172, 116))
            },
            stops = floatArrayOf(0f, 0.48f, 1f),
        )

        // 3. Secondary viscous warm sunlight-gold pool (upper-right, counter-breathing)
        val g2x = xMin + span * 0.78f - sway2
        val g2y = h * (0.23f + cos(t * 0.27f) * 0.035f)
        val g2r = reach * (0.44f + i * 0.14f)
        val g2a0 = ((if (light) 0.20f + i * 0.20f else 0.18f + i * 0.22f)) * alphaScale
        val g2a1 = ((if (light) 0.08f + i * 0.09f else 0.06f + i * 0.10f)) * alphaScale
        drawViscousPool(
            nc = nc,
            kit = kit,
            cx = g2x,
            cy = g2y,
            radius = g2r,
            scaleX = 1.08f - 0.06f * cos(t * 0.46f),
            scaleY = 0.96f + 0.07f * cos(t * 0.46f),
            colors = if (light) {
                intArrayOf(argb(g2a0, 218, 134, 12), argb(g2a1, 204, 122, 18), argb(0f, 204, 122, 18))
            } else {
                intArrayOf(argb(g2a0, 248, 206, 94), argb(g2a1, 228, 176, 68), argb(0f, 228, 176, 68))
            },
            stops = floatArrayOf(0f, 0.52f, 1f),
        )

        // 4. Third slow viscous deep-emerald undercurrent in the lower half (gives tall session lists living depth)
        val g3x = xMin + span * 0.46f + sway3
        val g3y = h * (0.74f + sin(t * 0.23f + 0.8f) * 0.05f)
        val g3r = reach * (0.50f + i * 0.15f)
        val g3a0 = ((if (light) 0.15f + i * 0.14f else 0.14f + i * 0.18f)) * alphaScale
        val g3a1 = g3a0 * 0.42f
        drawViscousPool(
            nc = nc,
            kit = kit,
            cx = g3x,
            cy = g3y,
            radius = g3r,
            scaleX = 1.15f + 0.08f * cos(t * 0.37f),
            scaleY = 0.92f + 0.06f * sin(t * 0.37f),
            colors = if (light) {
                intArrayOf(argb(g3a0, 0, 142, 108), argb(g3a1, 0, 118, 112), argb(0f, 0, 118, 112))
            } else {
                intArrayOf(argb(g3a0, 24, 192, 136), argb(g3a1, 14, 128, 104), argb(0f, 14, 128, 104))
            },
            stops = floatArrayOf(0f, 0.50f, 1f),
        )

        // 5. Two slow volumetric golden light rays from above (RGB-preserving zero-alpha fade)
        for (r in 0 until 2) {
            val rx = xMin + span * (0.24f + r * 0.46f) + sin(t * (0.28f + r * 0.09f) + r) * span * 0.06f
            val rw = span * (0.14f + i * 0.06f)
            val drift = span * 0.14f
            rayPath.reset()
            rayPath.moveTo(rx - rw * 0.5f, 0f)
            rayPath.lineTo(rx + rw * 0.5f, 0f)
            rayPath.lineTo(rx + rw * 0.9f + drift, h * 0.84f)
            rayPath.lineTo(rx - rw * 0.2f + drift, h * 0.84f)
            rayPath.close()
            val rayAlpha = ((if (light) 0.065f + i * 0.085f else 0.042f + i * 0.068f)) *
                (0.7f + 0.3f * sin(t * 0.8f + r * 2f)) * alphaScale
            val rr = if (light) 208 else 248
            val rg = if (light) 128 else 228
            val rb = if (light) 16 else 152
            kit.fillPaint.shader = LinearGradient(
                rx,
                0f,
                rx + drift,
                h * 0.82f,
                intArrayOf(argb(rayAlpha, rr, rg, rb), argb(0f, rr, rg, rb)),
                null,
                Shader.TileMode.CLAMP,
            )
            nc.drawPath(rayPath, kit.fillPaint)
            kit.fillPaint.shader = null
        }

        // 6. Crisp pinpoint bokeh sparks + sub-pixel 4-point star glints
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

            val rad = p.size * 2.6f * d
            val shader = when (p.tier) {
                2 -> kit.bullSpark2
                1 -> kit.bullSpark1
                else -> kit.bullSpark0
            }
            drawParticleHalo(nc, kit, shader, p.x, p.y, rad, if (p.tier == 2) min(1f, a * 1.15f) else a)

            if (p.tier == 2 && twinkle > 0.72f) {
                val sp = p.size * 2.4f * d
                kit.linePaint.strokeWidth = max(1f, 0.95f * d)
                kit.linePaint.color = if (light) {
                    argb(min(0.88f, a * 0.90f), 196, 112, 6)
                } else {
                    argb(min(0.92f, a * 0.92f), 255, 249, 220)
                }
                nc.drawLine(p.x - sp, p.y, p.x + sp, p.y, kit.linePaint)
                nc.drawLine(p.x, p.y - sp, p.x, p.y + sp, kit.linePaint)
            }
        }
        kit.particlePaint.shader = null
    } else {
        val pulse = 1f + sin(t * (2.1f + i * 1.6f)) * 0.09f
        val baseH = h * (0.44f + i * 0.36f) * pulse

        // 1. Bottom molten crimson-orange linear glow (RGB-preserving zero-alpha fade)
        val bA0 = (0.28f + i * 0.34f) * alphaScale
        val bA1 = (0.18f + i * 0.24f) * alphaScale
        val bA2 = (0.07f + i * 0.12f) * alphaScale
        kit.fillPaint.shader = LinearGradient(
            0f,
            h,
            0f,
            h - baseH,
            intArrayOf(
                argb(bA0, 220, 44, 32),
                argb(bA1, 242, 102, 28),
                argb(bA2, 235, 146, 44),
                argb(0f, 235, 146, 44),
            ),
            floatArrayOf(0f, 0.28f, 0.64f, 1f),
            Shader.TileMode.CLAMP,
        )
        nc.drawRect(xMin, h - baseH, xMax, h, kit.fillPaint)
        kit.fillPaint.shader = null

        // 2. Top crimson heat reflection when intensity > 0.3
        if (i > 0.30f) {
            val topA = (i - 0.30f) / 0.70f
            val topAlpha = (0.10f + topA * 0.20f) * (0.85f + 0.15f * sin(t * 2.4f)) * alphaScale
            val topH = h * 0.30f
            kit.fillPaint.shader = LinearGradient(
                0f,
                0f,
                0f,
                topH,
                intArrayOf(argb(topAlpha, 195, 28, 34), argb(0f, 195, 28, 34)),
                null,
                Shader.TileMode.CLAMP,
            )
            nc.drawRect(xMin, 0f, xMax, topH, kit.fillPaint)
            kit.fillPaint.shader = null
        }

        // 3. Flickering viscous magma tongues rising from y = h + 16*d
        val tongues = if (span > w * 0.70f) 5 else 3
        for (k in 0 until tongues) {
            val frac = (k + 0.5f) / tongues
            val cx = xMin + span * frac + sin(t * (1.1f + k * 0.27f) + k * 1.7f) * span * 0.09f
            val flickerH = 0.85f + 0.25f * sin(t * (3.1f + k * 0.6f) + k * 2.1f)
            val r = reach * (0.28f + i * 0.24f) * flickerH
            val even = k % 2 == 0
            val a0 = (if (even) 0.22f + i * 0.24f else 0.24f + i * 0.26f) * alphaScale
            val a1 = (if (even) 0.15f + i * 0.20f else 0.12f + i * 0.16f) * alphaScale
            drawViscousPool(
                nc = nc,
                kit = kit,
                cx = cx,
                cy = h + 16f * d,
                radius = r,
                scaleX = 0.94f + 0.08f * cos(t * 1.4f + k),
                scaleY = 1.12f + 0.10f * sin(t * 1.8f + k),
                colors = if (even) {
                    intArrayOf(argb(a0, 255, 198, 72), argb(a1, 242, 86, 26), argb(0f, 210, 32, 24))
                } else {
                    intArrayOf(argb(a0, 248, 72, 32), argb(a1, 218, 38, 30), argb(0f, 190, 24, 24))
                },
                stops = if (even) floatArrayOf(0f, 0.40f, 1f) else floatArrayOf(0f, 0.46f, 1f),
            )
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
                kit.linePaint.strokeWidth = max(d, rad * 0.52f)
                kit.linePaint.color = argb(a * 0.72f, 255, 186, 74)
                nc.drawLine(
                    p.x,
                    p.y,
                    prevX - (p.x - prevX) * 2.2f,
                    prevY - (p.y - prevY) * 2.6f,
                    kit.linePaint,
                )
            }
            val shader = when (p.tier) {
                2 -> kit.fireEmber2
                1 -> kit.fireEmber1
                else -> kit.fireEmber0
            }
            drawParticleHalo(nc, kit, shader, p.x, p.y, rad * 2.5f, if (p.tier == 2) min(1f, a * 1.20f) else a)
        }
        kit.particlePaint.shader = null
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
    val count = ((if (fire) 34f + i * 96f else 24f + i * 64f) * factor).roundToInt().coerceAtLeast(10)
    val span = max(1f, xMax - xMin)
    val rng = if (still) Random(slot.seed * 41 + slot.mood.ordinal * 13) else Random.Default

    slot.particles = List(count) { idx ->
        StocksParticle(
            x = xMin + rng.nextFloat() * span,
            y = if (fire) h - rng.nextFloat() * h * (0.65f + i * 0.35f) else rng.nextFloat() * h,
            vx = (rng.nextFloat() - 0.5f) * (if (fire) 0.90f else 0.35f),
            vy = -(if (fire) 0.75f + rng.nextFloat() * (1.40f + i * 2.40f) else 0.22f + rng.nextFloat() * (0.45f + i * 0.65f)),
            size = if (fire) 1.4f + rng.nextFloat() * (2.5f + i * 2.0f) else 1.7f + rng.nextFloat() * (3.1f + i * 2.2f),
            phase = idx * 0.73f + rng.nextFloat() * 6.283f,
            alpha = 0.34f + rng.nextFloat() * (0.38f + i * 0.28f),
            tier = when {
                idx % 5 == 0 -> 2
                idx % 2 == 0 -> 1
                else -> 0
            },
        )
    }
}

/** High-resolution RGB-preserving dithered screen-edge vignettes (`.s-mood-edge--fire` / `.s-mood-edge--bull`). */
private fun drawHighResEdge(
    nc: NativeCanvas,
    mood: BackdropMood,
    intensity: Float,
    w: Float,
    h: Float,
    clock: Float?,
    d: Float,
    kit: HighResPaintKit,
) {
    val edgeScale = min(1f, intensity.pow(0.72f))
    if (mood == BackdropMood.Fire) {
        val pulse = if (clock == null) 1f else 0.78f + 0.22f * (0.5f + 0.5f * sin(clock * 2f * PI.toFloat() / 7.2f))
        val k = edgeScale * pulse
        val redA = (0.16f + intensity * 0.28f) * k
        val e = (66f + intensity * 84f) * d * 0.5f
        drawEdgeBand(nc, kit, 0f, 0f, e, h, 0f, 0f, e, 0f, argb(redA, 218, 42, 28), argb(0f, 218, 42, 28))
        drawEdgeBand(nc, kit, w - e, 0f, w, h, w - e, 0f, w, 0f, argb(0f, 218, 42, 28), argb(redA, 218, 42, 28))
        drawEdgeBand(nc, kit, 0f, 0f, w, e, 0f, 0f, 0f, e, argb(redA, 218, 42, 28), argb(0f, 218, 42, 28))

        val b = (110f + intensity * 120f) * d * 0.6f
        val orangeA = (0.14f + intensity * 0.24f) * k
        drawEdgeBand(nc, kit, 0f, h - b, w, h, 0f, h - b, 0f, h, argb(0f, 246, 114, 32), argb(orangeA, 246, 114, 32))
    } else {
        val pulse = if (clock == null) 1f else 0.75f + 0.25f * (0.5f + 0.5f * sin(clock * 2f * PI.toFloat() / 10.4f))
        val k = edgeScale * pulse
        val emA = (0.09f + intensity * 0.16f) * k
        val e = (56f + intensity * 74f) * d * 0.5f
        drawEdgeBand(nc, kit, 0f, 0f, e, h, 0f, 0f, e, 0f, argb(emA, 28, 198, 132), argb(0f, 28, 198, 132))
        drawEdgeBand(nc, kit, w - e, 0f, w, h, w - e, 0f, w, 0f, argb(0f, 28, 198, 132), argb(emA, 28, 198, 132))
        drawEdgeBand(nc, kit, 0f, 0f, w, e, 0f, 0f, 0f, e, argb(emA, 28, 198, 132), argb(0f, 28, 198, 132))

        val topGoldH = (88f + intensity * 86f) * d * 0.55f
        val goldA = (0.07f + intensity * 0.14f) * k
        drawEdgeBand(nc, kit, 0f, 0f, w, topGoldH, 0f, 0f, 0f, topGoldH, argb(goldA, 244, 202, 88), argb(0f, 244, 202, 88))
    }
}

private fun drawEdgeBand(
    nc: NativeCanvas,
    kit: HighResPaintKit,
    l: Float,
    t: Float,
    r: Float,
    b: Float,
    x0: Float,
    y0: Float,
    x1: Float,
    y1: Float,
    c0: Int,
    c1: Int,
) {
    if (r <= l || b <= t) return
    kit.fillPaint.shader = LinearGradient(x0, y0, x1, y1, c0, c1, Shader.TileMode.CLAMP)
    nc.drawRect(l, t, r, b, kit.fillPaint)
    kit.fillPaint.shader = null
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
