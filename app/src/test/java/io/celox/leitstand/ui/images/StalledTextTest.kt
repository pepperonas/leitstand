package io.celox.leitstand.ui.images

import androidx.test.core.app.ApplicationProvider
import io.celox.leitstand.R
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The stall text also covers the 120 s answer limit, so it must not name a duration. */
@RunWith(RobolectricTestRunner::class)
class StalledTextTest {
    private fun text() = ApplicationProvider.getApplicationContext<android.content.Context>()
        .getString(R.string.image_upload_failed_stalled)

    @Test @Config(qualifiers = "en") fun englishIsTrueForBothLimits() =
        assertEquals("Upload made no progress and was stopped", text())

    @Test @Config(qualifiers = "de") fun germanIsTrueForBothLimits() =
        assertEquals("Das Hochladen kam nicht voran und wurde abgebrochen", text())
}
