package io.celox.leitstand

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** One thing has one name, and the same punctuation, on every screen. */
class WordingTest {
    private fun texts(folder: String): Map<String, String> =
        Regex("""<(string|plurals) name="([^"]+)"[^>]*>(.*?)</\1>""", RegexOption.DOT_MATCHES_ALL)
            .findAll(File("src/main/res/$folder/strings.xml").readText())
            .associate { it.groupValues[2] to it.groupValues[3] }
            .also { check(it.size > 300) { "only ${it.size} texts found in $folder" } }

    private fun offending(folder: String, pattern: String) =
        texts(folder).filterValues { Regex(pattern).containsMatchIn(it) }.keys.toList()

    @Test fun germanUsesOneWordPerThing() {
        // Hilfsdienst, Sitzung, Hochladen, Hostschlüssel, Kontingent
        assertEquals(emptyList<String>(),
            offending("values-de", "Hilfsprogramm|Helfer|Session|Upload|Host-Schlüssel|Quota|Noch einmal$"))
    }

    @Test fun ellipsesAndDashesAreSetTheSameWay() {
        assertEquals(emptyList<String>(), offending("values-de", """\w…| — |\.\.\."""))
        assertEquals(emptyList<String>(), offending("values", """\w …|\.\.\."""))
    }

    @Test fun anAgentRunsEverywhere() {
        for (key in listOf("status_running", "status_also_running", "status_short_running", "iterm_status_running")) {
            assertTrue(key, Regex("läuft|laufen").containsMatchIn(texts("values-de").getValue(key)))
            assertTrue(key, "running" in texts("values").getValue(key))
        }
    }
}
