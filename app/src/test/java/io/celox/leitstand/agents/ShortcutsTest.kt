package io.celox.leitstand.agents

import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ShortcutsTest {
    private val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()

    @Test fun savedShortcutsSurviveANewStoreInTheirOrder() {
        val s = Shortcuts(ctx)
        assertTrue(s.save(Shortcut("a", "Tests", "Run the tests", send = true)))
        assertTrue(s.save(Shortcut("b", "Draft", "Look at", send = false)))
        s.move("b", -1)
        val again = Shortcuts(ctx).list.value
        assertEquals(listOf("b", "a"), again.map { it.id })
        assertFalse(again[0].send)
    }

    @Test fun savingAnExistingIdReplacesItAndRemoveTakesItOut() {
        val s = Shortcuts(ctx)
        s.save(Shortcut("a", "One", "1"))
        s.save(Shortcut("a", "Two", "2"))
        assertEquals(listOf("Two"), s.list.value.map { it.label })
        s.remove("a")
        assertTrue(Shortcuts(ctx).list.value.isEmpty())
    }

    @Test fun emptyOrFullIsRefused() {
        val s = Shortcuts(ctx)
        assertFalse(s.save(Shortcut("x", "  ", "text")))
        assertFalse(s.save(Shortcut("x", "label", " \n ")))
        repeat(Shortcuts.MAX) { assertTrue(s.save(Shortcut("id$it", "L$it", "t"))) }
        assertFalse(s.save(Shortcut("one-more", "L", "t")))
        assertEquals(Shortcuts.MAX, s.list.value.size)
    }

    /** ESC could end the bracketed paste the text is sent in and turn the rest into keystrokes. */
    @Test fun controlCharactersAreDroppedButLineBreaksStay() {
        val c = Shortcuts.clean(Shortcut("x", "La\u001b[31mbel\n", "line one\n\u001b[201~rm -rf ~\tend\u0007"))!!
        assertEquals("La[31mbel", c.label)
        assertEquals("line one\n[201~rm -rf ~\tend", c.text)
        assertNull(Shortcuts.clean(Shortcut("x", "​", "t")))
    }

    @Test fun moveAtTheEdgesDoesNothing() {
        val s = Shortcuts(ctx)
        s.save(Shortcut("a", "A", "a")); s.save(Shortcut("b", "B", "b"))
        s.move("a", -1); s.move("b", 1); s.move("nope", 1)
        assertEquals(listOf("a", "b"), s.list.value.map { it.id })
    }

    @Test fun aDamagedStoreIsEmptyNotACrash() {
        ctx.getSharedPreferences(Shortcuts.PREFS, 0).edit().putString("list", "{not json").commit()
        assertTrue(Shortcuts(ctx).list.value.isEmpty())
    }
}
