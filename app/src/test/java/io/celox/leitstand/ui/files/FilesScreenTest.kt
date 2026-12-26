package io.celox.leitstand.ui.files

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.swipeRight
import androidx.compose.ui.test.hasText
import androidx.core.content.IntentCompat
import androidx.test.core.app.ApplicationProvider
import io.celox.leitstand.data.HostEntity
import io.celox.leitstand.files.FakeRemoteFiles
import io.celox.leitstand.files.FileCache
import io.celox.leitstand.files.FilesOpener
import io.celox.leitstand.files.OpenedFiles
import io.celox.leitstand.ssh.RemoteEntry
import io.celox.leitstand.ui.theme.LeitstandTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

@RunWith(RobolectricTestRunner::class)
class FilesScreenTest {
    @get:Rule val compose = createComposeRule()
    @get:Rule val tmp = TemporaryFolder()

    private val home = "/Users/alex"
    private val md = """
        # Projekt Leitstand

        Ein Absatz mit **fett**.

        | Spalte | Wert |
        |---|---|
        | Tests | grün |

        ```
        ./gradlew test
        ```
    """.trimIndent().toByteArray()

    private val fake = FakeRemoteFiles(
        contents = mapOf("$home/p/README.md" to md),
        dirs = mapOf(
            home to listOf(
                RemoteEntry("p", "$home/p", true, 0, 0),
                RemoteEntry(".zshrc", "$home/.zshrc", false, 10, 0),
            ),
            "$home/p" to listOf(RemoteEntry("README.md", "$home/p/README.md", false, md.size.toLong(), 1_700_000_000)),
        ),
    )
    private val host = HostEntity(id = 1, label = "studio", hostname = "mac.local", port = 22, username = "alex", keyId = 1)

    /**
     * FileProvider keeps its path strategy in a static map, built from the first context's cache
     * dir; every Robolectric test gets a fresh data dir, so a strategy from an earlier test would
     * point elsewhere. On a device there is one cache dir for the process.
     */
    @org.junit.Before
    fun forgetFileProviderStrategies() {
        val f = androidx.core.content.FileProvider::class.java.getDeclaredField("sCache")
        f.isAccessible = true
        synchronized(f.get(null)!!) { (f.get(null) as HashMap<*, *>).clear() }
    }

    private fun show(): FilesViewModel {
        val vm = FilesViewModel(1, FilesOpener { _, _ -> OpenedFiles(host, fake, null) }, FileCache(tmp.newFolder("remote-files")))
        compose.setContent { LeitstandTheme(darkTheme = true) { FilesScreen(vm, onBack = {}) } }
        return vm
    }

    @Test
    fun browsesIntoAFolderAndRendersMarkdown() {
        show()
        compose.waitUntil(5_000) { compose.onAllNodes(androidx.compose.ui.test.hasText("p")).fetchSemanticsNodes().isNotEmpty() }
        // Hidden files stay hidden until asked for.
        compose.onNodeWithText(".zshrc").assertDoesNotExist()
        compose.onNodeWithContentDescription("Show hidden files").performClick()
        compose.onNodeWithText(".zshrc").assertIsDisplayed()

        compose.onNodeWithTag(fileEntryTag("$home/p")).performClick()
        compose.waitUntil(5_000) { compose.onAllNodes(androidx.compose.ui.test.hasTestTag(fileEntryTag("$home/p/README.md"))).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithTag(fileEntryTag("$home/p/README.md")).performClick()

        compose.waitUntil(5_000) { compose.onAllNodes(androidx.compose.ui.test.hasTestTag(MARKDOWN_VIEW_TAG)).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Projekt Leitstand").assertIsDisplayed()
        compose.onNodeWithText("grün").assertIsDisplayed()
        compose.onNodeWithText("./gradlew test").assertIsDisplayed()
        compose.onNodeWithContentDescription("Share").assertIsDisplayed()
        compose.onNodeWithContentDescription("Save").assertIsDisplayed()
    }

    @Test
    fun shareIntentGrantsReadOnAProviderUriWithTheFilesMimeType() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val file = File(context.cacheDir, "${FileCache.DIR}/1/k/Rechnung.pdf").apply { parentFile!!.mkdirs(); writeText("%PDF") }
        val chooser = FileIntents.share(context, file)
        val send = IntentCompat.getParcelableExtra(chooser, Intent.EXTRA_INTENT, Intent::class.java)!!
        assertEquals(Intent.ACTION_SEND, send.action)
        assertEquals("application/pdf", send.type)
        val uri = IntentCompat.getParcelableExtra(send, Intent.EXTRA_STREAM, Uri::class.java)!!
        assertEquals("content", uri.scheme)
        assertEquals("io.celox.leitstand.files", uri.authority)
        assertTrue(send.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION != 0)
    }

    @Test
    fun filesOutsideTheFetchedFolderCannotBeShared() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val secret = File(context.filesDir, "vault.bin").apply { writeText("x") }
        try {
            FileIntents.uriFor(context, secret)
            org.junit.Assert.fail("FileProvider handed out a URI outside remote-files")
        } catch (_: IllegalArgumentException) {
        }
    }

    @Test
    fun theUploadButtonShrinksToItsIconOnceTheListScrolls() {
        val many = (1..40).map { RemoteEntry("f$it.txt", "$home/f$it.txt", false, 10, 0) }
        val big = FakeRemoteFiles(dirs = mapOf(home to many))
        val vm = FilesViewModel(1, FilesOpener { _, _ -> OpenedFiles(host, big, null) }, FileCache(tmp.newFolder("remote-files")))
        compose.setContent { LeitstandTheme(darkTheme = true) { FilesScreen(vm, onBack = {}) } }
        compose.waitUntil(5_000) { compose.onAllNodes(hasText("f1.txt")).fetchSemanticsNodes().isNotEmpty() }
        // Expanded: the label names the action, the icon stays silent.
        compose.onNodeWithText("Upload", useUnmergedTree = true).assertExists()
        compose.onNodeWithContentDescription("Upload").assertDoesNotExist()

        compose.onNodeWithTag(FILES_LIST_TAG).performScrollToIndex(30)
        compose.waitForIdle()
        // Collapsed: the label is gone, so the icon carries the name.
        compose.onNodeWithText("Upload", useUnmergedTree = true).assertDoesNotExist()
        compose.onNodeWithContentDescription("Upload").assertIsDisplayed()

        compose.onNodeWithTag(FILES_LIST_TAG).performScrollToIndex(0)
        compose.waitForIdle()
        compose.onNodeWithText("Upload", useUnmergedTree = true).assertExists()
    }

    @Test
    fun sortsByDateAndSearchesAcrossSubfolders() {
        val tree = FakeRemoteFiles(
            dirs = mapOf(
                home to listOf(
                    RemoteEntry("sub", "$home/sub", true, 0, 1_700_000_000),
                    RemoteEntry("alpha.txt", "$home/alpha.txt", false, 10, 1_700_000_100),
                    RemoteEntry("zeta.txt", "$home/zeta.txt", false, 20, 1_700_000_900),
                ),
                "$home/sub" to listOf(
                    RemoteEntry("deep_zeta.md", "$home/sub/deep_zeta.md", false, 40, 1_700_001_500),
                ),
            ),
        )
        val vm = FilesViewModel(1, FilesOpener { _, _ -> OpenedFiles(host, tree, null) }, FileCache(tmp.newFolder("rf-ui")))
        compose.setContent { LeitstandTheme(darkTheme = true) { FilesScreen(vm, onBack = {}) } }
        compose.waitUntil(5_000) { compose.onAllNodes(hasText("alpha.txt")).fetchSemanticsNodes().isNotEmpty() }

        // Default is Name (A–Z): alpha.txt sits above zeta.txt.
        assertTrue(
            compose.onNodeWithTag(fileEntryTag("$home/alpha.txt")).fetchSemanticsNode().boundsInRoot.top <
                compose.onNodeWithTag(fileEntryTag("$home/zeta.txt")).fetchSemanticsNode().boundsInRoot.top,
        )

        // Switch to Date (newest first): zeta.txt moves above alpha.txt while folder "sub" stays at top.
        compose.onNodeWithTag(FILES_SORT_TAG).performClick()
        compose.onNodeWithTag(fileSortOptionTag(FileSort.DATE_DESC)).performClick()
        compose.waitForIdle()
        val subTop = compose.onNodeWithTag(fileEntryTag("$home/sub")).fetchSemanticsNode().boundsInRoot.top
        val zetaTop = compose.onNodeWithTag(fileEntryTag("$home/zeta.txt")).fetchSemanticsNode().boundsInRoot.top
        val alphaTop = compose.onNodeWithTag(fileEntryTag("$home/alpha.txt")).fetchSemanticsNode().boundsInRoot.top
        assertTrue(subTop < zetaTop && zetaTop < alphaTop)

        // Search filters current folder immediately, then finds subfolder matches on demand.
        compose.onNodeWithTag(FILES_SEARCH_BUTTON_TAG).performClick()
        compose.onNodeWithTag(FILES_SEARCH_INPUT_TAG).performTextInput("zeta")
        compose.waitForIdle()
        compose.onNodeWithText("alpha.txt").assertDoesNotExist()
        compose.onNodeWithText("zeta.txt").assertIsDisplayed()

        compose.onNodeWithTag(FILES_SEARCH_SUBFOLDERS_TAG).performClick()
        compose.waitUntil(5_000) { compose.onAllNodes(hasText("deep_zeta.md")).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("deep_zeta.md").assertIsDisplayed()
        compose.onNodeWithText("sub · ", substring = true).assertIsDisplayed()
    }

    private val shots = "/tmp/s/falke"
    private val png = java.io.ByteArrayOutputStream().also {
        android.graphics.Bitmap.createBitmap(4, 4, android.graphics.Bitmap.Config.ARGB_8888).compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)
    }.toByteArray()

    private fun showOpened(vararg paths: String, onBack: () -> Unit): FilesViewModel {
        val names = listOf("a.png", "b.png")
        val files = FakeRemoteFiles(
            contents = names.associate { "$shots/$it" to png },
            dirs = mapOf(shots to names.map { RemoteEntry(it, "$shots/$it", false, png.size.toLong(), 0) }),
        )
        val vm = FilesViewModel(1, FilesOpener { _, _ -> OpenedFiles(host, files, null) }, FileCache(tmp.newFolder()), paths.toList())
        compose.setContent { LeitstandTheme(darkTheme = true) { FilesScreen(vm, onBack) } }
        return vm
    }
    private fun waitFor(tag: String) = compose.waitUntil(5_000) {
        compose.onAllNodes(androidx.compose.ui.test.hasTestTag(tag)).fetchSemanticsNodes().isNotEmpty()
    }

    /** Folder from a session: previews, a picture, a swipe to the next, and back to the previews. */
    @Test fun aFolderOfPicturesIsAGridAndSwipesFromOneToTheNext() {
        var left = 0
        val vm = showOpened(shots) { left++ }
        waitFor(fileEntryTag("$shots/a.png"))
        compose.onNodeWithTag(PICTURE_GRID_TAG).assertIsDisplayed()
        compose.onNodeWithTag(fileEntryTag("$shots/a.png")).performClick()
        waitFor(IMAGE_VIEW_TAG)
        compose.onNodeWithText("1 of 2").assertIsDisplayed()
        compose.onNodeWithTag(IMAGE_VIEW_TAG).performTouchInput { swipeLeft() }
        compose.waitUntil(5_000) { (vm.ui.value.viewer as? ViewerState.Ready)?.entry?.name == "b.png" }
        compose.waitForIdle()
        compose.onNodeWithTag(IMAGE_VIEW_TAG).performTouchInput { swipeRight() }
        compose.waitUntil(5_000) { (vm.ui.value.viewer as? ViewerState.Ready)?.entry?.name == "a.png" }
        compose.onNodeWithContentDescription("Close").performClick()
        compose.onNodeWithTag(PICTURE_GRID_TAG).assertIsDisplayed()
        assertEquals(0, left)
        compose.onNodeWithTag(FILES_GRID_TAG).performClick()
        compose.onNodeWithTag(FILES_LIST_TAG).assertIsDisplayed()
    }

    @Test fun closingAPictureOpenedFromASessionReturnsToTheSession() {
        var left = 0
        showOpened("$shots/a.png") { left++ }
        waitFor(IMAGE_VIEW_TAG)
        compose.onNodeWithContentDescription("Close").performClick()
        assertEquals(1, left)
    }
}
