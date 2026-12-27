package io.celox.leitstand.changes

import io.celox.leitstand.changes.DiffLine.Kind
import io.celox.leitstand.code.Syntax
import io.celox.leitstand.code.Token
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DiffRenderTest {
    private fun l(k: Kind, t: String) = DiffLine(k, t)

    @Test fun lineNumbersFollowTheHunkHeaders() {
        val rows = DiffRender.rows(listOf(
            l(Kind.Hunk, "@@ -12,4 +12,5 @@ fun total(cart: Cart): Money {"),
            l(Kind.Context, "  val a = 1"),
            l(Kind.Remove, "  return a"),
            l(Kind.Add, "  val b = 2"),
            l(Kind.Add, "  return a + b"),
            l(Kind.Context, "}"),
            l(Kind.Hunk, "@@ -40 +41 @@"),
            l(Kind.Context, "x"),
        ))
        assertEquals("fun total(cart: Cart): Money {", rows[0].section)
        assertEquals(12 to 12, rows[1].oldNo to rows[1].newNo)
        assertEquals(13 to null, rows[2].oldNo to rows[2].newNo)
        assertEquals(listOf(13, 14), rows.filter { it.kind == Kind.Add }.map { it.newNo })
        assertEquals(14 to 15, rows[5].oldNo to rows[5].newNo)
        assertNull(rows[6].section)
        assertEquals(40 to 41, rows[7].oldNo to rows[7].newNo)
    }

    @Test fun anEditedLineMarksTheChangedWordsOnly() {
        val rows = DiffRender.rows(listOf(l(Kind.Remove, "val count = items.size"), l(Kind.Add, "val counter = items.size + 1")))
        val old = rows[0]; val new = rows[1]
        assertEquals(listOf("count"), old.changed.map { old.text.substring(it) })
        assertEquals(listOf("counter", " + 1"), new.changed.map { new.text.substring(it) })
    }

    @Test fun aSpaceBetweenTwoChangedWordsJoinsThem() {
        val (a, b) = DiffRender.changedRanges("call(red green, x)", "call(blue yellow, x)")
        assertEquals(listOf("red green"), a.map { "call(red green, x)".substring(it) })
        assertEquals(listOf("blue yellow"), b.map { "call(blue yellow, x)".substring(it) })
    }

    @Test fun unrelatedLinesAreNotMarkedPartly() {
        val (a, b) = DiffRender.changedRanges("return money(sum)", "if (off > sum) {")
        assertTrue(a.isEmpty() && b.isEmpty())
    }

    /** Two removed, four added: the edited line still finds its new version. */
    @Test fun anEditedLineIsFoundAmongMoreAddedLines() {
        val rows = DiffRender.rows(listOf(
            l(Kind.Remove, "  const sum = total(items)"),
            l(Kind.Remove, "  return money(sum)"),
            l(Kind.Add, "  const sum = total(items)"),
            l(Kind.Add, "  return money(Math.max(0, sum - discount(cart.coupon, sum)))"),
            l(Kind.Add, "  // never negative"),
            l(Kind.Add, "  assert(sum >= 0)"),
        ))
        val newReturn = rows.single { it.kind == Kind.Add && it.text.contains("return") }
        assertTrue(newReturn.changed.isNotEmpty())
        assertTrue(newReturn.changed.none { newReturn.text.substring(it).contains("return") })
        assertTrue("new lines are new as a whole", rows.single { it.text.contains("never") }.changed.isEmpty())
        assertEquals(listOf(0 to 0, 1 to 1), DiffRender.pair(listOf("a = 1", "b = 2"), listOf("a = 1", "b = 3", "zzz")))
    }

    @Test fun tabsBecomeFourSpacesAndNotesLoseTheirBackslash() {
        val rows = DiffRender.rows(listOf(l(Kind.Context, "\tx"), l(Kind.Note, "\\ No newline at end of file")))
        assertEquals("    x", rows[0].text)
        assertEquals("No newline at end of file", rows[1].text)
    }

    private fun types(text: String, lang: Syntax.Lang) =
        Syntax.tokens(text, lang).first.map { text.substring(it.start, it.end) to it.type }

    @Test fun kotlinKeywordsStringsCommentsNumbersAnnotations() {
        val t = types("""@Test fun go(x: Int) = "a \" b" + 42 // done""", Syntax.Lang.Kotlin)
        assertTrue(("@Test" to Token.Type.Annotation) in t)
        assertTrue(("fun" to Token.Type.Keyword) in t)
        assertTrue(("Int" to Token.Type.TypeName) in t)
        assertTrue(("\"a \\\" b\"" to Token.Type.Str) in t)
        assertTrue(("42" to Token.Type.Number) in t)
        assertTrue(("// done" to Token.Type.Comment) in t)
        assertFalse("x is no keyword", t.any { it.first == "x" })
    }

    @Test fun aBlockCommentCarriesOverLines() {
        val (first, s1) = Syntax.tokens("val a = 1 /* start", Syntax.Lang.Kotlin)
        assertTrue(s1.inBlock)
        assertEquals(Token.Type.Comment, first.last().type)
        val (second, s2) = Syntax.tokens("still */ val b", Syntax.Lang.Kotlin, s1)
        assertEquals(Token(0, 8, Token.Type.Comment), second.first())
        assertFalse(s2.inBlock)
        assertTrue(second.any { it.type == Token.Type.Keyword })
    }

    @Test fun languagesByFileName() {
        assertEquals(Syntax.Lang.Script, Syntax.lang("src/checkout/PayButton.tsx"))
        assertEquals(Syntax.Lang.Python, Syntax.lang("app.py"))
        assertEquals(Syntax.Lang.Docker, Syntax.lang("Dockerfile"))
        assertEquals(Syntax.Lang.Plain, Syntax.lang("README.md"))
        assertTrue(Syntax.tokens("anything 1 \"x\"", Syntax.Lang.Plain).first.isEmpty())
    }

    @Test fun pythonHashIsACommentShellVariablesAreNot() {
        assertEquals(Token.Type.Comment, Syntax.tokens("x = 1  # note", Syntax.Lang.Python).first.last().type)
        assertFalse(Syntax.tokens("echo $# args", Syntax.Lang.Shell).first.any { it.type == Token.Type.Comment })
        assertTrue(Syntax.tokens("SELECT id FROM t", Syntax.Lang.Sql).first.count { it.type == Token.Type.Keyword } == 2)
    }

    /** Whatever comes in, the highlighter ends inside the line and never loops. */
    @Test fun oddInputStaysInBounds() {
        for (s in listOf("\"", "'", "/*", "@", "#[", "1.", "\\", "`unterminated", "a'b", "'\\n'")) {
            for (lang in Syntax.Lang.entries) {
                Syntax.tokens(s, lang).first.forEach { assertTrue("$lang $s $it", it.start >= 0 && it.end <= s.length && it.start < it.end) }
            }
        }
    }

    /** A large, crafted diff stays cheap: the budget runs out and the rest goes unmarked. */
    @Test fun aHugeEditBlockHasBoundedWork() {
        val long = (1..70).joinToString(" ") { "w$it" } // 139 words and spaces: under MAX_TOKENS
        val lines = (1..40).map { DiffLine(Kind.Remove, long) } + (1..40).map { DiffLine(Kind.Add, "$long x") }
        val budget = DiffRender.Budget()
        val start = System.nanoTime()
        val rows = DiffRender.rows(lines, budget)
        val ms = (System.nanoTime() - start) / 1_000_000
        assertEquals(80, rows.size)
        assertTrue("budget spent, not exceeded: ${budget.left}", budget.left in 0 until DiffRender.WORK_BUDGET)
        assertTrue("took $ms ms", ms < 3_000)
    }

    @Test fun aSpentBudgetMarksNothing() {
        val (a, b) = DiffRender.changedRanges("val count = 1", "val counter = 1", DiffRender.Budget(left = 10))
        assertTrue(a.isEmpty() && b.isEmpty())
    }
}
