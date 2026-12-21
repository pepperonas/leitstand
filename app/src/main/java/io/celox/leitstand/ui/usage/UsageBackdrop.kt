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
import io.celox.leitstand.ui.iterm.toolAndroidPath
import io.celox.leitstand.ui.iterm.toolStyle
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
 * One coding agent's live usage reading for the atmospheric backdrop:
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
 * Stocks-style atmospheric moods:
 * - [Bloom] (`bull`): comfortable reserve (> 20 % free) — deep OLED obsidian with sculpted emerald-jade
 *   and warm sunlight-gold viscous pools, volumetric golden sunbeams, pinpoint bokeh sparks, and emerald/gold aura.
 * - [Fire] (`fire`): scarce or exhausted (<= 20 % free) — blazing crimson-orange magma, flickering flame tongues,
 *   crimson top heat reflection, gust-blown embers with trails, and pulsing red edge vignette.
 */
enum class BackdropMood { Bloom, Fire }

/** Target mood parameters of a zone ([intensity] 0..1 and [speed] > 0 driven by burn pace). */
data class ZoneMood(
    val mood: BackdropMood,
    val intensity: Float,
    val speed: Float,
)

/**
 * Target state of one provider's territory in the 1-, 2- or 3-cell Voronoi Y-wave field:
 * [weight] drives how much screen territory this cell claims relative to its neighbours.
 */
data class BackdropCell(
    val tool: Tool,
    val free: Float,
    val mood: BackdropMood,
    val intensity: Float,
    val speed: Float,
    val weight: Float,
)

/**
 * Multi-provider scene layout:
 * - 1 provider (`cells.size == 1`, `split == false`): full-screen territory with the provider's watermark logo.
 * - 2 providers (`cells.size == 2`, `split == true`): proportional S-wave split (`left` = larger remaining reserve,
 *   `right` = tighter reserve), each with its own provider logo and mood.
 * - 3 providers (`cells.size == 3`, `split == true`): organic 120° Y-wave Voronoi field (Top-Left = Claude,
 *   Top-Right = Codex, Bottom = Antigravity) whose triple junction shifts dynamically with each provider's
 *   remaining quota [BackdropCell.weight], with each provider's brand-tinted watermark logo inside its territory.
 */
data class BackdropLayout(
    val left: ZoneMood,
    val right: ZoneMood,
    val split: Boolean,
    val cells: List<BackdropCell> = emptyList(),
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

    /** Territory weight of a provider with [free] (0..1): higher remaining quota claims a larger cell. */
    fun territoryWeight(free: Float): Float = 0.28f + 0.72f * free.coerceIn(0f, 1f)

    private fun toCell(b: BackdropBlob): BackdropCell {
        val m = mood(b)
        return BackdropCell(
            tool = b.tool,
            free = b.free.coerceIn(0f, 1f),
            mood = m.mood,
            intensity = m.intensity,
            speed = m.speed,
            weight = territoryWeight(b.free),
        )
    }

    /**
     * Resolves active provider readings into 1, 2, or 3 living provider territories:
     * - 1 provider: full-screen territory (`split = false`).
     * - 2 providers: S-wave split (`split = true`), healthier provider on the left, scarcer on the right.
     * - 3 providers: organic 3-cell Y-wave Voronoi field (`split = true`) in consistent spatial order
     *   (`Claude` top-left, `Codex` top-right, `Antigravity` bottom) so muscle memory always knows where each
     *   provider lives while the triple junction shifts dynamically with remaining quota.
     */
    fun layout(blobs: List<BackdropBlob>): BackdropLayout? {
        if (blobs.isEmpty()) return null
        val unique = blobs.distinctBy { it.tool }.take(3)
        if (unique.size == 1) {
            val cell = toCell(unique.single())
            val z = ZoneMood(cell.mood, cell.intensity, cell.speed)
            return BackdropLayout(left = z, right = z, split = false, cells = listOf(cell))
        }
        if (unique.size == 2) {
            val ordered = unique.sortedWith(compareByDescending<BackdropBlob> { it.free }.thenBy { it.tool.ordinal })
            val cells = ordered.map(::toCell)
            val leftZ = ZoneMood(cells[0].mood, cells[0].intensity, cells[0].speed)
            val rightZ = ZoneMood(cells[1].mood, cells[1].intensity, cells[1].speed)
            return BackdropLayout(left = leftZ, right = rightZ, split = true, cells = cells)
        }
        // 3 providers: fixed spatial anchors (Top-Left = Claude, Top-Right = Codex, Bottom = Agy)
        val cells = unique.sortedBy { it.tool.ordinal }.map(::toCell)
        val best = cells.maxBy { it.free }
        val tightest = cells.minBy { it.free }
        return BackdropLayout(
            left = ZoneMood(best.mood, best.intensity, best.speed),
            right = ZoneMood(tightest.mood, tightest.intensity, tightest.speed),
            split = true,
            cells = cells,
        )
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

private const val SEAM_STEPS = 88
private const val BRANCH_STEPS = 56
private const val PARTICLE_SHADER_R = 64f
private const val MAX_CELLS = 3

private fun Color.a(alpha: Float): Color = copy(alpha = alpha.coerceIn(0f, 1f))

private fun argb(alpha: Float, r: Int, g: Int, b: Int): Int =
    AndroidColor.argb((alpha.coerceIn(0f, 1f) * 255f).roundToInt(), r, g, b)

/**
 * Native pixel-space dithered Skia paints, cached 24×24 provider vector marks, and 64 px particle shaders.
 * Every gradient fades to the exact same RGB at alpha 0 (`argb(0, r, g, b)` instead of `0x00000000`),
 * preventing dark-grey midtone banding, and `Paint.DITHER_FLAG` ensures smooth QHD+ AMOLED gradients.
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
    val logoFillPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG).apply {
        style = Paint.Style.FILL
    }
    val logoStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    val seamOuterPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        maskFilter = BlurMaskFilter(max(1f, 18f * density), BlurMaskFilter.Blur.NORMAL)
    }
    val seamMidPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        maskFilter = BlurMaskFilter(max(1f, 5f * density), BlurMaskFilter.Blur.NORMAL)
    }
    val seamCorePaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }

    val matrix = Matrix()
    val logoMatrix = Matrix()
    val logoDrawPath = NativePath()
    private val logoPaths: Map<Tool, NativePath?> = Tool.entries.associateWith(::toolAndroidPath)

    fun logoPath(tool: Tool): NativePath? = logoPaths[tool]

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

private class CellSlot(val seed: Int) {
    var tool: Tool = Tool.Claude
    var mood: BackdropMood = BackdropMood.Bloom
    var free: Float = 1f
    var intensity: Float = 0f
    var speed: Float = 1f
    var weight: Float = 1f
    var t: Float = seed * 2.1f
    var particles: List<StocksParticle> = emptyList()
    var particlesKey: String? = null
}

private class StocksSceneState {
    val slots = List(MAX_CELLS) { idx -> CellSlot(seed = idx + 1) }
    var cellCount: Int = 0
    var active: Boolean = false
    var clock by mutableFloatStateOf(2.4f)
    var version by mutableIntStateOf(0)
    var simulatedAt: Float = 2.4f

    val cellClips = List(MAX_CELLS) { NativePath() }
    val seamPaths = List(MAX_CELLS) { NativePath() }
    val rayPath = NativePath()

    // Reusable vertex buffers for the 3-way Y-wave branches (zero per-frame array allocations)
    val tx = FloatArray(BRANCH_STEPS + 1)
    val ty = FloatArray(BRANCH_STEPS + 1)
    val lx = FloatArray(BRANCH_STEPS + 1)
    val ly = FloatArray(BRANCH_STEPS + 1)
    val rx = FloatArray(BRANCH_STEPS + 1)
    val ry = FloatArray(BRANCH_STEPS + 1)
    var junctionX: Float = 0f
    var junctionY: Float = 0f
    var leftEdgeY: Float = 0f
    var rightEdgeY: Float = 0f
}

/**
 * Multi-provider QHD+ atmospheric backdrop:
 * - Renders 1, 2, or all 3 AI providers simultaneously in an organic Voronoi / 120° Y-wave field whose
 *   territory sizes, luminosity, motion speed, and Stocks-style mood (`Bloom` emerald/gold vs `Fire` magma)
 *   respond live to each provider's remaining quota.
 * - Draws each provider's crisp vector emblem (`Claude`, `Codex`, `Antigravity`), subtly brand-tinted and
 *   breathing inside its own clipped territory.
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
        val count = state.cellCount
        val anyVisible = count > 0 && (0 until count).any { state.slots[it].intensity > 0.002f }
        if (!anyVisible) {
            drawRect(base)
            return@drawBehind
        }

        val dt = if (animate) (state.clock - state.simulatedAt).coerceIn(0f, 0.05f) else 0f
        state.simulatedAt = state.clock
        val still = !animate
        val w = size.width
        val h = size.height
        if (w <= 1f || h <= 1f) return@drawBehind

        val dominant = (0 until count).map { state.slots[it] }.maxBy {
            if (it.mood == BackdropMood.Fire) it.intensity + 1f else it.intensity
        }
        val bodyColor = stocksBodyBase(base, dominant.mood, dominant.intensity, dark)

        drawIntoCanvas { canvas ->
            val nc = canvas.nativeCanvas
            nc.drawColor(bodyColor.toArgb())

            when (count) {
                1 -> {
                    val s0 = state.slots[0]
                    ensureWorldParticles(s0, areaFactor = 1f, xMin = 0f, xMax = w, yMin = 0f, yMax = h, still = still)
                    drawHighResMoodLayer(nc, s0, 0f, w, 0f, h, w, dt, still, kit, state.rayPath, density)
                    drawProviderWatermark(
                        nc = nc,
                        slot = s0,
                        cx = w * 0.50f,
                        cy = h * 0.48f,
                        radius = min(w, h) * 0.21f,
                        still = still,
                        dark = dark,
                        d = density,
                        kit = kit,
                    )
                }

                2 -> {
                    val s0 = state.slots[0]
                    val s1 = state.slots[1]
                    val share = (s0.weight / max(0.01f, s0.weight + s1.weight)).coerceIn(0.30f, 0.70f)
                    buildTwoCellSplitPaths(w, h, share, state.clock, still, density, state.cellClips[0], state.cellClips[1], state.seamPaths[0])

                    if (s0.intensity > 0.002f) {
                        val xMax0 = min(w, w * (share + 0.08f))
                        ensureWorldParticles(s0, areaFactor = share + 0.1f, xMin = 0f, xMax = xMax0, yMin = 0f, yMax = h, still = still)
                        val sv = nc.save()
                        nc.clipPath(state.cellClips[0])
                        drawHighResMoodLayer(nc, s0, 0f, xMax0, 0f, h, w, dt, still, kit, state.rayPath, density)
                        drawProviderWatermark(
                            nc = nc,
                            slot = s0,
                            cx = w * share * 0.50f,
                            cy = h * 0.44f,
                            radius = min(w * share * 0.34f, h * 0.14f).coerceAtLeast(24f * density),
                            still = still,
                            dark = dark,
                            d = density,
                            kit = kit,
                        )
                        nc.restoreToCount(sv)
                    }
                    if (s1.intensity > 0.002f) {
                        val xMin1 = max(0f, w * (share - 0.08f))
                        ensureWorldParticles(s1, areaFactor = (1f - share) + 0.1f, xMin = xMin1, xMax = w, yMin = 0f, yMax = h, still = still)
                        val sv = nc.save()
                        nc.clipPath(state.cellClips[1])
                        drawHighResMoodLayer(nc, s1, xMin1, w, 0f, h, w, dt, still, kit, state.rayPath, density)
                        drawProviderWatermark(
                            nc = nc,
                            slot = s1,
                            cx = w * (share + (1f - share) * 0.50f),
                            cy = h * 0.56f,
                            radius = min(w * (1f - share) * 0.34f, h * 0.14f).coerceAtLeast(24f * density),
                            still = still,
                            dark = dark,
                            d = density,
                            kit = kit,
                        )
                        nc.restoreToCount(sv)
                    }

                    drawGaussianSeam(nc, state.seamPaths[0], s0, s1, w, state.clock, still, dark, density, kit)
                }

                else -> {
                    val s0 = state.slots[0] // Top-Left (Claude)
                    val s1 = state.slots[1] // Top-Right (Codex)
                    val s2 = state.slots[2] // Bottom (Antigravity)
                    buildThreeCellYPaths(w, h, s0.weight, s1.weight, s2.weight, state.clock, still, density, state)

                    val jx = state.junctionX
                    val jy = state.junctionY
                    val ly = state.leftEdgeY
                    val ry = state.rightEdgeY

                    // Cell 0 — Top-Left
                    if (s0.intensity > 0.002f) {
                        val xMax0 = min(w, jx + w * 0.07f)
                        val yMax0 = min(h, max(jy, ly) + h * 0.04f)
                        ensureWorldParticles(s0, areaFactor = 0.42f, xMin = 0f, xMax = xMax0, yMin = 0f, yMax = yMax0, still = still)
                        val sv = nc.save()
                        nc.clipPath(state.cellClips[0])
                        drawHighResMoodLayer(nc, s0, 0f, xMax0, 0f, yMax0, w, dt, still, kit, state.rayPath, density)
                        drawProviderWatermark(
                            nc = nc,
                            slot = s0,
                            cx = jx * 0.48f,
                            cy = (jy * 0.54f + ly * 0.46f) * 0.48f,
                            radius = min(jx * 0.30f, max(jy, ly) * 0.21f).coerceIn(24f * density, 92f * density),
                            still = still,
                            dark = dark,
                            d = density,
                            kit = kit,
                        )
                        nc.restoreToCount(sv)
                    }

                    // Cell 1 — Top-Right
                    if (s1.intensity > 0.002f) {
                        val xMin1 = max(0f, jx - w * 0.07f)
                        val yMax1 = min(h, max(jy, ry) + h * 0.04f)
                        ensureWorldParticles(s1, areaFactor = 0.42f, xMin = xMin1, xMax = w, yMin = 0f, yMax = yMax1, still = still)
                        val sv = nc.save()
                        nc.clipPath(state.cellClips[1])
                        drawHighResMoodLayer(nc, s1, xMin1, w, 0f, yMax1, w, dt, still, kit, state.rayPath, density)
                        drawProviderWatermark(
                            nc = nc,
                            slot = s1,
                            cx = jx + (w - jx) * 0.52f,
                            cy = (jy * 0.54f + ry * 0.46f) * 0.48f,
                            radius = min((w - jx) * 0.30f, max(jy, ry) * 0.21f).coerceIn(24f * density, 92f * density),
                            still = still,
                            dark = dark,
                            d = density,
                            kit = kit,
                        )
                        nc.restoreToCount(sv)
                    }

                    // Cell 2 — Bottom
                    if (s2.intensity > 0.002f) {
                        val yMin2 = max(0f, jy - h * 0.04f)
                        ensureWorldParticles(s2, areaFactor = 0.50f, xMin = 0f, xMax = w, yMin = yMin2, yMax = h, still = still)
                        val sv = nc.save()
                        nc.clipPath(state.cellClips[2])
                        drawHighResMoodLayer(nc, s2, 0f, w, yMin2, h, w, dt, still, kit, state.rayPath, density)
                        drawProviderWatermark(
                            nc = nc,
                            slot = s2,
                            cx = w * 0.48f + (jx - w * 0.5f) * 0.22f,
                            cy = max(ly, ry) * 0.40f + h * 0.60f,
                            radius = min(w * 0.20f, (h - jy) * 0.25f).coerceIn(26f * density, 98f * density),
                            still = still,
                            dark = dark,
                            d = density,
                            kit = kit,
                        )
                        nc.restoreToCount(sv)
                    }

                    // 3 organic Y-branch energy seams: Top (s0|s1), Left wing (s0|s2), Right wing (s1|s2)
                    drawGaussianSeam(nc, state.seamPaths[0], s0, s1, w, state.clock, still, dark, density, kit)
                    drawGaussianSeam(nc, state.seamPaths[1], s0, s2, w, state.clock + 0.7f, still, dark, density, kit)
                    drawGaussianSeam(nc, state.seamPaths[2], s1, s2, w, state.clock + 1.4f, still, dark, density, kit)
                    drawTripleJunctionNode(nc, jx, jy, s0, s1, s2, state.clock, still, dark, density, kit)
                }
            }
        }
    }.drawWithContent {
        drawContent()
        val count = state.cellCount
        val anyVisible = count > 0 && (0 until count).any { state.slots[it].intensity > 0.002f }
        if (!anyVisible) return@drawWithContent

        val clock = if (animate) state.clock else null
        val w = size.width
        val h = size.height
        if (w <= 1f || h <= 1f) return@drawWithContent

        drawIntoCanvas { canvas ->
            val nc = canvas.nativeCanvas
            if (count == 1) {
                val s0 = state.slots[0]
                drawHighResEdge(nc, s0.mood, s0.intensity, w, h, clock, density, kit)
            } else {
                for (idx in 0 until count) {
                    val slot = state.slots[idx]
                    if (slot.intensity <= 0.002f) continue
                    val sv = nc.save()
                    nc.clipPath(state.cellClips[idx])
                    drawHighResEdge(nc, slot.mood, slot.intensity, w, h, clock, density, kit)
                    nc.restoreToCount(sv)
                }
            }
        }
    }
}

private fun settleScene(state: StocksSceneState, target: BackdropLayout?): Boolean {
    val cells = target?.cells.orEmpty()
    val before = Triple(
        state.active,
        state.cellCount,
        (0 until state.cellCount).map {
            val s = state.slots[it]
            listOf(s.tool, s.mood, s.intensity, s.weight, s.free)
        },
    )
    if (cells.isEmpty()) {
        state.active = false
        state.cellCount = 0
        state.slots.forEach { it.intensity = 0f }
    } else {
        state.active = true
        state.cellCount = cells.size.coerceAtMost(MAX_CELLS)
        for (idx in 0 until state.cellCount) {
            val c = cells[idx]
            val slot = state.slots[idx]
            slot.tool = c.tool
            slot.mood = c.mood
            slot.free = c.free
            slot.intensity = c.intensity
            slot.speed = c.speed
            slot.weight = c.weight
        }
        for (idx in state.cellCount until MAX_CELLS) {
            state.slots[idx].intensity = 0f
        }
    }
    val after = Triple(
        state.active,
        state.cellCount,
        (0 until state.cellCount).map {
            val s = state.slots[it]
            listOf(s.tool, s.mood, s.intensity, s.weight, s.free)
        },
    )
    return before != after
}

private fun stepScene(state: StocksSceneState, target: BackdropLayout?, dt: Float) {
    val ease = min(1f, dt * 2.4f)
    val cells = target?.cells.orEmpty()
    if (cells.isEmpty()) {
        var anyAlive = false
        for (idx in 0 until state.cellCount) {
            val slot = state.slots[idx]
            slot.intensity += (0f - slot.intensity) * ease
            slot.t += dt * slot.speed
            if (slot.intensity >= 0.005f) anyAlive = true else slot.intensity = 0f
        }
        if (!anyAlive) {
            state.active = false
            state.cellCount = 0
        }
        return
    }
    if (!state.active || state.cellCount != cells.size.coerceAtMost(MAX_CELLS)) {
        settleScene(state, target)
        return
    }
    state.active = true
    for (idx in 0 until state.cellCount) {
        stepSlot(state.slots[idx], cells[idx], ease, dt)
    }
}

private fun stepSlot(slot: CellSlot, target: BackdropCell, ease: Float, dt: Float) {
    slot.tool = target.tool
    slot.speed = target.speed
    slot.free += (target.free - slot.free) * ease
    slot.weight += (target.weight - slot.weight) * ease
    val want = if (slot.mood != target.mood) 0f else target.intensity
    slot.intensity += (want - slot.intensity) * ease
    if (slot.mood != target.mood && slot.intensity < 0.025f) {
        slot.mood = target.mood
    }
    slot.t += dt * target.speed
}

private fun stocksBodyBase(base: Color, mood: BackdropMood, intensity: Float, dark: Boolean): Color {
    return if (mood == BackdropMood.Fire) {
        val loss = if (dark) Color(0xFF9E221B) else Color(0xFFBA1A1A)
        lerp(base, loss, (intensity * (if (dark) 0.045f else 0.055f)).coerceIn(0f, 0.07f))
    } else {
        val gain = if (dark) Color(0xFF0E7A50) else Color(0xFF006E2B)
        lerp(base, gain, (intensity * (if (dark) 0.035f else 0.045f)).coerceIn(0f, 0.06f))
    }
}

private fun twoCellSeamX(y: Float, w: Float, h: Float, share: Float, t: Float, still: Boolean): Float {
    val ny = y / max(1f, h)
    val center = w * share
    if (still) {
        return center +
            sin(ny * 4.2f + 2.04f) * w * 0.042f +
            cos(ny * 8.1f - 1.32f) * w * 0.019f
    }
    return center +
        sin(ny * 4.2f + t * 0.85f) * w * 0.042f +
        cos(ny * 8.1f - t * 0.55f) * w * 0.019f
}

private fun buildTwoCellSplitPaths(
    w: Float,
    h: Float,
    share: Float,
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
    var prevX = twoCellSeamX(-pad, w, h, share, t, still)
    var prevY = -pad

    seamPath.moveTo(prevX, prevY)
    leftClip.moveTo(-pad, -pad)
    leftClip.lineTo(prevX, prevY)
    rightClip.moveTo(w + pad, -pad)
    rightClip.lineTo(prevX, prevY)

    for (s in 1..SEAM_STEPS) {
        val curY = -pad + (s.toFloat() / SEAM_STEPS) * totalH
        val curX = twoCellSeamX(curY, w, h, share, t, still)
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
    leftClip.lineTo(-pad, h + pad)
    leftClip.close()

    rightClip.lineTo(prevX, prevY)
    rightClip.lineTo(w + pad, h + pad)
    rightClip.close()
}

/**
 * Builds an airtight 3-cell 120° Y-wave Voronoi tessellation around a living triple junction `(jx, jy)`
 * whose coordinates shift smoothly with the 3 providers' remaining quota weights `[w0, w1, w2]`.
 */
private fun buildThreeCellYPaths(
    w: Float,
    h: Float,
    w0: Float,
    w1: Float,
    w2: Float,
    t: Float,
    still: Boolean,
    d: Float,
    state: StocksSceneState,
) {
    val pad = 36f * d
    val topSum = max(0.01f, w0 + w1)
    val allSum = max(0.01f, topSum + w2)

    val baseJx = w * (w0 / topSum).coerceIn(0.30f, 0.70f)
    val baseJy = h * (topSum / allSum).coerceIn(0.36f, 0.70f)

    val jx = baseJx + (if (still) sin(2.04f) * 0.022f else sin(t * 0.46f) * 0.032f) * w
    val jy = baseJy + (if (still) cos(1.52f) * 0.016f else cos(t * 0.38f) * 0.024f) * h

    // Outer edge endpoints angled ~120° downward from (jx, jy) like a soap-film honeycomb triple junction
    val topX = jx + (if (still) sin(1.3f) else sin(t * 0.33f)) * w * 0.045f
    val leftY = (jy + h * 0.11f).coerceIn(h * 0.24f, h * 0.84f) +
        (if (still) sin(0.9f) else sin(t * 0.35f + 0.8f)) * h * 0.026f
    val rightY = (jy + h * 0.11f).coerceIn(h * 0.24f, h * 0.84f) +
        (if (still) cos(1.1f) else cos(t * 0.37f + 1.9f)) * h * 0.026f

    state.junctionX = jx
    state.junctionY = jy
    state.leftEdgeY = leftY
    state.rightEdgeY = rightY

    val n = BRANCH_STEPS
    val tx = state.tx
    val ty = state.ty
    val lx = state.lx
    val ly = state.ly
    val rx = state.rx
    val ry = state.ry

    tx[0] = jx; ty[0] = jy
    lx[0] = jx; ly[0] = jy
    rx[0] = jx; ry[0] = jy

    for (k in 1..n) {
        val u = k.toFloat() / n
        val env = sin(u * PI.toFloat())
        ty[k] = jy + (-pad - jy) * u
        tx[k] = jx + (topX - jx) * u + env * sin((if (still) 1.8f else t * 0.78f) + u * 3.1f) * w * 0.036f

        lx[k] = jx + (-pad - jx) * u
        ly[k] = jy + (leftY - jy) * u + env * cos((if (still) 1.4f else t * 0.72f) + u * 2.9f) * h * 0.025f

        rx[k] = jx + (w + pad - jx) * u
        ry[k] = jy + (rightY - jy) * u + env * sin((if (still) 2.1f else t * 0.69f) - u * 2.9f) * h * 0.025f
    }

    // Cell 0 (Top-Left): (-pad, -pad) -> top branch down to (jx, jy) -> left wing out to (-pad, leftY)
    val c0 = state.cellClips[0]
    c0.reset()
    c0.moveTo(-pad, -pad)
    c0.lineTo(tx[n], ty[n])
    for (k in n - 1 downTo 0) c0.lineTo(tx[k], ty[k])
    for (k in 1..n) c0.lineTo(lx[k], ly[k])
    c0.close()

    // Cell 1 (Top-Right): (w+pad, -pad) -> right wing in to (jx, jy) -> top branch up to (topX, -pad)
    val c1 = state.cellClips[1]
    c1.reset()
    c1.moveTo(w + pad, -pad)
    c1.lineTo(rx[n], ry[n])
    for (k in n - 1 downTo 0) c1.lineTo(rx[k], ry[k])
    for (k in 1..n) c1.lineTo(tx[k], ty[k])
    c1.close()

    // Cell 2 (Bottom): (-pad, leftY) -> left wing in to (jx, jy) -> right wing out to (w+pad, rightY) -> bottom corners
    val c2 = state.cellClips[2]
    c2.reset()
    c2.moveTo(lx[n], ly[n])
    for (k in n - 1 downTo 0) c2.lineTo(lx[k], ly[k])
    for (k in 1..n) c2.lineTo(rx[k], ry[k])
    c2.lineTo(w + pad, h + pad)
    c2.lineTo(-pad, h + pad)
    c2.close()

    buildSmoothBranchPath(tx, ty, n, state.seamPaths[0])
    buildSmoothBranchPath(lx, ly, n, state.seamPaths[1])
    buildSmoothBranchPath(rx, ry, n, state.seamPaths[2])
}

private fun buildSmoothBranchPath(xs: FloatArray, ys: FloatArray, n: Int, out: NativePath) {
    out.reset()
    out.moveTo(xs[0], ys[0])
    for (k in 1 until n) {
        val midX = (xs[k] + xs[k + 1]) * 0.5f
        val midY = (ys[k] + ys[k + 1]) * 0.5f
        out.quadTo(xs[k], ys[k], midX, midY)
    }
    out.lineTo(xs[n], ys[n])
}

/**
 * Draws a crisp, brand-tinted vector watermark emblem (`Claude`, `Codex`, `Antigravity`) inside its cell:
 * - Soft ambient radial light halo behind the logo,
 * - Translucent glassy vector fill harmonized between the provider's brand colour and its Stocks mood,
 * - Razor-sharp 1.35 dp luminous rim stroke so 24×24 curves stay crystal-clear at QHD+ sizes.
 */
private fun drawProviderWatermark(
    nc: NativeCanvas,
    slot: CellSlot,
    cx: Float,
    cy: Float,
    radius: Float,
    still: Boolean,
    dark: Boolean,
    d: Float,
    kit: HighResPaintKit,
) {
    val basePath = kit.logoPath(slot.tool) ?: return
    if (radius <= 6f || slot.intensity <= 0.01f) return

    val t = slot.t
    val driftX = if (still) 0f else sin(t * 0.52f + slot.seed * 1.3f) * 6.5f * d
    val driftY = if (still) 0f else cos(t * 0.41f + slot.seed * 1.7f) * 5.5f * d
    val breath = if (still) 1f else 0.96f + 0.045f * sin(t * 0.88f + slot.seed)
    val quotaScale = 0.88f + 0.16f * slot.free
    val effR = radius * breath * quotaScale

    val style = toolStyle(slot.tool)
    val brand = if (dark) style.dark else style.light
    val moodAccent = if (slot.mood == BackdropMood.Fire) {
        if (dark) Color(0xFFFF6E3A) else Color(0xFFD6361F)
    } else {
        if (dark) Color(0xFF4AE8A4) else Color(0xFF009460)
    }
    // Subtle brand-tinted mood tone: unmistakably the provider's brand accent, harmonized with Bloom/Fire
    val tint = lerp(brand, moodAccent, if (slot.mood == BackdropMood.Fire) 0.62f else 0.32f)
    val tr = (tint.red * 255f).roundToInt()
    val tg = (tint.green * 255f).roundToInt()
    val tb = (tint.blue * 255f).roundToInt()

    val vis = min(1f, slot.intensity.pow(0.75f))
    val lx = cx + driftX
    val ly = cy + driftY

    // 1. Soft radial aura behind the watermark emblem
    val haloR = effR * 1.55f
    val haloA = (if (dark) 0.11f + 0.09f * slot.intensity else 0.09f + 0.07f * slot.intensity) * vis
    kit.fillPaint.shader = RadialGradient(
        lx,
        ly,
        haloR,
        intArrayOf(argb(haloA, tr, tg, tb), argb(haloA * 0.35f, tr, tg, tb), argb(0f, tr, tg, tb)),
        floatArrayOf(0f, 0.50f, 1f),
        Shader.TileMode.CLAMP,
    )
    nc.drawCircle(lx, ly, haloR, kit.fillPaint)
    kit.fillPaint.shader = null

    // Transform 24×24 vector path around its center (12, 12) to (lx, ly) with diameter = 2 * effR
    val scale = (effR * 2f) / 24f
    kit.logoMatrix.reset()
    kit.logoMatrix.postTranslate(-12f, -12f)
    kit.logoMatrix.postScale(scale, scale)
    kit.logoMatrix.postTranslate(lx, ly)
    basePath.transform(kit.logoMatrix, kit.logoDrawPath)
    kit.logoDrawPath.fillType = basePath.fillType

    // 2. Translucent glassy emblem fill
    val fillAlpha = (if (dark) 0.13f + 0.11f * slot.intensity else 0.11f + 0.09f * slot.intensity) * vis
    kit.logoFillPaint.color = argb(fillAlpha, tr, tg, tb)
    nc.drawPath(kit.logoDrawPath, kit.logoFillPaint)

    // 3. Crisp luminous rim outline for QHD+ vector definition
    val rimTone = if (dark) lerp(tint, Color.White, 0.36f) else lerp(tint, Color.Black, 0.12f)
    val rr = (rimTone.red * 255f).roundToInt()
    val rg = (rimTone.green * 255f).roundToInt()
    val rb = (rimTone.blue * 255f).roundToInt()
    val rimAlpha = (if (dark) 0.25f + 0.18f * slot.intensity else 0.22f + 0.15f * slot.intensity) * vis
    kit.logoStrokePaint.strokeWidth = max(1f, 1.35f * d)
    kit.logoStrokePaint.color = argb(rimAlpha, rr, rg, rb)
    nc.drawPath(kit.logoDrawPath, kit.logoStrokePaint)
}

/** True optical Gaussian-blurred 3-layer energy seam between two neighbouring cells [a] and [b]. */
private fun drawGaussianSeam(
    nc: NativeCanvas,
    seamPath: NativePath,
    a: CellSlot,
    b: CellSlot,
    w: Float,
    clock: Float,
    still: Boolean,
    dark: Boolean,
    d: Float,
    kit: HighResPaintKit,
) {
    val seamStrength = max(a.intensity, b.intensity)
    if (seamStrength <= 0.005f) return
    val pulse = if (still) 0.92f else 0.78f + 0.22f * sin(clock * 1.4f)
    val seamAlpha = min(1f, max(0.48f, seamStrength.pow(0.62f))) * pulse
    val clash = a.mood != b.mood
    val bothFire = a.mood == BackdropMood.Fire && b.mood == BackdropMood.Fire

    kit.seamOuterPaint.strokeWidth = max(22f * d, w * 0.032f)
    kit.seamOuterPaint.color = when {
        bothFire -> if (dark) argb(0.22f * seamAlpha, 255, 112, 52) else argb(0.22f * seamAlpha, 206, 48, 24)
        clash -> if (dark) argb(0.22f * seamAlpha, 255, 214, 128) else argb(0.24f * seamAlpha, 214, 128, 14)
        else -> if (dark) argb(0.15f * seamAlpha, 120, 236, 204) else argb(0.17f * seamAlpha, 0, 128, 118)
    }
    nc.drawPath(seamPath, kit.seamOuterPaint)

    kit.seamMidPaint.strokeWidth = 7.5f * d
    kit.seamMidPaint.color = when {
        bothFire -> if (dark) argb(0.36f * seamAlpha, 255, 168, 86) else argb(0.34f * seamAlpha, 218, 72, 24)
        clash -> if (dark) argb(0.36f * seamAlpha, 255, 236, 180) else argb(0.38f * seamAlpha, 218, 132, 16)
        else -> if (dark) argb(0.28f * seamAlpha, 198, 250, 234) else argb(0.28f * seamAlpha, 0, 134, 124)
    }
    nc.drawPath(seamPath, kit.seamMidPaint)

    kit.seamCorePaint.strokeWidth = 1.9f * d
    kit.seamCorePaint.color = when {
        bothFire -> if (dark) argb(0.68f * seamAlpha, 255, 234, 196) else argb(0.62f * seamAlpha, 196, 44, 18)
        clash -> if (dark) argb(0.70f * seamAlpha, 255, 250, 232) else argb(0.66f * seamAlpha, 196, 108, 8)
        else -> if (dark) argb(0.54f * seamAlpha, 238, 255, 248) else argb(0.54f * seamAlpha, 0, 108, 104)
    }
    nc.drawPath(seamPath, kit.seamCorePaint)
}

/** Soft confluence glow at the 3-way Y-junction `(jx, jy)` where all 3 provider cells meet. */
private fun drawTripleJunctionNode(
    nc: NativeCanvas,
    jx: Float,
    jy: Float,
    s0: CellSlot,
    s1: CellSlot,
    s2: CellSlot,
    clock: Float,
    still: Boolean,
    dark: Boolean,
    d: Float,
    kit: HighResPaintKit,
) {
    val strength = max(s0.intensity, max(s1.intensity, s2.intensity))
    if (strength <= 0.01f) return
    val anyFire = s0.mood == BackdropMood.Fire || s1.mood == BackdropMood.Fire || s2.mood == BackdropMood.Fire
    val pulse = if (still) 0.9f else 0.80f + 0.20f * sin(clock * 1.6f)
    val r = 26f * d
    val a = 0.26f * min(1f, strength.pow(0.6f)) * pulse
    val (cr, cg, cb) = if (anyFire) {
        if (dark) Triple(255, 226, 156) else Triple(214, 120, 16)
    } else {
        if (dark) Triple(210, 255, 240) else Triple(0, 134, 120)
    }
    kit.fillPaint.shader = RadialGradient(
        jx,
        jy,
        r,
        intArrayOf(argb(a, cr, cg, cb), argb(a * 0.35f, cr, cg, cb), argb(0f, cr, cg, cb)),
        floatArrayOf(0f, 0.45f, 1f),
        Shader.TileMode.CLAMP,
    )
    nc.drawCircle(jx, jy, r, kit.fillPaint)
    kit.fillPaint.shader = null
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

/** High-resolution native-pixel `drawMoodLayer` bounded to cell box `[xMin..xMax] × [yMin..yMax]`. */
private fun drawHighResMoodLayer(
    nc: NativeCanvas,
    slot: CellSlot,
    xMin: Float,
    xMax: Float,
    yMin: Float,
    yMax: Float,
    fullW: Float,
    dt: Float,
    still: Boolean,
    kit: HighResPaintKit,
    rayPath: NativePath,
    d: Float,
) {
    val i = slot.intensity
    if (i <= 0.001f) return
    val spanX = max(1f, xMax - xMin)
    val spanY = max(1f, yMax - yMin)
    val alphaScale = min(1f, i.pow(0.72f))
    val t = slot.t
    val light = !kit.dark
    val reach = min(spanY, max(spanX * 1.34f, fullW * 0.72f))

    if (slot.mood == BackdropMood.Bloom) {
        val sway1 = sin(t * 0.44f + slot.seed) * spanX * 0.12f
        val sway2 = cos(t * 0.35f + slot.seed) * spanX * 0.11f
        val sway3 = sin(t * 0.29f + 1.4f + slot.seed) * spanX * 0.14f
        val breath = 0.92f + sin(t * 0.85f + slot.seed) * 0.08f

        // 1. Top emerald-mint canopy within this cell
        val washEnd = yMin + spanY * (0.52f + i * 0.20f)
        val wA0 = ((if (light) 0.20f else 0.16f) + i * 0.20f) * breath * alphaScale
        val wA1 = ((if (light) 0.09f else 0.06f) + i * 0.10f) * breath * alphaScale
        kit.fillPaint.shader = LinearGradient(
            0f,
            yMin,
            0f,
            washEnd,
            if (light) {
                intArrayOf(argb(wA0, 0, 148, 96), argb(wA1, 0, 134, 128), argb(0f, 0, 134, 128))
            } else {
                intArrayOf(argb(wA0, 22, 198, 128), argb(wA1, 72, 226, 166), argb(0f, 22, 198, 128))
            },
            floatArrayOf(0f, 0.46f, 1f),
            Shader.TileMode.CLAMP,
        )
        nc.drawRect(xMin, yMin, xMax, washEnd, kit.fillPaint)
        kit.fillPaint.shader = null

        // 2. Primary viscous emerald-jade pool
        val g1x = xMin + spanX * 0.28f + sway1
        val g1y = yMin + spanY * (0.18f + sin(t * 0.31f) * 0.04f)
        val g1r = reach * (0.54f + i * 0.15f)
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

        // 3. Secondary viscous warm sunlight-gold pool
        val g2x = xMin + spanX * 0.76f - sway2
        val g2y = yMin + spanY * (0.28f + cos(t * 0.27f) * 0.04f)
        val g2r = reach * (0.46f + i * 0.14f)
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

        // 4. Slow deep-emerald lower undercurrent pool
        val g3x = xMin + spanX * 0.48f + sway3
        val g3y = yMin + spanY * (0.76f + sin(t * 0.23f + 0.8f) * 0.05f)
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

        // 5. Volumetric golden light rays
        val rayEnd = yMin + spanY * 0.86f
        for (r in 0 until 2) {
            val rx = xMin + spanX * (0.24f + r * 0.46f) + sin(t * (0.28f + r * 0.09f) + r + slot.seed) * spanX * 0.06f
            val rw = spanX * (0.14f + i * 0.06f)
            val drift = spanX * 0.14f
            rayPath.reset()
            rayPath.moveTo(rx - rw * 0.5f, yMin)
            rayPath.lineTo(rx + rw * 0.5f, yMin)
            rayPath.lineTo(rx + rw * 0.9f + drift, rayEnd)
            rayPath.lineTo(rx - rw * 0.2f + drift, rayEnd)
            rayPath.close()
            val rayAlpha = ((if (light) 0.065f + i * 0.085f else 0.042f + i * 0.068f)) *
                (0.7f + 0.3f * sin(t * 0.8f + r * 2f)) * alphaScale
            val rr = if (light) 208 else 248
            val rg = if (light) 128 else 228
            val rb = if (light) 16 else 152
            kit.fillPaint.shader = LinearGradient(
                rx,
                yMin,
                rx + drift,
                rayEnd,
                intArrayOf(argb(rayAlpha, rr, rg, rb), argb(0f, rr, rg, rb)),
                null,
                Shader.TileMode.CLAMP,
            )
            nc.drawPath(rayPath, kit.fillPaint)
            kit.fillPaint.shader = null
        }

        // 6. Crisp pinpoint bokeh sparks + 4-point star glints
        val move = dt * 60f * d * slot.speed
        for (p in slot.particles) {
            if (!still) {
                p.x += (p.vx + sin(t * 0.9f + p.phase) * 0.28f) * move
                p.y += p.vy * move
                if (p.y < yMin - 20f * d) {
                    p.y = yMax + 14f * d
                    p.x = xMin + Random.nextFloat() * spanX
                }
                if (p.x < xMin - 16f * d) p.x = xMax + 10f * d
                if (p.x > xMax + 16f * d) p.x = xMin - 10f * d
            }
            val twinkle = 0.45f + 0.55f * sin(t * (1.8f + p.tier) + p.phase)
            val a = (p.alpha * twinkle * (0.45f + i * 0.55f) * alphaScale * (if (light) 1.25f else 1f)).coerceIn(0f, 1f)
            if (a <= 0.005f) continue

            val rad = p.size * 2.5f * d
            val shader = when (p.tier) {
                2 -> kit.bullSpark2
                1 -> kit.bullSpark1
                else -> kit.bullSpark0
            }
            drawParticleHalo(nc, kit, shader, p.x, p.y, rad, if (p.tier == 2) min(1f, a * 1.15f) else a)

            if (p.tier == 2 && twinkle > 0.72f) {
                val sp = p.size * 2.3f * d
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
        val baseH = spanY * (0.48f + i * 0.36f) * pulse
        val fireTop = max(yMin, yMax - baseH)

        // 1. Bottom molten crimson-orange linear glow rising from cell floor yMax
        val bA0 = (0.28f + i * 0.34f) * alphaScale
        val bA1 = (0.18f + i * 0.24f) * alphaScale
        val bA2 = (0.07f + i * 0.12f) * alphaScale
        kit.fillPaint.shader = LinearGradient(
            0f,
            yMax,
            0f,
            fireTop,
            intArrayOf(
                argb(bA0, 220, 44, 32),
                argb(bA1, 242, 102, 28),
                argb(bA2, 235, 146, 44),
                argb(0f, 235, 146, 44),
            ),
            floatArrayOf(0f, 0.28f, 0.64f, 1f),
            Shader.TileMode.CLAMP,
        )
        nc.drawRect(xMin, fireTop, xMax, yMax, kit.fillPaint)
        kit.fillPaint.shader = null

        // 2. Top crimson heat reflection within this cell when intensity > 0.3
        if (i > 0.30f) {
            val topA = (i - 0.30f) / 0.70f
            val topAlpha = (0.10f + topA * 0.20f) * (0.85f + 0.15f * sin(t * 2.4f)) * alphaScale
            val topEnd = yMin + spanY * 0.32f
            kit.fillPaint.shader = LinearGradient(
                0f,
                yMin,
                0f,
                topEnd,
                intArrayOf(argb(topAlpha, 195, 28, 34), argb(0f, 195, 28, 34)),
                null,
                Shader.TileMode.CLAMP,
            )
            nc.drawRect(xMin, yMin, xMax, topEnd, kit.fillPaint)
            kit.fillPaint.shader = null
        }

        // 3. Flickering viscous magma tongues rising from cell floor yMax + 14*d
        val tongues = if (spanX > fullW * 0.70f) 5 else 3
        for (k in 0 until tongues) {
            val frac = (k + 0.5f) / tongues
            val cx = xMin + spanX * frac + sin(t * (1.1f + k * 0.27f) + k * 1.7f + slot.seed) * spanX * 0.09f
            val flickerH = 0.85f + 0.25f * sin(t * (3.1f + k * 0.6f) + k * 2.1f)
            val r = reach * (0.30f + i * 0.24f) * flickerH
            val even = k % 2 == 0
            val a0 = (if (even) 0.22f + i * 0.24f else 0.24f + i * 0.26f) * alphaScale
            val a1 = (if (even) 0.15f + i * 0.20f else 0.12f + i * 0.16f) * alphaScale
            drawViscousPool(
                nc = nc,
                kit = kit,
                cx = cx,
                cy = yMax + 14f * d,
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
                val resetY = yMin + spanY * (0.24f - i * 0.28f)
                if (p.y < resetY) {
                    p.y = yMax + 8f * d + Random.nextFloat() * 24f * d
                    p.x = xMin + Random.nextFloat() * spanX
                }
                if (p.x < xMin - 16f * d) p.x = xMax + 10f * d
                if (p.x > xMax + 16f * d) p.x = xMin - 10f * d
            }
            val heightFade = (((p.y - yMin) + spanY * 0.12f) / (spanY * 1.05f)).coerceIn(0f, 1f)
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
    slot: CellSlot,
    areaFactor: Float,
    xMin: Float,
    xMax: Float,
    yMin: Float,
    yMax: Float,
    still: Boolean,
) {
    val i = slot.intensity
    val qx0 = (xMin / 24f).roundToInt()
    val qx1 = (xMax / 24f).roundToInt()
    val qy0 = (yMin / 24f).roundToInt()
    val qy1 = (yMax / 24f).roundToInt()
    val key = "${slot.tool}|${slot.mood}|${(i * 6).roundToInt()}|$qx0..$qx1|$qy0..$qy1"
    if (slot.particlesKey == key) return
    slot.particlesKey = key

    val fire = slot.mood == BackdropMood.Fire
    val count = ((if (fire) 34f + i * 88f else 22f + i * 58f) * areaFactor).roundToInt().coerceAtLeast(8)
    val spanX = max(1f, xMax - xMin)
    val spanY = max(1f, yMax - yMin)
    val rng = if (still) Random(slot.seed * 41 + slot.mood.ordinal * 13 + slot.tool.ordinal * 7) else Random.Default

    slot.particles = List(count) { idx ->
        StocksParticle(
            x = xMin + rng.nextFloat() * spanX,
            y = if (fire) yMax - rng.nextFloat() * spanY * (0.65f + i * 0.35f) else yMin + rng.nextFloat() * spanY,
            vx = (rng.nextFloat() - 0.5f) * (if (fire) 0.90f else 0.35f),
            vy = -(if (fire) 0.75f + rng.nextFloat() * (1.40f + i * 2.40f) else 0.22f + rng.nextFloat() * (0.45f + i * 0.65f)),
            size = if (fire) 1.4f + rng.nextFloat() * (2.4f + i * 1.9f) else 1.6f + rng.nextFloat() * (2.9f + i * 2.0f),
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

/** High-resolution RGB-preserving dithered screen-edge vignettes (clipped per cell when `cellCount >= 2`). */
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
