package io.celox.leitstand.ui.backup

import android.graphics.Bitmap
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import io.celox.leitstand.agents.Shortcut
import io.celox.leitstand.backup.LocalComputer
import io.celox.leitstand.backup.Phone
import io.celox.leitstand.iterm.Tool
import io.celox.leitstand.ledger.DayUse
import io.celox.leitstand.ledger.Machine
import io.celox.leitstand.ui.theme.LeitstandTheme
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "de-w411dp-h891dp-xhdpi")
class BackupScreenTest {
    @get:Rule val compose = createComposeRule()
    @get:Rule val tmp = TemporaryFolder()
    private val mac = "a".repeat(32)
    private fun phone(name: String) = Phone(name, LocalComputer(tmp.newFolder(name + "-home")), tmp.root)

    private fun filled() = phone("old").apply {
        runBlocking {
            addHost(); addHost("Werkstatt", "werkstatt.lan")
            ledger.add(Machine(mac, "MacBook"))
            ledger.take(mac, "s", (1..9).map { DayUse(mac, "2026-12-0$it", "claude", "claude-opus-5-6", "shop", output = 5, requests = 1) }, true)
            commands.set(Tool.Claude, "claude --dangerously-skip-permissions --model opus")
            commands.set(Tool.Codex, "OPENAI_API_KEY=abc123 codex")
            shortcuts.save(Shortcut("1", "Tests", "Lass alle Tests laufen"))
        }
    }

    private fun show(p: Phone) {
        compose.setContent { LeitstandTheme(darkTheme = true) { val h by p.hosts.hosts.collectAsState(emptyList()); BackupScreen(p.backups, h) {} } }
        compose.waitForIdle()
    }

    private fun shot(name: String) {
        compose.waitForIdle()
        val bitmap = compose.onRoot().captureToImage().asAndroidBitmap()
        if (System.getenv("LEITSTAND_SCREENSHOTS") != "1") return
        File("build/screenshots").apply { mkdirs() }.resolve("check-backup-$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun waitText(t: String) = compose.waitUntil(5_000) { compose.onAllNodes(hasText(t, substring = true)).fetchSemanticsNodes().isNotEmpty() }

    @Test fun itSaysWhatIsInTheBackupAndWhatStayedOut() {
        val p = filled()
        show(p)
        waitText("Verlauf von 9 Tagen, 2 Rechner (Name, Adresse, Benutzer), 1 Startbefehl und 1 Kürzel.")
        compose.onNodeWithText("claude --dangerously-skip-permissions --model opus").assertExists()
        compose.onNodeWithText("OPENAI_API_KEY", substring = true).assertDoesNotExist()
        waitText("nach einem Passwort oder Schlüssel aussieht: Codex")
        shot("top")
        compose.onNodeWithTag(BACKUP_NAMED_TAG).assertIsOff().performClick().assertIsOn()
        assertTrue(p.prefs.named.value)
        val id = runBlocking { p.hosts.hosts.first() }.first { it.label == "MacBook" }.id
        compose.onNodeWithTag(backupAutoTag(id)).performScrollTo().assertIsOff().performClick()
        compose.waitUntil(20_000) { p.prefs.saved.value[id] != null }
        waitText("Gesichert gerade eben")
        shot("saved")
    }

    @Test fun aReadBackupIsShownBeforeAnythingHappensAndCommandsStartUnticked() {
        val file = runBlocking { filled().export() }
        val p = phone("new")
        show(p)
        runBlocking { p.backups.open(file.inputStream(), "leitstand-2026-12-30.json") }
        waitText("9 Tage mit neuen Zahlen")
        shot("draft")
        compose.onNodeWithText("MacBook").assertIsOn()
        compose.onNodeWithText("Claude Code").performScrollTo().assertIsOff()
        compose.onNodeWithText("Tests (wird sofort gesendet)").performScrollTo().assertIsOff().performClick().assertIsOn()
        compose.onNodeWithText("claude --dangerously-skip-permissions --model opus", useUnmergedTree = true).assertExists()
        assertEquals(0, runBlocking { p.hosts.hosts.first() }.size)
        compose.onNodeWithText("Werkstatt").performScrollTo().performClick()
        compose.onNodeWithTag(BACKUP_TAKE_TAG).performScrollTo().performClick()
        waitText("Übernommen: 9 Tage, 1 Rechner, 0 Startbefehle, 1 Kürzel. Die neuen Rechner brauchen noch einen Schlüssel")
        assertEquals(listOf("MacBook"), runBlocking { p.hosts.hosts.first() }.map { it.label })
        assertEquals("claude", p.commands.commandFor(Tool.Claude))
    }

    @Test fun foreignDataAsksWhichComputerItIs() {
        val p = filled()
        show(p)
        runBlocking { p.backups.open(EXAMPLE.byteInputStream(), "leitstand-import.json") }
        waitText("Welcher Rechner ist „MacBook“?")
        compose.onNodeWithTag(BACKUP_TAKE_TAG).performScrollTo().assertIsNotEnabled()
        compose.onNodeWithText("MacBook").performClick()
        compose.onNodeWithTag(BACKUP_TAKE_TAG).performScrollTo().assertIsEnabled()
        shot("foreign")
    }

    @Test fun nothingNewIsSaid() {
        val p = filled()
        val file = runBlocking { p.export() }
        show(p)
        runBlocking { p.backups.open(file.inputStream(), "x.json") }
        waitText("Alles aus dieser Sicherung ist schon da.")
        compose.onNodeWithTag(BACKUP_TAKE_TAG).assertDoesNotExist()
        compose.onNodeWithText("Verwerfen").performClick()
        waitText("Exportieren")
    }
}
