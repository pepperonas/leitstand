package io.celox.leitstand.docs

import io.celox.leitstand.ui.iterm.RecapState
import io.celox.leitstand.ui.iterm.RecapContent
import io.celox.leitstand.iterm.ComputerState
import io.celox.leitstand.iterm.ComputerUi
import io.celox.leitstand.ui.hosts.ControlContent
import io.celox.leitstand.iterm.RecapSuggestion
import io.celox.leitstand.iterm.Recap
import io.celox.leitstand.iterm.Frame
import io.celox.leitstand.ui.iterm.ReflowView
import io.celox.leitstand.ui.iterm.reflow
import io.celox.leitstand.ui.iterm.reflowColumns
import io.celox.leitstand.files.FakeRemoteFiles
import io.celox.leitstand.files.FileCache
import io.celox.leitstand.files.OpenedFiles
import io.celox.leitstand.ssh.RemoteEntry
import io.celox.leitstand.ui.files.FilesScreen
import io.celox.leitstand.ui.files.FilesViewModel
import io.celox.leitstand.ui.ledger.LedgerContent
import io.celox.leitstand.ui.ledger.sampleLedger
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.height
import androidx.compose.ui.platform.LocalDensity
import io.celox.leitstand.ui.iterm.TabRow
import io.celox.leitstand.iterm.ItermTab
import io.celox.leitstand.iterm.Status
import io.celox.leitstand.usage.SessionQuota
import io.celox.leitstand.iterm.UsagePoint
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.unit.sp
import io.celox.leitstand.ui.iterm.MirrorMenu
import io.celox.leitstand.ui.iterm.historyLineText
import io.celox.leitstand.ui.iterm.monospaceCell
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Difference
import androidx.compose.material.icons.filled.PhoneAndroid
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.dp
import io.celox.leitstand.iterm.UsageWire
import io.celox.leitstand.ssh.DriveKind
import io.celox.leitstand.ui.usage.USAGE_STRIP_TAG
import io.celox.leitstand.ui.usage.UsageSheetContent
import io.celox.leitstand.ui.usage.usageCardTag
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.celox.leitstand.BuildConfig
import io.celox.leitstand.R
import io.celox.leitstand.agents.AgentCommands
import io.celox.leitstand.agents.LaunchPrefs
import io.celox.leitstand.data.HostEntity
import io.celox.leitstand.data.HostRepository
import io.celox.leitstand.data.LeitstandDatabase
import io.celox.leitstand.data.SshKeyEntity
import io.celox.leitstand.images.UploadName
import io.celox.leitstand.images.AttachmentKind
import io.celox.leitstand.images.PreparedAttachment
import io.celox.leitstand.iterm.BridgeRegistry
import io.celox.leitstand.iterm.BridgeState
import io.celox.leitstand.iterm.DirEntry
import io.celox.leitstand.iterm.DirsResult
import io.celox.leitstand.iterm.ItermBridge
import io.celox.leitstand.iterm.LaunchResult
import io.celox.leitstand.ui.iterm.RefsContent
import io.celox.leitstand.iterm.LostTab
import io.celox.leitstand.iterm.LostTabs
import io.celox.leitstand.ui.hosts.RecallContent
import io.celox.leitstand.ui.hosts.RecallRow
import io.celox.leitstand.iterm.SessionRefs
import io.celox.leitstand.ui.files.PictureGrid
import io.celox.leitstand.iterm.Run
import io.celox.leitstand.iterm.Tool
import io.celox.leitstand.keys.FakeKeyVault
import io.celox.leitstand.keys.KeyFactory
import io.celox.leitstand.netlog.ConnectionLog
import io.celox.leitstand.netlog.DnsAnswer
import io.celox.leitstand.netlog.DnsCheck
import io.celox.leitstand.netlog.LogCode
import io.celox.leitstand.netlog.LogKind
import io.celox.leitstand.netlog.NetInfo
import io.celox.leitstand.netlog.NetState
import io.celox.leitstand.ui.netlog.ConnectionLogScreen
import io.celox.leitstand.session.FakeBackendFactory
import io.celox.leitstand.session.FakeCommandChannel
import io.celox.leitstand.session.FakeConnection
import io.celox.leitstand.session.FakeShellChannel
import io.celox.leitstand.session.FakeSshClient
import io.celox.leitstand.session.SessionManager
import io.celox.leitstand.session.TermlibBackendFactory
import io.celox.leitstand.ssh.HostResourceSnapshot
import io.celox.leitstand.ssh.TopProcess
import io.celox.leitstand.ui.hosts.HostListScreen
import io.celox.leitstand.ui.hosts.HostsViewModel
import io.celox.leitstand.ui.images.AttachmentRow
import io.celox.leitstand.ui.iterm.AgentBar
import io.celox.leitstand.ui.iterm.AgentLaunchContent
import io.celox.leitstand.ui.iterm.AgentLaunchModel
import io.celox.leitstand.ui.iterm.HistoryOverlay
import io.celox.leitstand.ui.iterm.HistoryView
import io.celox.leitstand.ui.iterm.MirrorHistory
import io.celox.leitstand.ui.iterm.MirrorTitle
import io.celox.leitstand.ui.iterm.PromptEditor
import io.celox.leitstand.ui.settings.ABOUT_ART_TAG
import io.celox.leitstand.ui.settings.SettingsScreen
import io.celox.leitstand.ui.theme.LeitstandTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import io.celox.leitstand.agents.Shortcut
import io.celox.leitstand.ssh.Connection
import io.celox.leitstand.ssh.ExecResult
import io.celox.leitstand.ssh.ShellChannel
import io.celox.leitstand.ssh.CommandChannel
import io.celox.leitstand.ssh.RemoteFiles
import io.celox.leitstand.ui.changes.ChangesViewModel
import io.celox.leitstand.ui.changes.ChangesScreen
import java.io.File
import java.util.Locale
import io.celox.leitstand.iterm.Color as TermColor

/**
 * The README's screenshots, rendered from the app's real Compose screens with invented data (no
 * real host, folder or person). A normal test run only checks that every screen composes; with
 * LEITSTAND_SCREENSHOTS=1 it also writes PNGs to app/build/screenshots, and
 * `python3 scripts/art.py --screens` turns them into the WebP files under docs/screenshots.
 *
 * The host list and Settings are the real screens. The mirror is rebuilt from its real parts (top
 * bar title, agent bar, attachment row, prompt editor, history overlay) because termlib's terminal
 * view needs its native emulator, which cannot run on the JVM: the terminal area shows invented
 * lines in the terminal's own font and colours (the history shot uses the real [HistoryView]). The launch
 * sheet is the real sheet content on a surface: the modal sheet itself opens in its own window,
 * which a capture of the screen does not include.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
abstract class ScreenshotTest {
    @get:Rule val compose = createComposeRule()

    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val lang get() = context.resources.configuration.locales[0].language
    private val de get() = lang == Locale.GERMAN.language
    private val main = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val io = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val db = Room.inMemoryDatabaseBuilder(context, LeitstandDatabase::class.java).allowMainThreadQueries().build()
    private val helpers = mutableListOf<FakeCommandChannel>()
    private val registry = BridgeRegistry({ h, _ ->
        val helper = FakeCommandChannel().also { helpers += it }
        ItermBridge(h.id, { FakeConnection(FakeShellChannel(), command = helper) }, io)
    })

    @After fun tearDown() {
        registry.closeAll()
        helpers.forEach { runCatching { it.remote.close() } }
        main.cancel()
        io.cancel()
        db.close()
    }

    private fun shot(name: String, node: SemanticsNodeInteraction = compose.onRoot()) {
        compose.waitForIdle()
        val bitmap = node.captureToImage().asAndroidBitmap()
        if (System.getenv("LEITSTAND_SCREENSHOTS") != "1") return
        val dir = File("build/screenshots").apply { mkdirs() }
        File(dir, "$lang-$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun waitFor(what: String, timeoutMs: Long = 5_000, cond: () -> Boolean) =
        compose.waitUntil(timeoutMs) { cond() }.also { check(cond()) { what } }

    // --- invented data ---------------------------------------------------------------------------

    private val host = HostEntity(label = "studio-mac", hostname = "studio-mac.local", username = "dev", keyId = null)

    private fun tab(id: String, n: Int, title: String, cwd: String, tool: String, status: String, color: String? = null) =
        """{"id":"$id","window":0,"tab":$n,"title":"$title","cwd":"$cwd","tool":"$tool","status":"$status","cols":120,"rows":40,"color":${color?.let { "\"$it\"" } ?: "null"}}"""

    private val tabs = listOf(
        tab("t1", 0, "fix flaky test", "~/projects/webshop", "claude", "waiting"),
        tab("t2", 1, "docs: release notes", "~/projects/webshop", "codex", "running", "#5fa3f8"),
        tab("t3", 2, "ui: dark mode toggle", "~/projects/dashboard", "agy", "done", "#c18ed9"),
        tab("t4", 3, "logs", "~/projects/infra", "shell", "unknown"),
    )

    private fun hostsViewModel(): HostsViewModel {
        val keyId = runBlocking {
            HostRepository(db).saveKey(SshKeyEntity(name = "phone", type = "ssh-ed25519", publicKey = "ssh-ed25519 AAAA phone",
                encryptedPrivateKey = byteArrayOf(1), iv = byteArrayOf(2), requiresUserAuth = false, createdAt = 1L))
        }
        val hostId = runBlocking { HostRepository(db).save(host.copy(keyId = keyId)) }
        val saved = host.copy(id = hostId, keyId = keyId)
        registry.ensure(saved)
        val helper = helpers.last()
        fun remote(line: String) { helper.remote.write((line + "\n").toByteArray(Charsets.UTF_8)); helper.remote.flush() }
        // A current helper: an outdated one would put the update hint on every picture.
        remote("""{"op":"hello","version":1,"iterm":"3.7.4","helper":"${BuildConfig.EXPECTED_HELPER}","caps":["dirs","launch","rename","close","move","color","usage","update"]}""")
        remote("""{"op":"tabs","tabs":[${tabs.joinToString(",")}]}""")
        val sessions = SessionManager(FakeSshClient(), main, FakeBackendFactory())
        return HostsViewModel(
            HostRepository(db), KeyFactory(FakeKeyVault()), sessions,
            bridgeRegistry = registry,
            bridgeHostIds = kotlinx.coroutines.flow.MutableStateFlow(setOf(hostId)),
            launchPrefs = LaunchPrefs(context), agentCommands = AgentCommands(context),
        ).also { vm ->
            vm.seedTelemetry(
                hostId = hostId,
                snapshot = HostResourceSnapshot(
                    os = "Darwin", arch = "arm64", cores = 12, cpuPercent = 28f,
                    ramUsedBytes = 19L shl 30, ramTotalBytes = 32L shl 30,
                    diskUsedBytes = 210L shl 30, diskTotalBytes = 500L shl 30,
                    loadAvg = Triple(2.8f, 2.3f, 1.9f), uptimeSeconds = 194_400L,
                    topProcesses = listOf(TopProcess("claude", 16.4f), TopProcess("codex", 7.8f), TopProcess("agy", 3.8f)),
                    drive = DriveKind.Ssd,
                ),
                cpuHistory = listOf(14f, 18f, 25f, 32f, 29f, 21f, 24f, 38f, 34f, 28f),
            )
        }
    }

    /** Invented limits, history over the last hours ending at [now]. */
    private fun usageJson(now: Long): String {
        val s = now / 1000.0
        // Anchors joined every 10 minutes, as a helper that is asked once a minute records them.
        fun hist(vararg p: Pair<Int, Double>) = p.toList().zipWithNext().flatMap { (a, b) ->
            (a.first downTo b.first + 1 step 10).map { m -> m to a.second + (b.second - a.second) * (a.first - m) / (a.first - b.first) }
        }.plus(p.last()).joinToString(",", "[", "]") { (minAgo, u) -> "[${s - minAgo * 60},$u]" }
        fun b(id: String, w: String, used: Double, resetMin: Int?, scope: String? = null, disabled: Boolean = false, history: String = "[]") =
            """{"id":"$id","window":"$w","used":$used,"scope":${scope?.let { "\"$it\"" } ?: "null"},"resets_at":${resetMin?.let { s + it * 60 } ?: "null"},"disabled":$disabled,"note":null,"history":$history}"""
        val claude = """{"tool":"claude","state":"ok","measured_at":$s,"plan":"max","message":null,"buckets":[""" +
            b("session", "5h", 0.42, 154, history = hist(300 to 0.0, 240 to 0.08, 180 to 0.15, 120 to 0.22, 60 to 0.31, 30 to 0.36, 0 to 0.42)) + "," +
            b("weekly_all", "week", 0.71, 3 * 24 * 60 + 200, history = hist(1440 to 0.52, 1080 to 0.57, 720 to 0.6, 360 to 0.64, 120 to 0.68, 0 to 0.71)) + "]}"
        val codex = """{"tool":"codex","state":"ok","measured_at":${s - 240},"plan":"plus","message":null,"buckets":[""" +
            b("primary", "5h", 0.18, 61, history = hist(200 to 0.02, 120 to 0.09, 4 to 0.18)) + "," +
            b("secondary", "week", 0.86, 2 * 24 * 60 + 75, history = hist(1440 to 0.7, 900 to 0.76, 400 to 0.82, 4 to 0.86)) + "]}"
        val agy = """{"tool":"agy","state":"ok","measured_at":$s,"plan":null,"message":"Within each group, models share a weekly limit and a 5-hour limit.","buckets":[""" +
            b("gemini-weekly", "week", 1.0, 2 * 24 * 60 + 15 * 60, scope = "Gemini Models") + "," +
            b("3p-weekly", "week", 0.2, 5 * 24 * 60, scope = "Claude and GPT models") + "," +
            b("3p-5h", "5h", 0.05, 280, scope = "Claude and GPT models") + "]}"
        return "[$claude,$codex,$agy]"
    }

    /** Answers the bridge's usage request with [usageJson]. */
    private fun answerUsage() {
        val helper = helpers.last()
        var req: String? = null
        waitFor("usage request") {
            req = String(helper.sent, Charsets.UTF_8).split('\n').filter { it.contains("\"usage\"") }
                .firstOrNull()?.let { org.json.JSONObject(it).getString("req") }
            req != null
        }
        helper.remote.write(("""{"op":"usage","req":"$req","providers":${usageJson(System.currentTimeMillis())}}""" + "\n").toByteArray())
        helper.remote.flush()
        waitFor("usage") { registry.bridges.value.values.any { it.usage.value != null } }
    }

    private fun waitForTabs() = waitFor("tab list") {
        registry.bridges.value.values.any { (it.state.value as? BridgeState.Ready)?.tabs?.size == tabs.size }
    }

    private fun r(text: String, rgb: Int? = null, bold: Boolean = false) =
        Run(text, fg = rgb?.let { TermColor.Rgb(it) }, bold = bold)

    private val orange = 0xFF9E64
    private val green = 0x7DD87D
    private val dim = 0x8A8F98
    private val cyan = 0x6FD3E8

    /** A coding agent's session in the tab: invented, language-neutral where it is program output. */
    private fun terminalLines(): List<List<Run>> {
        val said = if (de) "Der Test wartet fest 200 ms auf den Warenkorb." else "The test waits a fixed 200 ms for the cart."
        val fix = if (de) "Ich warte stattdessen auf das Ereignis cart:ready." else "I'll wait for the cart:ready event instead."
        val ask = if (de) "Soll ich die Änderung übernehmen?" else "Do you want to apply this edit?"
        return listOf(
            listOf(r("> ", orange, true), r("fix the flaky checkout test")),
            listOf(),
            listOf(r("● "), r("Read", bold = true), r("(tests/checkout.test.ts)")),
            listOf(r("  ⎿  ", dim), r("Read 84 lines", dim)),
            listOf(r("● "), r(said)),
            listOf(r("  "), r(fix)),
            listOf(),
            listOf(r("● "), r("Bash", bold = true), r("(npm test -- checkout)")),
            listOf(r("  ⎿  ", dim), r("✗ adds coupon to cart (1 failed)", 0xF07178)),
            listOf(r("     ", dim), r("✓ 13 passed", green)),
            listOf(),
            listOf(r("● "), r("Update", bold = true), r("(tests/checkout.test.ts)")),
            listOf(r("  ⎿  ", dim), r("Updated with 3 additions and 1 removal", dim)),
            listOf(r("    41 ", dim), r("-  await sleep(200)", 0xF07178)),
            listOf(r("    41 ", dim), r("+  await cart.once('ready')", green)),
            listOf(r("    42 ", dim), r("+  expect(cart.items).toHaveLength(2)", green)),
            listOf(r("    43 ", dim), r("+  expect(cart.coupon).toBe('WINTER')", green)),
            listOf(),
            listOf(r("● "), r("Bash", bold = true), r("(npm test -- checkout)")),
            listOf(r("  ⎿  ", dim), r("✓ 14 passed", green), r(" (2.1 s)", dim)),
            listOf(),
            listOf(r("● "), r(ask)),
            listOf(r("  ❯ 1. ", cyan, true), r(if (de) "Ja" else "Yes", cyan, true)),
            listOf(r("    2. ", dim), r(if (de) "Ja, für diese Sitzung" else "Yes, for this session")),
            listOf(r("    3. ", dim), r(if (de) "Nein, anders machen" else "No, do it differently")),
            listOf(),
            listOf(r("────────────────────────────────────────────────", dim)),
            listOf(r("> ", orange, true)),
            listOf(r("────────────────────────────────────────────────", dim)),
        )
    }

    /** Older lines above the visible screen. */
    private fun scrollback(): List<List<Run>> = listOf(
        listOf(r("~/projects/webshop $ ", green), r("git pull")),
        listOf(r("Updating 0c9e5aa..a41c2e9")),
        listOf(r("Fast-forward")),
        listOf(r(" src/cart/coupon.ts        | 18 ", dim), r("++++++", green), r("---", 0xF07178)),
        listOf(r(" src/checkout/summary.tsx  |  9 ", dim), r("+++++", green), r("--", 0xF07178)),
        listOf(r(" tests/checkout.test.ts    |  4 ", dim), r("++", green), r("--", 0xF07178)),
        listOf(r(" 3 files changed, 21 insertions(+), 10 deletions(-)")),
        listOf(r("~/projects/webshop $ ", green), r("npm test -- checkout")),
        listOf(r(" FAIL ", 0xF07178, true), r(" tests/checkout.test.ts")),
        listOf(r("  ✗ adds coupon to cart", 0xF07178)),
        listOf(r("Tests: 1 failed, 13 passed, 14 total", dim)),
        listOf(r("~/projects/webshop $ ", green), r("git log --oneline -3")),
        listOf(r("a41c2e9 ", 0xFFCB6B), r("Cart: apply coupons before tax")),
        listOf(r("77b03d1 ", 0xFFCB6B), r("Checkout: show delivery date")),
        listOf(r("0c9e5aa ", 0xFFCB6B), r("Tests: seed products per test")),
        listOf(r("~/projects/webshop $ ", green), r("claude")),
        listOf(),
        listOf(r(" ✻ ", orange), r("Welcome!", bold = true)),
        listOf(r("   cwd: ~/projects/webshop", dim)),
        listOf(),
    )

    /** Two images the user picked: a phone screenshot of a shop page and a chart. */
    private fun thumbnails(): List<PreparedAttachment> {
        fun bitmap(draw: Canvas.(Paint) -> Unit) = Bitmap.createBitmap(168, 168, Bitmap.Config.ARGB_8888).also {
            Canvas(it).draw(Paint(Paint.ANTI_ALIAS_FLAG))
        }
        val page = bitmap { p ->
            drawColor(0xFFF4F1EC.toInt())
            p.color = 0xFF2E5E4E.toInt(); drawRect(0f, 0f, 168f, 30f, p)
            p.color = 0xFFD9D3C7.toInt(); drawRoundRect(RectF(14f, 44f, 154f, 96f), 8f, 8f, p)
            p.color = 0xFF8C857A.toInt(); drawRect(14f, 106f, 120f, 114f, p); drawRect(14f, 120f, 96f, 128f, p)
            p.color = 0xFFE0613B.toInt(); drawRoundRect(RectF(30f, 132f, 150f, 160f), 14f, 14f, p)
            p.color = 0xFF3C3A36.toInt(); drawRect(0f, 146f, 168f, 168f, p)
        }
        val chart = bitmap { p ->
            drawColor(0xFF1B1D24.toInt())
            listOf(60, 92, 74, 120, 104, 138).forEachIndexed { i, h ->
                p.color = if (i == 5) 0xFFFFB547.toInt() else 0xFF5BA3F5.toInt()
                drawRoundRect(RectF(16f + i * 24f, 150f - h, 32f + i * 24f, 150f), 4f, 4f, p)
            }
        }
        return listOf("page" to page, "chart" to chart).map { (id, bmp) ->
            PreparedAttachment(id, File.createTempFile("shot", ".jpg").also { it.deleteOnExit() }, UploadName.Jpg, 48_000, bmp)
        } + PreparedAttachment(
            "log", File.createTempFile("shot", ".txt").also { it.deleteOnExit() }, UploadName("txt", "checkout-log"), 9_400, null,
            AttachmentKind.File, "checkout.log",
        )
    }

    // --- the mirror, rebuilt from its parts (see the class comment) ------------------------------

    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    private fun Mirror(lines: List<List<Run>>, history: MirrorHistory, images: List<PreparedAttachment>) {
        Scaffold(
            topBar = {
                TopAppBar(
                    title = { MirrorTitle("fix flaky test", Tool.Claude) },
                    navigationIcon = {
                        IconButton(onClick = {}) { Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.back)) }
                    },
                    actions = {
                        MirrorMenu(true, onPhoneFormat = {}, onOpenChanges = {}, onRename = {})
                    },
                )
            },
        ) { padding ->
            Column(Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding)) {
                Box(Modifier.weight(1f).fillMaxWidth().background(TermlibBackendFactory.Background)) {
                    if (history is MirrorHistory.Shown) {
                        Column(Modifier.fillMaxSize()) {
                            // Auto format wraps the history to the phone, as the app does.
                            BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
                                val cols = reflowColumns(constraints.maxWidth, 11f, LocalDensity.current.density)
                                HistoryView(reflow(lines, cols).lines, fontSp = 11f, modifier = Modifier.fillMaxSize())
                            }
                            HistoryOverlay(history, onClose = {})
                        }
                    } else ReflowView(
                        // The real phone view: the Mac's lines wrapped to the phone.
                        Frame("S1", lines.maxOf { l -> l.sumOf { it.text.length } }, lines.size,
                            cursorX = 2, cursorY = lines.lastIndex, lines = lines),
                        fontSp = 11f, onPullDown = {}, onZoomed = {}, modifier = Modifier.fillMaxSize(),
                    )
                }
                AgentBar(onSend = {}, shortcuts = shortcuts(), onEditShortcut = {}, modifier = Modifier.padding(top = 4.dp))
                AttachmentRow(images = images, upload = null, onRemove = {}, onCancel = {}, modifier = Modifier.padding(top = 4.dp))
                PromptEditor(
                    onSend = {}, sentCount = 0, onImages = {}, onFiles = {}, hasAttachments = images.isNotEmpty(), busy = false,
                    onOptimize = {},
                    modifier = Modifier.padding(vertical = 4.dp),
                )
            }
        }
    }

    private fun shortcuts() = listOf(
        Shortcut("s1", if (de) "Tests laufen lassen" else "Run tests", "-", send = true),
        Shortcut("s2", "/compact", "/compact", send = true),
    )

    /** An invented repository: what an agent changed while fixing the checkout. */
    private fun changesReport(): String {
        val now = System.currentTimeMillis() / 1000
        val log = listOf(
            "a41c2e9" to (if (de) "Checkout: Gutscheine anwenden" else "Checkout: apply coupons"),
            "7d03b58" to (if (de) "Bezahlen-Knopf: Fußzeile frei lassen" else "Pay button: keep the footer clear"),
            "c19e4a2" to (if (de) "Tests für leere Warenkörbe" else "Tests for empty carts"),
        ).mapIndexed { i, (sha, msg) -> "$sha\u001f$msg\u001f${now - 1800 - i * 9000}" }.joinToString("\n")
        val diff = buildString {
            append("diff --git a/src/checkout/total.ts b/src/checkout/total.ts\n--- a/src/checkout/total.ts\n+++ b/src/checkout/total.ts\n")
            append("@@ -12,6 +12,8 @@ export function total(cart: Cart): Money {\n")
            append("   // Only items the customer still wants\n")
            append("   const items = cart.items.filter((i) => i.qty > 0)\n")
            append("-  const sum = items.reduce((a, i) => a + i.price * i.qty, 0)\n")
            append("-  return money(sum)\n")
            append("+  const sum = items.reduce((a, i) => a + i.price * i.qty, 0)\n")
            append("+  return money(Math.max(0, sum - discount(cart.coupon, sum)))\n")
            append("+  // A coupon never makes the total negative\n")
            append("+  assert(sum >= 0, \"negative total\")\n")
            append(" }\n")
            append("diff --git a/src/checkout/PayButton.tsx b/src/checkout/PayButton.tsx\n--- a/src/checkout/PayButton.tsx\n+++ b/src/checkout/PayButton.tsx\n")
            append("@@ -4,3 +4,3 @@\n-  position: fixed;\n+  position: sticky;\n   bottom: 0;\n")
        }
        val new = "diff --git a/test/total.test.ts b/test/total.test.ts\nnew file mode 100644\n--- /dev/null\n+++ b/test/total.test.ts\n" +
            "@@ -0,0 +1,3 @@\n+test('coupon never below zero', () => {\n+  expect(total(cartWith(5, 'TEN'))).toEqual(money(0))\n+})\n"
        return "\u001eBRANCH\nfix/checkout-total\n\u001eLOG\n$log\n" +
            "\u001eUPSTREAM\norigin/fix/checkout-total\n\u001eAHEAD\n1\t0\n\u001eUNPUSHED\na41c2e9\n" +
            "\u001eDIFF\n$diff\n\u001eNEW\n$new\n\u001eEND\n"
    }

    // --- the shots -------------------------------------------------------------------------------

    @Test
    fun hosts() {
        val vm = hostsViewModel()
        compose.setContent { LeitstandTheme(darkTheme = true) { HostListScreen(vm, onOpenKeys = {}, onOpenTerminal = {}) } }
        waitForTabs()
        compose.waitUntil(5_000) { compose.onAllNodes(hasText("fix flaky test")).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText(context.getString(R.string.iterm_start_agent), useUnmergedTree = true).assertExists()
        answerUsage()
        compose.waitUntil(5_000) { compose.onAllNodes(androidx.compose.ui.test.hasTestTag(USAGE_STRIP_TAG)).fetchSemanticsNodes().isNotEmpty() }
        shot("hosts")
    }

    @Test
    fun capacity() {
        compose.setContent {
            LeitstandTheme(darkTheme = true) {
                Surface {
                    Column(Modifier.width(393.dp).padding(16.dp),
                        verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(8.dp)) {
                        val samples = listOf(0.23f, 0.87f, 0.97f, 1f)
                        val names = listOf("webshop", "leitstand", "release", "docs")
                        samples.forEachIndexed { index, used ->
                            val trend = listOf(0.0f, 0.1f, 0.12f, 0.42f, 0.5f, 0.85f, 1f).mapIndexed { i, value ->
                                UsagePoint(i * 600000L, value * used)
                            }
                            TabRow(ItermTab("meter$index", 0, index, names[index],
                                "~/projects/" + names[index], listOf(Tool.Claude, Tool.Codex, Tool.Agy, Tool.Codex)[index],
                                Status.Done, 80, 24), {},
                                quota = if (used == 1f) SessionQuota.Empty(null) else SessionQuota.Meter(used, trend))
                        }
                    }
                }
            }
        }
        shot("capacity")
    }

    @Test
    fun sessionQuota() {
        compose.setContent {
            LeitstandTheme(darkTheme = true) {
                val density = LocalDensity.current.density
                Surface {
                    Column(Modifier.padding(12.dp)) {
                        listOf(360, 288).forEachIndexed { index, width ->
                            androidx.compose.runtime.CompositionLocalProvider(
                                LocalDensity provides androidx.compose.ui.unit.Density(density, if (index == 0) 1f else 1.4f),
                            ) {
                                Column(Modifier.width(width.dp).padding(vertical = 8.dp)) {
                                    TabRow(ItermTab("q$index", 0, index, "docs: release notes and integration tests",
                                        "~/projects/webshop", Tool.Codex, Status.Waiting, 80, 24), {},
                                        quota = SessionQuota.Empty(System.currentTimeMillis() + 3600000))
                                }
                            }
                        }
                    }
                }
            }
        }
        shot("session-quota")
    }

    /** What a session points at: underlined in the wrapped view, and as a list. */
    @Test
    fun refs() {
        val de = lang == "de"
        val rows = (if (de) listOf(
            "❯ Bau bitte den neuen Turbo S ein, so wie auf dem Foto.", "  [Image #3]", "",
            "● Read(docs/fahrwerk.md)", "  ⎿  Read 84 lines", "",
            "● Update(src/cars/turbo.ts)", "  ⎿  Added 41 lines, removed 12 lines", "",
            "● Bash(npm test)", "  ⎿  212 passed", "",
            "● Der neue Turbo S ist live auf https://grandprix.example.org.", "",
            "  Bilder von allen Seiten liegen in /private/tmp/scratchpad/turbo.",
            "  Die Messwerte stehen in docs/fahrwerk.md:12.", "", "✻ Cooked for 2m 3s · done 14:31",
        ) else listOf(
            "❯ Please add the new Turbo S, like in the photo.", "  [Image #3]", "",
            "● Read(docs/fahrwerk.md)", "  ⎿  Read 84 lines", "",
            "● Update(src/cars/turbo.ts)", "  ⎿  Added 41 lines, removed 12 lines", "",
            "● Bash(npm test)", "  ⎿  212 passed", "",
            "● The new Turbo S is live at https://grandprix.example.org.", "",
            "  Pictures from every side are in /private/tmp/scratchpad/turbo.",
            "  The measurements are in docs/fahrwerk.md:12.", "", "✻ Cooked for 2m 3s · done 14:31",
        )).map { listOf(Run(it)) }
        compose.setContent {
            LeitstandTheme(darkTheme = true) {
                Column {
                    ReflowView(Frame("a", 100, rows.size, 0, 0, rows), 12f, {}, {},
                        Modifier.weight(1f), cwd = "/Users/alex/grandprix", pasted = true, onOpen = {})
                    Surface(color = androidx.compose.material3.MaterialTheme.colorScheme.surfaceContainerLow) {
                        RefsContent(
                            SessionRefs.list(rows, 100, "/Users/alex/grandprix", pasted = true), false, {}, Modifier.padding(top = 16.dp))
                    }
                }
            }
        }
        shot("refs")
    }

    @Test
    fun pictures() {
        val names = listOf("chase", "front", "menu", "quarter", "race", "rear", "side", "top").map { "$it.jpg" }
        val entries = names.map { RemoteEntry(it, "/t/$it", false, 1000, 0) } +
            RemoteEntry("notes.md", "/t/notes.md", false, 1000, 0)
        fun picture(i: Int) = Bitmap.createBitmap(240, 160, Bitmap.Config.ARGB_8888).also { b ->
            val hsv = { h: Float, v: Float -> android.graphics.Color.HSVToColor(floatArrayOf(h, 0.5f, v)) }
            for (y in 0 until 160) for (x in 0 until 240) b.setPixel(x, y, hsv((i * 40 + x / 6f) % 360, if (y > 100) 0.35f else 0.8f))
        }
        compose.setContent {
            LeitstandTheme(darkTheme = true) {
                Surface { PictureGrid(entries, { e -> names.indexOf(e.name).takeIf { it >= 0 }?.let(::picture) }, {}) }
            }
        }
        shot("pictures")
    }

    @Test
    fun control() {
        val ui = ComputerUi(ComputerState(63, false, false, true))
        compose.setContent {
            LeitstandTheme(darkTheme = true) {
                Surface(Modifier.fillMaxSize(), color = androidx.compose.material3.MaterialTheme.colorScheme.surfaceContainerLow) {
                    Column(Modifier.padding(top = 24.dp)) { ControlContent("studio-mac", ui, {}, {}) }
                }
            }
        }
        shot("control")
    }

    @Test
    fun recall() {
        val de = lang == "de"
        val p = "/Users/dev/projects"
        val lost = LostTabs(listOf(
            LostTab("a", Tool.Claude, "fix flaky test", "$p/webshop", true),
            LostTab("b", Tool.Codex, "docs: release notes", "$p/webshop", true),
            LostTab("c", Tool.Agy, "ui: dark mode toggle", "$p/dashboard", true),
            LostTab("d", Tool.Claude, if (de) "Kasse: Preisabfrage" else "checkout: price request", "$p/webshop", true),
            LostTab("e", Tool.Shell, "logs", "$p/infra", true),
        ), 1_765_000_000)
        compose.setContent {
            LeitstandTheme(darkTheme = true) {
                Surface(Modifier.fillMaxSize(), color = androidx.compose.material3.MaterialTheme.colorScheme.surfaceContainerLow) {
                    Column {
                        RecallRow(lost, Modifier.padding(16.dp)) {}
                        RecallContent(lost, {}, {})
                    }
                }
            }
        }
        shot("recall")
    }

    @Test
    fun ledger() {
        val today = java.time.LocalDate.parse("2026-12-30")
        compose.setContent {
            LeitstandTheme(darkTheme = true) {
                LedgerContent(sampleLedger(today, 90), emptyList(), emptyMap(), emptyMap(), today, {}, {},
                    kotlinx.coroutines.Dispatchers.Unconfined)
            }
        }
        shot("ledger")
    }

    @Test
    fun recap() {
        val de = lang == "de"
        val recap = if (de) Recap(
            "Der wackelige Test im Warenkorb ist behoben, aber noch nicht veröffentlicht.",
            listOf("Der Test scheitert nicht mehr zufällig: 50 Durchläufe hintereinander waren grün.",
                "Die Ursache war eine Preisabfrage, die manchmal zu spät ankam."),
            listOf("Im echten Shop hat noch niemand den Warenkorb ausprobiert.", "Die Änderung ist noch nicht hochgeladen."),
            "Der Fehler ist wirklich verstanden, nicht nur überdeckt. Dieselbe Preisabfrage steckt aber auch in der Kasse, und dort hat der Agent nicht nachgesehen.",
            listOf(RecapSuggestion("Kasse auf denselben Fehler prüfen", "Dort könnte der Fehler Kunden treffen.",
                "Prüfe, ob die Kasse die Preise genauso abfragt wie vorher der Warenkorb. Wenn ja, behebe es dort auf dieselbe Weise und lass den Test 50-mal laufen."),
                RecapSuggestion("Änderung hochladen", "Wenn die Kasse warten kann.",
                    "Lade die Korrektur am Warenkorb hoch und sag mir, ob die Prüfung danach grün ist.")),
            Tool.Claude, false)
        else Recap(
            "The flaky cart test is fixed but not released yet.",
            listOf("The test no longer fails at random: 50 runs in a row were green.", "The cause was a price request that sometimes came back too late."),
            listOf("Nobody has tried the cart in the real shop yet.", "The change is not pushed yet."),
            "The bug is understood, not just covered up. The checkout uses the same price request, though, and the agent did not look there.",
            listOf(RecapSuggestion("Check the checkout too", "There the bug could hit customers.",
                "Check whether the checkout requests prices the way the cart did before. If so, fix it there the same way and run the test 50 times."),
                RecapSuggestion("Push the change", "If the checkout can wait.",
                    "Push the cart fix and tell me whether the checks are green afterwards.")),
            Tool.Claude, false)
        compose.setContent {
            LeitstandTheme(darkTheme = true) {
                Surface(color = androidx.compose.material3.MaterialTheme.colorScheme.surfaceContainerLow) {
                    RecapContent(RecapState.Ready(recap), {}, Modifier.padding(top = 16.dp))
                }
            }
        }
        shot("recap")
    }

    @Test
    fun usage() {
        val now = System.currentTimeMillis()
        val providers = UsageWire.providers(org.json.JSONArray(usageJson(now)))
        compose.setContent {
            LeitstandTheme(darkTheme = true) {
                androidx.compose.material3.Surface(color = androidx.compose.material3.MaterialTheme.colorScheme.surfaceContainerLow) {
                    UsageSheetContent(providers, host.label, now, Modifier.padding(top = 16.dp))
                }
            }
        }
        compose.onNodeWithTag(usageCardTag("claude")).assertExists()
        shot("usage")
    }

    @Test
    fun mirror() {
        val images = thumbnails()
        compose.setContent { LeitstandTheme(darkTheme = true) { Mirror(scrollback() + terminalLines(), MirrorHistory.Off, images) } }
        compose.onNode(hasSetTextAction()).performTextInput(
            if (de) "Der Bezahlen-Knopf verdeckt auf kleinen Bildschirmen die Fußzeile, siehe Bilder und Log."
            else "The pay button hides the footer on small screens, see the images and log.",
        )
        shot("mirror")
    }

    @Test
    fun history() {
        val lines = scrollback() + terminalLines().take(12)
        compose.setContent {
            LeitstandTheme(darkTheme = true) {
                Mirror(lines, MirrorHistory.Shown(lines, newBelow = true, agentWaiting = false), emptyList())
            }
        }
        compose.onNodeWithText(context.getString(R.string.history_back_to_live), useUnmergedTree = true).assertExists()
        shot("history")
    }

    @Test
    fun launch() {
        val vm = hostsViewModel()
        val prefs = LaunchPrefs(context)
        val hostId = 1L
        listOf("~/projects/infra", "~/projects/dashboard", "~/projects/webshop").forEach { prefs.addRecent(hostId, it) }
        val model = AgentLaunchModel(
            hostId = hostId, prefs = prefs, commands = AgentCommands(context),
            loadDirs = {
                DirsResult.Ok("~/projects", listOf("api-gateway", "dashboard", "infra", "mobile-app", "webshop")
                    .map { DirEntry(it, "~/projects/$it") })
            },
            launch = { _, _ -> LaunchResult.Ok("t5") },
            scope = main,
        )
        model.open(1)
        model.pick("~/projects/webshop")
        compose.setContent {
            LeitstandTheme(darkTheme = true) {
                Box(Modifier.fillMaxSize()) {
                    HostListScreen(vm, onOpenKeys = {}, onOpenTerminal = {})
                    Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.45f)))
                    Surface(
                        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth(),
                    ) {
                        Column {
                            Box(
                                Modifier.padding(vertical = 22.dp).size(32.dp, 4.dp).align(Alignment.CenterHorizontally)
                                    .background(MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f), CircleShape),
                            )
                            AgentLaunchContent(model, Modifier.padding(bottom = 24.dp))
                        }
                    }
                }
            }
        }
        waitForTabs()
        compose.waitUntil(5_000) { compose.onAllNodes(hasText("claude")).fetchSemanticsNodes().isNotEmpty() }
        shot("launch")
    }

    /** Invented project on the Mac for the file browser shots. */
    private fun filesViewModel(): FilesViewModel {
        val home = "/Users/dev"
        val p = "$home/projects/webshop"
        val readme = if (de) """
            # Webshop

            Der Shop für die **Winter-Kollektion**: Katalog, Warenkorb und Kasse.

            ## Loslegen

            1. Abhängigkeiten installieren
            2. Datenbank starten
            3. Tests laufen lassen

            ```sh
            npm install
            npm test -- checkout
            ```

            ## Stand

            | Bereich | Tests | Status |
            |---|---|---|
            | Katalog | 42 | grün |
            | Warenkorb | 14 | grün |
            | Kasse | 9 | in Arbeit |

            > Gutscheine gelten nur bis Ende Februar.
        """.trimIndent() else """
            # Webshop

            The shop for the **winter collection**: catalogue, cart and checkout.

            ## Getting started

            1. Install the dependencies
            2. Start the database
            3. Run the tests

            ```sh
            npm install
            npm test -- checkout
            ```

            ## Status

            | Area | Tests | State |
            |---|---|---|
            | Catalogue | 42 | green |
            | Cart | 14 | green |
            | Checkout | 9 | in progress |

            > Coupons are valid until the end of February.
        """.trimIndent()
        val bytes = readme.toByteArray()
        val cart = ("import { Item, Coupon } from \"./types\";\n\nconst SHIPPING = 4.9;\n\n/**\n * " + (if (de) "Gutscheine gelten nur auf die Winter-Kollektion." else "Coupons count for the winter collection only.") + "\n */\n" + """
            export function total(items: Item[], coupon?: Coupon) {
              let sum = 0;
              for (const item of items) {
                const price = item.price * item.count;
                // 1500 = 15.00 EUR
                if (coupon && item.tags.includes("winter")) {
                  sum += price * (1 - coupon.rate);
                } else {
                  sum += price;
                }
              }
              return sum > 5000 ? sum : sum + SHIPPING * 100;
            }

            export async function save(id: string, items: Item[]) {
              const res = await fetch(`/api/cart/${'$'}{id}`, {
                method: "PUT",
                body: JSON.stringify({ items }),
              });
              if (!res.ok) throw new Error("cart not saved");
              return res.json();
            }
        """.trimIndent() + "\n").toByteArray()
        val t = 1_765_000_000L
        fun f(name: String, size: Long, days: Int) = RemoteEntry(name, "$p/$name", false, size, t - days * 86_400L)
        fun d(name: String, days: Int) = RemoteEntry(name, "$p/$name", true, 0, t - days * 86_400L)
        val entries = listOf(
            d("docs", 2), d("src", 0), d("tests", 0), d(".git", 0),
            f("README.md", bytes.size.toLong(), 1), f("CHANGELOG.md", 8_412, 3), f("checkout-flow.pdf", 1_284_000, 6),
            f("cart-mobile.png", 412_000, 1), f("cart.ts", cart.size.toLong(), 0), f("deploy.sh", 1_204, 9), f("package.json", 1_942, 4),
            f("prices.csv", 18_330, 5), f("release-0.9.zip", 7_420_000, 12),
        )
        val files = FakeRemoteFiles(
            contents = mapOf("$p/README.md" to bytes, "$p/cart.ts" to cart),
            dirs = mapOf(home to listOf(d("projects", 0)), p to entries),
            home = home,
        )
        val hostEntity = host.copy(id = 1, keyId = 1)
        val cacheDir = java.io.File(context.cacheDir, "shots-" + System.nanoTime())
        return FilesViewModel(
            1, { _, _ -> OpenedFiles(hostEntity, files, null) }, FileCache(cacheDir),
        ).also { vm ->
            vm.navigate(p)
        }
    }

    @Test
    fun files() {
        val vm = filesViewModel()
        compose.setContent { LeitstandTheme(darkTheme = true) { FilesScreen(vm, onBack = {}) } }
        compose.waitUntil(5_000) { compose.onAllNodes(hasText("checkout-flow.pdf")).fetchSemanticsNodes().isNotEmpty() }
        shot("files")
    }

    @Test
    fun markdown() {
        val vm = filesViewModel()
        compose.setContent { LeitstandTheme(darkTheme = true) { FilesScreen(vm, onBack = {}) } }
        compose.waitUntil(5_000) { compose.onAllNodes(hasText("README.md")).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("README.md").performClick()
        compose.waitUntil(5_000) { compose.onAllNodes(hasText("npm install\nnpm test -- checkout")).fetchSemanticsNodes().isNotEmpty() }
        shot("markdown")
    }

    @Test
    fun code() {
        val vm = filesViewModel()
        compose.setContent { LeitstandTheme(darkTheme = true) { FilesScreen(vm, onBack = {}) } }
        compose.waitUntil(5_000) { compose.onAllNodes(hasText("cart.ts")).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("cart.ts").performClick()
        compose.waitUntil(5_000) { compose.onAllNodes(hasText("  let sum = 0;")).fetchSemanticsNodes().isNotEmpty() }
        shot("code")
    }

    @Test
    fun changes() {
        val report = changesReport()
        val conn = object : Connection {
            override suspend fun exec(command: String, timeoutMs: Long) = ExecResult(0, report, "")
            override suspend fun openShell(cols: Int, rows: Int, command: String?): ShellChannel = error("unused")
            override suspend fun openCommand(command: String): CommandChannel = error("unused")
            override suspend fun openFiles(): RemoteFiles = error("unused")
            override val isConnected = true
            override fun close() {}
        }
        val vm = ChangesViewModel(1, "/Users/dev/projects/shop") { conn }
        compose.setContent { LeitstandTheme(darkTheme = true) { ChangesScreen(vm, onBack = {}) } }
        compose.waitUntil(5_000) { compose.onAllNodes(hasText("total.ts")).fetchSemanticsNodes().isNotEmpty() }
        vm.toggle("f:src/checkout/total.ts")
        compose.waitUntil(5_000) { compose.onAllNodes(hasText("  return money(Math.max(0, sum - discount(cart.coupon, sum)))")).fetchSemanticsNodes().isNotEmpty() }
        shot("changes")
    }

    @Test
    fun connectionLog() {
        val wifi = NetInfo(listOf("wifi"), "wlan0", listOf("192.168.1.2"))
        val net = NetState(NetInfo(listOf("vpn"), "tun0", listOf("100.100.100.100")), listOf(wifi))
        var dns = DnsCheck("example.com", DnsAnswer("system", 14), listOf(DnsAnswer("100.100.100.100", 12), DnsAnswer("192.168.1.2", 4)))
        var time = 1_798_600_000_000L
        val log = ConnectionLog(File(context.cacheDir, "log-$lang.json"), CoroutineScope(Dispatchers.Unconfined), { net }, { _, _ -> dns }, { time })
        log.problem(LogKind.Slow, "100.64.0.9", null, ms = 21_400)
        time += 780_000
        dns = DnsCheck("example.com", DnsAnswer("system", null, "timeout"), listOf(DnsAnswer("100.100.100.100", null, "timeout"), DnsAnswer("192.168.1.2", null, "timeout")))
        repeat(3) { log.problem(LogKind.Failed, "100.64.0.9", LogCode.TIMEOUT, "SocketTimeoutException: connect timed out", 10_000); time += 20_000 }
        compose.setContent { LeitstandTheme(darkTheme = true) { ConnectionLogScreen(log) {} } }
        shot("log")
        log.clear()
    }

    @Test
    fun settings() {
        compose.setContent { LeitstandTheme(darkTheme = true) { SettingsScreen(onBack = {}) } }
        compose.onNodeWithTag(ABOUT_ART_TAG).assertExists()
        // The whole About card, the end of the list: the Updates card sits above it.
        compose.onNodeWithText(context.getString(R.string.about_donate_hint)).performScrollTo()
        shot("settings")
    }
}

/** A phone of 393 x 852 dp (a common size), rendered at 2x. */
@Config(qualifiers = "en-w393dp-h852dp-xhdpi")
class ScreenshotEnTest : ScreenshotTest()

@Config(qualifiers = "de-w393dp-h852dp-xhdpi")
class ScreenshotDeTest : ScreenshotTest()
