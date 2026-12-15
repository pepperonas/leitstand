package io.celox.leitstand.session

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BracketedPasteTrackerTest {
    private fun feed(t: BracketedPasteTracker, s: String) = t.feed(s.toByteArray())
    private val on = "\u001B[?2004h"
    private val off = "\u001B[?2004l"

    @Test fun startsOff() = assertFalse(BracketedPasteTracker().enabled)

    @Test fun onThenOff() {
        val t = BracketedPasteTracker()
        feed(t, on); assertTrue(t.enabled)
        feed(t, off); assertFalse(t.enabled)
    }

    @Test fun textAroundTheSequenceIsIgnored() {
        val t = BracketedPasteTracker()
        feed(t, "prompt \u001B[1m\$ ${on}hello\r\n"); assertTrue(t.enabled)
        feed(t, "bye ${off}x"); assertFalse(t.enabled)
    }

    @Test fun sequenceSplitAtEveryPosition() {
        for (cut in 1 until on.length) {
            val t = BracketedPasteTracker()
            feed(t, on.substring(0, cut)); assertFalse("cut $cut", t.enabled)
            feed(t, on.substring(cut)); assertTrue("cut $cut", t.enabled)
            feed(t, off.substring(0, cut))
            feed(t, off.substring(cut)); assertFalse("cut $cut", t.enabled)
        }
    }

    @Test fun combinedModes() {
        val t = BracketedPasteTracker()
        feed(t, "\u001B[?1;2004h"); assertTrue(t.enabled)
        feed(t, "\u001B[?2004;1049l"); assertFalse(t.enabled)
        feed(t, "\u001B[?2004;1049h"); assertTrue(t.enabled)
        feed(t, "\u001B[?1;25;2004l"); assertFalse(t.enabled)
    }

    @Test fun otherModesDoNotChangeIt() {
        val t = BracketedPasteTracker()
        feed(t, "\u001B[?1049h\u001B[?25l\u001B[?12004h\u001B[?200h\u001B[2004h"); assertFalse(t.enabled)
        feed(t, on)
        feed(t, "\u001B[?1049l\u001B[?25h\u001B[?20041l\u001B[2004l"); assertTrue(t.enabled)
    }

    @Test fun anAbortedSequenceDoesNotLeakIntoTheNext() {
        val t = BracketedPasteTracker()
        feed(t, "\u001B[?2004x\u001B[?1h"); assertFalse(t.enabled)
        feed(t, "\u001B[?2004\u001B[?1h"); assertFalse(t.enabled)
        feed(t, "\u001B[?2004;\u001B[?5h"); assertFalse(t.enabled)
    }

    @Test fun lenLimitsWhatIsRead() {
        val t = BracketedPasteTracker()
        t.feed(on.toByteArray(), on.length - 1); assertFalse(t.enabled)
    }

    @Test fun hugeParameterDoesNotOverflowIntoTheMode() {
        val t = BracketedPasteTracker()
        feed(t, "\u001B[?" + "9".repeat(40) + "h"); assertFalse(t.enabled)
    }

    @Test fun fullResetSwitchesItOff() {
        val t = BracketedPasteTracker()
        feed(t, on); assertTrue(t.enabled)
        feed(t, "\u001Bc"); assertFalse(t.enabled)
    }

    @Test fun fullResetSplitAcrossReads() {
        val t = BracketedPasteTracker()
        feed(t, on)
        feed(t, "\u001B"); assertTrue(t.enabled)
        feed(t, "c"); assertFalse(t.enabled)
    }

    @Test fun otherEscapeSequencesDoNotReset() {
        val t = BracketedPasteTracker()
        feed(t, on)
        feed(t, "\u001B7\u001B8\u001B(B\u001Bd"); assertTrue(t.enabled)
    }
}
