package io.celox.leitstand.ui.usage

import android.animation.ValueAnimator
import android.content.*
import android.os.PowerManager
import androidx.compose.animation.core.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import io.celox.leitstand.R
import io.celox.leitstand.usage.SessionQuota
import kotlinx.coroutines.delay
import kotlin.math.*

private class FlowClock {
    var clients by mutableIntStateOf(0)
    var seconds by mutableFloatStateOf(0f)
}
private val Clock = staticCompositionLocalOf { FlowClock() }
private val Mode = compositionLocalOf { mutableIntStateOf(0) }
private val Strength = compositionLocalOf { 1 }

@Composable
internal fun QuotaAtmosphere(content: @Composable () -> Unit) {
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    val clock = remember { FlowClock() }
    val prefs = remember { context.getSharedPreferences("quota_flow", 0) }
    val mode = remember { mutableIntStateOf(prefs.getInt("mode", 1)) }
    val power = context.getSystemService(PowerManager::class.java)
    var allowed by remember { mutableStateOf(false) }
    DisposableEffect(context) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(c: Context?, i: Intent?) {
                allowed = !power.isPowerSaveMode && ValueAnimator.areAnimatorsEnabled()
            }
        }
        context.registerReceiver(receiver, IntentFilter(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED))
        onDispose { context.unregisterReceiver(receiver) }
    }
    val strength = if (allowed) mode.intValue else 0
    val active = clock.clients > 0 && strength > 0
    LaunchedEffect(owner, active) {
        owner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            allowed = !power.isPowerSaveMode && ValueAnimator.areAnimatorsEnabled()
            while (active) {
                val start = withFrameNanos { it }
                delay(34)
                withFrameNanos { clock.seconds += ((it - start) / 1e9f).coerceAtMost(.1f) }
            }
        }
    }
    CompositionLocalProvider(Clock provides clock, Mode provides mode, Strength provides strength, content = content)
}

@Composable
internal fun FlowSettings() {
    val mode = Mode.current
    val context = LocalContext.current
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
        listOf(R.string.flow_off, R.string.flow_soft, R.string.flow_live).forEachIndexed { index, label ->
            FilterChip(selected = mode.intValue == index, onClick = {
                mode.intValue = index
                context.getSharedPreferences("quota_flow", 0).edit().putInt("mode", index).apply()
            }, label = { Text(stringResource(label)) })
        }
    }
}

// Both harmonics complete whole periods over the height so their mean is zero.
internal fun waveEdge(free: Float, y: Float, seconds: Float, amplitude: Float): Float {
    val a = minOf(amplitude, free, 1f - free)
    val angle = y * 2f * PI.toFloat()
    return free + a * (.7f * sin(angle + seconds * .41f) + .3f * sin(2 * angle - seconds * .32f))
}

@Composable
internal fun Modifier.quotaFlow(quota: SessionQuota?, subtle: Boolean = false, bar: Color? = null): Modifier {
    val free = when (quota) {
        is SessionQuota.Meter -> quota.remaining
        is SessionQuota.Empty -> 0f
        else -> return this
    }
    val strength = Strength.current
    val clock = Clock.current
    if (strength > 0 && free > 0f) DisposableEffect(clock) {
        clock.clients++
        onDispose { clock.clients-- }
    }
    val fill = animateFloatAsState(free, if (strength == 0 || free == 0f) snap() else tween(900), label = "reserve")
    val color = when {
        free <= .050001f -> Color(0xffed6464)
        free <= .200001f -> Color(0xffefa947)
        free < .5f -> Color(0xff278d9a)
        free < .8f -> Color(0xff26c8bf)
        else -> Color(0xff33cd88)
    }
    return drawWithCache {
        val path = Path()
        val alpha = (if (strength == 2) .26f else .17f) * (if (subtle) .55f else 1f)
        val wash = Brush.verticalGradient(listOf(color.copy(alpha = alpha * .45f), color.copy(alpha = alpha)))
        val glow = Brush.radialGradient(listOf(if (bar != null) Color.Black.copy(alpha = .09f) else color.copy(alpha = alpha * .65f), Color.Transparent),
            center = Offset.Zero, radius = max(1f, size.width * .42f))
        onDrawBehind {
            val f = fill.value
            if (f <= 0f) {
                drawLine(color.copy(alpha = .55f), Offset.Zero, Offset(0f, size.height), 4.dp.toPx())
            } else {
                val t = if (strength == 0) 0f else clock.seconds
                val amp = when (strength) { 0 -> 0f; 1 -> .019f; else -> .036f }
                path.reset()
                path.moveTo(0f, 0f)
                for (i in 0..32) {
                    val y = i / 32f
                    path.lineTo(size.width * waveEdge(f, y, t, amp), size.height * y)
                }
                path.lineTo(0f, size.height)
                path.close()
                if (bar != null) drawPath(path, bar) else drawPath(path, wash)
                if (strength > 0) clipPath(path) {
                    val x = size.width * f * (.5f + .38f * sin(t * .37f))
                    with(drawContext.canvas) {
                        save()
                        translate(x, size.height * .6f)
                        drawCircle(glow, radius = size.width * .43f, center = Offset.Zero)
                        restore()
                    }
                }
            }
        }
    }
}
