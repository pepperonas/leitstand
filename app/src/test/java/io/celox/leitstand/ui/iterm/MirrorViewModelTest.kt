package io.celox.leitstand.ui.iterm

import android.os.Looper
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import io.celox.leitstand.R
import io.celox.leitstand.data.HostEntity
import io.celox.leitstand.ui.UiText
import io.celox.leitstand.iterm.BridgeEvent
import io.celox.leitstand.iterm.BridgeProtocol
import io.celox.leitstand.iterm.BridgeRegistry
import io.celox.leitstand.iterm.BridgeState
import io.celox.leitstand.iterm.Status
import io.celox.leitstand.iterm.FrameAnsi
import io.celox.leitstand.iterm.ItermBridge
import io.celox.leitstand.iterm.PromptDrafts
import io.celox.leitstand.iterm.Tool
import io.celox.leitstand.images.AttachmentKind
import io.celox.leitstand.images.UploadName
import io.celox.leitstand.images.ImagePrepareError
import io.celox.leitstand.images.PendingShare
import io.celox.leitstand.images.PreparedAttachment
import java.io.File
import io.celox.leitstand.session.FakeBackendFactory
import io.celox.leitstand.session.FakeCommandChannel
import io.celox.leitstand.session.FakeConnection
import io.celox.leitstand.session.FakeShellChannel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import java.time.Duration
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

@RunWith(RobolectricTestRunner::class)
class MirrorViewModelTest {
    private val main = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val io = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val host = HostEntity(id = 3, label = "mac", hostname = "mac", username = "m", keyId = 1)
    private val tabId = "w0t1p0:ABC"
    private val backends = FakeBackendFactory()
    private val channels = mutableListOf<FakeCommandChannel>()
    /** What the next upload command (every command after the helper's) gets; empty: never answers. */
    private val uploadQueue = java.util.concurrent.ConcurrentLinkedQueue<() -> FakeCommandChannel>()
    private val uploadChannels = java.util.concurrent.CopyOnWriteArrayList<FakeCommandChannel>()
    private val registry = BridgeRegistry({ h, _ ->
        val helper = FakeCommandChannel().also { channels += it }
        lateinit var conn: FakeConnection
        conn = FakeConnection(FakeShellChannel(), command = helper, commandFactory = {
            if (conn.commands.size == 1) helper
            else (uploadQueue.poll() ?: { FakeCommandChannel() })().also { uploadChannels += it }
        })
        ItermBridge(h.id, { conn }, io)
    }, clock = { now })
    private var now = 1_000_000L
    private val store = ViewModelStore()
    private val TABS = """{"op":"tabs","tabs":[{"id":"$tabId","window":0,"tab":1,"title":"claude","cwd":null,"tool":"claude","status":"waiting","cols":80,"rows":24}]}"""

    @After fun tearDown() {
        store.clear()
        registry.closeAll()
        channels.forEach { runCatching { it.remote.close() } }
        main.cancel()
        io.cancel()
    }

    private var share: PendingShare? = null
    private val sharedDrafts = PromptDrafts()

    private fun vm(initialPhoneFormat: Boolean = false): MirrorViewModel = ViewModelProvider.create(store, viewModelFactory {
        initializer {
            MirrorViewModel(
                host.id, tabId, registry, { if (it == host.id) host else null }, backends,
                prepare = { prepareFn(it) }, discard = { discarded += it.id; it.file.delete() },
                submitDelayMs = SUBMIT_DELAY, pendingShare = share, initialPhoneFormat = initialPhoneFormat,
                prepareFile = { u ->
                    preparedFiles += u.lastPathSegment!!
                    image(u.lastPathSegment!!).copy(ext = UploadName("pdf", "bericht"), kind = AttachmentKind.File, label = "Bericht.pdf")
                },
                promptDrafts = sharedDrafts,
            )
        }
    })[MirrorViewModel::class.java]

    private val discarded = mutableListOf<String>()
    private val preparedFiles = mutableListOf<String>()
    private var uploadNo = 0

    /** Names the image after the uri's last segment; a segment starting with "bad" is not an image. */
    private var prepareFn: suspend (android.net.Uri) -> PreparedAttachment = { defaultPrepare(it) }

    private fun image(name: String) =
        PreparedAttachment(name, File.createTempFile("att", ".jpg").also { it.deleteOnExit(); it.writeBytes(byteArrayOf(1, 2, 3, 4)) }, UploadName.Jpg, 4, null)

    private fun defaultPrepare(uri: android.net.Uri): PreparedAttachment {
        val name = uri.lastPathSegment!!
        if (name.startsWith("bad")) throw ImagePrepareError.NotAnImage()
        return image(name)
    }

    private fun uris(vararg names: String) = names.map { android.net.Uri.parse("content://t/$it") }

    private fun pathOf(n: Int) = "/home/u/.leitstand/images/leitstand-20261214-180509-a00$n.jpg"

    /** An upload the fake remote answers with the next path, running [onAnswer] first. */
    private fun answering(gate: java.util.concurrent.CountDownLatch? = null, onAnswer: () -> Unit = {}): () -> FakeCommandChannel = {
        val path = pathOf(++uploadNo)
        FakeCommandChannel().also { ch ->
            ch.onEndInput = { gate?.await(5, java.util.concurrent.TimeUnit.SECONDS); ch.remote.write("$path\n4\n".toByteArray()); ch.remoteExit(0); onAnswer() }
        }
    }

    private fun failing(): () -> FakeCommandChannel = {
        FakeCommandChannel().also { ch -> ch.onEndInput = { ch.remoteExit(1) } }
    }

    private fun sentTexts() = requests().filter { it.getString("op") == "send" }.map { it.getString("text") }

    private fun attached(vm: MirrorViewModel, vararg names: String) {
        vm.addImages(uris(*names))
        idleUntil("attached") { vm.attachments.value.size == names.size }
    }

    private fun collect(vm: MirrorViewModel) = mutableListOf<UiText>().also { l -> main.launch { vm.messages.collect { l += it } } }

    private fun idleUntil(what: String, cond: () -> Boolean) {
        val until = System.currentTimeMillis() + 5_000
        while (!cond()) {
            if (System.currentTimeMillis() > until) fail("timed out waiting for $what")
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(10))
            Thread.sleep(2)
        }
    }

    /** Advances the main looper's clock (delays, debounce) by [ms] and runs what is due. */
    private fun advance(ms: Long) {
        var left = ms
        while (left > 0) {
            val step = minOf(left, 50L)
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(step))
            left -= step
            Thread.sleep(1)
        }
    }

    private fun count(op: String) = requests().count { it.getString("op") == op }

    private val cmd get() = channels.last()

    private fun remote(line: String) { cmd.remote.write((line + "\n").toByteArray(Charsets.UTF_8)); cmd.remote.flush() }

    private fun requests(): List<JSONObject> =
        String(cmd.sent, Charsets.UTF_8).split('\n').filter { it.isNotBlank() }.map { JSONObject(it) }

    private fun frameJson(cols: Int, rows: Int, text: String) =
        """{"op":"frame","id":"$tabId","cols":$cols,"rows":$rows,"cursor":[1,0],"lines":[[{"t":"$text","fg":"#ff8800","b":true}]]}"""

    /** Opens the bridge, lets the helper say hello and waits for the view's watch request. */
    private fun connected(): MirrorViewModel {
        registry.ensure(host)
        val vm = vm()
        remote("""{"op":"hello","version":1,"iterm":"3.7.4"}""")
        remote(TABS)
        idleUntil("watch sent") { requests().any { it.getString("op") == "watch" && it.getString("id") == tabId } }
        idleUntil("ready") { registry.bridge(host.id)?.state?.value is io.celox.leitstand.iterm.BridgeState.Ready }
        return vm
    }

    private fun connectedWithManage(): MirrorViewModel {
        registry.ensure(host)
        val vm = vm()
        remote("""{"op":"hello","version":1,"iterm":"3.7.4","caps":["rename","close"]}""")
        remote(TABS)
        idleUntil("watch sent") { requests().any { it.getString("op") == "watch" && it.getString("id") == tabId } }
        idleUntil("caps") { vm.ui.value.caps == setOf("rename", "close") }
        return vm
    }

    @Test fun filesGoThroughTheFilePreparerAndKeepTheirKind() {
        val vm = vm()
        vm.addFiles(uris("doc"))
        idleUntil("attached") { vm.attachments.value.size == 1 }
        assertEquals(listOf("doc"), preparedFiles)
        assertEquals(AttachmentKind.File, vm.attachments.value.single().kind)
        assertEquals("Bericht.pdf", vm.attachments.value.single().label)
        vm.addImages(uris("pic"))
        idleUntil("both") { vm.attachments.value.size == 2 }
        assertEquals(listOf("doc"), preparedFiles)
    }

    @Test fun capsOfTheHelperReachTheUi() {
        val vm = connected()
        assertEquals(emptySet<String>(), vm.ui.value.caps)
        connectedWithManage()
    }

    @Test fun closingTheMirroredTabLeavesTheMirror() {
        val vm = connectedWithManage()
        var left = 0
        main.launch { vm.leave.collect { left++ } }
        vm.closeTab(tabId)
        idleUntil("close sent") { count("close") == 1 }
        val req = requests().single { it.getString("op") == "close" }
        assertEquals(tabId, req.getString("id"))
        remote("""{"op":"closed","req":"${req.getString("req")}","id":"$tabId"}""")
        idleUntil("left") { left == 1 }
    }

    @Test fun closingAnotherTabStaysAndAFailureIsReported() {
        val vm = connectedWithManage()
        var left = 0
        main.launch { vm.leave.collect { left++ } }
        val msgs = collect(vm)
        vm.closeTab("other")
        idleUntil("close sent") { count("close") == 1 }
        val req = requests().single { it.getString("op") == "close" }.getString("req")
        remote("""{"op":"closed","req":"$req","id":"other"}""")
        vm.renameTab(tabId, "Build")
        idleUntil("rename sent") { count("rename") == 1 }
        val r = requests().single { it.getString("op") == "rename" }
        assertEquals("Build", r.getString("name"))
        remote("""{"op":"error","code":"no_such_tab","message":"no such tab","id":"$tabId","req":"${r.getString("req")}"}""")
        idleUntil("message") { msgs.isNotEmpty() }
        assertEquals(R.string.tab_manage_gone, msgs.single().id)
        assertEquals(0, left)
    }

    @Test fun framesLandInAnEmulatorOfTheFrameSize() {
        val vm = connected()
        val json = frameJson(80, 24, "Grüße ✓ ⠋")
        remote(json)
        idleUntil("frame fed") { backends.created.isNotEmpty() && backends.created.last().fed.isNotEmpty() }
        val frame = (BridgeProtocol.parse(json) as BridgeEvent.FrameEvent).frame
        assertEquals(1, backends.created.size)
        assertEquals(80 to 24, vm.terminal.value!!.cols to vm.terminal.value!!.rows)
        assertArrayEquals(FrameAnsi.render(frame), backends.created.last().fed)
        assertEquals(MirrorStatus.Live, vm.ui.value.status)

        // A second frame of the same size sends only the incremental diff to the emulator.
        val json2 = frameJson(80, 24, "Grüße ✓ ⠙")
        val frame2 = (BridgeProtocol.parse(json2) as BridgeEvent.FrameEvent).frame
        val expectedBoth = FrameAnsi.render(frame) + FrameAnsi.render(frame2, frame)
        remote(json2)
        idleUntil("second frame fed") { backends.created.last().fed.size == expectedBoth.size }
        assertArrayEquals(expectedBoth, backends.created.last().fed)
    }

    @Test fun initialPhoneFormatIsLocalEvenOnFirstConnection() {
        registry.ensure(host)
        val vm = vm(initialPhoneFormat = true)
        assertTrue(vm.ui.value.phoneFormat)
        remote("""{"op":"hello","version":1,"iterm":"3.7.4"}""")
        remote(TABS)
        idleUntil("connected") { vm.ui.value.tabs.isNotEmpty() }
        advance(1000)
        assertEquals(0, count("resize"))
    }

    @Test fun siblingTabsAreInItermsOrderInUi() {
        val vm = connected()
        remote(
            """{"op":"tabs","tabs":[
                {"id":"$tabId","window":0,"tab":0,"title":"current","cwd":null,"tool":"claude","status":"running","cols":80,"rows":24},
                {"id":"other-done","window":0,"tab":1,"title":"done","cwd":null,"tool":"codex","status":"done","cols":80,"rows":24},
                {"id":"other-wait","window":0,"tab":2,"title":"ask","cwd":null,"tool":"agy","status":"waiting","cols":80,"rows":24}
            ]}""".replace("\n", ""),
        )
        idleUntil("sibling tabs exposed") { vm.ui.value.tabs.size == 3 }
        assertEquals(listOf(tabId, "other-done", "other-wait"), vm.ui.value.tabs.map { it.id })
    }

    @Test fun theCursorOfTheLastFrameIsExposedForPanning() {
        val vm = connected()
        remote("""{"op":"frame","id":"$tabId","cols":209,"rows":45,"cursor":[150,44],"lines":[]}""")
        idleUntil("cursor") { vm.cursor.value == (150 to 44) }
        assertEquals(150 to 44, vm.cursor.value)
    }

    @Test fun aNewFrameSizeRebuildsTheEmulator() {
        val vm = connected()
        remote(frameJson(80, 24, "a"))
        idleUntil("first frame") { backends.created.size == 1 && backends.created[0].fed.isNotEmpty() }
        val first = vm.terminal.value!!
        first.holdTerminal() // a screen still renders it
        remote(frameJson(60, 20, "b"))
        idleUntil("second emulator") { backends.created.size == 2 && backends.created[1].fed.isNotEmpty() }
        assertEquals(60 to 20, vm.terminal.value!!.cols to vm.terminal.value!!.rows)
        assertFalse("still rendered: not freed yet", backends.created[0].isClosed)
        first.dropTerminal()
        assertTrue("freed once the screen let go", backends.created[0].isClosed)
        // Same size again: the emulator is reused.
        remote(frameJson(60, 20, "c"))
        idleUntil("third frame") { String(backends.created[1].fed, Charsets.UTF_8).contains("c") }
        assertEquals(2, backends.created.size)
    }

    @Test fun phoneFormatNeverChangesTheRemoteWindow() {
        val vm = connected()
        for (on in listOf(true, false, true)) {
            vm.setPhoneFormat(on)
            advance(1000)
            assertEquals(on, vm.ui.value.phoneFormat)
        }
        remote("""{"op":"restored"}""")
        advance(16000)
        store.clear()
        advance(1000)
        assertEquals(0, count("resize"))
        assertEquals(0, count("restore"))
    }

    @Test fun leavingWithoutPhoneFormatDoesNotRestore() {
        connected()
        store.clear()
        shadowOf(Looper.getMainLooper()).idle()
        Thread.sleep(100)
        assertTrue(requests().none { it.getString("op") == "restore" })
    }

    @Test fun tabGoneShowsTabClosed() {
        val vm = connected()
        remote(frameJson(80, 24, "x"))
        idleUntil("live") { vm.ui.value.status == MirrorStatus.Live }
        remote("""{"op":"tab_gone","id":"$tabId"}""")
        idleUntil("tab gone") { vm.ui.value.status == MirrorStatus.TabGone }
    }

    @Test fun keyboardAndKeysAreTypedIntoTheTabInOrder() {
        val vm = connected()
        remote(frameJson(80, 24, "x"))
        idleUntil("emulator") { backends.created.isNotEmpty() }
        val ae = "ä€".toByteArray(Charsets.UTF_8) // 2 + 3 bytes, split mid-character
        backends.created.last().type(ae.copyOfRange(0, 1))
        backends.created.last().type(ae.copyOfRange(1, 3))
        backends.created.last().type(ae.copyOfRange(3, 5))
        vm.type(AgentKey.ShiftTab.text)
        var promptOk: Boolean? = null
        main.launch { promptOk = vm.send(promptPayload("hi")!!) }
        idleUntil("sends") { count("send") == 4 && promptOk != null }
        assertEquals(
            listOf("ä", "€", "\u001b[Z", "\u001b[200~hi\u001b[201~\r"),
            requests().filter { it.getString("op") == "send" }.map { it.getString("text") },
        )
        assertEquals(true, promptOk)
    }

    /** The input box of Claude Code 2.1.358 as it was on screen: suggestion and typed text differ only in the cursor. */
    private fun promptFrame(text: String, cursorX: Int): String {
        val rule = "─".repeat(60)
        return """{"op":"frame","id":"$tabId","cols":80,"rows":24,"cursor":[$cursorX,2],"lines":[[{"t":"⏺ Done."}],[{"t":"$rule"}],[{"t":"❯ $text"}],[{"t":"$rule"}],[{"t":"  ⏵⏵ auto mode on"}]]}"""
    }

    @Test fun enterTakesClaudesSuggestionOverAndSendsItInOneWrite() {
        val vm = connected()
        remote(tabsJson("done"))
        remote(promptFrame("fix add() in calc.py", cursorX = 2))
        idleUntil("suggestion") { vm.suggestedPrompt.value == "fix add() in calc.py" }
        vm.type(AgentKey.Enter.text)
        idleUntil("sent") { sentTexts().isNotEmpty() }
        assertEquals(listOf("\u001b[C\r"), sentTexts())
    }

    @Test fun enterStaysPlainOnTypedTextAndOutsideClaude() {
        val vm = connected()
        remote(tabsJson("done"))
        remote(promptFrame("fix add() in calc.py", cursorX = 2))
        idleUntil("suggestion") { vm.suggestedPrompt.value != null }
        remote(promptFrame("fix add() in calc.py", cursorX = 22))
        idleUntil("typed text") { vm.suggestedPrompt.value == null }
        vm.type(AgentKey.Enter.text)
        idleUntil("first") { sentTexts().size == 1 }
        remote(tabsJson("done").replace("\"tool\":\"claude\"", "\"tool\":\"shell\""))
        idleUntil("shell") { vm.ui.value.tool == Tool.Shell && registry.bridge(host.id)?.state?.value.let { it is BridgeState.Ready && it.tabs[0].tool == Tool.Shell } }
        remote(promptFrame("rm -r build", cursorX = 2))
        idleUntil("suggestion in a shell") { vm.suggestedPrompt.value == "rm -r build" }
        vm.type(AgentKey.Enter.text)
        idleUntil("second") { sentTexts().size == 2 }
        assertEquals(listOf("\r", "\r"), sentTexts())
    }

    @Test fun failedSendsReportFalseAndShowAMessage() {
        val vm = connected()
        val messages = mutableListOf<UiText>()
        main.launch { vm.messages.collect { messages += it } }
        registry.closeAll()
        idleUntil("disconnected") { vm.ui.value.status is MirrorStatus.Disconnected }
        var promptOk: Boolean? = null
        main.launch { promptOk = vm.send(promptPayload("lost?")!!) }
        idleUntil("prompt result") { promptOk != null }
        assertEquals(false, promptOk)
        vm.type(AgentKey.Enter.text)
        idleUntil("two messages") { messages.size == 2 }
        assertTrue(messages.all { it.id == R.string.mirror_send_failed })
    }

    @Test fun connectionLossShowsDisconnectedAndRetryOpensANewBridge() {
        val vm = connected()
        val firstBridge = registry.bridge(host.id)
        cmd.remoteExit(null)
        idleUntil("disconnected") { vm.ui.value.status is MirrorStatus.Disconnected }
        now += BridgeRegistry.MIN_GAP_MS // the retry button waits a short gap after the last attempt
        vm.reconnect(force = true)
        idleUntil("new bridge") { registry.bridge(host.id) !== firstBridge }
        remote("""{"op":"hello","version":1,"iterm":"3.7.4"}""")
        idleUntil("re-watched on the new bridge") { requests().any { it.getString("op") == "watch" } }
    }

    private companion object { const val SUBMIT_DELAY = 300L }

    @Test fun sendUploadsThenPastesThenSubmits() {
        val vm = connected()
        uploadQueue += answering(); uploadQueue += answering()
        attached(vm, "a", "b")
        var ok: Boolean? = null
        main.launch { ok = vm.sendPrompt("look") }
        idleUntil("block written") { count("send") == 1 }
        assertEquals(2, uploadChannels.size)
        assertEquals(imagePromptPayload("look", listOf(pathOf(1), pathOf(2)))!!.block, sentTexts()[0])
        advance(SUBMIT_DELAY - 100)
        assertEquals("Enter waits for the delay", 1, count("send"))
        advance(200)
        idleUntil("enter") { count("send") == 2 && ok != null }
        assertEquals(listOf(imagePromptPayload("look", listOf(pathOf(1), pathOf(2)))!!.block, "\r"), sentTexts())
        assertTrue(vm.attachments.value.isEmpty())
        assertEquals(listOf("a", "b"), discarded)
        assertEquals(true, ok)
        assertEquals(null, vm.upload.value)
    }

    @Test fun enterFailureClearsAndTellsTheUser() {
        val vm = connected()
        val messages = collect(vm)
        uploadQueue += answering()
        attached(vm, "a")
        var ok: Boolean? = null
        main.launch { ok = vm.sendPrompt("look") }
        idleUntil("block written") { count("send") == 1 }
        registry.closeAll()
        advance(SUBMIT_DELAY + 100)
        idleUntil("result") { ok != null }
        assertEquals(true, ok)
        assertTrue(vm.attachments.value.isEmpty())
        idleUntil("message") { messages.isNotEmpty() }
        assertEquals(listOf(R.string.image_prompt_enter_failed), messages.map { it.id })
    }

    @Test fun blockFailureKeepsEverything() {
        val vm = connected()
        val messages = collect(vm)
        uploadQueue += answering(onAnswer = { registry.closeAll() }) // the connection is gone once the upload is done
        attached(vm, "a")
        var ok: Boolean? = null
        main.launch { ok = vm.sendPrompt("look") }
        idleUntil("result") { ok != null }
        advance(SUBMIT_DELAY + 100)
        assertEquals(false, ok)
        assertEquals(0, count("send"))
        assertEquals(listOf("a"), vm.attachments.value.map { it.id })
        assertTrue(discarded.isEmpty())
        idleUntil("message") { messages.isNotEmpty() }
        assertEquals(listOf(R.string.mirror_send_failed), messages.map { it.id })
    }

    @Test fun keysTypedDuringTheDelayComeAfterEnter() {
        val vm = connected()
        uploadQueue += answering()
        attached(vm, "a")
        main.launch { vm.sendPrompt("look") }
        idleUntil("block written") { count("send") == 1 }
        vm.type("x")
        advance(SUBMIT_DELAY + 100)
        idleUntil("all written") { count("send") == 3 }
        assertEquals(listOf(imagePromptPayload("look", listOf(pathOf(1)))!!.block, "\r", "x"), sentTexts())
    }

    @Test fun failedUploadSendsNothingAndKeepsEverything() {
        val vm = connected()
        val messages = collect(vm)
        uploadQueue += answering(); uploadQueue += failing()
        attached(vm, "a", "b")
        var ok: Boolean? = null
        main.launch { ok = vm.sendPrompt("look") }
        idleUntil("result") { ok != null }
        assertEquals(false, ok)
        assertEquals(0, count("send"))
        assertEquals(listOf("a", "b"), vm.attachments.value.map { it.id })
        assertEquals(null, vm.upload.value)
        idleUntil("message") { messages.isNotEmpty() }
        advance(100)
        assertEquals(listOf(R.string.image_upload_failed_remote), messages.map { it.id })
    }

    @Test fun cancelSendsNothing() {
        val vm = connected()
        val messages = collect(vm)
        attached(vm, "a", "b") // the upload never answers
        var ok: Boolean? = null
        main.launch { ok = vm.sendPrompt("look") }
        idleUntil("uploading") { vm.upload.value != null }
        assertEquals(1, vm.upload.value!!.index)
        assertEquals(2, vm.upload.value!!.count)
        vm.cancelUpload()
        idleUntil("result") { ok != null }
        assertEquals(false, ok)
        assertEquals(null, vm.upload.value)
        assertEquals(0, count("send"))
        assertEquals(2, vm.attachments.value.size)
        advance(200)
        assertTrue(messages.isEmpty())
    }

    @Test fun secondSendWhileUploadingIsIgnored() {
        val vm = connected()
        attached(vm, "a")
        main.launch { vm.sendPrompt("one") }
        idleUntil("uploading") { vm.upload.value != null }
        var second: Boolean? = null
        main.launch { second = vm.sendPrompt("two") }
        idleUntil("second answered") { second != null }
        assertEquals(false, second)
        assertEquals(1, uploadChannels.size)
    }

    @Test fun removeIgnoredWhileUploading() {
        val vm = connected()
        attached(vm, "a", "b")
        main.launch { vm.sendPrompt("one") }
        idleUntil("uploading") { vm.upload.value != null }
        vm.removeImage("a")
        assertEquals(2, vm.attachments.value.size)
        vm.cancelUpload()
        idleUntil("idle") { vm.upload.value == null }
        vm.removeImage("a")
        assertEquals(listOf("b"), vm.attachments.value.map { it.id })
        assertEquals(listOf("a"), discarded)
    }

    @Test fun eleventhImageRejectedWithMessage() {
        val vm = connected()
        val messages = collect(vm)
        vm.addImages(uris(*Array(12) { "i$it" }))
        idleUntil("ten attached") { vm.attachments.value.size == 10 }
        idleUntil("message") { messages.isNotEmpty() }
        advance(100)
        assertEquals(List(10) { "i$it" }, vm.attachments.value.map { it.id })
        assertEquals(listOf(R.string.image_limit_reached), messages.map { it.id })
    }

    @Test fun preparingIsTrueWhileAPrepareRunsAndFalseAfterwardsEvenOnFailure() {
        val vm = connected()
        assertEquals(false, vm.preparing.value)
        val release = kotlinx.coroutines.CompletableDeferred<Unit>()
        prepareFn = { uri -> release.await(); defaultPrepare(uri) }
        vm.addImages(uris("a"))
        assertEquals("true at once, also while queued", true, vm.preparing.value)
        advance(100)
        assertEquals(true, vm.preparing.value)
        release.complete(Unit)
        idleUntil("done") { !vm.preparing.value }
        assertEquals(1, vm.attachments.value.size)
        vm.addImages(uris("bad1"))
        idleUntil("failed prepare ends") { !vm.preparing.value }
        assertEquals(1, vm.attachments.value.size)
    }

    @Test fun unreadableImageRejectedOthersStay() {
        val vm = connected()
        val messages = collect(vm)
        vm.addImages(uris("a", "bad1", "c"))
        idleUntil("two attached") { vm.attachments.value.size == 2 }
        idleUntil("message") { messages.isNotEmpty() }
        advance(100)
        assertEquals(listOf("a", "c"), vm.attachments.value.map { it.id })
        assertEquals(listOf(R.string.image_rejected_not_image), messages.map { it.id })
    }

    @Test fun noBridgeFails() {
        val vm = vm() // no bridge was opened
        val messages = collect(vm)
        attached(vm, "a")
        var ok: Boolean? = null
        main.launch { ok = vm.sendPrompt("look") }
        idleUntil("result") { ok != null }
        assertEquals(false, ok)
        assertEquals(1, vm.attachments.value.size)
        idleUntil("message") { messages.isNotEmpty() }
        assertEquals(listOf(R.string.image_upload_failed_connection), messages.map { it.id })
    }

    @Test fun clearedViewModelCancelsUpload() {
        val vm = connected()
        attached(vm, "a")
        var ok: Boolean? = null
        main.launch { ok = vm.sendPrompt("look") }
        idleUntil("uploading") { vm.upload.value != null }
        store.clear()
        idleUntil("result") { ok != null }
        advance(SUBMIT_DELAY + 100)
        assertEquals(false, ok)
        assertEquals(0, count("send"))
        assertEquals(listOf("a"), discarded)
    }

    @Test fun textOnlyPromptSendsOneBlockLikeBefore() {
        val vm = connected()
        var ok: Boolean? = null
        main.launch { ok = vm.sendPrompt("hi") }
        idleUntil("sent") { ok != null }
        assertEquals(listOf(promptPayload("hi")!!), sentTexts())
        assertEquals(true, ok)
    }

    @Test fun progressOfTheSecondImageCountsFromTwo() {
        val vm = connected()
        val gate = java.util.concurrent.CountDownLatch(1)
        uploadQueue += answering(); uploadQueue += answering(gate)
        attached(vm, "a", "b")
        main.launch { vm.sendPrompt("look") }
        idleUntil("second upload") { vm.upload.value?.index == 2 }
        assertEquals(2, vm.upload.value!!.count)
        gate.countDown()
        idleUntil("done") { vm.attachments.value.isEmpty() }
    }

    private fun newShare(prepare: suspend (android.net.Uri) -> PreparedAttachment = { image(it.lastPathSegment!!) }) =
        PendingShare(prepare = prepare, discardImage = { discarded += it.id }, scope = main).also { share = it }

    @Test fun aPendingShareIsTakenWhenTheTabFirstGoesLive() {
        val sh = newShare().also { it.offer(uris("s1", "s2")) }
        val first = connected()
        assertTrue("not before a frame arrived", first.attachments.value.isEmpty())
        assertEquals(2, sh.images.value.size)
        remote(frameJson(80, 24, "a"))
        idleUntil("attached") { first.attachments.value.size == 2 }
        assertEquals(listOf("s1", "s2"), first.attachments.value.map { it.id })
        assertTrue(sh.images.value.isEmpty())
    }

    @Test fun aShareStaysPendingWhenTheTabNeverGoesLive() {
        val sh = newShare().also { it.offer(uris("s1")) }
        connected() // the tab exists but no frame ever comes
        store.clear()
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(listOf("s1"), sh.images.value.map { it.id })
        assertTrue(discarded.isEmpty())
    }

    @Test fun aShareStillPreparingAtLiveIsNotTakenLater() {
        val gate = kotlinx.coroutines.CompletableDeferred<Unit>()
        val sh = newShare { gate.await(); image(it.lastPathSegment!!) }.also { it.offer(uris("s1")) }
        val vm = connected()
        remote(frameJson(80, 24, "a"))
        idleUntil("live") { vm.ui.value.status == MirrorStatus.Live }
        gate.complete(Unit)
        idleUntil("prepared") { sh.images.value.size == 1 }
        advance(100)
        assertTrue(vm.attachments.value.isEmpty())
        assertEquals(1, sh.images.value.size)
    }

    @Test fun takeShareAttachesOnALiveTabAndLeavesItPendingOtherwise() {
        val sh = newShare()
        val vm = connected()
        val messages = collect(vm)
        sh.offer(uris("s1"))
        idleUntil("share prepared") { sh.images.value.size == 1 }
        vm.takeShare() // not live yet
        assertTrue(vm.attachments.value.isEmpty())
        assertEquals(1, sh.images.value.size)
        idleUntil("message") { messages.isNotEmpty() }
        assertEquals("says why", listOf(R.string.image_upload_failed_connection), messages.map { it.id })
        remote(frameJson(80, 24, "a"))
        idleUntil("live") { vm.ui.value.status == MirrorStatus.Live }
        vm.takeShare()
        assertEquals(listOf("s1"), vm.attachments.value.map { it.id })
        assertTrue(sh.images.value.isEmpty())
    }

    @Test fun imagesAddedDuringTheSendStayAttached() {
        val vm = connected()
        val gate = java.util.concurrent.CountDownLatch(1)
        uploadQueue += answering(gate)
        attached(vm, "a")
        var ok: Boolean? = null
        main.launch { ok = vm.sendPrompt("look") }
        idleUntil("uploading") { vm.upload.value != null }
        vm.addPrepared(listOf(image("b")))
        gate.countDown()
        idleUntil("sent") { ok != null }
        assertEquals(true, ok)
        assertEquals(listOf("b"), vm.attachments.value.map { it.id })
        assertEquals(listOf("a"), discarded)
    }

    @Test fun aRunningPrepareBelongsToThisSend() {
        val vm = connected()
        val release = kotlinx.coroutines.CompletableDeferred<Unit>()
        prepareFn = { uri -> if (uri.lastPathSegment == "b") release.await(); defaultPrepare(uri) }
        uploadQueue += answering(); uploadQueue += answering()
        attached(vm, "a")
        vm.addImages(uris("b")) // still preparing when Send is tapped
        var ok: Boolean? = null
        main.launch { ok = vm.sendPrompt("look") }
        advance(200)
        assertEquals("waits for the prepare", 0, uploadChannels.size)
        release.complete(Unit)
        idleUntil("sent") { ok != null }
        assertEquals(true, ok)
        assertEquals(imagePromptPayload("look", listOf(pathOf(1), pathOf(2)))!!.block, sentTexts()[0])
        assertTrue(vm.attachments.value.isEmpty())
    }

    @Test fun clearedDuringTheDelayHangsNothingAndWritesNoEnter() {
        val vm = connected()
        uploadQueue += answering()
        attached(vm, "a")
        var ok: Boolean? = null
        var queued: Boolean? = null
        main.launch { ok = vm.sendPrompt("look") }
        idleUntil("block written") { count("send") == 1 }
        main.launch { queued = vm.send("q") } // waits behind the delay
        store.clear()
        idleUntil("both answered") { ok != null && queued != null }
        advance(SUBMIT_DELAY + 100)
        assertEquals(false, ok)
        assertEquals(false, queued)
        assertEquals(1, count("send"))
    }

    // --- W1: the send runs in the view model, survives the screen, counts what went out ---

    @Test fun submitCompletesAfterTheCallersScopeIsGoneAndCountsOnce() {
        val vm = connected()
        val gate = java.util.concurrent.CountDownLatch(1)
        uploadQueue += answering(gate)
        attached(vm, "a")
        val caller = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        caller.launch { vm.submit("look") } // nobody holds a job of the send
        idleUntil("uploading") { vm.upload.value != null }
        assertEquals(true, vm.sending.value)
        caller.cancel() // the screen's scope dies (rotation)
        gate.countDown()
        advance(SUBMIT_DELAY + 100)
        idleUntil("enter") { count("send") == 2 && !vm.sending.value }
        assertEquals(listOf(imagePromptPayload("look", listOf(pathOf(1)))!!.block, "\r"), sentTexts())
        assertEquals(1, vm.sentCount.value)
        assertTrue(vm.attachments.value.isEmpty())
    }

    @Test fun sentCountGrowsOnlyOnSuccess() {
        val vm = connected()
        uploadQueue += failing()
        attached(vm, "a")
        vm.submit("look")
        idleUntil("failed") { !vm.sending.value && uploadChannels.size == 1 }
        assertEquals(0, vm.sentCount.value)
        vm.submit("look") // never answers
        idleUntil("uploading") { vm.upload.value != null }
        vm.cancelUpload()
        idleUntil("cancelled") { !vm.sending.value }
        assertEquals(0, vm.sentCount.value)
        assertEquals(0, count("send"))
        uploadQueue += answering()
        vm.submit("look")
        advance(SUBMIT_DELAY + 100)
        idleUntil("sent") { count("send") == 2 && !vm.sending.value }
        assertEquals(1, vm.sentCount.value)
    }

    @Test fun aSecondSubmitDuringASendIsIgnored() {
        val vm = connected()
        val gate = java.util.concurrent.CountDownLatch(1)
        uploadQueue += answering(gate)
        attached(vm, "a")
        vm.submit("one")
        idleUntil("uploading") { vm.upload.value != null }
        vm.submit("two")
        advance(100)
        gate.countDown()
        advance(SUBMIT_DELAY + 100)
        idleUntil("done") { count("send") == 2 && !vm.sending.value }
        advance(SUBMIT_DELAY + 100)
        assertEquals(1, uploadChannels.size)
        assertEquals(listOf(imagePromptPayload("one", listOf(pathOf(1)))!!.block, "\r"), sentTexts())
        assertEquals(1, vm.sentCount.value)
    }

    // --- W2: an image that fails while Send waits for it stops the send ---

    @Test fun textWithAPrepareThatFailsDuringSendSendsNothing() {
        val vm = connected()
        val release = kotlinx.coroutines.CompletableDeferred<Unit>()
        prepareFn = { uri -> release.await(); defaultPrepare(uri) }
        val messages = collect(vm)
        vm.addImages(uris("bad1"))
        vm.submit("look")
        advance(100)
        release.complete(Unit)
        idleUntil("send ended") { !vm.sending.value && !vm.preparing.value }
        advance(SUBMIT_DELAY + 100)
        assertEquals(0, count("send"))
        assertEquals(0, uploadChannels.size)
        assertEquals(0, vm.sentCount.value)
        idleUntil("message") { messages.isNotEmpty() }
        assertEquals(listOf(R.string.image_rejected_not_image), messages.map { it.id })
    }

    @Test fun twoPreparingOneFailsSendsNothingAndTheGoodOneStays() {
        val vm = connected()
        val release = kotlinx.coroutines.CompletableDeferred<Unit>()
        prepareFn = { uri -> release.await(); defaultPrepare(uri) }
        vm.addImages(uris("a", "bad1"))
        vm.submit("look")
        advance(100)
        release.complete(Unit)
        idleUntil("send ended") { !vm.sending.value && !vm.preparing.value }
        advance(SUBMIT_DELAY + 100)
        assertEquals(0, count("send"))
        assertEquals(0, uploadChannels.size)
        assertEquals(listOf("a"), vm.attachments.value.map { it.id })
        assertEquals(0, vm.sentCount.value)
    }

    @Test fun emptyTextAndTheOnlyImageFailingWritesNothing() {
        val vm = connected()
        val release = kotlinx.coroutines.CompletableDeferred<Unit>()
        prepareFn = { uri -> release.await(); defaultPrepare(uri) }
        vm.addImages(uris("bad1"))
        vm.submit("")
        advance(100)
        release.complete(Unit)
        idleUntil("send ended") { !vm.sending.value && !vm.preparing.value }
        advance(SUBMIT_DELAY + 100)
        assertEquals("no empty paste, no lone Enter", 0, count("send"))
        assertEquals(0, vm.sentCount.value)
    }

    @Test fun aPrepareThatFailedBeforeSendDoesNotBlockIt() {
        val vm = connected()
        vm.addImages(uris("bad1"))
        idleUntil("failed") { !vm.preparing.value }
        attached(vm, "a")
        uploadQueue += answering()
        vm.submit("look")
        advance(SUBMIT_DELAY + 100)
        idleUntil("sent") { count("send") == 2 && !vm.sending.value }
        assertEquals(1, vm.sentCount.value)
        assertEquals(imagePromptPayload("look", listOf(pathOf(1)))!!.block, sentTexts()[0])
    }

    // --- history ---------------------------------------------------------------------------------

    private fun tabsJson(status: String) =
        """{"op":"tabs","tabs":[{"id":"$tabId","window":0,"tab":1,"title":"claude","cwd":null,"tool":"claude","status":"$status","cols":80,"rows":24}]}"""

    private fun historyJson(vararg lines: String) =
        """{"op":"history","id":"$tabId","lines":[${lines.joinToString(",") { """[{"t":"$it"}]""" }}]}"""

    /** Connected with one frame shown: the mirror is live. */
    private fun live(): MirrorViewModel = connected().also { vm ->
        remote(frameJson(80, 24, "now"))
        idleUntil("live") { vm.ui.value.status == MirrorStatus.Live }
    }

    private fun shown(vm: MirrorViewModel, vararg lines: String = arrayOf("old", "now")): MirrorHistory.Shown {
        vm.openHistory()
        idleUntil("history requested") { count("history") == 1 }
        remote(historyJson(*lines))
        idleUntil("history shown") { vm.history.value is MirrorHistory.Shown }
        return vm.history.value as MirrorHistory.Shown
    }

    @Test fun openHistoryLoadsTheLinesAndDropsTrailingBlankOnes() {
        val vm = live()
        val messages = collect(vm)
        assertEquals(MirrorHistory.Off, vm.history.value)
        vm.openHistory()
        assertEquals(MirrorHistory.Loading, vm.history.value)
        idleUntil("history requested") { count("history") == 1 }
        val req = requests().single { it.getString("op") == "history" }
        assertEquals(tabId to 1000, req.getString("id") to req.getInt("lines"))
        remote(historyJson("old", "", "now", "", "   "))
        idleUntil("history shown") { vm.history.value is MirrorHistory.Shown }
        val h = vm.history.value as MirrorHistory.Shown
        assertEquals(listOf("old", "", "now"), h.lines.map { it.joinToString("") { r -> r.text } })
        assertFalse(h.newBelow)
        assertTrue("TABS says waiting", h.agentWaiting)
        advance(100)
        assertTrue(messages.isEmpty())
    }

    @Test fun aFailedLoadFallsBackToLiveWithAMessage() {
        val vm = live()
        val messages = collect(vm)
        vm.openHistory()
        idleUntil("history requested") { count("history") == 1 }
        remote("""{"op":"error","code":"internal","message":"RuntimeError","id":"$tabId"}""")
        idleUntil("message") { messages.isNotEmpty() }
        assertEquals(MirrorHistory.Off, vm.history.value)
        assertEquals(listOf(R.string.history_load_failed), messages.map { it.id })
    }

    @Test fun aReplyWithOnlyBlankLinesCountsAsFailed() {
        val vm = live()
        val messages = collect(vm)
        vm.openHistory()
        idleUntil("history requested") { count("history") == 1 }
        remote(historyJson("", "  "))
        idleUntil("message") { messages.isNotEmpty() }
        assertEquals(MirrorHistory.Off, vm.history.value)
        assertEquals(listOf(R.string.history_load_failed), messages.map { it.id })
    }

    @Test fun aNewFrameWhileShownMarksNewBelow() {
        val vm = live()
        shown(vm)
        remote(frameJson(80, 24, "newer"))
        idleUntil("new below") { (vm.history.value as? MirrorHistory.Shown)?.newBelow == true }
        assertEquals(listOf("old", "now"), (vm.history.value as MirrorHistory.Shown).lines.map { it[0].text })
    }

    @Test fun agentWaitingFollowsTheTabStatus() {
        val vm = live()
        remote(tabsJson("running"))
        idleUntil("running") { registry.bridge(host.id)?.state?.value.let { it is BridgeState.Ready && it.tabs[0].status == Status.Running } }
        assertFalse(shown(vm).agentWaiting)
        remote(tabsJson("waiting"))
        idleUntil("waiting") { (vm.history.value as? MirrorHistory.Shown)?.agentWaiting == true }
        remote(tabsJson("done"))
        idleUntil("not waiting") { (vm.history.value as? MirrorHistory.Shown)?.agentWaiting == false }
    }

    @Test fun closeHistoryWhileLoadingIgnoresTheLateReply() {
        val vm = live()
        val messages = collect(vm)
        vm.openHistory()
        idleUntil("history requested") { count("history") == 1 }
        vm.closeHistory()
        assertEquals(MirrorHistory.Off, vm.history.value)
        remote(historyJson("late"))
        remote(frameJson(80, 24, "after")) // the reader has passed the reply
        idleUntil("frame fed") { String(backends.created.last().fed).contains("after") }
        advance(100)
        assertEquals(MirrorHistory.Off, vm.history.value)
        assertTrue(messages.isEmpty())
        // A new open works.
        vm.openHistory()
        idleUntil("second request") { count("history") == 2 }
        remote(historyJson("again"))
        idleUntil("shown") { vm.history.value is MirrorHistory.Shown }
    }

    @Test fun closeHistoryFromShownGoesOff() {
        val vm = live()
        shown(vm)
        vm.closeHistory()
        assertEquals(MirrorHistory.Off, vm.history.value)
    }

    @Test fun openHistoryTwiceSendsOneRequest() {
        val vm = live()
        vm.openHistory()
        vm.openHistory()
        idleUntil("history requested") { count("history") == 1 }
        advance(200)
        assertEquals(1, count("history"))
        // Already shown: a further open does nothing either.
        remote(historyJson("a"))
        idleUntil("shown") { vm.history.value is MirrorHistory.Shown }
        vm.openHistory()
        advance(200)
        assertEquals(1, count("history"))
        assertTrue(vm.history.value is MirrorHistory.Shown)
    }

    @Test fun openHistoryDoesNothingWhenTheMirrorIsNotLive() {
        val vm = connected() // no frame yet
        assertEquals(MirrorStatus.Connecting, vm.ui.value.status)
        vm.openHistory()
        advance(200)
        assertEquals(MirrorHistory.Off, vm.history.value)
        assertEquals(0, count("history"))
    }

    @Test fun everyInputClosesHistoryFirst() {
        val vm = live()
        shown(vm)
        vm.type("\r")
        assertEquals(MirrorHistory.Off, vm.history.value)
        idleUntil("typed") { sentTexts() == listOf("\r") }

        vm.openHistory()
        idleUntil("second request") { count("history") == 2 }
        remote(historyJson("a"))
        idleUntil("shown") { vm.history.value is MirrorHistory.Shown }
        backends.created.last().type("x".toByteArray())
        assertEquals(MirrorHistory.Off, vm.history.value)

        vm.openHistory()
        idleUntil("third request") { count("history") == 3 }
        remote(historyJson("b"))
        idleUntil("shown") { vm.history.value is MirrorHistory.Shown }
        vm.submit("hello")
        assertEquals(MirrorHistory.Off, vm.history.value)

        vm.openHistory()
        idleUntil("fourth request") { count("history") == 4 }
        remote(historyJson("c"))
        idleUntil("shown") { vm.history.value is MirrorHistory.Shown }
        main.launch { vm.send("y") }
        idleUntil("closed by send") { vm.history.value == MirrorHistory.Off }
    }

    @Test fun unsentPromptDraftSurvivesLeavingMirrorAndClearsOnceSentOrTabGone() {
        val first = live()
        assertEquals("", first.initialDraft)
        first.updateDraft("bitte die tests ergänzen")

        // Leaving MirrorScreen pops the NavBackStackEntry and clears its ViewModelStore.
        store.clear()

        // Re-entering the same session restores the unsent draft.
        val reopened = vm()
        assertEquals("bitte die tests ergänzen", reopened.initialDraft)
        idleUntil("rewatched") { count("watch") >= 2 }
        remote(frameJson(80, 24, "ready"))
        idleUntil("reopened live") { reopened.ui.value.status == MirrorStatus.Live }

        // Sending clears the saved draft so a subsequent visit starts empty.
        reopened.submit("bitte die tests ergänzen")
        idleUntil("sent") { reopened.sentCount.value == 1 }
        assertEquals("", sharedDrafts.get(host.id, tabId))

        // Typing a new draft and then having the tab close on the Mac also clears it.
        reopened.updateDraft("noch ein entwurf")
        assertEquals("noch ein entwurf", sharedDrafts.get(host.id, tabId))
        remote("""{"op":"tab_gone","id":"$tabId"}""")
        idleUntil("tab gone") { reopened.ui.value.status == MirrorStatus.TabGone }
        assertEquals("", sharedDrafts.get(host.id, tabId))
    }

    // --- the session's summary ---------------------------------------------------

    @Test fun theSummaryIsKeptUntilTheTabGoesOnOrItIsAskedForAgain() {
        registry.ensure(host)
        val vm = vm()
        remote("""{"op":"hello","version":1,"iterm":"3.7.4","caps":["recap"]}""")
        remote(TABS)
        remote(frameJson(80, 24, "one"))
        idleUntil("live") { vm.frame.value != null && "recap" in vm.ui.value.caps }
        fun answer(n: Int) {
            idleUntil("request $n") { count("recap") == n }
            assertEquals(RecapState.Loading, vm.recap.value)
            vm.openRecap(again = true) // while one is being written: not a second one
            val req = requests().last { it.getString("op") == "recap" }.getString("req")
            remote("""{"op":"recap","req":"$req","id":"$tabId","headline":"h$n","suggestions":[{"prompt":"p"}],"by":"claude","source":"log"}""")
            idleUntil("ready $n") { (vm.recap.value as? RecapState.Ready)?.recap?.headline == "h$n" }
        }
        vm.openRecap(); answer(1)
        vm.openRecap(); advance(100)
        assertEquals(1, count("recap"))
        vm.openRecap(again = true); answer(2)
        remote(frameJson(80, 24, "two"))
        idleUntil("next frame") { vm.frame.value?.lines?.first()?.first()?.text == "two" }
        vm.openRecap(); answer(3)
        assertEquals(3, count("recap"))
    }

    @Test fun anOldHelperIsExplainedInTheSheet() {
        val vm = connected()
        vm.openRecap()
        idleUntil("failed") { vm.recap.value is RecapState.Failed }
        assertEquals(R.string.recap_too_old, (vm.recap.value as RecapState.Failed).text.id)
    }

    /** The list has the screen's paths at once and the scrollback's when it arrives; closing drops it. */
    @Test fun whatTheSessionMentionsComesFromTheScreenThenTheScrollback() {
        val vm = connected()
        remote(frameJson(80, 24, "in /tmp/x/b.png"))
        idleUntil("frame") { vm.frame.value?.lines?.first()?.first()?.text == "in /tmp/x/b.png" }
        vm.loadRefs()
        assertEquals(listOf("/tmp/x/b.png"), vm.refs.value?.map { it.targets.first() })
        idleUntil("request") { count("history") == 1 }
        remote("""{"op":"history","id":"$tabId","lines":[[{"t":"/tmp/x/a.png"}],[{"t":"in /tmp/x/b.png"}]]}""")
        idleUntil("scrollback") { vm.refs.value?.size == 2 }
        assertEquals(listOf("/tmp/x/b.png", "/tmp/x/a.png"), vm.refs.value?.map { it.targets.first() })
        assertFalse(vm.refsLoading.value)
        assertEquals(MirrorHistory.Off, vm.history.value)
        vm.closeRefs()
        assertNull(vm.refs.value)
    }

    /** Asked for once at a time; the path goes to the screen, a failure becomes a message with the number. */
    @Test fun aPastedPictureIsFetchedThroughTheHelper() {
        registry.ensure(host)
        val vm = vm()
        remote("""{"op":"hello","version":1,"iterm":"3.7.4","caps":["image"]}""")
        remote(TABS)
        remote(frameJson(80, 24, "[Image #20]"))
        idleUntil("live") { vm.frame.value != null && "image" in vm.ui.value.caps }
        val paths = mutableListOf<String>()
        val messages = mutableListOf<io.celox.leitstand.ui.UiText>()
        val scope = CoroutineScope(Dispatchers.Main)
        scope.launch { vm.pastedPath.collect { paths += it } }
        scope.launch { vm.messages.collect { messages += it } }
        fun answer(n: Int, reply: (String) -> String) {
            idleUntil("request $n") { count("image") == n }
            remote(reply(requests().last { it.getString("op") == "image" }.getString("req")))
        }
        vm.openPasted(20); vm.openPasted(20)
        answer(1) { """{"op":"image","req":"$it","id":"$tabId","path":"/h/image-20.png"}""" }
        idleUntil("path") { paths == listOf("/h/image-20.png") }
        vm.openPasted(21)
        answer(2) { """{"op":"error","code":"no_image","message":"","id":"$tabId","req":"$it"}""" }
        idleUntil("message") { messages.size == 1 }
        assertEquals(R.string.refs_pasted_failed, messages.single().id)
        scope.cancel()
    }
}
