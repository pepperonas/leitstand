package io.celox.leitstand.images

/** Upload of image [index] (1-based) of [count]: [sent] of [total] bytes. */
data class UploadProgress(val index: Int, val count: Int, val sent: Long, val total: Long)
