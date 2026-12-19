package io.celox.leitstand.ui.usage

import android.animation.ValueAnimator
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.RuntimeShader
import android.os.Build
import android.os.PowerManager
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.drawscope.DrawScope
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
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/** One agent's mass behind the host list: [free] share of its scarcest limit, [pace] 0..1 of current use. */
data class BackdropBlob(val tool: Tool, val free: Float, val pace: Float, val fresh: Boolean)

/**
 * How a mass looks: [radius] as a share of the longer screen side, [alpha] its fullness, [speed] how
 * fast it drifts (radians per second, never zero: the mass is viscous, not dead), [anchorX]/[anchorY]
 * where it rests, [exhausted] for a used-up limit (grey, sunk to the bottom).
 */
data class BlobLook(val radius: Float, val alpha: Float, val speed: Float, val anchorX: Float, val anchorY: Float, val exhausted: Boolean)

object UsageBackdrop {
    /** A limit growing this fast (share per hour) or faster counts as full pace. */
    const val FULL_PACE_PER_HOUR = .20f
    private const val PACE_WINDOW_MS = 3_600_000L
    private const val PACE_MIN_SPAN_MS = 10 * 60_000L
    private const val EXHAUSTED = .03f

    /** One mass per tool across all hosts; per tool the newest reading wins (several Macs share one account). */
    fun blobs(usage: Map<Long, List<ProviderUsage>>, now: Long): List<BackdropBlob> =
        usage.values.flatten()
            .filter { it.state == UsageState.Ok && UsageMath.active(it).isNotEmpty() }
            .groupBy { it.tool }
            .mapNotNull { (_, readings) -> readings.maxByOrNull { it.measuredAt ?: 0L }?.let { blob(it, now) } }
            .sortedBy { it.tool.ordinal }

    private fun blob(p: ProviderUsage, now: Long): BackdropBlob {
        val critical = UsageMath.active(p).maxBy { stripUsed(it, now) }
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

    fun look(b: BackdropBlob): BlobLook {
        val (ax, ay) = when (b.tool) {
            Tool.Claude -> .26f to .22f
            Tool.Codex -> .78f to .48f
            Tool.Agy -> .30f to .74f
            Tool.Shell -> .60f to .60f
        }
        val exhausted = b.free < EXHAUSTED
        return BlobLook(
            radius = if (exhausted) .08f else lerp(.10f, .21f, b.free),
            alpha = if (exhausted) .26f else lerp(.34f, .56f, b.free) * (if (b.fresh) 1f else .8f),
            speed = .07f + .33f * b.pace,
            anchorX = ax,
            anchorY = if (exhausted) .92f else ay,
            exhausted = exhausted,
        )
    }

    private fun lerp(a: Float, b: Float, t: Float) = a + (b - a) * t.coerceIn(0f, 1f)
}

/** Live state of the drawing: each mass's phase (its own integral of speed) and its shown look. */
private class BackdropState {
    var phase = mutableMapOf<Tool, Float>()
    /** Snapshot state, so a still frame redraws when a reading changes (not only the running clock). */
    var shown by mutableStateOf(mapOf<Tool, BlobLook>())
    var frame by mutableFloatStateOf(0f)
}

/** Two lobes per mass (a body and a satellite), so the metaballs stretch and pinch like a viscous drop. */
private data class Lobe(val x: Float, val y: Float, val r: Float, val color: Color, val alpha: Float)

private const val LOBES = 2
private const val MAX_MASSES = 3

/**
 * Draws the agents' masses behind whatever this modifier sits on: colour per tool, size and fullness
 * from the free share, drift speed from the current pace. [animate] false draws one still frame.
 */
fun Modifier.usageBackdrop(blobs: List<BackdropBlob>, base: Color, dark: Boolean, animate: Boolean): Modifier = composed {
    val state = remember { BackdropState() }
    val shader = remember { metaballShader() }
    val owner = LocalLifecycleOwner.current
    val targets = blobs.take(MAX_MASSES).associate { it.tool to UsageBackdrop.look(it) }
    // A still frame shows the reading as it is; so does the first frame (no grow-in from nothing).
    if (!animate || state.shown.isEmpty()) {
        if (state.shown != targets) state.shown = targets
    }
    LaunchedEffect(owner, animate, targets) {
        if (!animate) return@LaunchedEffect
        owner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            var last = withFrameNanos { it }
            while (true) {
                delay(33) // about 30 frames: the mass is slow, 120 would only cost battery
                withFrameNanos { t ->
                    val dt = ((t - last) / 1e9f).coerceIn(0f, .1f)
                    last = t
                    step(state, targets, dt)
                    state.frame += dt
                }
            }
        }
    }
    drawBehind {
        state.frame // read: redraw every frame without recomposing
        drawRect(base)
        val lobes = lobes(state, dark, size.width, size.height)
        if (lobes.isEmpty()) return@drawBehind
        if (shader == null || !drawMetaballs(shader, lobes, base)) drawSoft(lobes)
    }
}

/** Moves each mass along its phase and eases its look toward the new reading (a change morphs, never jumps). */
private fun step(state: BackdropState, targets: Map<Tool, BlobLook>, dt: Float) {
    val ease = min(1f, dt * .8f)
    val shown = state.shown.toMutableMap()
    for ((tool, target) in targets) {
        val cur = shown[tool] ?: target.copy(radius = 0f)
        shown[tool] = cur.copy(
            radius = cur.radius + (target.radius - cur.radius) * ease,
            alpha = cur.alpha + (target.alpha - cur.alpha) * ease,
            anchorX = cur.anchorX + (target.anchorX - cur.anchorX) * ease,
            anchorY = cur.anchorY + (target.anchorY - cur.anchorY) * ease,
            speed = target.speed,
            exhausted = target.exhausted,
        )
        state.phase[tool] = (state.phase[tool] ?: tool.ordinal * 2.1f) + dt * target.speed
    }
    (shown.keys - targets.keys).toList().forEach { tool ->
        val cur = shown.getValue(tool)
        if (cur.radius < .01f) shown.remove(tool) else shown[tool] = cur.copy(radius = cur.radius * (1f - ease))
    }
    state.shown = shown
}

private fun lobes(state: BackdropState, dark: Boolean, w: Float, h: Float): List<Lobe> {
    val side = max(w, h)
    return state.shown.flatMap { (tool, look) ->
        val ph = state.phase[tool] ?: tool.ordinal * 2.1f
        val color = if (look.exhausted) (if (dark) Color(0xFF8A9296) else Color(0xFF9AA2A6))
        else toolStyle(tool).let { if (dark) it.dark else it.light }
        val alpha = look.alpha * (if (dark) 1f else .6f)
        val breath = 1f + .07f * sin(ph * 2.3f)
        val cx = (look.anchorX + .10f * sin(ph) ) * w
        val cy = (look.anchorY + .07f * cos(ph * .8f)) * h
        val r = look.radius * side * breath
        val orbit = ph * 1.7f
        listOf(
            Lobe(cx, cy, r, color, alpha),
            Lobe(cx + cos(orbit) * r * .62f, cy + sin(orbit) * r * .48f, r * .55f, color, alpha),
        )
    }
}

/** Fallback (older Android, or the shader failed): soft radial gradients, like the stocks backdrop. */
private fun DrawScope.drawSoft(lobes: List<Lobe>) {
    for (l in lobes) {
        if (l.r <= 1f) continue
        val reach = l.r * 1.7f
        drawCircle(
            Brush.radialGradient(
                listOf(l.color.copy(alpha = l.alpha), l.color.copy(alpha = l.alpha * .45f), Color.Transparent),
                center = Offset(l.x, l.y), radius = reach,
            ),
            radius = reach, center = Offset(l.x, l.y),
        )
    }
}

private fun metaballShader(): RuntimeShader? =
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) null
    else runCatching { RuntimeShader(METABALLS) }.getOrNull()

/** Sets the lobes into the shader and fills; false if drawing with it failed (then the soft fallback draws). */
private fun DrawScope.drawMetaballs(shader: RuntimeShader, lobes: List<Lobe>, base: Color): Boolean = runCatching {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return false
    shader.setFloatUniform("base", base.red, base.green, base.blue, 1f)
    for (i in 0 until MAX_MASSES * LOBES) {
        val l = lobes.getOrNull(i)
        shader.setFloatUniform("b$i", l?.x ?: 0f, l?.y ?: 0f, l?.r ?: 0f)
        shader.setFloatUniform("c$i", l?.color?.red ?: 0f, l?.color?.green ?: 0f, l?.color?.blue ?: 0f, l?.alpha ?: 0f)
    }
    drawRect(ShaderBrush(shader))
    true
}.getOrDefault(false)

/**
 * Metaballs: every lobe adds r²/d² to a field; where the field crosses 1 the masses have a surface,
 * so near lobes melt into one viscous body and pull apart in a neck. Colour and fullness are the
 * field-weighted mix of the lobes; a faint glow reaches beyond the surface.
 */
private val METABALLS = buildString {
    val n = MAX_MASSES * LOBES
    appendLine("uniform float4 base;")
    for (i in 0 until n) appendLine("uniform float3 b$i; uniform float4 c$i;")
    appendLine("half4 main(float2 p) {")
    appendLine("  float f = 0.0; float3 rgb = float3(0.0); float al = 0.0;")
    for (i in 0 until n) {
        appendLine("  { float2 d = p - b$i.xy; float w = (b$i.z * b$i.z) / (dot(d, d) + 1.0); f += w; rgb += c$i.rgb * w; al += c$i.a * w; }")
    }
    appendLine("  if (f < 0.0005) return half4(base.rgb, 1.0);")
    appendLine("  rgb /= f; al /= f;")
    appendLine("  float body = smoothstep(0.82, 1.12, f);")
    appendLine("  float core = smoothstep(1.3, 7.0, f);")
    appendLine("  float halo = smoothstep(0.2, 0.82, f) * 0.22;")
    appendLine("  float a = clamp(body * al * (0.72 + 0.28 * core) + halo * al, 0.0, 1.0);")
    appendLine("  rgb = mix(rgb, min(rgb * 1.2 + 0.04, float3(1.0)), core * 0.5);")
    appendLine("  return half4(mix(base.rgb, rgb, a), 1.0);")
    appendLine("}")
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
