package io.celox.leitstand.images

import java.io.File

/** Something that can put an image on its remote machine over its own SSH connection. */
interface ImageSink {
    /**
     * Throws [ImageUploadError] or SshError; without a live connection it throws
     * `SshError.Disconnected` (the kind a lost connection produces).
     */
    suspend fun uploadImage(file: File, ext: UploadName, onProgress: (Long, Long) -> Unit = { _, _ -> }): RemoteImage
}
