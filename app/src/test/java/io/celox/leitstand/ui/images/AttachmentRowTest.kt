package io.celox.leitstand.ui.images

import android.graphics.Bitmap
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.celox.leitstand.images.UploadName
import io.celox.leitstand.images.PreparedAttachment
import io.celox.leitstand.images.UploadProgress
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class AttachmentRowTest {
    @get:Rule val compose = createComposeRule()

    private fun image(id: String, withBitmap: Boolean = true) = PreparedAttachment(
        id, File("/tmp/$id.jpg"), UploadName.Jpg, 100,
        if (withBitmap) Bitmap.createBitmap(4, 4, Bitmap.Config.ARGB_8888) else null,
    )

    private fun row(
        images: List<PreparedAttachment>,
        upload: UploadProgress? = null,
        preparing: Boolean = false,
        onRemove: (String) -> Unit = {},
        onCancel: () -> Unit = {},
        modifier: Modifier = Modifier,
        sending: Boolean = false,
    ) = compose.setContent { AttachmentRow(images, upload, onRemove, onCancel, modifier, preparing, sending) }

    private fun rowHeight(images: List<PreparedAttachment>): Int {
        compose.setContent { Box(Modifier.testTag("host")) { AttachmentRow(images, null, {}, {}) } }
        return compose.onNodeWithTag("host").fetchSemanticsNode().size.height
    }

    @Test fun nothingToShowTakesNoSpaceAndAnImageDoes() {
        assertEquals(0, rowHeight(emptyList()))
    }

    @Test fun aFileShowsItsNameInsteadOfAThumbnail() {
        val doc = PreparedAttachment("d", File("/tmp/d.bin"), UploadName("pdf", "bericht"), 10, null,
            io.celox.leitstand.images.AttachmentKind.File, "Bericht.pdf")
        val voice = PreparedAttachment("v", File("/tmp/v.bin"), UploadName("m4a"), 10, null,
            io.celox.leitstand.images.AttachmentKind.Audio, "sprachaufnahme.m4a")
        row(listOf(doc, voice))
        compose.onNodeWithContentDescription("Attachment 1: Bericht.pdf").assertExists()
        compose.onNodeWithContentDescription("Attachment 2: sprachaufnahme.m4a").assertExists()
        compose.onNodeWithContentDescription("Remove attachment 2").assertExists()
    }

    @Test fun anImageTakesSpace() {
        assertTrue(rowHeight(listOf(image("a"))) > 0)
    }

    @Test fun theRemoveButtonOfAnUploadingRowIsDisabledInSemantics() {
        row(listOf(image("a")), upload = UploadProgress(1, 1, 0, 10))
        val alpha = compose.onNodeWithContentDescription("Remove attachment 1").fetchSemanticsNode()
        assertTrue(alpha.config.contains(androidx.compose.ui.semantics.SemanticsProperties.Disabled))
    }

    @Test fun theRemoveButtonIsDisabledWheneverASendRunsEvenWithoutAnUploadLine() {
        // Waiting for a prepare or for the Enter: no upload row, but removing is ignored too.
        row(listOf(image("a")), sending = true)
        val node = compose.onNodeWithContentDescription("Remove attachment 1").fetchSemanticsNode()
        assertTrue(node.config.contains(androidx.compose.ui.semantics.SemanticsProperties.Disabled))
    }

    @Test fun theRemoveButtonIsEnabledWhenNothingIsSent() {
        row(listOf(image("a")))
        val node = compose.onNodeWithContentDescription("Remove attachment 1").fetchSemanticsNode()
        assertTrue(!node.config.contains(androidx.compose.ui.semantics.SemanticsProperties.Disabled))
    }

    @Test fun preparingTagDoesNotShareThePrefixWithImages() {
        assertTrue(!ATTACHMENT_PREPARING_TAG.startsWith(ATTACHMENT_TAG_PREFIX))
    }

    @Test fun nothingToShowComposesNothing() {
        row(emptyList())
        compose.onNodeWithTag(UPLOAD_CANCEL_TAG).assertDoesNotExist()
        compose.onNodeWithTag(ATTACHMENT_PREPARING_TAG).assertDoesNotExist()
        compose.onNodeWithTag(ATTACHMENT_TAG_PREFIX + "a").assertDoesNotExist()
    }

    @Test fun oneNodePerImageWithItsTag() {
        row(listOf(image("a"), image("b", withBitmap = false), image("c")))
        for (id in listOf("a", "b", "c")) compose.onNodeWithTag(ATTACHMENT_TAG_PREFIX + id).assertExists()
        compose.onNodeWithTag(UPLOAD_CANCEL_TAG).assertDoesNotExist()
    }

    @Test fun removeReportsTheIdOfItsImage() {
        val removed = mutableListOf<String>()
        row(listOf(image("a"), image("b")), onRemove = { removed += it })
        compose.onNodeWithContentDescription("Remove attachment 2").performClick()
        compose.onNodeWithContentDescription("Remove attachment 1").performClick()
        assertEquals(listOf("b", "a"), removed)
    }

    @Test fun removeAndCancelTargetsAreAtLeast48dp() {
        row(listOf(image("a")), upload = UploadProgress(1, 1, 5, 10))
        val remove = compose.onNode(hasClickAction() and hasContentDescription("Remove attachment 1")).fetchSemanticsNode()
        val cancel = compose.onNodeWithTag(UPLOAD_CANCEL_TAG).fetchSemanticsNode()
        with(compose.density) {
            for (n in listOf(remove, cancel)) {
                val t = n.touchBoundsInRoot
                assertTrue("$t", t.width.toDp() >= 48.dp && t.height.toDp() >= 48.dp)
            }
        }
    }

    @Test fun progressAndCancelAppearOnlyWithAnUpload() {
        val p = UploadProgress(2, 3, 50, 100)
        row(listOf(image("a"), image("b"), image("c")), upload = p)
        compose.onNodeWithTag(UPLOAD_PROGRESS_TAG).assertExists()
        compose.onNodeWithTag(UPLOAD_CANCEL_TAG).assertExists()
        compose.onNodeWithText("Attachment 2 of 3").assertExists()
    }

    @Test fun cancelClickCallsOnCancelAndRemoveIsOffDuringTheUpload() {
        var cancelled = 0
        val removed = mutableListOf<String>()
        row(listOf(image("a")), upload = UploadProgress(1, 1, 0, 10), onRemove = { removed += it }, onCancel = { cancelled++ })
        compose.onNodeWithTag(UPLOAD_CANCEL_TAG).assertIsEnabled().performClick()
        assertEquals(1, cancelled)
        compose.onNodeWithContentDescription("Remove attachment 1").assertIsNotEnabled().performClick()
        assertEquals(emptyList<String>(), removed)
    }

    @Test fun preparingShowsAnIndicatorAfterTheImagesAndAloneIsEnough() {
        row(emptyList(), preparing = true)
        compose.onNodeWithTag(ATTACHMENT_PREPARING_TAG).assertExists()
        compose.onNodeWithContentDescription("Preparing images").assertExists()
    }

    @Test fun tenThumbnailsInANarrowRowScrollSideways() {
        row(List(10) { image("i$it") }, modifier = Modifier.width(240.dp))
        compose.onNodeWithTag(ATTACHMENT_TAG_PREFIX + "i9").performScrollTo().assertIsDisplayed()
        compose.onNodeWithContentDescription("Remove attachment 10").assertExists()
        assertTrue(compose.onAllNodes(hasContentDescription("Remove attachment", substring = true)).fetchSemanticsNodes().size == 10)
    }

    @Test fun overallProgressCountsFinishedImagesAndTheShareOfTheCurrent() {
        assertEquals(0f, overallUploadProgress(UploadProgress(1, 4, 0, 100)), 0.0001f)
        assertEquals(0.125f, overallUploadProgress(UploadProgress(1, 4, 50, 100)), 0.0001f)
        assertEquals(0.5f, overallUploadProgress(UploadProgress(3, 4, 0, 100)), 0.0001f)
        assertEquals(1f, overallUploadProgress(UploadProgress(4, 4, 100, 100)), 0.0001f)
        assertEquals("total 0 must not divide", 0.25f, overallUploadProgress(UploadProgress(2, 4, 0, 0)), 0.0001f)
        assertEquals(0f, overallUploadProgress(UploadProgress(1, 0, 0, 0)), 0.0001f)
    }
}
