package io.celox.leitstand.ui.changes

import io.celox.leitstand.changes.DiffFile
import io.celox.leitstand.changes.DiffLine
import io.celox.leitstand.changes.DiffLine.Kind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DiffViewTest {
    private val file = DiffFile("src/a.kt", null, DiffFile.Kind.Modified, 1, 1, listOf(
        DiffLine(Kind.Hunk, "@@ -9,2 +9,2 @@ fun main() {"),
        DiffLine(Kind.Remove, "    val count = 1"),
        DiffLine(Kind.Add, "    val counter = 1"),
        DiffLine(Kind.Context, "}"),
    ))

    @Test fun keywordsAreColouredAndTheChangedWordIsMarked() {
        val p = DiffPalette.Dark
        val d = renderDiff(file, p)
        val added = d.texts[2]
        val kw = added.spanStyles.single { it.item.color == p.keyword }
        assertEquals("val", added.text.substring(kw.start, kw.end))
        val mark = added.spanStyles.single { it.item.background == p.addWord }
        assertEquals("counter", added.text.substring(mark.start, mark.end))
        val removedMark = d.texts[1].spanStyles.single { it.item.background == p.removeWord }
        assertEquals("count", d.texts[1].text.substring(removedMark.start, removedMark.end))
        assertTrue("context has no marks", d.texts[3].spanStyles.none { it.item.background == p.addWord || it.item.background == p.removeWord })
        assertEquals(2, d.digits)
    }
}
