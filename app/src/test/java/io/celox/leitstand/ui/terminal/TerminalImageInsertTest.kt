package io.celox.leitstand.ui.terminal

import org.junit.Assert.assertEquals
import org.junit.Test

class TerminalImageInsertTest {
    private val a = "/home/u/.leitstand/images/leitstand-20261214-180509-a001.jpg"
    private val b = "/home/my user/.leitstand/images/leitstand-20261214-180509-a002.png"

    @Test fun typedJoinsEscapedPathsWithOneSpaceAndEndsWithOne() {
        assertEquals("$a /home/my\\ user/.leitstand/images/leitstand-20261214-180509-a002.png ", terminalImageInsert(listOf(a, b), false))
    }

    @Test fun bracketedWrapsEachPathAndEndsWithOneSpace() {
        assertEquals(
            "\u001B[200~$a\u001B[201~\u001B[200~/home/my\\ user/.leitstand/images/leitstand-20261214-180509-a002.png\u001B[201~ ",
            terminalImageInsert(listOf(a, b), true),
        )
    }

    @Test fun neverEndsWithEnter() {
        for (m in listOf(true, false)) assertEquals(false, terminalImageInsert(listOf(a), m).contains('\r') || terminalImageInsert(listOf(a), m).contains('\n'))
    }

    @Test fun noPathsInsertsNothing() {
        assertEquals("", terminalImageInsert(emptyList(), true))
        assertEquals("", terminalImageInsert(emptyList(), false))
    }
}
