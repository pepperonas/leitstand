package io.celox.leitstand.iterm

import org.junit.Assert.assertEquals
import org.junit.Test

class PromptDraftsTest {
    @Test fun storesAndIsolatesDraftsPerHostAndTab() {
        val drafts = PromptDrafts()
        drafts.set(1L, "tab-a", "fix login race")
        drafts.set(1L, "tab-b", "update readme")
        drafts.set(2L, "tab-a", "deploy staging")

        assertEquals("fix login race", drafts.get(1L, "tab-a"))
        assertEquals("update readme", drafts.get(1L, "tab-b"))
        assertEquals("deploy staging", drafts.get(2L, "tab-a"))
        assertEquals("", drafts.get(2L, "tab-missing"))
    }

    @Test fun emptyStringAndClearRemoveDraft() {
        val drafts = PromptDrafts()
        drafts.set(1L, "tab-a", "hello")
        drafts.set(1L, "tab-a", "")
        assertEquals("", drafts.get(1L, "tab-a"))

        drafts.set(1L, "tab-b", "   ")
        // Whitespace-only input is kept while typing until explicitly emptied or cleared.
        assertEquals("   ", drafts.get(1L, "tab-b"))
        drafts.clear(1L, "tab-b")
        assertEquals("", drafts.get(1L, "tab-b"))
    }

    @Test fun clearHostAndRetainTabsDropOnlyGoneSessions() {
        val drafts = PromptDrafts()
        drafts.set(1L, "t1", "keep me")
        drafts.set(1L, "t2", "closed tab")
        drafts.set(2L, "t1", "other host")

        drafts.retainTabs(1L, setOf("t1"))
        assertEquals("keep me", drafts.get(1L, "t1"))
        assertEquals("", drafts.get(1L, "t2"))
        assertEquals("other host", drafts.get(2L, "t1"))

        drafts.clearHost(2L)
        assertEquals("", drafts.get(2L, "t1"))
        assertEquals("keep me", drafts.get(1L, "t1"))
    }

    @Test fun lruEvictsOldestEntriesBeyondCap() {
        val drafts = PromptDrafts()
        for (i in 0 until PromptDrafts.MAX_ENTRIES + 10) {
            drafts.set(1L, "tab-$i", "draft-$i")
        }
        assertEquals("", drafts.get(1L, "tab-0"))
        assertEquals("", drafts.get(1L, "tab-9"))
        assertEquals("draft-10", drafts.get(1L, "tab-10"))
        assertEquals(
            "draft-${PromptDrafts.MAX_ENTRIES + 9}",
            drafts.get(1L, "tab-${PromptDrafts.MAX_ENTRIES + 9}"),
        )
    }
}
