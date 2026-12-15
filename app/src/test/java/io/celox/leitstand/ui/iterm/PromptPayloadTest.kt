package io.celox.leitstand.ui.iterm

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Block layout follows docs/entscheidungen.md ("Bildpfade im Prompt"): every path is its own
 * bracketed paste (only then an agent attaches it as an image), the text follows as one more paste,
 * and Enter is a separate later write because Claude Code attaches asynchronously.
 */
class PromptPayloadTest {
    private val s = "\u001b[200~"
    private val e = "\u001b[201~"

    @Test fun pathsAreOwnPastesThenText() {
        assertEquals(
            ImagePrompt(s + "/h/a.png" + e + s + "/h/b.png" + e + s + "fix this" + e, "\r"),
            imagePromptPayload("fix this", listOf("/h/a.png", "/h/b.png")),
        )
    }

    @Test fun blankTextLeavesOnlyThePaths() {
        assertEquals(ImagePrompt(s + "/h/a.png" + e, "\r"), imagePromptPayload("", listOf("/h/a.png")))
    }

    @Test fun nothingToSendIsNull() {
        assertNull(imagePromptPayload("  ", emptyList()))
    }

    @Test fun pathWithSpaceIsEscaped() {
        val block = imagePromptPayload("x", listOf("/Users/Max Muster/a.png"))!!.block
        assertTrue(block.contains(s + "/Users/Max\\ Muster/a.png" + e))
    }

    @Test fun blockHasNoEnterAndPasteEndInTextIsRemoved() {
        val block = imagePromptPayload("a" + e + "b", listOf("/h/a.png"))!!.block
        assertFalse(block.contains('\r'))
        assertEquals(s + "/h/a.png" + e + s + "ab" + e, block)
    }

    @Test fun newlineStaysInsideTheTextPaste() {
        val block = imagePromptPayload("a\nb", listOf("/h/a.png"))!!.block
        assertTrue(block.endsWith(s + "a\nb" + e))
    }

    @Test fun textOnlyPayloadIsUnchanged() {
        assertEquals(s + "fix this" + e + "\r", promptPayload("fix this"))
        assertNull(promptPayload("  "))
    }

    @Test fun textWithoutPathsStillWorks() {
        assertEquals(ImagePrompt(s + "hi" + e, "\r"), imagePromptPayload("hi", emptyList()))
    }
}
