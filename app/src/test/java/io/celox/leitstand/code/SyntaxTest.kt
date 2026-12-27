package io.celox.leitstand.code

import io.celox.leitstand.code.Syntax.Lang
import io.celox.leitstand.code.Token.Type
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SyntaxTest {
    /** Every coloured stretch of [source] as text and type, from the start of a file. */
    private fun colours(lang: Lang, source: String): List<Pair<String, Type>> {
        var state = Syntax.start(lang)
        return source.split('\n').flatMap { line ->
            val (tokens, next) = Syntax.tokens(line, lang, state)
            state = next
            tokens.map { line.substring(it.start, it.end) to it.type }
        }
    }

    private fun has(lang: Lang, source: String, vararg expected: Pair<String, Type>) {
        val c = colours(lang, source)
        expected.forEach { assertTrue("$it missing in $c", it in c) }
    }

    private fun hasNot(lang: Lang, source: String, vararg unexpected: Pair<String, Type>) {
        val c = colours(lang, source)
        unexpected.forEach { assertFalse("$it in $c", it in c) }
    }

    @Test fun languagesByNameFirstLineAndFence() {
        assertEquals(Lang.Json, Syntax.lang("/a/package.json"))
        assertEquals(Lang.Html, Syntax.lang("index.html"))
        assertEquals(Lang.Make, Syntax.lang("Makefile"))
        assertEquals(Lang.Toml, Syntax.lang("Cargo.lock"))
        assertEquals(Lang.Ini, Syntax.lang(".env.local"))
        assertEquals(Lang.Shell, Syntax.lang(".zshrc"))
        assertEquals(Lang.Plain, Syntax.lang("notes.txt"))
        assertEquals(Lang.Python, Syntax.lang("deploy", "#!/usr/bin/env -S python3 -u"))
        assertEquals(Lang.Shell, Syntax.lang("run", "#!/bin/bash"))
        assertEquals(Lang.Plain, Syntax.lang("notes", "just words"))
        assertEquals(Lang.Kotlin, Syntax.fence("kotlin"))
        assertEquals(Lang.Script, Syntax.fence("ts title=\"a.ts\""))
        assertEquals(Lang.Shell, Syntax.fence("bash"))
        assertEquals(Lang.Plain, Syntax.fence("text"))
        assertEquals(Lang.Plain, Syntax.fence(null))
    }

    /** The table once came out empty when it was loaded before the object around it. */
    @Test fun everyLanguageIsThereWhicheverPartIsLoadedFirst() {
        for (first in listOf("io.celox.leitstand.code.Syntax\$Lang", "io.celox.leitstand.code.Syntax")) {
            val paths = listOf(Syntax::class.java, Unit::class.java).map { it.protectionDomain.codeSource.location }
            // A loader of its own, so nothing is initialised yet.
            java.net.URLClassLoader(paths.toTypedArray(), ClassLoader.getSystemClassLoader().parent).use { fresh ->
                Class.forName(first, true, fresh)
                val syntax = Class.forName("io.celox.leitstand.code.Syntax", true, fresh)
                val lang = syntax.getMethod("lang", String::class.java, String::class.java)
                assertEquals(first, "Json", lang.invoke(syntax.getField("INSTANCE").get(null), "a.json", null).toString())
            }
        }
    }

    @Test fun textOverSeveralLinesEndsWhereItEnds() {
        has(Lang.Python, "def a():\n    \"\"\"It's\n    if so\"\"\"\n    return 1",
            "a" to Type.Function, "    if so\"\"\"" to Type.Str, "return" to Type.Keyword)
        has(Lang.Kotlin, "val s = \"\"\"\n fun \\\"\"\"\nval b", " fun \\\"\"\"" to Type.Str)
        assertEquals(2, colours(Lang.Kotlin, "val s = \"\"\"\n fun \\\"\"\"\nval b").count { it.first == "val" })
        has(Lang.Script, "const a = `x\nif \${y}`; let b", "if \${y}`" to Type.Str, "let" to Type.Keyword)
        has(Lang.Shell, "awk '\n  {print \$1}\n' f # end", "  {print \$1}" to Type.Str, "# end" to Type.Comment)
    }

    @Test fun anApostropheInAHeredocColoursNothingAfterIt() {
        has(Lang.Shell, "cat <<'EOF' > f\ndon't\nEOF\nif true", "don't" to Type.Str, "if" to Type.Keyword)
        hasNot(Lang.Shell, "x=\$((1 << 2))\nif true", "if true" to Type.Str)
    }

    @Test fun shellHashesAndVariables() {
        has(Lang.Shell, "echo \${#a} \$HOME # c", "\${#a}" to Type.Attribute, "\$HOME" to Type.Attribute, "# c" to Type.Comment)
        has(Lang.Shell, "echo don\\'t; fi", "fi" to Type.Keyword)
    }

    @Test fun shellTextsInsideTexts() {
        has(Lang.Shell, "a=\"\$(q MX \"\$D\" | tr -d '\"')\" '^x' # c", "\"\$(q MX \"\$D\" | tr -d '\"')\"" to Type.Str, "'^x'" to Type.Str, "# c" to Type.Comment)
        has(Lang.Shell, "for r in \${m[@]+\"\${m[@]}\"}; do", "\${m[@]+\"\${m[@]}\"}" to Type.Attribute, "do" to Type.Keyword)
        // As in every gradlew: a text over several lines with texts in it.
        has(Lang.Shell, "eval \"set -- \$(\n  printf '%s' \"\$A \$B\" |\n  tr\n)\" '\"\$@\"'\nexec x",
            ")\"" to Type.Str, "'\"\$@\"'" to Type.Str, "exec" to Type.Keyword)
    }

    @Test fun sqlTextsInDollarSigns() {
        has(Lang.Sql, "(\$\$geht's\$\$, 'a') -- c", "\$\$geht's\$\$" to Type.Str, "'a'" to Type.Str, "-- c" to Type.Comment)
        has(Lang.Sql, "as \$\$\nbegin", "begin" to Type.Keyword)
    }

    @Test fun jsonKeysDifferFromValues() {
        has(Lang.Json, """{"name": "x", "n": -1.5, "ok": true}""",
            "\"name\"" to Type.Key, "\"x\"" to Type.Str, "1.5" to Type.Number, "true" to Type.Keyword)
    }

    @Test fun yaml() {
        has(Lang.Yaml, "on:\n  - run: |\n      echo don't # x\n    name: it's # c\n    n: 3\n    image: node:18",
            "on" to Type.Key, "run" to Type.Key, "echo don't # x" to Type.Str, "name" to Type.Key, "# c" to Type.Comment, "3" to Type.Number)
        hasNot(Lang.Yaml, "image: node:18\nurl: http://a#b", "18" to Type.Number, "#b" to Type.Comment)
        has(Lang.Yaml, "a: {b: 1, c: \"d\"}", "b" to Type.Key, "1" to Type.Number, "\"d\"" to Type.Str)
    }

    @Test fun tomlAndIni() {
        has(Lang.Toml, "[tool.uv]\nname = \"a\" # c\nmin-size = 3", "[tool.uv]" to Type.TypeName, "name" to Type.Key, "\"a\"" to Type.Str, "min-size" to Type.Key)
        has(Lang.Ini, "[Service]\nExecStart=/bin/a#b\n; c\nRestart=on", "[Service]" to Type.TypeName, "ExecStart" to Type.Key, "; c" to Type.Comment, "on" to Type.Keyword)
        hasNot(Lang.Ini, "URL=http://a#b", "#b" to Type.Comment)
    }

    @Test fun cssSelectorsAreNoProperties() {
        has(Lang.Css, ".btn:hover, #top {\n  color: #fff;\n  margin: -2px;\n}",
            ".btn" to Type.TypeName, "#top" to Type.TypeName, "color" to Type.Key, "#fff" to Type.Number, "-2px" to Type.Number)
        hasNot(Lang.Css, "a:hover {", "a" to Type.Key)
        has(Lang.Css, "a{color:red}", "color" to Type.Key)
    }

    @Test fun htmlWithScriptAndStyle() {
        has(Lang.Html, "<!-- a\nb --><p class=\"x\">if don't &amp;</p>\n<script>\nconst a = 1\n</script>\n<style>\nb { color: red; }\n</style><i>",
            "b -->" to Type.Comment, "p" to Type.Key, "class" to Type.Attribute, "\"x\"" to Type.Str, "&amp;" to Type.Number,
            "const" to Type.Keyword, "color" to Type.Key, "i" to Type.Key)
        hasNot(Lang.Html, "<p>if class</p>", "if" to Type.Keyword)
        has(Lang.Html, "<script src=\"a.js\"></script><p>", "p" to Type.Key)
        has(Lang.Xml, "<a b='1'\n  c=\"2\"/><![CDATA[ <x>\n ]]><d>", "c" to Type.Attribute, " ]]>" to Type.Str, "d" to Type.Key)
    }

    @Test fun phpInsideAndOutsideItsTags() {
        has(Lang.Php, "<h1>if</h1>\n<?php if (\$a) { echo 'x'; } ?>\n<p>",
            "h1" to Type.Key, "if" to Type.Keyword, "\$a" to Type.Attribute, "'x'" to Type.Str, "p" to Type.Key)
        // A diff starts in the middle of the code.
        assertTrue(Syntax.tokens("  return \$a;", Lang.Php).first.any { it.type == Type.Keyword })
        assertTrue(Syntax.tokens("  const a = 1", Lang.Vue).first.any { it.type == Type.Keyword })
    }

    @Test fun regularExpressionsAndDivision() {
        has(Lang.Script, "a.replace(/['\"]/g, b) // c", "/['\"]/g" to Type.Str, "// c" to Type.Comment)
        hasNot(Lang.Script, "a / b / c", "/ b /" to Type.Str)
    }

    @Test fun lifetimesAreNoText() {
        has(Lang.Rust, "fn a<'a>(x: &'a str) { 'x'; '\\n' }", "'x'" to Type.Str, "'\\n'" to Type.Str, "fn" to Type.Keyword)
        assertEquals(2, colours(Lang.Rust, "fn a<'a>(x: &'a str) { 'x'; '\\n' }").count { it.second == Type.Str })
    }

    @Test fun aDiffForgetsOpenTextButNotComments() {
        val open = Syntax.tokens("x = \"\"\"", Lang.Python).second
        assertTrue(open.quote != null)
        assertNull(open.withoutStrings().quote)
        assertTrue(Syntax.tokens("/* a", Lang.Kotlin).second.withoutStrings().inBlock)
    }

    /** Whatever the text, stretches are in order, inside the line and never empty. */
    @Test fun anyTextInAnyLanguageGivesValidStretches() {
        val bits = listOf("\"", "'", "`", "\"\"\"", "'''", "/*", "*/", "<!--", "-->", "<", ">", "</script", "<script>", "<?php", "?>", "<<EOF", "EOF",
            "\\", "/", "#", "$", "\${", "{", "}", "[", "]]", ":", ": ", "=", "- ", "|", "@", "a", "If", "1.", "é", "😀", " ", "&amp;", "<![CDATA[", "\n", "\n", "--[[", "'''")
        val random = java.util.Random(7)
        repeat(400) {
            val source = (0..random.nextInt(40)).joinToString("") { bits[random.nextInt(bits.size)] }
            for (lang in Lang.entries) {
                var state = if (random.nextBoolean()) Syntax.start(lang) else Syntax.State()
                for (line in source.split('\n')) {
                    val (tokens, next) = Syntax.tokens(line, lang, state)
                    state = next
                    var at = 0
                    tokens.forEach {
                        assertTrue("$lang <$line> $it", it.start >= at && it.end > it.start && it.end <= line.length)
                        at = it.end
                    }
                }
            }
        }
    }

    /** One line of a megabyte must not take the square of its length. */
    @Test(timeout = 20_000) fun manyOpenShellBracketsStayFast() {
        for (bit in listOf("\${\"}", "\${'}", "\${\"\$(}", "\${a\"} ")) Syntax.tokens(bit.repeat(199_000 / bit.length), Lang.Shell)
    }

    @Test fun aLineTooLongToColourIsLeftPlain() {
        val open = Syntax.tokens("/* a", Lang.Kotlin).second
        assertEquals(emptyList<Token>() to open, Syntax.tokens("a".repeat(Syntax.MAX_LINE + 1), Lang.Kotlin, open))
    }

    @Test(timeout = 60_000) fun hugeLinesStayFast() {
        for (bit in listOf("'", "/", "a:", "a ", "<", "\"", "(", "$" + "{", "<<a ", "&", "[", "#", "\"$(", "$$", "/*", "<<", "<a ", "`")) {
            val line = bit.repeat(200_000 / bit.length)
            for (lang in Lang.entries) Syntax.tokens(line, lang, Syntax.start(lang))
        }
    }
}
