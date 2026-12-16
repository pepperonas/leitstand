package io.celox.leitstand.images

import kotlin.math.max
import kotlin.math.roundToInt

/** Limits and the decision whether a picked image is sent unchanged or re-encoded. */
object ImagePolicy {
    const val MAX_PNG_BYTES = 8L * 1024 * 1024
    const val MAX_RESULT_BYTES = 10L * 1024 * 1024
    /** Hard cap on what is copied from a picked URI before anything is decoded. */
    const val MAX_SOURCE_BYTES = 64L * 1024 * 1024
    const val MAX_EDGE = 2000
    const val JPEG_QUALITY = 85
    const val MAX_ATTACHMENTS = 10
    /** Picked files and recordings are sent unchanged, up to this size. */
    const val MAX_FILE_BYTES = 100L * 1024 * 1024

    sealed interface Plan {
        data object Keep : Plan
        data class Reencode(val width: Int, val height: Int) : Plan
    }

    /** [width]/[height] are the displayed dimensions (orientation already applied). */
    fun plan(isPng: Boolean, bytes: Long, width: Int, height: Int): Plan {
        if (isPng && bytes <= MAX_PNG_BYTES) return Plan.Keep
        val longEdge = max(width, height)
        if (longEdge <= MAX_EDGE) return Plan.Reencode(width, height)
        val scale = MAX_EDGE.toDouble() / longEdge
        return Plan.Reencode(
            (width * scale).roundToInt().coerceAtLeast(1),
            (height * scale).roundToInt().coerceAtLeast(1),
        )
    }
}
