package io.celox.leitstand.ui.images

import io.celox.leitstand.R
import io.celox.leitstand.images.ImagePrepareError
import io.celox.leitstand.images.ImageUploadError
import io.celox.leitstand.ssh.SshError
import io.celox.leitstand.ui.UiText

/** The one message for a failed prepare or upload; one string per cause. */
fun imageErrorText(e: Throwable): UiText = UiText(
    when (e) {
        is ImageUploadError.Stalled -> R.string.image_upload_failed_stalled
        is SshError -> R.string.image_upload_failed_connection
        is ImageUploadError.RemoteFailed, is ImageUploadError.SizeMismatch -> R.string.image_upload_failed_remote
        is ImageUploadError.LocalFile -> R.string.image_upload_failed_local
        is ImagePrepareError.NotAnImage -> R.string.image_rejected_not_image
        is ImagePrepareError.TooLarge -> R.string.image_rejected_too_large
        is ImagePrepareError.Unreadable -> R.string.image_rejected_unreadable
        else -> R.string.image_upload_failed_unknown
    },
)
