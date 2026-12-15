package io.celox.leitstand.files

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MarkdownModelTest {
    @Test fun headingsParagraphsAndInlineMarks() {
        val b = MarkdownModel.parse("# Titel\n\nEin **fetter** und *kursiver* `code` [Link](docs/a.md) ~~weg~~.")
        assertEquals(MdBlock.Heading(1, listOf(MdSpan("Titel"))), b[0])
        val p = b[1] as MdBlock.Paragraph
        assertEquals(MdSpan("fetter", bold = true), p.spans[1])
        assertEquals(MdSpan("kursiver", italic = true), p.spans[3])
        assertEquals(MdSpan("code", code = true), p.spans[5])
        assertEquals(MdSpan("Link", link = "docs/a.md"), p.spans[7])
        assertEquals(MdSpan("weg", strike = true), p.spans[9])
    }

    @Test fun softBreaksJoinLinesAndHardBreaksKeepThem() {
        val p = MarkdownModel.parse("eins\nzwei  \ndrei").single() as MdBlock.Paragraph
        assertEquals("eins zwei\ndrei", p.spans.joinToString("") { it.text })
    }

    @Test fun listsNestAndOrderedListsKeepTheirStart() {
        val b = MarkdownModel.parse("3. a\n4. b\n   - x\n   - y\n")
        val list = b.single() as MdBlock.ListBlock
        assertEquals(3, list.start)
        assertEquals(2, list.items.size)
        val nested = list.items[1][1] as MdBlock.ListBlock
        assertEquals(null, nested.start)
        assertEquals(2, nested.items.size)
    }

    @Test fun codeBlocksKeepTheirTextAndLanguage() {
        val b = MarkdownModel.parse("```kotlin\nval x = 1\n  println(x)\n```\n")
        assertEquals(MdBlock.Code("val x = 1\n  println(x)", "kotlin"), b.single())
    }

    @Test fun imagesBecomeBlocksAndBadgeLinksShowTheImage() {
        val b = MarkdownModel.parse("Vorher ![Logo](img/logo.png) nachher\n\n[![CI](https://x/badge.svg)](https://x)")
        assertEquals(MdBlock.Paragraph(listOf(MdSpan("Vorher"))), b[0])
        assertEquals(MdBlock.Image("img/logo.png", "Logo"), b[1])
        assertEquals(MdBlock.Paragraph(listOf(MdSpan("nachher"))), b[2])
        assertEquals(MdBlock.Image("https://x/badge.svg", "CI"), b[3])
    }

    @Test fun tablesQuotesRulesAndHtml() {
        val b = MarkdownModel.parse("| A | B |\n|---|---|\n| 1 | **2** |\n\n> Zitat\n\n---\n\n<div>roh</div>\n")
        val t = b[0] as MdBlock.Table
        assertEquals(listOf(listOf(MdSpan("A")), listOf(MdSpan("B"))), t.header)
        assertEquals(MdSpan("2", bold = true), t.rows[0][1][0])
        assertTrue(b[1] is MdBlock.Quote)
        assertEquals(MdBlock.Rule, b[2])
        assertEquals(MdBlock.Code("<div>roh</div>", "html"), b[3])
    }
}
