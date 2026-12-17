package io.celox.leitstand.ui.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.celox.leitstand.agents.Shortcuts
import io.celox.leitstand.ui.shortcuts.SHORTCUT_DELETE_TAG
import io.celox.leitstand.ui.shortcuts.SHORTCUT_LABEL_TAG
import io.celox.leitstand.ui.shortcuts.SHORTCUT_SAVE_TAG
import io.celox.leitstand.ui.shortcuts.SHORTCUT_SEND_TAG
import io.celox.leitstand.ui.shortcuts.SHORTCUT_TEXT_TAG
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "de")
class ShortcutsSectionTest {
    @get:Rule val compose = createComposeRule()
    private val store = Shortcuts(ApplicationProvider.getApplicationContext())

    @Test fun examplesThenAddEditAndDelete() {
        compose.setContent { Column { ShortcutsSection(store) } }
        compose.onNodeWithTag(SHORTCUTS_EXAMPLES_TAG).performClick()
        assertEquals(listOf("Tests laufen lassen", "Committen", "/compact"), store.list.value.map { it.label })
        compose.onNodeWithTag(SHORTCUTS_EXAMPLES_TAG).assertDoesNotExist()

        compose.onNodeWithTag(SHORTCUTS_ADD_TAG).performClick()
        compose.onNodeWithTag(SHORTCUT_LABEL_TAG).performTextInput("Prüfen")
        compose.onNodeWithTag(SHORTCUT_TEXT_TAG).performTextInput("Schau dir die Änderung an")
        compose.onNodeWithTag(SHORTCUT_SEND_TAG).performClick()
        compose.onNodeWithTag(SHORTCUT_SAVE_TAG).performClick()
        val added = store.list.value.last()
        assertEquals("Prüfen", added.label)
        assertFalse("switched to „ins Eingabefeld“", added.send)

        compose.onNodeWithTag(settingsShortcutTag(added.id)).performClick()
        compose.onNodeWithTag(SHORTCUT_DELETE_TAG).performClick()
        assertTrue(store.list.value.none { it.id == added.id })
    }

    @Test fun saveStaysOffUntilBothFieldsHaveText() {
        compose.setContent { Column { ShortcutsSection(store) } }
        compose.onNodeWithTag(SHORTCUTS_ADD_TAG).performClick()
        compose.onNodeWithTag(SHORTCUT_LABEL_TAG).performTextInput("Nur Name")
        compose.onNodeWithTag(SHORTCUT_SAVE_TAG).performClick()
        assertTrue(store.list.value.isEmpty())
        compose.onNodeWithTag(SHORTCUT_LABEL_TAG).assertExists() // the dialog stays open
    }
}
