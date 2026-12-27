package io.celox.leitstand.code

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CodeTextTest {
    @Test fun decodesWhatEditorsWrite() {
        assertEquals("grün", CodeText.decode("grün".toByteArray()))
        assertEquals("grün", CodeText.decode("\uFEFFgrün".toByteArray()))
        assertEquals("grün", CodeText.decode("grün".toByteArray(charset("windows-1252"))))
        assertEquals("grün", CodeText.decode(byteArrayOf(-1, -2) + "grün".toByteArray(Charsets.UTF_16LE)))
        assertEquals("", CodeText.decode(ByteArray(0)))
    }

    @Test fun linesOfEverySystemAndNoExtraOneAtTheEnd() {
        assertEquals(listOf("a", "b", "", "c"), CodeText.lines("a\r\nb\r\rc\n"))
        assertEquals(listOf(""), CodeText.lines(""))
    }

    @Test fun tabsReachTheNextStop() {
        assertEquals("    a   b", CodeText.expandTabs("\ta\tb"))
        assertEquals("abcd    e", CodeText.expandTabs("abcd\te"))
    }

    @Test fun aLongLineIsSplitWithoutLosingTextOrColours() {
        val line = "val s = \"" + "x".repeat(2500) + "\""
        val doc = CodeText.document("a.kt", "$line\nval b = 1\n")
        assertEquals(2, doc.lines)
        assertEquals(listOf(1, null, null, 2), doc.rows.map { it.number })
        assertEquals(line, doc.rows.take(3).joinToString("") { it.text })
        assertEquals(listOf(Token(0, 1000, Token.Type.Str)), doc.rows[1].tokens)
        assertEquals(1000, doc.columns)
        assertTrue(doc.code)
    }

    @Test fun jsonOnOneLineIsLaidOut() {
        val json = """{"a":[1,2,{}],"text":"x, {y}: \"z\"","empty":[ ],"long":"${"-".repeat(40)}","n":-1.50e3}"""
        val laidOut = CodeText.indentJson(json)!!
        assertEquals(
            "{\n  \"a\": [\n    1,\n    2,\n    {}\n  ],\n  \"text\": \"x, {y}: \\\"z\\\"\",\n  \"empty\": [],\n  \"long\": \"${"-".repeat(40)}\",\n  \"n\": -1.50e3\n}",
            laidOut,
        )
        assertNull("already laid out", CodeText.indentJson(laidOut))
        val doc = CodeText.document("a.json", json)
        assertTrue(doc.indented)
        assertEquals(11, doc.lines)
        assertFalse(CodeText.document("a.jsonl", json).indented)
    }

    @Test fun whatIsNoCompleteJsonStaysAsItIs() {
        val pad = "\"${"x".repeat(80)}\""
        for (s in listOf("{\"a\":$pad", "{\"a\":$pad}}", "[$pad} ", "{\"a\":$pad} {\"b\":1}", "{\"a\":$pad /* c */}", "[".repeat(100) + "]".repeat(100), "[$pad"))
            assertNull(s, CodeText.indentJson(s))
    }
}
