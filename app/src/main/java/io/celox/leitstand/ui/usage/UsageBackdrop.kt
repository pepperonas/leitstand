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
import kotlin.math.hypot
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
 * - [Bloom] (`bull`): comfortable reserve (> 20 % free) — deep OLED obsidian with smooth viscous emerald-jade
 *   and warm sunlight-gold liquid pools, soft diagonal light plumes, micro-bokeh sparks, and emerald/gold aura.
 * - [Fire] (`fire`): scarce or exhausted (<= 20 % free) — molten crimson-orange magma plumes, warm amber core,
 *   gust-blown embers with trails, and pulsing crimson edge aura.
 */
enum class BackdropMood { Bloom, Fire }

/** Target mood parameters of a zone ([intensity] 0..1 and [speed] > 0 driven by burn pace). */
data class ZoneMood(
    val mood: BackdropMood,
    val intensity: Float,
    val speed: Float,
)

/**
 * Target state of one provider's territory in the 1-, 2- or 3-cell Y-wave liquid field:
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
 * - 1 provider (`cells.size == 1`, `split == false`): full-screen liquid field with the provider's glass emblem.
 * - 2 providers (`cells.size == 2`, `split == true`): proportional S-wave field (`left` = larger remaining reserve,
 *   `right` = tighter reserve), each with its own provider emblem and mood.
 * - 3 providers (`cells.size == 3`, `split == true`): organic 120° Y-wave liquid field (Top-Left = Claude,
 *   Top-Right = Codex, Bottom = Antigravity) whose triple junction shifts dynamically with each provider's
 *   remaining quota [BackdropCell.weight], melting smoothly across soft Gaussian energy veins.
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
            .filter { it.state == UsageState.Ok && !it.subscriptionWarning && UsageMath.active(it).isNotEmpty() }
            .groupBy { it.tool }
            .mapNotNull { (_, readings) -> readings.maxByOrNull { it.measuredAt ?: 0L }?.let { toBlob(it, now) } }
            .sortedBy { it.tool.ordinal }

    private fun toBlob(p: ProviderUsage, now: Long): BackdropBlob? {
        val allGroups = Availability(p, now).groups
        val candidateGroups = allGroups.filter { allGroups.size == 1 || it.scope != null }
        val usableGroup = candidateGroups
            .map { it.limits }
            .filter { it.isNotEmpty() }
            .minByOrNull { limits -> limits.maxOf { stripUsed(it, now) } }
            ?: return null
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
    fun territoryWeight(free: Float): Float = 0.38f + 0.62f * free.coerceIn(0f, 1f)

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
    val starPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG).apply {
        style = Paint.Style.FILL
    }
    val logoShadowPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG).apply {
        style = Paint.Style.FILL_AND_STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        maskFilter = BlurMaskFilter(max(1f, 7.5f * density), BlurMaskFilter.Blur.NORMAL)
    }
    val logoGlowPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        maskFilter = BlurMaskFilter(max(1f, 9f * density), BlurMaskFilter.Blur.NORMAL)
    }
    val logoFillPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG).apply {
        style = Paint.Style.FILL
    }
    val logoRimPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    val seamOuterPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        maskFilter = BlurMaskFilter(max(1f, 24f * density), BlurMaskFilter.Blur.NORMAL)
    }
    val seamMidPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        maskFilter = BlurMaskFilter(max(1f, 7f * density), BlurMaskFilter.Blur.NORMAL)
    }
    val seamCorePaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        maskFilter = BlurMaskFilter(max(1f, 1.4f * density), BlurMaskFilter.Blur.NORMAL)
    }

    val matrix = Matrix()
    val logoMatrix = Matrix()
    val logoDrawPath = NativePath()
    val starPath = NativePath()
    private val logoPaths: Map<Tool, NativePath?> = Tool.entries.associateWith(::toolAndroidPath)

    fun logoPath(tool: Tool): NativePath? = logoPaths[tool]

    val bullSpark0: RadialGradient = if (dark) {
        pinpointShader(162, 255, 214, 52, 222, 152)
    } else {
        pinpointShader(0, 156, 98, 0, 144, 92)
    }
    val bullSpark1: RadialGradient = if (dark) {
        pinpointShader(255, 240, 178, 244, 200, 92)
    } else {
        pinpointShader(0, 138, 136, 0, 124, 128)
    }
    val bullSpark2: RadialGradient = if (dark) {
        pinpointShader(255, 252, 232, 248, 206, 88)
    } else {
        pinpointShader(214, 126, 10, 218, 140, 18)
    }

    val fireEmber0: RadialGradient = if (dark) {
        pinpointShader(255, 128, 64, 240, 64, 30)
    } else {
        pinpointShader(204, 42, 28, 192, 32, 26)
    }
    val fireEmber1: RadialGradient = if (dark) {
        pinpointShader(255, 228, 128, 246, 92, 28)
    } else {
        pinpointShader(212, 54, 22, 196, 36, 28)
    }
    val fireEmber2: RadialGradient = if (dark) {
        pinpointShader(255, 253, 234, 255, 164, 44)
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
                argb(0.68f, hr, hg, hb),
                argb(0.18f, hr, hg, hb),
                argb(0f, hr, hg, hb),
            ),
            floatArrayOf(0f, 0.16f, 0.48f, 1f),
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
 * Viscous multi-provider QHD+ atmospheric backdrop:
 * - Renders 1, 2, or all 3 AI providers as overlapping, 5-stop elliptical liquid light fields that melt
 *   seamlessly into one another without harsh black `clipPath` cliffs or sharp wire lines.
 * - Soft Gaussian-blurred 120° Y-wave veins breathe with each provider's remaining quota, framing etched
 *   gradient-glass watermark emblems (`Claude`, `Codex`, `Antigravity`) in balanced safe zones.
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
        val allSameMood = (0 until count).all { state.slots[it].mood == dominant.mood }
        val bodyColor = if (allSameMood) stocksBodyBase(base, dominant.mood, dominant.intensity, dark) else base

        drawIntoCanvas { canvas ->
            val nc = canvas.nativeCanvas
            nc.drawColor(bodyColor.toArgb())

            when (count) {
                1 -> {
                    val s0 = state.slots[0]
                    drawViscousTerritory(nc, s0, 0f, w, 0f, h, w, h, still, kit, density)
                    drawEtchedWatermark(
                        nc = nc,
                        slot = s0,
                        cx = w * 0.48f,
                        cy = h * 0.50f,
                        radius = min(w, h) * 0.145f,
                        still = still,
                        dark = dark,
                        d = density,
                        kit = kit,
                    )
                    ensureWorldParticles(s0, areaFactor = 0.72f, xMin = 0f, xMax = w, yMin = 0f, yMax = h, still = still)
                    drawTerritoryParticles(nc, s0, 0f, w, 0f, h, dt, still, kit, density)
                }

                2 -> {
                    val s0 = state.slots[0]
                    val s1 = state.slots[1]
                    val share = (s0.weight / max(0.01f, s0.weight + s1.weight)).coerceIn(0.30f, 0.70f)
                    buildTwoCellSplitPaths(w, h, share, state.clock, still, density, state.cellClips[0], state.cellClips[1], state.seamPaths[0])

                    val splitX = w * share
                    // Unclipped overlapping viscous radial pools: draw Bloom before Fire so a burning
                    // warning territory is never washed out by an adjacent emerald pool.
                    val twoTerritories = listOf(
                        Triple(s0, 0f, splitX),
                        Triple(s1, splitX, w),
                    ).sortedBy { if (it.first.mood == BackdropMood.Fire) 1 else 0 }
                    for ((slot, x0, x1) in twoTerritories) {
                        if (slot.intensity > 0.002f) {
                            drawViscousTerritory(nc, slot, x0, x1, 0f, h, w, h, still, kit, density)
                        }
                    }

                    // Etched monochrome silver-grey watermarks & sparks framed inside each territory
                    val twoLogoR = (min(w, h) * 0.125f).coerceIn(22f * density, 58f * density)
                    if (s0.intensity > 0.002f) {
                        ensureWorldParticles(s0, areaFactor = 0.46f, xMin = 0f, xMax = splitX, yMin = 0f, yMax = h, still = still)
                        val sv = nc.save()
                        nc.clipPath(state.cellClips[0])
                        drawEtchedWatermark(
                            nc = nc,
                            slot = s0,
                            cx = splitX * 0.47f,
                            cy = h * 0.46f,
                            radius = min(twoLogoR, splitX * 0.32f),
                            still = still,
                            dark = dark,
                            d = density,
                            kit = kit,
                        )
                        drawTerritoryParticles(nc, s0, 0f, splitX, 0f, h, dt, still, kit, density)
                        nc.restoreToCount(sv)
                    }
                    if (s1.intensity > 0.002f) {
                        ensureWorldParticles(s1, areaFactor = 0.46f, xMin = splitX, xMax = w, yMin = 0f, yMax = h, still = still)
                        val sv = nc.save()
                        nc.clipPath(state.cellClips[1])
                        drawEtchedWatermark(
                            nc = nc,
                            slot = s1,
                            cx = splitX + (w - splitX) * 0.53f,
                            cy = h * 0.54f,
                            radius = min(twoLogoR, (w - splitX) * 0.32f),
                            still = still,
                            dark = dark,
                            d = density,
                            kit = kit,
                        )
                        drawTerritoryParticles(nc, s1, splitX, w, 0f, h, dt, still, kit, density)
                        nc.restoreToCount(sv)
                    }

                    drawSoftEnergyVein(nc, state.seamPaths[0], s0, s1, w, state.clock, still, dark, density, kit)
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

                    // 1. Overlapping unclipped viscous liquid pools: Bloom pools blend into each other,
                    // while Fire pools layer above so a burning cell stays unmistakably crimson-amber.
                    data class CellRect(val slot: CellSlot, val x0: Float, val x1: Float, val y0: Float, val y1: Float)
                    val threeTerritories = listOf(
                        CellRect(s0, 0f, jx, 0f, max(jy, ly)),
                        CellRect(s1, jx, w, 0f, max(jy, ry)),
                        CellRect(s2, 0f, w, jy, h),
                    ).sortedBy { if (it.slot.mood == BackdropMood.Fire) 1 else 0 }
                    for (t in threeTerritories) {
                        if (t.slot.intensity > 0.002f) {
                            drawViscousTerritory(nc, t.slot, t.x0, t.x1, t.y0, t.y1, w, h, still, kit, density)
                        }
                    }

                    // 2. Monochrome frosted-grey provider watermarks & micro-sparks at balanced, equal scale
                    val baseLogoR = (min(w, h) * 0.122f).coerceIn(22f * density, 54f * density)
                    if (s0.intensity > 0.002f) {
                        val yEnd0 = max(jy, ly)
                        ensureWorldParticles(s0, areaFactor = 0.30f, xMin = 0f, xMax = jx, yMin = 0f, yMax = yEnd0, still = still)
                        val sv = nc.save()
                        nc.clipPath(state.cellClips[0])
                        drawEtchedWatermark(
                            nc = nc,
                            slot = s0,
                            cx = jx * 0.46f,
                            cy = (jy * 0.45f + ly * 0.55f) * 0.52f,
                            radius = min(baseLogoR, min(jx * 0.31f, yEnd0 * 0.24f)),
                            still = still,
                            dark = dark,
                            d = density,
                            kit = kit,
                        )
                        drawTerritoryParticles(nc, s0, 0f, jx, 0f, yEnd0, dt, still, kit, density)
                        nc.restoreToCount(sv)
                    }

                    if (s1.intensity > 0.002f) {
                        val yEnd1 = max(jy, ry)
                        ensureWorldParticles(s1, areaFactor = 0.30f, xMin = jx, xMax = w, yMin = 0f, yMax = yEnd1, still = still)
                        val sv = nc.save()
                        nc.clipPath(state.cellClips[1])
                        drawEtchedWatermark(
                            nc = nc,
                            slot = s1,
                            cx = jx + (w - jx) * 0.54f,
                            cy = (jy * 0.45f + ry * 0.55f) * 0.52f,
                            radius = min(baseLogoR, min((w - jx) * 0.31f, yEnd1 * 0.24f)),
                            still = still,
                            dark = dark,
                            d = density,
                            kit = kit,
                        )
                        drawTerritoryParticles(nc, s1, jx, w, 0f, yEnd1, dt, still, kit, density)
                        nc.restoreToCount(sv)
                    }

                    if (s2.intensity > 0.002f) {
                        ensureWorldParticles(s2, areaFactor = 0.36f, xMin = 0f, xMax = w, yMin = jy, yMax = h, still = still)
                        val sv = nc.save()
                        nc.clipPath(state.cellClips[2])
                        // Positioned slightly left of center and mid-height in the lower cell so it clears the FAB cleanly
                        val bottomTop = (jy + max(ly, ry)) * 0.5f
                        drawEtchedWatermark(
                            nc = nc,
                            slot = s2,
                            cx = w * 0.43f + (jx - w * 0.5f) * 0.16f,
                            cy = bottomTop + (h - bottomTop) * 0.46f,
                            radius = min(baseLogoR * 1.04f, (h - jy) * 0.22f),
                            still = still,
                            dark = dark,
                            d = density,
                            kit = kit,
                        )
                        drawTerritoryParticles(nc, s2, 0f, w, jy, h, dt, still, kit, density)
                        nc.restoreToCount(sv)
                    }

                    // 3. Soft velvety Gaussian energy veins (no harsh opaque white wire lines!)
                    drawSoftEnergyVein(nc, state.seamPaths[0], s0, s1, w, state.clock, still, dark, density, kit)
                    drawSoftEnergyVein(nc, state.seamPaths[1], s0, s2, w, state.clock + 0.7f, still, dark, density, kit)
                    drawSoftEnergyVein(nc, state.seamPaths[2], s1, s2, w, state.clock + 1.4f, still, dark, density, kit)
                    drawTripleJunctionMist(nc, jx, jy, s0, s1, s2, state.clock, still, dark, density, kit)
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
        val loss = if (dark) Color(0xFF8C1E18) else Color(0xFFBA1A1A)
        lerp(base, loss, (intensity * (if (dark) 0.04f else 0.05f)).coerceIn(0f, 0.06f))
    } else {
        val gain = if (dark) Color(0xFF0C6E48) else Color(0xFF006E2B)
        lerp(base, gain, (intensity * (if (dark) 0.035f else 0.045f)).coerceIn(0f, 0.055f))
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

    val baseJx = w * (w0 / topSum).coerceIn(0.36f, 0.64f)
    val baseJy = h * (topSum / allSum).coerceIn(0.38f, 0.64f)

    val jx = baseJx + (if (still) sin(2.04f) * 0.022f else sin(t * 0.44f) * 0.032f) * w
    val jy = baseJy + (if (still) cos(1.52f) * 0.016f else cos(t * 0.36f) * 0.024f) * h

    val topX = jx + (if (still) sin(1.3f) else sin(t * 0.31f)) * w * 0.045f
    val leftY = (jy + h * 0.11f).coerceIn(h * 0.24f, h * 0.84f) +
        (if (still) sin(0.9f) else sin(t * 0.33f + 0.8f)) * h * 0.026f
    val rightY = (jy + h * 0.11f).coerceIn(h * 0.24f, h * 0.84f) +
        (if (still) cos(1.1f) else cos(t * 0.35f + 1.9f)) * h * 0.026f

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
        tx[k] = jx + (topX - jx) * u + env * sin((if (still) 1.8f else t * 0.72f) + u * 2.8f) * w * 0.034f

        lx[k] = jx + (-pad - jx) * u
        ly[k] = jy + (leftY - jy) * u + env * cos((if (still) 1.4f else t * 0.66f) + u * 2.6f) * h * 0.024f

        rx[k] = jx + (w + pad - jx) * u
        ry[k] = jy + (rightY - jy) * u + env * sin((if (still) 2.1f else t * 0.63f) - u * 2.6f) * h * 0.024f
    }

    val c0 = state.cellClips[0]
    c0.reset()
    c0.moveTo(-pad, -pad)
    c0.lineTo(tx[n], ty[n])
    for (k in n - 1 downTo 0) c0.lineTo(tx[k], ty[k])
    for (k in 1..n) c0.lineTo(lx[k], ly[k])
    c0.close()

    val c1 = state.cellClips[1]
    c1.reset()
    c1.moveTo(w + pad, -pad)
    c1.lineTo(rx[n], ry[n])
    for (k in n - 1 downTo 0) c1.lineTo(rx[k], ry[k])
    for (k in 1..n) c1.lineTo(tx[k], ty[k])
    c1.close()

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
 * Monochrome frosted silver-grey provider emblem (`Claude`, `Codex`, `Antigravity`):
 * - Pure achromatic greyscale (no brand tint) so every emblem stands out uniformly against both
 *   emerald `Bloom` and crimson `Fire` territories without colour camouflage,
 * - Soft dark ambient shadow cushion so bright pools and Codex's `>_` cutout retain strong contrast,
 * - Sculpted frosted silver-grey gradient fill + crisp silver bevel rim so all three emblems remain
 *   clearly legible even behind translucent frosted glass cards.
 */
private fun drawEtchedWatermark(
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
    val driftX = if (still) 0f else sin(t * 0.48f + slot.seed * 1.3f) * 4.5f * d
    val driftY = if (still) 0f else cos(t * 0.39f + slot.seed * 1.7f) * 4.0f * d
    val breath = if (still) 1f else 0.97f + 0.03f * sin(t * 0.82f + slot.seed)
    val effR = radius * breath

    // Pure achromatic silver-slate greyscale (R == G == B): zero colour tint, uniform clarity
    val hiG = if (dark) 228 else 72
    val midG = if (dark) 194 else 94
    val loG = if (dark) 160 else 116
    val rimG = if (dark) 236 else 64

    // Never dim an exhausted (0 %) provider's emblem; only fade smoothly when appearing/disappearing
    val vis = (slot.intensity / 0.18f).coerceIn(0f, 1f)
    val lx = cx + driftX
    val ly = cy + driftY

    val scale = (effR * 2f) / 24f
    kit.logoMatrix.reset()
    kit.logoMatrix.postTranslate(-12f, -12f)
    kit.logoMatrix.postScale(scale, scale)
    kit.logoMatrix.postTranslate(lx, ly)
    basePath.transform(kit.logoMatrix, kit.logoDrawPath)
    kit.logoDrawPath.fillType = basePath.fillType

    // 1. Soft dark ambient cushion underneath so the grey emblem pops against bright green/orange pools
    kit.logoShadowPaint.strokeWidth = max(2f, 3.5f * d)
    kit.logoShadowPaint.color = if (dark) argb(0.28f * vis, 6, 8, 10) else argb(0.16f * vis, 255, 255, 255)
    nc.drawPath(kit.logoDrawPath, kit.logoShadowPaint)

    // 2. Soft neutral grey halo
    kit.logoGlowPaint.strokeWidth = max(2f, 5.0f * d)
    kit.logoGlowPaint.color = argb((if (dark) 0.22f else 0.16f) * vis, midG, midG, midG)
    nc.drawPath(kit.logoDrawPath, kit.logoGlowPaint)

    // 3. Frosted monochrome silver-grey gradient fill (Codex's EVEN_ODD keeps its `>_` prompt cut cleanly)
    val fillHi = (if (dark) 0.42f else 0.34f) * vis
    val fillMid = (if (dark) 0.32f else 0.26f) * vis
    val fillLo = (if (dark) 0.23f else 0.18f) * vis
    kit.logoFillPaint.shader = LinearGradient(
        lx - effR,
        ly - effR,
        lx + effR,
        ly + effR,
        intArrayOf(
            argb(fillHi, hiG, hiG, hiG),
            argb(fillMid, midG, midG, midG),
            argb(fillLo, loG, loG, loG),
        ),
        floatArrayOf(0f, 0.52f, 1f),
        Shader.TileMode.CLAMP,
    )
    nc.drawPath(kit.logoDrawPath, kit.logoFillPaint)
    kit.logoFillPaint.shader = null

    // 4. Crisp frosted grey bevel contour (outlines both outer silhouette and Codex's inner `>_` prompt)
    kit.logoRimPaint.strokeWidth = max(1.0f, 1.35f * d)
    kit.logoRimPaint.color = argb((if (dark) 0.48f else 0.40f) * vis, rimG, rimG, rimG)
    nc.drawPath(kit.logoDrawPath, kit.logoRimPaint)
}

/**
 * Velvety Gaussian-blurred energy vein between neighbouring cells [a] and [b]:
 * soft mist rather than a hard white wire border, glowing warm gold where `Bloom` meets `Fire`.
 */
private fun drawSoftEnergyVein(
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
    val pulse = if (still) 0.90f else 0.80f + 0.20f * sin(clock * 1.3f)
    val seamAlpha = min(1f, max(0.45f, seamStrength.pow(0.65f))) * pulse
    val clash = a.mood != b.mood
    val bothFire = a.mood == BackdropMood.Fire && b.mood == BackdropMood.Fire

    kit.seamOuterPaint.strokeWidth = max(28f * d, w * 0.040f)
    kit.seamOuterPaint.color = when {
        bothFire -> if (dark) argb(0.16f * seamAlpha, 250, 96, 44) else argb(0.16f * seamAlpha, 206, 48, 24)
        clash -> if (dark) argb(0.18f * seamAlpha, 255, 204, 112) else argb(0.19f * seamAlpha, 214, 128, 14)
        else -> if (dark) argb(0.10f * seamAlpha, 72, 224, 176) else argb(0.12f * seamAlpha, 0, 128, 112)
    }
    nc.drawPath(seamPath, kit.seamOuterPaint)

    kit.seamMidPaint.strokeWidth = 7.5f * d
    kit.seamMidPaint.color = when {
        bothFire -> if (dark) argb(0.22f * seamAlpha, 255, 152, 76) else argb(0.22f * seamAlpha, 218, 72, 24)
        clash -> if (dark) argb(0.26f * seamAlpha, 255, 228, 158) else argb(0.26f * seamAlpha, 218, 132, 16)
        else -> if (dark) argb(0.15f * seamAlpha, 142, 244, 212) else argb(0.16f * seamAlpha, 0, 134, 118)
    }
    nc.drawPath(seamPath, kit.seamMidPaint)

    kit.seamCorePaint.strokeWidth = 1.25f * d
    kit.seamCorePaint.color = when {
        bothFire -> if (dark) argb(0.30f * seamAlpha, 255, 214, 164) else argb(0.28f * seamAlpha, 196, 44, 18)
        clash -> if (dark) argb(0.34f * seamAlpha, 255, 244, 204) else argb(0.32f * seamAlpha, 196, 108, 8)
        else -> if (dark) argb(0.18f * seamAlpha, 196, 252, 234) else argb(0.20f * seamAlpha, 0, 112, 104)
    }
    nc.drawPath(seamPath, kit.seamCorePaint)
}

private fun drawTripleJunctionMist(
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
    val pulse = if (still) 0.9f else 0.82f + 0.18f * sin(clock * 1.4f)
    val r = 34f * d
    val a = (if (anyFire) 0.18f else 0.12f) * min(1f, strength.pow(0.6f)) * pulse
    val (cr, cg, cb) = if (anyFire) {
        if (dark) Triple(255, 218, 144) else Triple(214, 120, 16)
    } else {
        if (dark) Triple(156, 246, 216) else Triple(0, 134, 120)
    }
    kit.fillPaint.shader = RadialGradient(
        jx,
        jy,
        r,
        intArrayOf(argb(a, cr, cg, cb), argb(a * 0.32f, cr, cg, cb), argb(0f, cr, cg, cb)),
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
    rotationDeg: Float = 0f,
    colors: IntArray,
    stops: FloatArray,
) {
    if (radius <= 2f) return
    kit.fillPaint.shader = RadialGradient(0f, 0f, radius, colors, stops, Shader.TileMode.CLAMP)
    val save = nc.save()
    nc.translate(cx, cy)
    if (rotationDeg != 0f) nc.rotate(rotationDeg)
    nc.scale(scaleX, scaleY)
    nc.drawCircle(0f, 0f, radius, kit.fillPaint)
    nc.restoreToCount(save)
    kit.fillPaint.shader = null
}

/**
 * Unclipped, overlapping 5-stop viscous liquid pools for one provider's territory `[xMin..xMax] × [yMin..yMax]`:
 * every pool fades to 0 alpha in 360°, so neighbouring cells blend smoothly like glowing liquid glass
 * without dark gaps, sharp `clipPath` cliffs, or polygonal ray stripes.
 */
private fun drawViscousTerritory(
    nc: NativeCanvas,
    slot: CellSlot,
    xMin: Float,
    xMax: Float,
    yMin: Float,
    yMax: Float,
    fullW: Float,
    fullH: Float,
    still: Boolean,
    kit: HighResPaintKit,
    d: Float,
) {
    val i = slot.intensity
    if (i <= 0.001f) return
    val spanX = max(1f, xMax - xMin)
    val spanY = max(1f, yMax - yMin)
    val cx = (xMin + xMax) * 0.5f
    val cy = (yMin + yMax) * 0.5f
    val alphaScale = min(1f, i.pow(0.72f))
    val t = if (still) slot.seed * 2.1f else slot.t
    val light = !kit.dark
    val isFullScreen = spanX >= fullW * 0.95f && spanY >= fullH * 0.95f
    val baseR = when {
        isFullScreen -> min(max(fullW, fullH) * 0.78f, hypot(spanX, spanY) * 0.72f)
        slot.mood == BackdropMood.Fire -> hypot(spanX, spanY) * 0.48f
        else -> hypot(spanX, spanY) * 0.58f
    }

    if (slot.mood == BackdropMood.Bloom) {
        val sway1X = sin(t * 0.42f + slot.seed) * spanX * 0.14f
        val sway1Y = cos(t * 0.34f + slot.seed) * spanY * 0.10f
        val sway2X = cos(t * 0.36f + slot.seed * 1.7f) * spanX * 0.15f
        val sway2Y = sin(t * 0.29f + slot.seed * 1.3f) * spanY * 0.11f
        val breath = 0.93f + sin(t * 0.78f + slot.seed) * 0.07f

        // 1. Deep, wide viscous emerald-teal liquid bed spanning across the cell & melting past its border
        val bedA = ((if (light) 0.22f else 0.24f) + i * 0.24f) * breath * alphaScale
        drawViscousPool(
            nc = nc,
            kit = kit,
            cx = cx + sway1X * 0.4f,
            cy = yMin + spanY * 0.42f + sway1Y * 0.4f,
            radius = baseR * (1.06f + i * 0.18f),
            scaleX = 1.08f + 0.06f * sin(t * 0.38f + slot.seed),
            scaleY = 1.12f - 0.05f * sin(t * 0.38f + slot.seed),
            colors = if (light) {
                intArrayOf(
                    argb(bedA, 0, 148, 98),
                    argb(bedA * 0.65f, 0, 138, 108),
                    argb(bedA * 0.26f, 0, 128, 114),
                    argb(bedA * 0.06f, 0, 128, 114),
                    argb(0f, 0, 128, 114),
                )
            } else {
                intArrayOf(
                    argb(bedA, 22, 196, 130),
                    argb(bedA * 0.64f, 18, 166, 114),
                    argb(bedA * 0.26f, 12, 128, 96),
                    argb(bedA * 0.06f, 10, 104, 82),
                    argb(0f, 10, 104, 82),
                )
            },
            stops = floatArrayOf(0f, 0.28f, 0.58f, 0.84f, 1f),
        )

        // 2. Sculpted luminous mint-emerald core pool
        val coreA = ((if (light) 0.24f else 0.26f) + i * 0.28f) * alphaScale
        drawViscousPool(
            nc = nc,
            kit = kit,
            cx = xMin + spanX * 0.34f + sway1X,
            cy = yMin + spanY * 0.28f + sway1Y,
            radius = baseR * (0.68f + i * 0.16f),
            scaleX = 1.05f + 0.08f * sin(t * 0.52f),
            scaleY = 1.15f - 0.07f * sin(t * 0.52f),
            rotationDeg = 14f * sin(t * 0.24f + slot.seed),
            colors = if (light) {
                intArrayOf(
                    argb(coreA, 0, 156, 108),
                    argb(coreA * 0.52f, 0, 134, 116),
                    argb(coreA * 0.14f, 0, 128, 118),
                    argb(0f, 0, 128, 118),
                )
            } else {
                intArrayOf(
                    argb(coreA, 46, 232, 156),
                    argb(coreA * 0.50f, 24, 182, 122),
                    argb(coreA * 0.14f, 16, 142, 102),
                    argb(0f, 16, 142, 102),
                )
            },
            stops = floatArrayOf(0f, 0.38f, 0.72f, 1f),
        )

        // 3. Warm sunlight-gold counter-drifting viscous core
        val goldA = ((if (light) 0.18f else 0.15f) + i * 0.20f) * alphaScale
        drawViscousPool(
            nc = nc,
            kit = kit,
            cx = xMin + spanX * 0.70f - sway2X,
            cy = yMin + spanY * 0.36f - sway2Y,
            radius = baseR * (0.56f + i * 0.14f),
            scaleX = 1.10f - 0.07f * cos(t * 0.46f),
            scaleY = 0.94f + 0.07f * cos(t * 0.46f),
            rotationDeg = -18f + 10f * cos(t * 0.21f),
            colors = if (light) {
                intArrayOf(
                    argb(goldA, 218, 134, 12),
                    argb(goldA * 0.48f, 204, 122, 18),
                    argb(goldA * 0.12f, 204, 122, 18),
                    argb(0f, 204, 122, 18),
                )
            } else {
                intArrayOf(
                    argb(goldA, 248, 206, 94),
                    argb(goldA * 0.46f, 228, 176, 68),
                    argb(goldA * 0.12f, 214, 160, 56),
                    argb(0f, 214, 160, 56),
                )
            },
            stops = floatArrayOf(0f, 0.40f, 0.74f, 1f),
        )

        // 4. Soft Gaussian-like diagonal elliptical light plume (replaces hard striped polygon trapezoids!)
        val plumeA = ((if (light) 0.08f else 0.06f) + i * 0.07f) * (0.75f + 0.25f * sin(t * 0.7f + slot.seed)) * alphaScale
        drawViscousPool(
            nc = nc,
            kit = kit,
            cx = cx + sin(t * 0.27f + slot.seed) * spanX * 0.10f,
            cy = yMin + spanY * 0.34f,
            radius = baseR * 0.78f,
            scaleX = 0.34f,
            scaleY = 1.25f,
            rotationDeg = -22f + 6f * sin(t * 0.22f),
            colors = if (light) {
                intArrayOf(argb(plumeA, 212, 132, 16), argb(plumeA * 0.36f, 212, 132, 16), argb(0f, 212, 132, 16))
            } else {
                intArrayOf(argb(plumeA, 248, 228, 152), argb(plumeA * 0.35f, 248, 228, 152), argb(0f, 248, 228, 152))
            },
            stops = floatArrayOf(0f, 0.48f, 1f),
        )
    } else {
        val pulse = 0.94f + 0.08f * sin(t * (2.0f + i * 1.4f))

        // 1. Broad molten crimson-ember heat bed across the burning territory
        val bedA = (0.28f + i * 0.30f) * pulse * alphaScale
        drawViscousPool(
            nc = nc,
            kit = kit,
            cx = cx + sin(t * 0.65f + slot.seed) * spanX * 0.08f,
            cy = yMin + spanY * (if (isFullScreen) 0.62f else 0.50f),
            radius = baseR * (1.06f + i * 0.22f),
            scaleX = 1.08f,
            scaleY = 1.12f,
            colors = intArrayOf(
                argb(bedA, 228, 42, 28),
                argb(bedA * 0.68f, 238, 82, 24),
                argb(bedA * 0.30f, 212, 46, 26),
                argb(bedA * 0.07f, 184, 28, 24),
                argb(0f, 184, 28, 24),
            ),
            stops = floatArrayOf(0f, 0.30f, 0.60f, 0.85f, 1f),
        )

        // 2. Three flickering viscous magma tongues rising through the burning territory
        for (k in 0 until 3) {
            val frac = (k + 0.5f) / 3f
            val tx = xMin + spanX * frac + sin(t * (1.05f + k * 0.26f) + k * 1.7f + slot.seed) * spanX * 0.10f
            val ty = if (isFullScreen) yMax - spanY * 0.06f + 8f * d else yMin + spanY * 0.76f
            val flicker = 0.86f + 0.22f * sin(t * (2.8f + k * 0.55f) + k * 2.1f)
            val r = baseR * (0.46f + i * 0.26f) * flicker
            val even = k % 2 == 0
            val a0 = (if (even) 0.22f + i * 0.24f else 0.24f + i * 0.26f) * alphaScale
            drawViscousPool(
                nc = nc,
                kit = kit,
                cx = tx,
                cy = ty,
                radius = r,
                scaleX = 0.92f + 0.08f * cos(t * 1.3f + k),
                scaleY = 1.16f + 0.10f * sin(t * 1.7f + k),
                colors = if (even) {
                    intArrayOf(
                        argb(a0, 255, 196, 72),
                        argb(a0 * 0.58f, 242, 86, 26),
                        argb(a0 * 0.16f, 210, 32, 24),
                        argb(0f, 210, 32, 24),
                    )
                } else {
                    intArrayOf(
                        argb(a0, 248, 74, 32),
                        argb(a0 * 0.54f, 218, 38, 30),
                        argb(a0 * 0.14f, 190, 24, 24),
                        argb(0f, 190, 24, 24),
                    )
                },
                stops = floatArrayOf(0f, 0.38f, 0.74f, 1f),
            )
        }
    }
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

/** Draws a true tapered 4-point optical starlight diamond (sharp needle tips, never a blunt `+` cross). */
private fun drawTaperedStarGlint(
    nc: NativeCanvas,
    kit: HighResPaintKit,
    cx: Float,
    cy: Float,
    arm: Float,
    color: Int,
) {
    val waist = arm * 0.13f
    val p = kit.starPath
    p.reset()
    p.moveTo(cx, cy - arm)
    p.quadTo(cx + waist, cy - waist, cx + arm, cy)
    p.quadTo(cx + waist, cy + waist, cx, cy + arm)
    p.quadTo(cx - waist, cy + waist, cx - arm, cy)
    p.quadTo(cx - waist, cy - waist, cx, cy - arm)
    p.close()
    kit.starPaint.color = color
    nc.drawPath(p, kit.starPaint)
}

private fun drawTerritoryParticles(
    nc: NativeCanvas,
    slot: CellSlot,
    xMin: Float,
    xMax: Float,
    yMin: Float,
    yMax: Float,
    dt: Float,
    still: Boolean,
    kit: HighResPaintKit,
    d: Float,
) {
    val i = slot.intensity
    if (i <= 0.002f) return
    val spanX = max(1f, xMax - xMin)
    val spanY = max(1f, yMax - yMin)
    val alphaScale = min(1f, i.pow(0.72f))
    val t = slot.t
    val light = !kit.dark
    val move = dt * 60f * d * slot.speed

    if (slot.mood == BackdropMood.Bloom) {
        for (p in slot.particles) {
            if (!still) {
                p.x += (p.vx + sin(t * 0.9f + p.phase) * 0.24f) * move
                p.y += p.vy * move
                if (p.y < yMin - 16f * d) {
                    p.y = yMax + 12f * d
                    p.x = xMin + Random.nextFloat() * spanX
                }
                if (p.x < xMin - 12f * d) p.x = xMax + 8f * d
                if (p.x > xMax + 12f * d) p.x = xMin - 8f * d
            }
            val twinkle = 0.45f + 0.55f * sin(t * (1.8f + p.tier) + p.phase)
            val a = (p.alpha * twinkle * (0.42f + i * 0.50f) * alphaScale * (if (light) 1.2f else 0.92f)).coerceIn(0f, 1f)
            if (a <= 0.006f) continue

            val rad = p.size * 1.55f * d
            val shader = when (p.tier) {
                2 -> kit.bullSpark2
                1 -> kit.bullSpark1
                else -> kit.bullSpark0
            }
            drawParticleHalo(nc, kit, shader, p.x, p.y, rad, if (p.tier == 2) min(1f, a * 1.12f) else a)

            if (p.tier == 2 && twinkle > 0.78f) {
                val arm = p.size * 1.65f * d
                val starColor = if (light) {
                    argb(min(0.80f, a * 0.85f), 196, 112, 6)
                } else {
                    argb(min(0.85f, a * 0.85f), 255, 249, 220)
                }
                drawTaperedStarGlint(nc, kit, p.x, p.y, arm, starColor)
            }
        }
        kit.particlePaint.shader = null
    } else {
        for (p in slot.particles) {
            val prevX = p.x
            val prevY = p.y
            if (!still) {
                val gust = sin(t * (2.3f + i * 1.1f) + p.phase) * (0.50f + i * 0.85f)
                p.x += (p.vx + gust) * move
                p.y += p.vy * move
                val resetY = yMin + spanY * (0.22f - i * 0.25f)
                if (p.y < resetY) {
                    p.y = yMax + 6f * d + Random.nextFloat() * 20f * d
                    p.x = xMin + Random.nextFloat() * spanX
                }
                if (p.x < xMin - 12f * d) p.x = xMax + 8f * d
                if (p.x > xMax + 12f * d) p.x = xMin - 8f * d
            }
            val heightFade = (((p.y - yMin) + spanY * 0.12f) / (spanY * 1.05f)).coerceIn(0f, 1f)
            val flicker = 0.55f + 0.45f * sin(t * (8.0f + p.tier * 3f) + p.phase)
            val a = (p.alpha * heightFade * flicker * (0.52f + i * 0.45f) * alphaScale * (if (light) 1.15f else 0.95f)).coerceIn(0f, 1f)
            if (a <= 0.006f) continue

            val rad = p.size * (0.55f + heightFade * 0.45f) * d
            if (!still && p.tier == 2 && abs(p.y - prevY) < 36f * d) {
                kit.linePaint.strokeWidth = max(0.8f * d, rad * 0.46f)
                kit.linePaint.color = argb(a * 0.68f, 255, 186, 74)
                nc.drawLine(
                    p.x,
                    p.y,
                    prevX - (p.x - prevX) * 2.1f,
                    prevY - (p.y - prevY) * 2.4f,
                    kit.linePaint,
                )
            }
            val shader = when (p.tier) {
                2 -> kit.fireEmber2
                1 -> kit.fireEmber1
                else -> kit.fireEmber0
            }
            drawParticleHalo(nc, kit, shader, p.x, p.y, rad * 1.95f, if (p.tier == 2) min(1f, a * 1.15f) else a)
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
    val qx0 = (xMin / 28f).roundToInt()
    val qx1 = (xMax / 28f).roundToInt()
    val qy0 = (yMin / 28f).roundToInt()
    val qy1 = (yMax / 28f).roundToInt()
    val key = "${slot.tool}|${slot.mood}|${(i * 5).roundToInt()}|$qx0..$qx1|$qy0..$qy1"
    if (slot.particlesKey == key) return
    slot.particlesKey = key

    val fire = slot.mood == BackdropMood.Fire
    val count = ((if (fire) 24f + i * 62f else 16f + i * 38f) * areaFactor).roundToInt().coerceAtLeast(6)
    val spanX = max(1f, xMax - xMin)
    val spanY = max(1f, yMax - yMin)
    val rng = if (still) Random(slot.seed * 41 + slot.mood.ordinal * 13 + slot.tool.ordinal * 7) else Random.Default

    slot.particles = List(count) { idx ->
        StocksParticle(
            x = xMin + rng.nextFloat() * spanX,
            y = if (fire) yMax - rng.nextFloat() * spanY * (0.65f + i * 0.35f) else yMin + rng.nextFloat() * spanY,
            vx = (rng.nextFloat() - 0.5f) * (if (fire) 0.85f else 0.32f),
            vy = -(if (fire) 0.72f + rng.nextFloat() * (1.30f + i * 2.20f) else 0.20f + rng.nextFloat() * (0.42f + i * 0.58f)),
            size = if (fire) 1.2f + rng.nextFloat() * (2.0f + i * 1.6f) else 1.3f + rng.nextFloat() * (2.3f + i * 1.6f),
            phase = idx * 0.73f + rng.nextFloat() * 6.283f,
            alpha = 0.30f + rng.nextFloat() * (0.36f + i * 0.26f),
            tier = when {
                idx % 6 == 0 -> 2
                idx % 2 == 0 -> 1
                else -> 0
            },
        )
    }
}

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
        val redA = (0.15f + intensity * 0.26f) * k
        val e = (62f + intensity * 80f) * d * 0.5f
        drawEdgeBand(nc, kit, 0f, 0f, e, h, 0f, 0f, e, 0f, argb(redA, 218, 42, 28), argb(0f, 218, 42, 28))
        drawEdgeBand(nc, kit, w - e, 0f, w, h, w - e, 0f, w, 0f, argb(0f, 218, 42, 28), argb(redA, 218, 42, 28))
        drawEdgeBand(nc, kit, 0f, 0f, w, e, 0f, 0f, 0f, e, argb(redA, 218, 42, 28), argb(0f, 218, 42, 28))

        val b = (106f + intensity * 116f) * d * 0.6f
        val orangeA = (0.13f + intensity * 0.22f) * k
        drawEdgeBand(nc, kit, 0f, h - b, w, h, 0f, h - b, 0f, h, argb(0f, 246, 114, 32), argb(orangeA, 246, 114, 32))
    } else {
        val pulse = if (clock == null) 1f else 0.75f + 0.25f * (0.5f + 0.5f * sin(clock * 2f * PI.toFloat() / 10.4f))
        val k = edgeScale * pulse
        val emA = (0.08f + intensity * 0.14f) * k
        val e = (52f + intensity * 70f) * d * 0.5f
        drawEdgeBand(nc, kit, 0f, 0f, e, h, 0f, 0f, e, 0f, argb(emA, 28, 198, 132), argb(0f, 28, 198, 132))
        drawEdgeBand(nc, kit, w - e, 0f, w, h, w - e, 0f, w, 0f, argb(0f, 28, 198, 132), argb(emA, 28, 198, 132))
        drawEdgeBand(nc, kit, 0f, 0f, w, e, 0f, 0f, 0f, e, argb(emA, 28, 198, 132), argb(0f, 28, 198, 132))

        val topGoldH = (84f + intensity * 82f) * d * 0.55f
        val goldA = (0.06f + intensity * 0.13f) * k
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
