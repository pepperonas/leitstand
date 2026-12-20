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
 * Stocks-style atmospheric regime:
 * - [Bloom]: comfortable reserve (> 20 % free) — buoyant, viscous light masses in the agent's colour + golden sparks.
 * - [Fire]: scarce or exhausted (<= 20 % free) — churning magma tongues from below + rising embers + red edge pulse.
 */
enum class BackdropMood { Bloom, Fire }

/**
 * Target atmospheric parameters of one agent's viscous domain:
 * [intensity] (0..1), [speed] (> 0, viscous idle drift up to brisk churn under load), and [weight] (territory share).
 */
data class ZoneMood(
    val mood: BackdropMood,
    val intensity: Float,
    val speed: Float,
    val weight: Float = 1f,
)

object UsageBackdrop {
    /** A limit growing by 20 percentage points per hour (or faster) drives maximum flow speed. */
    const val FULL_PACE_PER_HOUR = 0.20f

    /** At or below 20 % remaining reserve, an agent's domain transitions from Bloom into Fire. */
    const val SCARCE = 0.20f

    private const val PACE_WINDOW_MS = 3_600_000L
    private const val PACE_MIN_SPAN_MS = 10 * 60_000L

    /** Aggregates readings across all hosts: one domain per tool, picking the newest measurement. */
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
        // When a provider exposes separate model pools (e.g. Antigravity: Gemini vs Claude/GPT),
        // the pool with the best remaining headroom determines whether the tool as a whole can work.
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
        val speed = 0.55f + 1.25f * b.pace.coerceIn(0f, 1f)
        return if (b.free <= SCARCE) {
            val u = ((SCARCE - b.free) / SCARCE).coerceIn(0f, 1f)
            val intensity = 0.36f + 0.64f * hermite(u)
            ZoneMood(
                mood = BackdropMood.Fire,
                intensity = intensity,
                speed = speed,
                weight = 0.90f + 0.36f * intensity,
            )
        } else {
            val u = ((b.free - SCARCE) / (1f - SCARCE)).coerceIn(0f, 1f)
            val staleScale = if (b.fresh) 1f else 0.80f
            val intensity = (0.34f + 0.66f * hermite(u)) * staleScale
            ZoneMood(
                mood = BackdropMood.Bloom,
                intensity = intensity,
                speed = speed,
                weight = 0.82f + 0.38f * intensity,
            )
        }
    }

    /**
     * Stocks-style mood-reactive hairline border for frosted glass cards (`app.css` `.s-card`).
     * Returns `null` when no readings are active so plain Material 3 cards remain untouched.
     */
    fun cardBorder(blobs: List<BackdropBlob>, dark: Boolean): BorderStroke? {
        if (blobs.isEmpty()) return null
        val moods = blobs.map { it.tool to mood(it) }
        val fire = moods.filter { it.second.mood == BackdropMood.Fire }.maxByOrNull { it.second.intensity }
        if (fire != null) {
            val alpha = (0.16f + fire.second.intensity * 0.22f) * (if (dark) 1f else 0.85f)
            return BorderStroke(1.dp, Color(0xFFEC5630).a(alpha))
        }
        val bloom = moods.maxByOrNull { it.second.intensity } ?: return null
        val tone = toolTone(bloom.first, dark)
        val alpha = (0.15f + bloom.second.intensity * 0.19f) * (if (dark) 1f else 0.82f)
        return BorderStroke(1.dp, tone.a(alpha))
    }

    private fun hermite(x: Float): Float {
        val u = x.coerceIn(0f, 1f)
        return u * u * (3f - 2f * u)
    }
}

private const val MAX_DOMAINS = 3
private const val SEAM_STEPS = 32

private val GOLD_DARK = Color(0xFFF6CC60)
private val GOLD_LIGHT = Color(0xFFD28210)
private val FIRE_CRIMSON = Color(0xFFDC2C20)
private val FIRE_ORANGE = Color(0xFFF2661C)
private val FIRE_AMBER = Color(0xFFEB922C)
private val FIRE_GOLD = Color(0xFFFFC648)
private val FIRE_CROWN = Color(0xFFC31C22)

private fun Color.a(alpha: Float): Color = copy(alpha = alpha.coerceIn(0f, 1f))

private fun toolTone(tool: Tool, dark: Boolean): Color =
    toolStyle(tool).let { if (dark) it.dark else it.light }

/**
 * Pre-allocated unit radial brushes (centred at [Offset.Zero] with `radius = 1f`), built once per
 * dark/light theme. Drawing with [withTransform] scales and translates these in hardware without
 * allocating a single `RadialGradient` or `Shader` during animation frames.
 */
private class StocksPalette(val dark: Boolean) {
    val gold: Color = if (dark) GOLD_DARK else GOLD_LIGHT

    private val toolBrushes = Tool.entries.associateWith { tool ->
        val c = toolTone(tool, dark)
        ToolBrushes(
            tone = c,
            canopy = unitRadial(0f to c.a(0.95f), 0.48f to c.a(0.42f), 0.80f to c.a(0.11f), 1f to Color.Transparent),
            body = unitRadial(0f to c.a(1f), 0.44f to c.a(0.48f), 0.76f to c.a(0.14f), 1f to Color.Transparent),
            spark0 = unitRadial(0f to c.a(1f), 0.55f to c.a(0.35f), 1f to Color.Transparent),
        )
    }

    val goldLobe: Brush = unitRadial(
        0f to gold.a(0.95f),
        0.52f to gold.a(0.38f),
        0.82f to gold.a(0.10f),
        1f to Color.Transparent,
    )

    val bloomSpark1: Brush = unitRadial(
        0f to (if (dark) Color(0xFFF8D470) else gold).a(1f),
        0.55f to gold.a(0.36f),
        1f to Color.Transparent,
    )

    val bloomSpark2: Brush = if (dark) {
        unitRadial(0f to Color(0xFFFFF4C2), 0.36f to gold.a(0.58f), 1f to Color.Transparent)
    } else {
        unitRadial(0f to Color(0xFFC67206), 0.40f to Color(0xFFDA8C12).a(0.58f), 1f to Color.Transparent)
    }

    val fireBed: Brush = unitRadial(
        0f to FIRE_CRIMSON.a(0.96f),
        0.34f to FIRE_ORANGE.a(0.64f),
        0.66f to FIRE_AMBER.a(0.24f),
        1f to Color.Transparent,
    )

    val fireTongueEven: Brush = unitRadial(
        0f to FIRE_GOLD.a(0.95f),
        0.40f to Color(0xFFF2561A).a(0.62f),
        0.76f to Color(0xFFD22018).a(0.18f),
        1f to Color.Transparent,
    )

    val fireTongueOdd: Brush = unitRadial(
        0f to Color(0xFFF84820).a(0.95f),
        0.46f to Color(0xFFDA261E).a(0.54f),
        0.78f to Color(0xFFBE1818).a(0.15f),
        1f to Color.Transparent,
    )

    val firePlume: Brush = unitRadial(
        0f to FIRE_ORANGE.a(0.85f),
        0.50f to FIRE_CRIMSON.a(0.38f),
        1f to Color.Transparent,
    )

    val fireCrown: Brush = unitRadial(
        0f to FIRE_CROWN.a(0.90f),
        0.55f to FIRE_CROWN.a(0.30f),
        1f to Color.Transparent,
    )

    val ember0: Brush = unitRadial(
        0f to (if (dark) Color(0xFFF54C24) else Color(0xFFC4241C)),
        1f to Color.Transparent,
    )

    val ember1: Brush = if (dark) {
        unitRadial(0f to Color(0xFFFFC044), 0.45f to Color(0xFFF45C1C).a(0.52f), 1f to Color.Transparent)
    } else {
        unitRadial(0f to Color(0xFFC4241C), 0.50f to Color(0xFFD84A1B).a(0.45f), 1f to Color.Transparent)
    }

    val ember2: Brush = if (dark) {
        unitRadial(0f to Color(0xFFFFF6CE), 0.35f to Color(0xFFFFA630).a(0.72f), 1f to Color.Transparent)
    } else {
        unitRadial(0f to Color(0xFFD03412), 0.35f to Color(0xFFE26214).a(0.76f), 1f to Color.Transparent)
    }

    fun tool(t: Tool): ToolBrushes = toolBrushes.getValue(t)

    private fun unitRadial(vararg stops: Pair<Float, Color>): Brush =
        Brush.radialGradient(colorStops = stops, center = Offset.Zero, radius = 1f)
}

private class ToolBrushes(
    val tone: Color,
    val canopy: Brush,
    val body: Brush,
    val spark0: Brush,
)

private class Particle(
    var x: Float,
    var y: Float,
    val vx: Float,
    val vy: Float,
    val size: Float,
    val phase: Float,
    val alpha: Float,
    val tier: Int,
)

private class ViscousDomain(val tool: Tool, var target: ZoneMood) {
    var mood: BackdropMood = target.mood
    var intensity: Float = 0f
    var weight: Float = target.weight
    /** Domain-local viscous phase clock: advances faster when the agent's burn pace is high. */
    var phaseClock: Float = tool.ordinal * 6.7f + 1.4f
    var particles: List<Particle> = emptyList()
    var particlesKey: String? = null
}

private class StocksBackdropState {
    val domains = LinkedHashMap<Tool, ViscousDomain>()
    var clock by mutableFloatStateOf(0f)
    var version by mutableIntStateOf(0)
    var simulatedAt: Float = 0f
    val seamPath = Path()
    val rayPath = Path()
}

/**
 * Stocks-style living usage backdrop (`MarketBackdrop` reimagined for coding-agent quotas):
 * - Each active agent owns a viscous, breathing fluid domain whose fullness and buoyancy reflect its
 *   remaining reserve ([BackdropBlob.free]) and whose viscosity/flow speed reflects its live burn rate
 *   ([BackdropBlob.pace]).
 * - Adjacent domains melt smoothly into one another across multi-harmonic undulating S-waves accented by
 *   stocks' three-layer luminous seam meniscus — zero hard polygon clip cuts.
 * - Comfortable reserves (> 20 %) bloom in the agent's signature colour with golden volumetric rays and
 *   rising twinkling sparks; scarce reserves (<= 20 %) churn with molten magma tongues from below,
 *   gust-blown ember trails, and stocks' pulsing crimson/orange screen-edge vignette.
 */
fun Modifier.usageBackdrop(
    blobs: List<BackdropBlob>,
    base: Color,
    dark: Boolean,
    animate: Boolean,
): Modifier = composed {
    val state = remember { StocksBackdropState() }
    val palette = remember(dark) { StocksPalette(dark) }
    val owner = LocalLifecycleOwner.current
    val targets = blobs.take(MAX_DOMAINS).associate { it.tool to UsageBackdrop.mood(it) }

    if (!animate || state.domains.isEmpty()) {
        if (settleImmediately(state, targets)) state.version++
    }

    LaunchedEffect(owner, animate, targets) {
        if (!animate || (targets.isEmpty() && state.domains.isEmpty())) return@LaunchedEffect
        owner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            var lastNanos = withFrameNanos { it }
            while (targets.isNotEmpty() || state.domains.isNotEmpty()) {
                delay(16)
                withFrameNanos { nowNanos ->
                    val dt = ((nowNanos - lastNanos) / 1e9f).coerceIn(0f, 0.05f)
                    lastNanos = nowNanos
                    advanceDomains(state, targets, dt)
                    state.clock += dt
                }
            }
        }
    }

    val density = LocalContext.current.resources.displayMetrics.density

    clipToBounds().drawBehind {
        state.clock; state.version // snapshot reads trigger draw-phase invalidation without recomposition
        val active = state.domains.values.filter { it.intensity > 0.002f }
        if (active.isEmpty()) {
            drawRect(base)
            return@drawBehind
        }

        val dt = if (animate) (state.clock - state.simulatedAt).coerceIn(0f, 0.05f) else 0f
        state.simulatedAt = state.clock
        val still = !animate

        // 1. Stocks ambient surface base (`html[data-mood] body` subtle mood mix)
        drawRect(ambientBaseColor(base, active, palette, dark))

        // 2. Compute organic horizontal domain corridors weighted by usage strength
        val corridors = computeCorridors(active, size.width, state.clock, still)

        // 3. Draw seamless viscous plasma masses & volumetric rays for every domain
        active.forEachIndexed { idx, domain ->
            val (x0, x1) = corridors[idx]
            ensureParticles(domain, active.size, x0, x1, size, still)
            if (domain.mood == BackdropMood.Bloom) {
                drawBloomMasses(domain, x0, x1, palette, state.rayPath, dark)
            } else {
                drawFireMasses(domain, x0, x1, palette, density)
            }
        }

        // 4. Stocks' multi-layered undulating energy seam meniscus between adjacent domains
        if (active.size > 1) {
            for (k in 1 until active.size) {
                val left = active[k - 1]
                val right = active[k]
                val seamAnchorX = corridors[k].first
                drawViscousSeam(
                    seamIndex = k,
                    domainCount = active.size,
                    anchorX = seamAnchorX,
                    left = left,
                    right = right,
                    clock = state.clock,
                    still = still,
                    palette = palette,
                    path = state.seamPath,
                    d = density,
                )
            }
        }

        // 5. Rising twinkling sparks (Bloom) & gust-blown embers with glowing trails (Fire)
        active.forEachIndexed { idx, domain ->
            val (x0, x1) = corridors[idx]
            if (domain.mood == BackdropMood.Bloom) {
                drawBloomSparks(domain, x0, x1, dt, still, palette, dark, density)
            } else {
                drawFireEmbers(domain, x0, x1, dt, still, palette, dark, density)
            }
        }
    }.drawWithContent {
        drawContent()
        val active = state.domains.values.filter { it.intensity > 0.002f }
        if (active.isNotEmpty()) {
            val clock = if (animate) state.clock else null
            val maxFire = active.filter { it.mood == BackdropMood.Fire }.maxOfOrNull { it.intensity } ?: 0f
            if (maxFire > 0.002f) {
                drawStocksFireEdge(maxFire, clock, density)
            } else {
                val dominant = active.maxBy { it.intensity }
                drawStocksBloomEdge(dominant, palette, clock, density)
            }
        }
    }
}

private fun settleImmediately(state: StocksBackdropState, targets: Map<Tool, ZoneMood>): Boolean {
    val before = state.domains.values.map { listOf(it.tool, it.mood, it.intensity, it.weight) }
    state.domains.keys.retainAll(targets.keys)
    for ((tool, m) in targets) {
        val d = state.domains.getOrPut(tool) { ViscousDomain(tool, m) }
        d.target = m
        d.mood = m.mood
        d.intensity = m.intensity
        d.weight = m.weight
    }
    val after = state.domains.values.map { listOf(it.tool, it.mood, it.intensity, it.weight) }
    return before != after
}

private fun advanceDomains(state: StocksBackdropState, targets: Map<Tool, ZoneMood>, dt: Float) {
    for ((tool, m) in targets) {
        state.domains.getOrPut(tool) { ViscousDomain(tool, m) }.target = m
    }
    val ease = min(1f, dt * 1.35f)
    val finished = mutableListOf<Tool>()
    for (d in state.domains.values) {
        val target = targets[d.tool]
        val desiredIntensity = when {
            target == null -> 0f
            target.mood != d.mood -> 0f // smoothly extinguish before igniting the opposite mood
            else -> target.intensity
        }
        d.intensity += (desiredIntensity - d.intensity) * ease
        if (target != null) {
            d.weight += (target.weight - d.weight) * min(1f, dt * 0.9f)
            if (target.mood != d.mood && d.intensity < 0.025f) {
                d.mood = target.mood
            }
        } else if (d.intensity < 0.01f) {
            finished += d.tool
        }
        d.phaseClock += dt * (target ?: d.target).speed
    }
    finished.forEach { state.domains.remove(it) }
}

/** Subtle stocks-style surface tinting (`html[data-mood] body` in `app.css`). */
private fun ambientBaseColor(
    base: Color,
    active: List<ViscousDomain>,
    palette: StocksPalette,
    dark: Boolean,
): Color {
    val dominantFire = active.filter { it.mood == BackdropMood.Fire }.maxOfOrNull { it.intensity } ?: 0f
    if (dominantFire > 0f) {
        val fireTint = if (dark) Color(0xFF8C1D18) else Color(0xFFE89084)
        return lerp(base, fireTint, (dominantFire * (if (dark) 0.13f else 0.09f)).coerceIn(0f, 0.16f))
    }
    val dominantBloom = active.maxBy { it.intensity }
    val tone = palette.tool(dominantBloom.tool).tone
    return lerp(base, tone, (dominantBloom.intensity * (if (dark) 0.08f else 0.06f)).coerceIn(0f, 0.11f))
}

/** Divides `[0, width]` into slowly breathing corridors proportional to each domain's [ViscousDomain.weight]. */
private fun computeCorridors(
    active: List<ViscousDomain>,
    width: Float,
    clock: Float,
    still: Boolean,
): List<Pair<Float, Float>> {
    if (active.size == 1) return listOf(0f to width)
    val rawWeights = FloatArray(active.size) { idx ->
        val d = active[idx]
        val breath = if (still) 1f else 1f + 0.08f * sin(clock * 0.34f + idx * 2.1f)
        max(0.25f, d.weight * breath)
    }
    val total = rawWeights.sum().coerceAtLeast(0.001f)
    val out = ArrayList<Pair<Float, Float>>(active.size)
    var cursor = 0f
    for (idx in active.indices) {
        val next = if (idx == active.lastIndex) width else cursor + width * (rawWeights[idx] / total)
        out.add(cursor to next)
        cursor = next
    }
    return out
}

/**
 * Multi-harmonic viscous S-wave boundary x(y, t) between adjacent agent domains (`stocks`' `seamX`,
 * enriched with a slow tertiary swell for honey-like viscosity).
 */
private fun viscousSeamX(
    seamIndex: Int,
    domainCount: Int,
    anchorX: Float,
    y: Float,
    w: Float,
    h: Float,
    t: Float,
    still: Boolean,
): Float {
    val ny = y / max(1f, h)
    val amp = if (domainCount > 2) 0.82f else 1f
    if (still) {
        return anchorX +
            (sin(ny * PI.toFloat() * 1.85f + seamIndex * 1.35f) * w * 0.058f +
                cos(ny * PI.toFloat() * 3.1f - seamIndex * 0.8f) * w * 0.022f) * amp
    }
    val primary = sin(ny * 3.8f + t * 0.72f + seamIndex * 1.4f) * w * 0.058f
    val secondary = cos(ny * 7.6f - t * 0.48f + seamIndex * 0.9f) * w * 0.024f
    val viscousSwell = sin(ny * 1.9f - t * 0.26f + seamIndex * 2.3f) * w * 0.032f
    return (anchorX + (primary + secondary + viscousSwell) * amp).coerceIn(w * 0.05f, w * 0.95f)
}

/** Draws an elliptical radial lobe using a pre-cached unit [Brush] — zero allocations per frame. */
private fun DrawScope.drawViscousLobe(
    brush: Brush,
    cx: Float,
    cy: Float,
    rx: Float,
    ry: Float,
    alpha: Float,
    rotationDeg: Float = 0f,
) {
    val a = alpha.coerceIn(0f, 1f)
    if (a <= 0.003f || rx <= 1f || ry <= 1f) return
    withTransform({
        translate(cx, cy)
        if (rotationDeg != 0f) rotate(rotationDeg, Offset.Zero)
        scale(rx, ry, Offset.Zero)
    }) {
        drawCircle(brush = brush, radius = 1f, center = Offset.Zero, alpha = a)
    }
}

private fun DrawScope.drawBloomMasses(
    z: ViscousDomain,
    x0: Float,
    x1: Float,
    palette: StocksPalette,
    rayPath: Path,
    dark: Boolean,
) {
    val (w, h) = size
    val span = max(1f, x1 - x0)
    val cx = (x0 + x1) * 0.5f
    val i = z.intensity
    val alphaScale = i.pow(0.72f)
    val t = z.phaseClock
    val tb = palette.tool(z.tool)

    val sway1 = sin(t * 0.42f) * span * 0.14f
    val sway2 = cos(t * 0.33f) * span * 0.12f
    val breath = 0.92f + sin(t * 0.88f) * 0.08f
    val stretch = 1f + 0.13f * sin(t * 0.54f + 0.7f)
    val reach = max(span * 1.15f, h * 0.72f)
    val lightBoost = if (dark) 1f else 1.18f

    // 1. Seamless upper aurora canopy (replaces hard-clipped vertical rect so neighbours blend like liquid)
    drawViscousLobe(
        brush = tb.canopy,
        cx = cx + sway1 * 0.45f,
        cy = -h * 0.04f,
        rx = max(span * 0.96f, w * 0.44f),
        ry = h * (0.58f + i * 0.26f) * breath,
        alpha = (0.24f + i * 0.26f) * alphaScale * lightBoost,
    )

    // 2. Primary viscous body mass (`g1` in stocks, elliptically stretching & orbiting)
    drawViscousLobe(
        brush = tb.body,
        cx = x0 + span * 0.30f + sway1,
        cy = h * (0.16f + 0.06f * cos(t * 0.36f)),
        rx = reach * (0.50f + i * 0.18f) * stretch,
        ry = reach * (0.44f + i * 0.16f) / stretch,
        alpha = (0.24f + i * 0.28f) * alphaScale * lightBoost,
        rotationDeg = sin(t * 0.24f) * 18f,
    )

    // 3. Golden companion lobe (`g2` in stocks — warm gold aura melting into the tool colour)
    drawViscousLobe(
        brush = palette.goldLobe,
        cx = x0 + span * 0.74f - sway2,
        cy = h * (0.22f + 0.07f * sin(t * 0.29f)),
        rx = reach * (0.42f + i * 0.15f) / stretch,
        ry = reach * (0.38f + i * 0.14f) * stretch,
        alpha = (0.18f + i * 0.23f) * alphaScale * lightBoost,
        rotationDeg = cos(t * 0.21f) * -15f,
    )

    // 4. Deep viscous buoyant mass behind the cards (floats higher & fuller when more reserve is free)
    val deepStretch = 1f + 0.15f * cos(t * 0.41f)
    drawViscousLobe(
        brush = tb.body,
        cx = cx - sway1 * 0.7f + cos(t * 0.27f) * span * 0.10f,
        cy = h * (0.64f - i * 0.16f + 0.06f * sin(t * 0.32f)),
        rx = max(span * 0.82f, w * 0.34f) * deepStretch,
        ry = h * (0.30f + i * 0.16f) / deepStretch,
        alpha = (0.14f + i * 0.20f) * alphaScale * lightBoost,
        rotationDeg = sin(t * 0.19f + 1.1f) * 22f,
    )

    // 5. Two slow volumetric golden light rays from above (`MarketBackdrop.tsx` lines 207-226)
    for (r in 0 until 2) {
        val rx = x0 + span * (0.27f + r * 0.44f) + sin(t * (0.28f + r * 0.09f) + r) * span * 0.06f
        val rw = span * (0.13f + i * 0.05f)
        val driftX = span * 0.12f
        rayPath.reset()
        rayPath.moveTo(rx - rw * 0.5f, 0f)
        rayPath.lineTo(rx + rw * 0.5f, 0f)
        rayPath.lineTo(rx + rw * 0.85f + driftX, h * 0.82f)
        rayPath.lineTo(rx - rw * 0.20f + driftX, h * 0.82f)
        rayPath.close()
        val rayPulse = 0.70f + 0.30f * sin(t * 0.8f + r * 2f)
        val rayAlpha = (0.038f + i * 0.062f) * rayPulse * alphaScale * (if (dark) 1f else 1.45f)
        drawPath(
            path = rayPath,
            brush = Brush.linearGradient(
                colors = listOf(palette.gold.a(rayAlpha), Color.Transparent),
                start = Offset(rx, 0f),
                end = Offset(rx + driftX, h * 0.80f),
            ),
        )
    }
}

private fun DrawScope.drawFireMasses(
    z: ViscousDomain,
    x0: Float,
    x1: Float,
    palette: StocksPalette,
    d: Float,
) {
    val (w, h) = size
    val span = max(1f, x1 - x0)
    val cx = (x0 + x1) * 0.5f
    val i = z.intensity
    val alphaScale = i.pow(0.72f)
    val t = z.phaseClock
    val pulse = 1f + sin(t * (2.0f + i * 1.5f)) * 0.09f

    // 1. Molten magma bed rising from the bottom (elliptical dome blends seamlessly across neighbours)
    drawViscousLobe(
        brush = palette.fireBed,
        cx = cx + sin(t * 0.65f) * span * 0.07f,
        cy = h * 1.03f,
        rx = max(span * 1.05f, w * 0.48f),
        ry = h * (0.50f + i * 0.38f) * pulse,
        alpha = (0.34f + i * 0.38f) * alphaScale,
    )

    // 2. Viscous churning magma plume mid-screen
    val stretch = 1f + 0.14f * sin(t * 1.15f)
    drawViscousLobe(
        brush = palette.firePlume,
        cx = cx + cos(t * 0.82f) * span * 0.14f,
        cy = h * (0.76f - i * 0.16f + 0.04f * sin(t * 1.3f)),
        rx = max(span * 0.72f, w * 0.30f) * stretch,
        ry = h * (0.26f + i * 0.16f) / stretch,
        alpha = (0.18f + i * 0.24f) * alphaScale,
        rotationDeg = sin(t * 0.45f) * 16f,
    )

    // 3. Upper crimson heat reflection when fire is intense (`MarketBackdrop.tsx` lines 297-304)
    if (i > 0.30f) {
        val topShare = (i - 0.30f) / 0.70f
        val topPulse = 0.85f + 0.15f * sin(t * 2.4f)
        drawViscousLobe(
            brush = palette.fireCrown,
            cx = cx,
            cy = -h * 0.04f,
            rx = max(span * 0.92f, w * 0.42f),
            ry = h * 0.36f,
            alpha = (0.12f + topShare * 0.22f) * topPulse * alphaScale,
        )
    }

    // 4. Alternating molten-gold and deep-ember flickering flame tongues (`MarketBackdrop.tsx` lines 306-324)
    val tongues = if (span > w * 0.65f) 5 else 3
    val reach = max(span, h)
    for (k in 0 until tongues) {
        val frac = (k + 0.5f) / tongues
        val tx = x0 + span * frac + sin(t * (1.1f + k * 0.27f) + k * 1.7f) * span * 0.10f
        val flicker = 0.85f + 0.24f * sin(t * (3.1f + k * 0.6f) + k * 2.1f)
        val rad = reach * (0.23f + i * 0.21f) * flicker
        drawViscousLobe(
            brush = if (k % 2 == 0) palette.fireTongueEven else palette.fireTongueOdd,
            cx = tx,
            cy = h + 16f * d,
            rx = rad * 0.88f,
            ry = rad * 1.08f,
            alpha = (0.24f + i * 0.26f) * alphaScale,
        )
    }
}

/**
 * Stocks' three-layered organic energy seam (`MarketBackdrop.tsx` lines 668-715):
 * outer soft transition mist + middle shimmering ribbon + delicate luminous core filament.
 */
private fun DrawScope.drawViscousSeam(
    seamIndex: Int,
    domainCount: Int,
    anchorX: Float,
    left: ViscousDomain,
    right: ViscousDomain,
    clock: Float,
    still: Boolean,
    palette: StocksPalette,
    path: Path,
    d: Float,
) {
    val (w, h) = size
    val padY = 36f * d
    val totalH = h + padY * 2f
    path.reset()
    for (s in 0..SEAM_STEPS) {
        val y = -padY + s * totalH / SEAM_STEPS
        val x = viscousSeamX(seamIndex, domainCount, anchorX, y, w, h, clock, still)
        if (s == 0) path.moveTo(x, y) else path.lineTo(x, y)
    }

    val strength = max(left.intensity, right.intensity)
    val pulse = if (still) 0.88f else 0.76f + 0.24f * sin(clock * 1.4f + seamIndex)
    val seamAlpha = strength.pow(0.62f).coerceIn(0.35f, 1f) * pulse
    val clash = left.mood != right.mood
    val bothFire = left.mood == BackdropMood.Fire && right.mood == BackdropMood.Fire

    val mistColor: Color
    val ribbonColor: Color
    val coreColor: Color
    when {
        clash -> {
            mistColor = if (palette.dark) Color(0xFFFFE094).a(0.075f * seamAlpha) else Color(0xFFD6800E).a(0.09f * seamAlpha)
            ribbonColor = if (palette.dark) Color(0xFFFFEEBA).a(0.105f * seamAlpha) else Color(0xFFDA8410).a(0.12f * seamAlpha)
            coreColor = if (palette.dark) Color(0xFFFFFAE6).a(0.18f * seamAlpha) else Color(0xFFC46C08).a(0.22f * seamAlpha)
        }
        bothFire -> {
            mistColor = FIRE_ORANGE.a(0.075f * seamAlpha)
            ribbonColor = FIRE_GOLD.a(0.095f * seamAlpha)
            coreColor = Color(0xFFFFE6B0).a(0.16f * seamAlpha)
        }
        else -> {
            val blended = lerp(palette.tool(left.tool).tone, palette.tool(right.tool).tone, 0.5f)
            val pearl = lerp(blended, Color.White, if (palette.dark) 0.55f else 0.22f)
            mistColor = blended.a(0.07f * seamAlpha)
            ribbonColor = pearl.a(0.09f * seamAlpha)
            coreColor = pearl.a(0.16f * seamAlpha)
        }
    }

    drawPath(path, mistColor, style = Stroke(width = max(48f * d, w * 0.08f), cap = StrokeCap.Round, join = StrokeJoin.Round))
    drawPath(path, ribbonColor, style = Stroke(width = 16f * d, cap = StrokeCap.Round, join = StrokeJoin.Round))
    drawPath(path, coreColor, style = Stroke(width = 2.0f * d, cap = StrokeCap.Round, join = StrokeJoin.Round))
}

private fun ensureParticles(
    z: ViscousDomain,
    domainCount: Int,
    x0: Float,
    x1: Float,
    size: Size,
    still: Boolean,
) {
    val m = z.target
    val key = "${z.mood}|${(m.intensity * 10).roundToInt()}|$domainCount|${size.width.roundToInt()}x${size.height.roundToInt()}"
    if (z.particlesKey == key) return
    z.particlesKey = key

    val i = if (z.mood == m.mood) m.intensity else z.intensity
    val fire = z.mood == BackdropMood.Fire
    val factor = min(1f, 1.15f / domainCount)
    val count = ((if (fire) 34 + i * 96 else 24 + i * 64) * factor).roundToInt().coerceAtLeast(8)
    val span = max(1f, x1 - x0)
    val h = size.height
    val rng = if (still) Random(z.tool.ordinal * 37 + z.mood.ordinal * 7) else Random.Default

    z.particles = List(count) { idx ->
        Particle(
            x = x0 + rng.nextFloat() * span,
            y = if (fire) h - rng.nextFloat() * h * (0.65f + i * 0.35f) else rng.nextFloat() * h,
            vx = (rng.nextFloat() - 0.5f) * (if (fire) 0.90f else 0.34f),
            vy = -(if (fire) 0.75f + rng.nextFloat() * (1.4f + i * 2.4f) else 0.22f + rng.nextFloat() * (0.45f + i * 0.65f)),
            size = if (fire) 1.4f + rng.nextFloat() * (2.5f + i * 2.1f) else 1.8f + rng.nextFloat() * (3.2f + i * 2.3f),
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

private fun DrawScope.drawBloomSparks(
    z: ViscousDomain,
    x0: Float,
    x1: Float,
    dt: Float,
    still: Boolean,
    palette: StocksPalette,
    dark: Boolean,
    d: Float,
) {
    val h = size.height
    val span = max(1f, x1 - x0)
    val i = z.intensity
    val alphaScale = i.pow(0.72f)
    val t = z.phaseClock
    val move = dt * 60f * d * z.target.speed
    val spark0 = palette.tool(z.tool).spark0
    val glintColor = if (dark) Color(0xFFFFF8D6) else Color(0xFFC47006)

    for (p in z.particles) {
        if (!still) {
            p.x += (p.vx + sin(t * 0.9f + p.phase) * 0.28f) * move
            p.y += p.vy * move
            if (p.y < -20f * d) {
                p.y = h + 14f * d
                p.x = x0 + Random.nextFloat() * span
            }
            if (p.x < x0 - 18f * d) p.x = x1 + 10f * d
            if (p.x > x1 + 18f * d) p.x = x0 - 10f * d
        }
        val twinkle = 0.45f + 0.55f * sin(t * (1.8f + p.tier) + p.phase)
        val a = (p.alpha * twinkle * (0.45f + i * 0.55f) * alphaScale * (if (dark) 1f else 1.25f)).coerceIn(0f, 1f)
        if (a <= 0.006f) continue

        val rad = p.size * 3.4f * d
        val brush = when (p.tier) {
            2 -> palette.bloomSpark2
            1 -> palette.bloomSpark1
            else -> spark0
        }
        drawViscousLobe(brush, p.x, p.y, rad, rad, if (p.tier == 2) min(1f, a * 1.12f) else a)

        if (p.tier == 2 && twinkle > 0.72f) {
            val sp = p.size * 2.8f * d
            val lineColor = glintColor.a(a * 0.88f)
            drawLine(lineColor, Offset(p.x - sp, p.y), Offset(p.x + sp, p.y), strokeWidth = d)
            drawLine(lineColor, Offset(p.x, p.y - sp), Offset(p.x, p.y + sp), strokeWidth = d)
        }
    }
}

private fun DrawScope.drawFireEmbers(
    z: ViscousDomain,
    x0: Float,
    x1: Float,
    dt: Float,
    still: Boolean,
    palette: StocksPalette,
    dark: Boolean,
    d: Float,
) {
    val h = size.height
    val span = max(1f, x1 - x0)
    val i = z.intensity
    val alphaScale = i.pow(0.72f)
    val t = z.phaseClock
    val move = dt * 60f * d * z.target.speed

    for (p in z.particles) {
        val prevX = p.x
        val prevY = p.y
        if (!still) {
            val gust = sin(t * (2.4f + i * 1.2f) + p.phase) * (0.55f + i * 0.95f)
            p.x += (p.vx + gust) * move
            p.y += p.vy * move
            val resetY = h * (0.28f - i * 0.32f)
            if (p.y < resetY) {
                p.y = h + 8f * d + Random.nextFloat() * 28f * d
                p.x = x0 + Random.nextFloat() * span
            }
            if (p.x < x0 - 18f * d) p.x = x1 + 10f * d
            if (p.x > x1 + 18f * d) p.x = x0 - 10f * d
        }
        val heightFade = ((p.y + h * 0.10f) / (h * 1.05f)).coerceIn(0f, 1f)
        val flicker = 0.55f + 0.45f * sin(t * (8.5f + p.tier * 3f) + p.phase)
        val a = (p.alpha * heightFade * flicker * (0.55f + i * 0.45f) * alphaScale * (if (dark) 1f else 1.15f)).coerceIn(0f, 1f)
        if (a <= 0.006f) continue

        val rad = p.size * (0.65f + heightFade * 0.55f) * d
        if (!still && p.tier == 2 && abs(p.y - prevY) < 40f * d) {
            drawLine(
                color = Color(0xFFFFBA4A).a(a * 0.70f),
                start = Offset(p.x, p.y),
                end = Offset(prevX - (p.x - prevX) * 2.2f, prevY - (p.y - prevY) * 2.6f),
                strokeWidth = max(d, rad * 0.55f),
                cap = StrokeCap.Round,
            )
        }
        val brush = when (p.tier) {
            2 -> palette.ember2
            1 -> palette.ember1
            else -> palette.ember0
        }
        val haloRad = rad * 3.1f
        drawViscousLobe(brush, p.x, p.y, haloRad, haloRad, if (p.tier == 2) min(1f, a * 1.18f) else a)
    }
}

/** Stocks `.s-mood-edge--fire`: 3.6 s pulsing crimson & bottom-orange screen vignette. */
private fun DrawScope.drawStocksFireEdge(intensity: Float, clock: Float?, d: Float) {
    val (w, h) = size
    val pulse = if (clock == null) 1f else 0.78f + 0.22f * (0.5f + 0.5f * sin(clock * 2f * PI.toFloat() / 7.2f))
    val edgeAlpha = intensity.pow(0.72f) * pulse
    val red = Color(0xFFDA2A1C).a((0.16f + intensity * 0.26f) * edgeAlpha)
    val e = (66f + intensity * 84f) * d * 0.5f

    drawRect(Brush.horizontalGradient(listOf(red, Color.Transparent), 0f, e), size = Size(e, h))
    drawRect(Brush.horizontalGradient(listOf(Color.Transparent, red), w - e, w), Offset(w - e, 0f), Size(e, h))
    drawRect(Brush.verticalGradient(listOf(red, Color.Transparent), 0f, e), size = Size(w, e))

    val b = (110f + intensity * 120f) * d * 0.58f
    val orange = Color(0xFFF67220).a((0.14f + intensity * 0.22f) * edgeAlpha)
    drawRect(Brush.verticalGradient(listOf(Color.Transparent, orange), h - b, h), Offset(0f, h - b), Size(w, b))
}

/** Stocks `.s-mood-edge--bull`: subtle 5.2 s pulsing tool-tone + warm-gold top/edge aura. */
private fun DrawScope.drawStocksBloomEdge(
    dominant: ViscousDomain,
    palette: StocksPalette,
    clock: Float?,
    d: Float,
) {
    val (w, h) = size
    val i = dominant.intensity
    val pulse = if (clock == null) 1f else 0.75f + 0.25f * (0.5f + 0.5f * sin(clock * 2f * PI.toFloat() / 10.4f))
    val edgeAlpha = i.pow(0.72f) * pulse
    val tone = palette.tool(dominant.tool).tone.a((0.07f + i * 0.11f) * edgeAlpha)
    val e = (54f + i * 68f) * d * 0.45f

    drawRect(Brush.horizontalGradient(listOf(tone, Color.Transparent), 0f, e), size = Size(e, h))
    drawRect(Brush.horizontalGradient(listOf(Color.Transparent, tone), w - e, w), Offset(w - e, 0f), Size(e, h))

    val topH = (64f + i * 60f) * d * 0.5f
    val topGold = lerp(palette.tool(dominant.tool).tone, palette.gold, 0.45f).a((0.06f + i * 0.10f) * edgeAlpha)
    drawRect(Brush.verticalGradient(listOf(topGold, Color.Transparent), 0f, topH), size = Size(w, topH))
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
