package io.celox.leitstand.ui.images

import io.celox.leitstand.R
import io.celox.leitstand.images.ImagePrepareError
import io.celox.leitstand.images.ImageUploadError
import io.celox.leitstand.ssh.SshError
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.IOException

class ImageErrorsTest {
    private fun id(e: Throwable) = imageErrorText(e).id

    @Test fun everyCauseHasItsOwnString() {
        assertEquals(R.string.image_upload_failed_stalled, id(ImageUploadError.Stalled()))
        assertEquals(R.string.image_upload_failed_connection, id(SshError.Disconnected("x")))
        assertEquals(R.string.image_upload_failed_connection, id(SshError.Timeout()))
        assertEquals(R.string.image_upload_failed_remote, id(ImageUploadError.RemoteFailed(1, "")))
        assertEquals(R.string.image_upload_failed_remote, id(ImageUploadError.SizeMismatch(1, 2)))
        assertEquals(R.string.image_upload_failed_local, id(ImageUploadError.LocalFile(IOException())))
        assertEquals(R.string.image_rejected_not_image, id(ImagePrepareError.NotAnImage()))
        assertEquals(R.string.image_rejected_too_large, id(ImagePrepareError.TooLarge()))
        assertEquals(R.string.image_rejected_unreadable, id(ImagePrepareError.Unreadable()))
    }

    @Test fun anUnknownErrorIsNotBlamedOnTheRemoteMachine() {
        assertEquals(R.string.image_upload_failed_unknown, id(IllegalStateException("x")))
    }
}
