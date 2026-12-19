package io.celox.leitstand.ui.usage

import android.animation.ValueAnimator
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.PowerManager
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
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import io.celox.leitstand.iterm.ProviderUsage
import io.celox.leitstand.iterm.Tool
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

/** One agent behind the host list: [free] share of its scarcest limit, [pace] 0..1 of current use. */
data class BackdropBlob(val tool: Tool, val free: Float, val pace: Float, val fresh: Boolean)

/** Plenty left: light from above with rising sparks in the tool colour. Little left: fire from below. */
enum class BackdropMood { Bloom, Fire }

/** A tool's zone: its [mood], how strong (0..1) and how fast it moves ([speed] 1 = calm, never 0). */
data class ZoneMood(val mood: BackdropMood, val intensity: Float, val speed: Float)

object UsageBackdrop {
    /** A limit growing this fast (share per hour) or faster counts as full pace. */
    const val FULL_PACE_PER_HOUR = .20f
    /** At or below this free share a zone burns. */
    const val SCARCE = .20f
    private const val PACE_WINDOW_MS = 3_600_000L
    private const val PACE_MIN_SPAN_MS = 10 * 60_000L

    /** One zone per tool across all hosts; per tool the newest reading wins (several Macs share one account). */
    fun blobs(usage: Map<Long, List<ProviderUsage>>, now: Long): List<BackdropBlob> =
        usage.values.flatten()
            .filter { it.state == UsageState.Ok && UsageMath.active(it).isNotEmpty() }
            .groupBy { it.tool }
            .mapNotNull { (_, readings) -> readings.maxByOrNull { it.measuredAt ?: 0L }?.let { blob(it, now) } }
            .sortedBy { it.tool.ordinal }

    private fun blob(p: ProviderUsage, now: Long): BackdropBlob {
        // The model group that still works best counts (Antigravity: Gemini empty, Claude models free).
        val limits = Availability(p, now).groups.map { it.limits }.filter { it.isNotEmpty() }
            .minByOrNull { g -> g.maxOf { stripUsed(it, now) } } ?: UsageMath.active(p)
        val critical = limits.maxBy { stripUsed(it, now) }
        val fresh = p.measuredAt?.let { now - it in -60_000L..Availability.FRESH_MS } == true
        return BackdropBlob(p.tool, (1f - stripUsed(critical, now)).coerceIn(0f, 1f), if (fresh) pace(critical, now) else 0f, fresh)
    }

    /** Growth of the limit over the last hour (after its last reset), as a share of [FULL_PACE_PER_HOUR]. */
    private fun pace(b: io.celox.leitstand.iterm.UsageBucket, now: Long): Float {
        var pts = b.history.filter { it.time in (now - PACE_WINDOW_MS)..now }.sortedBy { it.time }
        val drop = pts.indices.drop(1).lastOrNull { pts[it].used < pts[it - 1].used }
        if (drop != null) pts = pts.drop(drop)
        if (pts.size < 2) return 0f
        val span = pts.last().time - pts.first().time
        if (span < PACE_MIN_SPAN_MS) return 0f
        val perHour = (pts.last().used - pts.first().used) / (span / 3_600_000f)
        return (perHour / FULL_PACE_PER_HOUR).coerceIn(0f, 1f)
    }

    fun mood(b: BackdropBlob): ZoneMood {
        val speed = .7f + .9f * b.pace
        return if (b.free <= SCARCE) ZoneMood(BackdropMood.Fire, .35f + .65f * smooth((SCARCE - b.free) / SCARCE), speed)
        else ZoneMood(BackdropMood.Bloom, (.35f + .65f * smooth((b.free - SCARCE) / (1f - SCARCE))) * (if (b.fresh) 1f else .8f), speed)
    }

    private fun smooth(x: Float): Float = x.coerceIn(0f, 1f).let { it * it * (3 - 2 * it) }
}

/** A spark (bloom) or ember (fire), in pixels; [tier] 2 is the brightest. */
private class Spark(var x: Float, var y: Float, val vx: Float, val vy: Float, val size: Float, val phase: Float, val alpha: Float, val tier: Int)

private class Zone(val tool: Tool, var target: ZoneMood) {
    var mood = target.mood
    var intensity = 0f
    /** The zone's own clock: runs faster the busier the tool. */
    var t = tool.ordinal * 7.3f
    var sparks: List<Spark> = emptyList()
    var sparksFor: String? = null
}

private class BackdropState {
    val zones = LinkedHashMap<Tool, Zone>()
    var clock by mutableFloatStateOf(0f)
    /** Bumped when a still frame must show a new reading. */
    var version by mutableIntStateOf(0)
    var simulatedAt = 0f
}

private const val MAX_ZONES = 3

/**
 * The stocks market backdrop, driven by the agents' limits: each tool gets a zone (split by organic,
 * breathing seams). Plenty left glows from above in the tool colour with rising sparks; little left
 * burns from below with embers, and the screen edge glows red. A busy tool moves faster.
 * [animate] false draws one still frame.
 */
fun Modifier.usageBackdrop(blobs: List<BackdropBlob>, base: Color, dark: Boolean, animate: Boolean): Modifier = composed {
    val state = remember { BackdropState() }
    val owner = LocalLifecycleOwner.current
    val targets = blobs.take(MAX_ZONES).associate { it.tool to UsageBackdrop.mood(it) }
    if (!animate || state.zones.isEmpty()) {
        if (settle(state, targets)) state.version++
    }
    LaunchedEffect(owner, animate, targets) {
        if (!animate) return@LaunchedEffect
        owner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            var last = withFrameNanos { it }
            while (true) {
                delay(16)
                withFrameNanos { t ->
                    val dt = ((t - last) / 1e9f).coerceIn(0f, .05f)
                    last = t
                    step(state, targets, dt)
                    state.clock += dt
                }
            }
        }
    }
    val density = LocalContext.current.resources.displayMetrics.density
    drawBehind {
        state.clock; state.version // read: redraw on every frame and on a new still reading
        drawRect(base)
        val dt = (state.clock - state.simulatedAt).coerceIn(0f, .05f)
        state.simulatedAt = state.clock
        val zones = state.zones.values.toList()
        val n = zones.size
        zones.forEachIndexed { i, z ->
            if (z.intensity <= .001f) return@forEachIndexed
            val w = size.width
            val overlap = if (n > 1) .06f else 0f
            val xMin = max(0f, i.toFloat() / n - overlap) * w
            val xMax = min(1f, (i + 1f) / n + overlap) * w
            val still = !animate
            sparksFor(z, n, xMin, xMax, size, density, still)
            if (n == 1) drawZone(z, xMin, xMax, dt, still, dark, density)
            else clipPath(zonePath(i, n, size, state.clock, still)) { drawZone(z, xMin, xMax, dt, still, dark, density) }
        }
    }.drawWithContent {
        drawContent()
        val fire = state.zones.values.filter { it.mood == BackdropMood.Fire }.maxOfOrNull { it.intensity } ?: 0f
        if (fire > .001f) drawFireEdge(fire, if (animate) state.clock else null, density)
    }
}

/** Sets every zone to its reading at once; true if anything changed. */
private fun settle(state: BackdropState, targets: Map<Tool, ZoneMood>): Boolean {
    val before = state.zones.values.map { Triple(it.tool, it.mood, it.intensity) }
    state.zones.keys.retainAll(targets.keys)
    for ((tool, m) in targets) {
        val z = state.zones.getOrPut(tool) { Zone(tool, m) }
        z.target = m; z.mood = m.mood; z.intensity = m.intensity
    }
    return before != state.zones.values.map { Triple(it.tool, it.mood, it.intensity) }
}

/** Eases each zone toward its reading: a mood change fades out and in, a new tool fades in, a gone one out. */
private fun step(state: BackdropState, targets: Map<Tool, ZoneMood>, dt: Float) {
    for ((tool, m) in targets) state.zones.getOrPut(tool) { Zone(tool, m) }.target = m
    val ease = min(1f, dt * 1.2f)
    val gone = mutableListOf<Tool>()
    for (z in state.zones.values) {
        val target = targets[z.tool]
        val want = when {
            target == null -> 0f
            target.mood != z.mood -> 0f
            else -> target.intensity
        }
        z.intensity += (want - z.intensity) * ease
        if (target != null && target.mood != z.mood && z.intensity < .02f) z.mood = target.mood
        if (target == null && z.intensity < .01f) gone += z.tool
        z.t += dt * (target ?: z.target).speed
    }
    gone.forEach { state.zones.remove(it) }
}

/** The breathing seam between zone k-1 and k (stocks' split curve, one per boundary). */
private fun seamX(k: Int, n: Int, y: Float, w: Float, h: Float, t: Float, still: Boolean): Float {
    val x = w * k / n
    val ny = y / max(1f, h)
    val amp = if (n > 2) .7f else 1f
    if (still) return x + sin(ny * PI.toFloat() * 1.6f + k) * w * .03f * amp
    return x + (sin(ny * 4.2f + t * .85f + k * 1.3f) * w * .048f + cos(ny * 8.1f - t * .55f + k) * w * .022f) * amp
}

private fun zonePath(i: Int, n: Int, size: Size, t: Float, still: Boolean): Path {
    val (w, h) = size
    val steps = 28
    return Path().apply {
        for (s in 0..steps) {
            val y = s * h / steps
            val x = if (i == 0) 0f else seamX(i, n, y, w, h, t, still)
            if (s == 0) moveTo(x, y) else lineTo(x, y)
        }
        for (s in steps downTo 0) {
            val y = s * h / steps
            lineTo(if (i == n - 1) w else seamX(i + 1, n, y, w, h, t, still), y)
        }
        close()
    }
}

/** Creates the zone's sparks when its mood, strength step or size changed (positions are pixels). */
private fun sparksFor(z: Zone, n: Int, xMin: Float, xMax: Float, size: Size, d: Float, still: Boolean) {
    val m = z.target
    val key = "${z.mood}|${(m.intensity * 10).roundToInt()}|$n|${size.width.roundToInt()}x${size.height.roundToInt()}"
    if (z.sparksFor == key) return
    z.sparksFor = key
    val i = if (z.mood == m.mood) m.intensity else z.intensity
    val fire = z.mood == BackdropMood.Fire
    val factor = min(1f, 1.16f / n)
    val count = ((if (fire) 36 + i * 105 else 26 + i * 70) * factor).roundToInt()
    val span = max(1f, xMax - xMin)
    val h = size.height
    val r = if (still) Random(z.tool.ordinal * 31 + z.mood.ordinal) else Random.Default
    z.sparks = List(count) { k ->
        Spark(
            x = xMin + r.nextFloat() * span,
            y = if (fire) h - r.nextFloat() * h * (.65f + i * .35f) else r.nextFloat() * h,
            vx = (r.nextFloat() - .5f) * (if (fire) .9f else .35f),
            vy = -(if (fire) .75f + r.nextFloat() * (1.4f + i * 2.4f) else .22f + r.nextFloat() * (.45f + i * .65f)),
            size = if (fire) 1.4f + r.nextFloat() * (2.6f + i * 2.2f) else 1.8f + r.nextFloat() * (3.4f + i * 2.4f),
            phase = k * .73f + r.nextFloat() * 6.28f,
            alpha = .32f + r.nextFloat() * (.38f + i * .3f),
            tier = if (k % 5 == 0) 2 else if (k % 2 == 0) 1 else 0,
        )
    }
}

private fun DrawScope.drawZone(z: Zone, xMin: Float, xMax: Float, dt: Float, still: Boolean, dark: Boolean, d: Float) =
    if (z.mood == BackdropMood.Bloom) drawBloom(z, xMin, xMax, dt, still, dark, d) else drawFire(z, xMin, xMax, dt, still, dark, d)

private fun Color.a(alpha: Float) = copy(alpha = alpha.coerceIn(0f, 1f))

private val GOLD_DARK = Color(0xFFF6CC60)
private val GOLD_LIGHT = Color(0xFFD0800F)

private fun DrawScope.drawBloom(z: Zone, xMin: Float, xMax: Float, dt: Float, still: Boolean, dark: Boolean, d: Float) {
    val (w, h) = size
    val span = max(1f, xMax - xMin)
    val i = z.intensity
    val k = i.pow(.72f) // the layer's overall alpha, like stocks' globalAlpha
    val t = z.t
    val tool = toolStyle(z.tool).let { if (dark) it.dark else it.light }
    val gold = if (dark) GOLD_DARK else GOLD_LIGHT
    val sway1 = sin(t * .42f) * span * .09f
    val sway2 = cos(t * .33f) * span * .08f
    val breath = .92f + sin(t * .9f) * .08f
    val reach = max(span, h)

    drawRect(Brush.verticalGradient(
        0f to tool.a((.18f + i * .22f) * breath * k), .45f to tool.a((.07f + i * .11f) * breath * k), 1f to Color.Transparent,
        startY = 0f, endY = h * (.55f + i * .25f)), Offset(xMin, 0f), Size(span, h))
    val g1 = Offset(xMin + span * .28f + sway1, h * .1f)
    drawRect(Brush.radialGradient(
        0f to tool.a((.22f + i * .26f) * k), .5f to tool.a((.08f + i * .12f) * k), 1f to Color.Transparent,
        center = g1, radius = reach * (.52f + i * .16f)), Offset(xMin, 0f), Size(span, h))
    val g2 = Offset(xMin + span * .76f - sway2, h * .18f)
    drawRect(Brush.radialGradient(
        0f to gold.a((.18f + i * .24f) * k), .55f to gold.a((.06f + i * .1f) * k), 1f to Color.Transparent,
        center = g2, radius = reach * (.44f + i * .15f)), Offset(xMin, 0f), Size(span, h))

    // Two slow light rays from the top.
    for (r in 0 until 2) {
        val rx = xMin + span * (.25f + r * .45f) + sin(t * (.28f + r * .09f) + r) * span * .06f
        val rw = span * (.14f + i * .06f)
        val ray = Path().apply {
            moveTo(rx - rw * .5f, 0f); lineTo(rx + rw * .5f, 0f)
            lineTo(rx + rw * .9f + span * .14f, h * .85f); lineTo(rx - rw * .2f + span * .14f, h * .85f); close()
        }
        val a = (.04f + i * .07f) * (.7f + .3f * sin(t * .8f + r * 2)) * k * (if (dark) 1f else 1.6f)
        drawPath(ray, Brush.linearGradient(listOf(gold.a(a), Color.Transparent), Offset(rx, 0f), Offset(rx + span * .14f, h * .82f)))
    }

    val move = dt * 60f * d * z.target.speed
    for (p in z.sparks) {
        if (!still) {
            p.x += (p.vx + sin(t * .9f + p.phase) * .28f) * move
            p.y += p.vy * move
            if (p.y < -20 * d) { p.y = h + 14 * d; p.x = xMin + Random.nextFloat() * span }
            if (p.x < xMin - 16 * d) p.x = xMax + 10 * d
            if (p.x > xMax + 16 * d) p.x = xMin - 10 * d
        }
        val twinkle = .45f + .55f * sin(t * (1.8f + p.tier) + p.phase)
        val a = p.alpha * twinkle * (.45f + i * .55f) * k * (if (dark) 1f else 1.25f)
        if (a <= .005f) continue
        val c = Offset(p.x, p.y)
        val r = p.size * 3.4f * d
        val stops = when (p.tier) {
            2 -> if (dark) arrayOf(0f to Color(0xFFFFF4C2).a(a * 1.15f), .35f to gold.a(a * .55f), 1f to Color.Transparent)
                 else arrayOf(0f to gold.a(a * 1.1f), .4f to gold.a(a * .55f), 1f to Color.Transparent)
            1 -> arrayOf(0f to (if (dark) Color(0xFFF8D470) else gold).a(a), 1f to Color.Transparent)
            else -> arrayOf(0f to tool.a(a), 1f to Color.Transparent)
        }
        drawCircle(Brush.radialGradient(*stops, center = c, radius = r), r, c)
        if (p.tier == 2 && twinkle > .72f) {
            val sp = p.size * 2.8f * d
            val line = (if (dark) Color(0xFFFFF8D6) else gold).a(a * .9f)
            drawLine(line, Offset(c.x - sp, c.y), Offset(c.x + sp, c.y), d)
            drawLine(line, Offset(c.x, c.y - sp), Offset(c.x, c.y + sp), d)
        }
    }
}

private fun DrawScope.drawFire(z: Zone, xMin: Float, xMax: Float, dt: Float, still: Boolean, dark: Boolean, d: Float) {
    val (w, h) = size
    val span = max(1f, xMax - xMin)
    val i = z.intensity
    val k = i.pow(.72f)
    val t = z.t
    val pulse = 1f + sin(t * (2.1f + i * 1.6f)) * .09f
    val baseH = h * (.44f + i * .36f) * pulse

    drawRect(Brush.verticalGradient(
        0f to Color(0xFFDC2C20).a((.28f + i * .34f) * k), .28f to Color(0xFFF2661C).a((.18f + i * .24f) * k),
        .62f to Color(0xFFEB922C).a((.07f + i * .12f) * k), 1f to Color.Transparent,
        startY = h, endY = h - baseH), Offset(xMin, h - baseH), Size(span, baseH))
    if (i > .3f) {
        val top = (i - .3f) / .7f
        drawRect(Brush.verticalGradient(0f to Color(0xFFC31C22).a((.1f + top * .2f) * (.85f + .15f * sin(t * 2.4f)) * k),
            1f to Color.Transparent, startY = 0f, endY = h * .32f), Offset(xMin, 0f), Size(span, h * .32f))
    }
    val tongues = if (span > w * .7f) 5 else 3
    for (n in 0 until tongues) {
        val frac = (n + .5f) / tongues
        val cx = xMin + span * frac + sin(t * (1.1f + n * .27f) + n * 1.7f) * span * .09f
        val flicker = .85f + .25f * sin(t * (3.1f + n * .6f) + n * 2.1f)
        val r = max(span, h) * (.24f + i * .22f) * flicker
        val c = Offset(cx, h + 16 * d)
        val stops = if (n % 2 == 0) arrayOf(0f to Color(0xFFFFC648).a((.22f + i * .24f) * k),
            .38f to Color(0xFFF2561A).a((.15f + i * .2f) * k), 1f to Color.Transparent)
        else arrayOf(0f to Color(0xFFF84820).a((.24f + i * .26f) * k),
            .45f to Color(0xFFDA261E).a((.12f + i * .16f) * k), 1f to Color.Transparent)
        drawRect(Brush.radialGradient(*stops, center = c, radius = r), Offset(xMin, 0f), Size(span, h))
    }

    val move = dt * 60f * d * z.target.speed
    for (p in z.sparks) {
        val prevX = p.x
        val prevY = p.y
        if (!still) {
            val gust = sin(t * (2.4f + i * 1.2f) + p.phase) * (.55f + i * .95f)
            p.x += (p.vx + gust) * move
            p.y += p.vy * move
            if (p.y < h * (.28f - i * .32f)) { p.y = h + 8 * d + Random.nextFloat() * 28 * d; p.x = xMin + Random.nextFloat() * span }
            if (p.x < xMin - 16 * d) p.x = xMax + 10 * d
            if (p.x > xMax + 16 * d) p.x = xMin - 10 * d
        }
        val fade = ((p.y + h * .1f) / (h * 1.05f)).coerceIn(0f, 1f)
        val flicker = .55f + .45f * sin(t * (8.5f + p.tier * 3) + p.phase)
        val a = p.alpha * fade * flicker * (.55f + i * .45f) * k
        if (a <= .005f) continue
        val rad = p.size * (.65f + fade * .55f) * d
        val c = Offset(p.x, p.y)
        if (!still && p.tier == 2 && abs(p.y - prevY) < 40 * d) {
            drawLine(Color(0xFFFFBA4A).a(a * .7f), c, Offset(prevX - (p.x - prevX) * 2.2f, prevY - (p.y - prevY) * 2.6f),
                max(d, rad * .55f), androidx.compose.ui.graphics.StrokeCap.Round)
        }
        val stops = when {
            !dark && p.tier == 2 -> arrayOf(0f to Color(0xFFD03412).a(a * 1.25f), .35f to Color(0xFFE26214).a(a * .75f), 1f to Color.Transparent)
            !dark -> arrayOf(0f to Color(0xFFC4241C).a(a * 1.15f), 1f to Color.Transparent)
            p.tier == 2 -> arrayOf(0f to Color(0xFFFFF6CE).a(a * 1.2f), .35f to Color(0xFFFFA630).a(a * .7f), 1f to Color.Transparent)
            p.tier == 1 -> arrayOf(0f to Color(0xFFFFC044).a(a), .45f to Color(0xFFF45C1C).a(a * .5f), 1f to Color.Transparent)
            else -> arrayOf(0f to Color(0xFFF54C24).a(a), 1f to Color.Transparent)
        }
        drawCircle(Brush.radialGradient(*stops, center = c, radius = rad * 3.1f), rad * 3.1f, c)
    }
}

/** The red glow around the screen edge while a limit burns (stocks' fire edge), pulsing slowly. */
private fun DrawScope.drawFireEdge(i: Float, clock: Float?, d: Float) {
    val (w, h) = size
    val pulse = if (clock == null) 1f else .78f + .22f * (.5f + .5f * sin(clock * 2f * PI.toFloat() / 7.2f))
    val red = Color(0xFFDA2A1C).a((.16f + i * .28f) * pulse)
    val e = (70f + i * 90f) * d * .5f
    drawRect(Brush.horizontalGradient(listOf(red, Color.Transparent), 0f, e), size = Size(e, h))
    drawRect(Brush.horizontalGradient(listOf(Color.Transparent, red), w - e, w), Offset(w - e, 0f), Size(e, h))
    drawRect(Brush.verticalGradient(listOf(red, Color.Transparent), 0f, e), size = Size(w, e))
    val b = (36f + i * 54f + 80f + i * 70f) * d * .6f
    val orange = Color(0xFFF67220).a((.14f + i * .24f) * pulse)
    drawRect(Brush.verticalGradient(listOf(Color.Transparent, orange), h - b, h), Offset(0f, h - b), Size(w, b))
}

/** False when the user turned animations off or the phone saves power: then one still frame is drawn. */
@Composable
fun rememberBackdropMotion(): Boolean {
    val context = LocalContext.current
    val power = remember { context.getSystemService(PowerManager::class.java) }
    fun allowed() = ValueAnimator.areAnimatorsEnabled() && power?.isPowerSaveMode != true
    var motion by remember { mutableStateOf(allowed()) }
    DisposableEffect(context) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(c: Context?, i: Intent?) { motion = allowed() }
        }
        androidx.core.content.ContextCompat.registerReceiver(
            context, receiver, IntentFilter(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED),
            androidx.core.content.ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        onDispose { context.unregisterReceiver(receiver) }
    }
    return motion
}
