package io.celox.leitstand.iterm

import io.celox.leitstand.iterm.SessionRef.Kind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SessionRefsTest {
    private val cwd = "/Users/alex/app"
    private fun line(s: String) = listOf(Run(s))
    private fun refs(vararg rows: String, cols: Int = 120, cwd: String? = this.cwd) =
        SessionRefs.mark(rows.map(::line), cols, cwd).flatMap { l -> l.mapNotNull { it.ref } }.distinct()
    private fun targets(vararg rows: String, cols: Int = 120) = refs(*rows, cols = cols).map { it.targets }

    /** The answer the feature was asked for with. */
    @Test fun aFolderALogAndALinkInAnAnswer() {
        val r = refs(
            "- Sicherheitsprüfung: abgelehnt (Details in /Users/alex/.claude/security/log.txt).",
            "Bilder von allen Seiten liegen in /private/tmp/claude-501/s/2600/scratchpad/falke.",
            "recap: Der GT3 RS ist live auf https://grandprix.celox.io. Als Nächstes brauche ich",
        )
        assertEquals(
            listOf(
                SessionRef(Kind.File, listOf("/Users/alex/.claude/security/log.txt")),
                SessionRef(Kind.Folder, listOf("/private/tmp/claude-501/s/2600/scratchpad/falke")),
                SessionRef(Kind.Web, listOf("https://grandprix.celox.io")),
            ),
            r,
        )
    }

    @Test fun relativePathsNeedTheTabsFolder() {
        assertEquals(listOf(listOf("$cwd/src/Main.kt")), targets("Fehler in src/Main.kt:42:7, siehe dort"))
        assertEquals(listOf(listOf("/Users/alex/x/a.png")), targets("siehe ../x/a.png"))
        assertTrue(refs("Fehler in src/Main.kt", cwd = null).isEmpty())
        assertEquals(listOf(listOf("~/.claude/x/log.txt")), targets("Referenced file ../../../../../.claude/x/log.txt"))
    }

    @Test fun aToolCallNamesAFileWithoutAnyFolder() {
        assertEquals(SessionRef(Kind.Image, listOf("$cwd/shot 1.png")), refs("⏺ Read(shot 1.png)").single())
        assertEquals(listOf(listOf("$cwd/src/My File.md")), targets("⏺ Update(src/My File.md)"))
        assertTrue(refs("⏺ Read(src/…/a.kt)").isEmpty())
        assertTrue(refs("⏺ Read(3 files)").isEmpty())
    }

    @Test fun homeQuotesEscapesAndFileUrls() {
        assertEquals(listOf(listOf("~/Bilder/a.png")), targets("in ~/Bilder/a.png"))
        assertEquals(listOf(listOf("/Users/alex/Meine Bilder/a b.png")), targets("open '/Users/alex/Meine Bilder/a b.png'"))
        assertEquals(listOf(listOf("/Users/alex/Meine Bilder/a.png")), targets("open /Users/alex/Meine\\ Bilder/a.png"))
        assertEquals(listOf(listOf("/tmp/x/a b.png")), targets("file:///tmp/x/a%20b.png"))
    }

    @Test fun ordinaryTextIsLeftAlone() {
        for (s in listOf(
            "und/oder 1/2 24/7 an/aus", "/code-review ultra", "GET /api/health liefert 200", "origin/main ist weiter",
            "http://localhost:3000/x", "http://127.0.0.1:8080", "https://", "example.com/a/readme.md", "Version 0.26.1",
            "/tmp", "~/", "/private/tmp/claude-501/…/falke",
        )) assertEquals(s, emptyList<SessionRef>(), refs(s))
    }

    @Test fun bracketsAndPunctuationAroundALinkAreNotPartOfIt() {
        assertEquals(listOf(listOf("https://a.io/x_(y)")), targets("(https://a.io/x_(y)),"))
        assertEquals(listOf(listOf("https://a.io/?q=1&b=2")), targets("„https://a.io/?q=1&b=2“."))
    }

    /** A path that fills the row to the last column goes on in the next one, indented or not. */
    @Test fun aWrappedPathIsReadAcrossRows() {
        val a = "siehe /Users/alex/app/src/ma"
        val lines = SessionRefs.mark(listOf(line(a), line("  in/Main.kt und mehr")), a.length, cwd)
        val first = lines[0].mapNotNull { it.ref }.single()
        assertEquals(listOf("/Users/alex/app/src/main/Main.kt", "/Users/alex/app/src/ma"), first.targets)
        assertEquals("in/Main.kt", lines[1].single { it.ref != null }.text)
        assertEquals(first, lines[1].single { it.ref != null }.ref)
        // Three rows, and a row that is not full ends it.
        assertEquals("/tmp/aaaa/bbbbbbbbbbbbb/c.png", targets("/tmp/aaaa/bbb", "bbbbbbbbbb/c", ".png", cols = 13).first().first())
        assertEquals(listOf("/Users/alex/app/src/ma"), targets(a, "in/Main.kt", cols = a.length + 5).first())
    }

    @Test fun aFinishedNameAtTheEdgeDoesNotSwallowTheNextRow() {
        val a = "Bild: /tmp/x/a.png"
        assertEquals(listOf(listOf("/tmp/x/a.png")), targets(a, "Als Nächstes", cols = a.length))
        val u = "live auf https://a.io/x"
        assertEquals(listOf(listOf("https://a.io/x")), targets(u, "Als Nächstes", cols = u.length))
        assertEquals(listOf(listOf("https://a.io/x/y-z")), targets(u, "/y-z", cols = u.length))
    }

    @Test fun markingKeepsTextAndStyles() {
        val row = listOf(Run("siehe /tmp", bold = true), Run("/x/a.png dort", fg = Color.Palette(4)))
        val out = SessionRefs.mark(listOf(row), 80, cwd).single()
        assertEquals("siehe /tmp/x/a.png dort", out.joinToString("") { it.text })
        assertEquals(listOf("siehe " to true, "/tmp" to true, "/x/a.png" to false, " dort" to false), out.map { it.text to it.bold })
        assertEquals(listOf(false, true, true, false), out.map { it.ref != null })
        val plain = listOf(Run("nichts"))
        assertTrue(SessionRefs.mark(listOf(plain), 80, cwd).single() === plain)
    }

    @Test fun theListHasTheNewestFirstAndEachOnce() {
        val rows = listOf("/tmp/a/1.png", "/tmp/a/2.png", "nochmal /tmp/a/1.png").map(::line)
        assertEquals(listOf("/tmp/a/1.png", "/tmp/a/2.png"), SessionRefs.list(rows, 80, cwd).map { it.targets.first() })
        val folder = listOf("cd '/tmp/a/'", "cd /tmp/a/", "in /tmp/a.").map(::line)
        assertEquals(listOf("/tmp/a"), SessionRefs.list(folder, 80, cwd).map { it.targets.first() })
    }

    @Test fun manyOddRowsStayFast() {
        val rows = List(2000) { line("/tmp/" + "a/".repeat(80) + "((((" + "~/".repeat(20)) }
        val cpu = java.lang.management.ManagementFactory.getThreadMXBean()
        SessionRefs.mark(rows, 174, cwd)
        val t = cpu.currentThreadCpuTime
        SessionRefs.mark(rows, 174, cwd)
        val ms = (cpu.currentThreadCpuTime - t) / 1_000_000
        assertTrue("$ms ms", ms < 1_000)
    }

    /** `[Image #20]` only where the picture can be had. */
    @Test fun pastedPicturesAreMarkedWhenAskedFor() {
        val rows = listOf(line("❯ [Image #20] siehe [Image #3]"), line("Issue #4 und [Image #N]"))
        assertTrue(SessionRefs.list(rows, 80, cwd).isEmpty())
        val found = SessionRefs.mark(rows, 80, cwd, pasted = true).flatten().mapNotNull { it.ref }
        assertEquals(listOf(20, 3), found.map { it.number })
        assertEquals(null, refs("in /tmp/x/20.png").single().number)
    }
}
