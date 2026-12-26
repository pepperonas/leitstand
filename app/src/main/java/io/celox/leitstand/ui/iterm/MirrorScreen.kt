package io.celox.leitstand.ui.iterm

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material.icons.outlined.DesktopWindows
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Checkbox
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import kotlinx.coroutines.launch
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.DataUsage
import androidx.compose.material.icons.filled.Difference
import androidx.compose.material.icons.filled.PhoneAndroid
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.celox.leitstand.R
import io.celox.leitstand.agents.Shortcut
import io.celox.leitstand.ui.shortcuts.ShortcutDialog
import io.celox.leitstand.container
import io.celox.leitstand.images.ImagePolicy
import io.celox.leitstand.iterm.ItermBridge
import io.celox.leitstand.iterm.ItermTab
import io.celox.leitstand.iterm.SessionRef
import io.celox.leitstand.iterm.SessionRefs
import io.celox.leitstand.files.RemotePaths
import androidx.compose.material.icons.filled.PhotoLibrary
import io.celox.leitstand.iterm.Status
import io.celox.leitstand.iterm.Tool
import io.celox.leitstand.ui.images.AttachmentRow
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import io.celox.leitstand.session.TermlibBackendFactory
import org.connectbot.terminal.Terminal
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.layout.layout
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.foundation.gestures.calculateCentroid
import kotlin.math.abs

/** Marks „add a shortcut“ in the edit state. */
private val NEW_SHORTCUT = Shortcut("", "", "")

const val MIRROR_CHANGES_TAG = "mirror-changes"
const val MIRROR_TERMINAL_TAG = "mirror-terminal"
const val MIRROR_CONTENT_TAG = "mirror-content"

/** After the user moved the view by hand, the cursor does not pull it back for this long. */
private const val FOLLOW_PAUSE_MS = 5_000L

/**
 * Live mirror of one iTerm2 tab, the agent keys and a prompt field.
 *
 * Sizing ([MirrorLayout]): with „Handy-Format“ the tab gets exactly the cells that fit this screen
 * at the user's font size; at Mac size all rows fill the height at a readable size and the view
 * pans sideways (one finger, or it follows the cursor). Two fingers zoom: the new size is kept
 * ([MirrorDisplayPrefs]) and, in „Handy-Format“, resizes the tab once the gesture ends.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun MirrorScreen(
    vm: MirrorViewModel,
    onBack: () -> Unit,
    onSwitchTab: (tabId: String) -> Unit = {},
    /** „Änderungen“ for the tab's folder; null hides the button. */
    onOpenChanges: ((cwd: String) -> Unit)? = null,
    /** Shows the first of these paths of the computer that exists. */
    onOpenPath: ((paths: List<String>) -> Unit)? = null,
) {
    val ui by vm.ui.collectAsStateWithLifecycle()
    val terminal by vm.terminal.collectAsStateWithLifecycle()
    val issue by vm.issue.collectAsStateWithLifecycle()
    val cursor by vm.cursor.collectAsStateWithLifecycle()
    val frame by vm.frame.collectAsStateWithLifecycle()
    val history by vm.history.collectAsStateWithLifecycle()
    val suggestedPrompt by vm.suggestedPrompt.collectAsStateWithLifecycle()
    // Back from the background (bridges were closed) or after a failure: open a new bridge.
    LifecycleResumeEffect(vm) {
        vm.reconnect(force = false)
        onPauseOrDispose { }
    }
    val attachments by vm.attachments.collectAsStateWithLifecycle()
    val upload by vm.upload.collectAsStateWithLifecycle()
    val preparing by vm.preparing.collectAsStateWithLifecycle()
    val sending by vm.sending.collectAsStateWithLifecycle()
    val sentCount by vm.sentCount.collectAsStateWithLifecycle()
    val optimizing by vm.optimizing.collectAsStateWithLifecycle()
    val optimizedEvent by vm.optimizedPrompt.collectAsStateWithLifecycle()
    val live = ui.status == MirrorStatus.Live
    val snackbar = remember { SnackbarHostState() }
    val context = LocalContext.current
    LaunchedEffect(vm) {
        vm.messages.collect { msg ->
            // Typing while offline fails per key: one snackbar at a time, not a queue of them.
            if (snackbar.currentSnackbarData == null) launch { snackbar.showSnackbar(msg.resolve(context)) }
        }
    }
    val leaveNow by rememberUpdatedState(onBack)
    LaunchedEffect(vm) { vm.leave.collect { leaveNow() } }
    val resources = LocalResources.current
    LaunchedEffect(vm) {
        // Images shared while this screen is open: never navigate away (that would drop the draft or
        // cancel an upload); offer to attach them here. Left alone, they wait on the host list.
        vm.shareArrived.collect { count ->
            val result = snackbar.showSnackbar(
                message = resources.getQuantityString(R.plurals.share_arrived, count, count),
                actionLabel = resources.getString(R.string.share_attach_here),
                duration = SnackbarDuration.Long,
            )
            if (result == SnackbarResult.ActionPerformed) vm.takeShare()
        }
    }
    val imeVisible by rememberUpdatedState(WindowInsets.isImeVisible)
    val prefs = remember(context) { MirrorDisplayPrefs(context) }
    var phoneFont by remember { mutableFloatStateOf(prefs.phoneFont) }
    var desktopZoom by remember { mutableFloatStateOf(prefs.desktopZoom) }
    var area by remember { mutableStateOf(IntSize.Zero) }
    // The height without the soft keyboard: the keyboard must not shrink the font or the tab.
    var fullHeight by remember { mutableIntStateOf(0) }
    val density = LocalDensity.current.density
    // Kept here, not in the terminal view: the pan survives a visit to the history.
    val viewport = remember(ui.phoneFormat, vm) { MirrorViewport() }
    var tabSheetOpen by rememberSaveable { mutableStateOf(false) }
    val sessionKey = "${vm.hostId}:${vm.tabId}"
    var currentDraft by rememberSaveable(sessionKey) { mutableStateOf(vm.initialDraft) }
    val shortcutStore = LocalContext.current.container.shortcuts
    val shortcuts by shortcutStore.list.collectAsStateWithLifecycle()
    /** The shortcut being edited; [NEW_SHORTCUT] for a new one. */
    var editingShortcut by remember { mutableStateOf<Shortcut?>(null) }
    var injectedToken by rememberSaveable { mutableIntStateOf(0) }
    var injectedText by rememberSaveable { mutableStateOf("") }
    var seenOptimizedToken by rememberSaveable { mutableIntStateOf(0) }
    LaunchedEffect(optimizedEvent) {
        val ev = optimizedEvent ?: return@LaunchedEffect
        if (ev.token > seenOptimizedToken) {
            seenOptimizedToken = ev.token
            injectedText = ev.optimized
            injectedToken++
            launch {
                val res = snackbar.showSnackbar(
                    message = resources.getString(R.string.prompt_optimized_done),
                    actionLabel = resources.getString(R.string.prompt_optimize_undo),
                    duration = SnackbarDuration.Short,
                )
                if (res == SnackbarResult.ActionPerformed) {
                    injectedText = ev.original
                    injectedToken++
                }
            }
        }
    }
    val canAdoptSuggestion = remember(suggestedPrompt, currentDraft) {
        val s = suggestedPrompt
        s != null && currentDraft.trim() != s.trim() && !currentDraft.trimEnd().endsWith(s.trim())
    }
    val otherWaiting = remember(ui.tabs, vm.tabId) {
        ui.tabs.count { it.id != vm.tabId && it.status == Status.Waiting }
    }
    val canSwitch = ui.tabs.size > 1
    /** „Tab umbenennen“ from the ⋮ menu: the rename dialog for this tab. */
    var renaming by rememberSaveable { mutableStateOf(TabDialog.None) }
    var usageOpen by rememberSaveable { mutableStateOf(false) }
    var recapOpen by rememberSaveable { mutableStateOf(false) }
    val refs by vm.refs.collectAsStateWithLifecycle()
    val refsLoading by vm.refsLoading.collectAsStateWithLifecycle()
    /** A tapped line with more than one path or link: which one? */
    var refChoice by remember { mutableStateOf<List<SessionRef>?>(null) }
    val uriHandler = androidx.compose.ui.platform.LocalUriHandler.current
    val openRef = { ref: SessionRef ->
        val target = ref.targets.first()
        val number = ref.number
        if (number != null) vm.openPasted(number)
        else if (ref.kind != SessionRef.Kind.Web) onOpenPath?.invoke(ref.targets)
        // Terminal text is untrusted: only web links leave the app.
        else if (RemotePaths.isSafeExternalLink(target)) runCatching { uriHandler.openUri(target) }.onFailure {
            android.widget.Toast.makeText(context, R.string.open_link_failed, android.widget.Toast.LENGTH_SHORT).show()
        }
        Unit
    }
    val showPath by rememberUpdatedState(onOpenPath)
    LaunchedEffect(vm) { vm.pastedPath.collect { showPath?.invoke(listOf(it)) } }
    val pasted = vm.opensPasted(ui)
    val openRefs = { found: List<SessionRef> -> if (found.size == 1) openRef(found.single()) else refChoice = found }
    val tabCwd = ui.tabs.firstOrNull { it.id == vm.tabId }?.cwd

    Scaffold(
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            TopAppBar(
                title = {
                    MirrorTitle(
                        title = ui.title ?: stringResource(backendTitle(vm.backendNow())),
                        tool = ui.tool,
                        otherWaiting = otherWaiting,
                        canSwitch = canSwitch,
                        onClick = if (canSwitch) ({ tabSheetOpen = true }) else null,
                    )
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.back))
                    }
                },
                actions = {
                    val cwd = ui.tabs.firstOrNull { it.id == vm.tabId }?.cwd
                    MirrorMenu(
                        phoneFormat = ui.phoneFormat,
                        onPhoneFormat = { next ->
                            if (next) {
                                phoneFont = MirrorDisplayPrefs.DEFAULT_PHONE_FONT
                                prefs.phoneFont = phoneFont
                            }
                            vm.setPhoneFormat(next)
                            prefs.phoneFormat = next
                        },
                        onRefs = if (onOpenPath != null && frame != null) ({ vm.loadRefs() }) else null,
                        onRecap = if (live) ({ vm.openRecap(); recapOpen = true }) else null,
                        onOpenChanges = if (onOpenChanges != null && cwd != null) ({ onOpenChanges(cwd) }) else null,
                        onRename = if (ItermBridge.CAP_RENAME in ui.caps) ({ renaming = TabDialog.Rename }) else null,
                        onColor = if (ItermBridge.CAP_COLOR in ui.caps) ({ renaming = TabDialog.Color }) else null,
                        onUsage = if (ui.usage != null) ({ usageOpen = true }) else null,
                    )
                },
            )
        },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding).imePadding()) {
            Box(
                Modifier.weight(1f).fillMaxWidth().background(TermlibBackendFactory.Background)
                    .onSizeChanged { size ->
                        if (!imeVisible || fullHeight == 0 || size.width != area.width) fullHeight = size.height
                        area = size
                    }
                    .testTag(MIRROR_TERMINAL_TAG),
            ) {
                val sizing = MirrorSizing(
                    phone = ui.phoneFormat,
                    phoneFont = phoneFont,
                    desktopZoom = desktopZoom,
                    area = area,
                    fullHeight = fullHeight.takeIf { it > 0 } ?: area.height,
                )
                val shown = history as? MirrorHistory.Shown
                if (shown != null) {
                    // The live emulator stays alive and keeps being fed; only its view leaves.
                    val t = terminal
                    val font = when {
                        ui.phoneFormat -> phoneFont
                        t != null && area.width > 0 && area.height > 0 -> mirrorFont(t.cols, t.rows, sizing, density)
                        else -> phoneFont
                    }
                    // Auto format: the history is wrapped to the phone like the live view.
                    val cols = if (ui.phoneFormat && area.width > 0) reflowColumns(area.width, font, density) else 0
                    val width = frame?.cols ?: 0
                    val lines = remember(shown.lines, cols, width, tabCwd, pasted) {
                        val linked = SessionRefs.mark(shown.lines, width, tabCwd, pasted)
                        if (cols > 0) reflow(linked, cols).lines else linked
                    }
                    Column(Modifier.fillMaxSize()) {
                        HistoryView(lines, fontSp = font, modifier = Modifier.weight(1f).fillMaxWidth(),
                            onOpen = if (onOpenPath != null) openRefs else null,
                            onUse = { text ->
                                if (!sending && !optimizing && upload == null) {
                                    injectedText = if (currentDraft.isBlank()) text else "$currentDraft\n$text"
                                    injectedToken++
                                }
                                vm.closeHistory()
                            }, onLeave = vm::closeHistory)
                        HistoryOverlay(shown, onClose = vm::closeHistory)
                    }
                } else if (ui.phoneFormat) ReflowView(
                    frame = frame,
                    fontSp = phoneFont,
                    onPullDown = { if (live) vm.openHistory() },
                    onZoomed = { factor ->
                        phoneFont = (phoneFont * factor).coerceIn(MirrorLayout.MIN_READABLE_FONT, MirrorLayout.MAX_FONT)
                        prefs.phoneFont = phoneFont
                    },
                    modifier = Modifier.fillMaxSize(),
                    cwd = tabCwd,
                    pasted = pasted,
                    onOpen = if (onOpenPath != null) openRefs else null,
                ) else MirrorTerminalView(
                    terminal = terminal,
                    cursor = cursor,
                    view = viewport,
                    sizing = sizing,
                    live = live,
                    onPullDown = vm::openHistory,
                    onZoomed = { factor ->
                        if (ui.phoneFormat) {
                            phoneFont = (phoneFont * factor).coerceIn(MirrorLayout.MIN_FONT, MirrorLayout.MAX_FONT)
                            prefs.phoneFont = phoneFont
                        } else {
                            desktopZoom = (desktopZoom * factor).coerceIn(MirrorDisplayPrefs.MIN_ZOOM, MirrorDisplayPrefs.MAX_ZOOM)
                            prefs.desktopZoom = desktopZoom
                        }
                    },
                    modifier = Modifier.fillMaxSize(),
                )
                if (shown == null) HistoryOverlay(history, onClose = vm::closeHistory)
                when (val st = ui.status) {
                    MirrorStatus.Connecting ->
                        if (terminal == null) LoadingIndicator(Modifier.align(Alignment.Center))
                        else ReconnectingBadge(Modifier.align(Alignment.TopEnd)) // the frame shown is stale
                    MirrorStatus.Live -> Unit
                    MirrorStatus.TabGone -> StatusCard(
                        title = stringResource(R.string.mirror_tab_gone),
                        body = stringResource(R.string.mirror_tab_gone_body),
                        action = stringResource(R.string.close),
                        onAction = onBack,
                        modifier = Modifier.align(Alignment.BottomCenter),
                    )
                    is MirrorStatus.Disconnected -> StatusCard(
                        title = stringResource(R.string.mirror_disconnected),
                        body = st.state?.let { unavailableText(it, ui.hostname.orEmpty()).resolve() },
                        action = stringResource(R.string.iterm_retry),
                        onAction = { vm.reconnect(force = true) },
                        modifier = Modifier.align(Alignment.BottomCenter),
                    )
                }
            }
            if (live && history is MirrorHistory.Off) issue?.let {
                Text(stringResource(it), Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
                    color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
            }
            if (live && history is MirrorHistory.Off && issue == R.string.issue_subscription) {
                val handler = androidx.compose.ui.platform.LocalUriHandler.current
                androidx.compose.material3.TextButton(onClick = {
                    runCatching { handler.openUri("https://claude.ai/settings/billing") }.onFailure {
                        android.widget.Toast.makeText(context, R.string.open_link_failed, android.widget.Toast.LENGTH_SHORT).show()
                    }
                }) { Text(stringResource(R.string.claude_billing)) }
            }
            if (history is MirrorHistory.Off) AgentControls(
                vm, ui.tool, live && !sending && !optimizing && upload == null, currentDraft,
                replaceDraft = { injectedText = it; injectedToken++ },
                notice = { snackbar.showSnackbar(it) },
            ) { canType ->
            AgentBar(
                onSend = vm::type,
                enabled = canType,
                hasSuggestion = canAdoptSuggestion,
                onTabClick = {
                    val s = suggestedPrompt
                    if (canAdoptSuggestion && s != null && !sending && !optimizing && upload == null) {
                        vm.closeHistory()
                        injectedText = if (currentDraft.isBlank()) s else "${currentDraft.trimEnd()} $s"
                        injectedToken++
                    } else {
                        vm.type(AgentKey.Tab.text)
                    }
                },
                shortcuts = shortcuts,
                onShortcut = { sc ->
                    if (sc.send) promptPayload(sc.text)?.let(vm::type)
                    else {
                        injectedText = if (currentDraft.isBlank()) sc.text else "${currentDraft.trimEnd()} ${sc.text}"
                        injectedToken++
                    }
                },
                onEditShortcut = { editingShortcut = it ?: NEW_SHORTCUT },
                modifier = Modifier.padding(top = 4.dp),
            )
            }
            AttachmentRow(
                images = attachments,
                upload = upload,
                preparing = preparing,
                sending = sending,
                onRemove = vm::removeImage,
                onCancel = vm::cancelUpload,
                modifier = Modifier.padding(top = 4.dp),
            )
            PromptEditor(
                onSend = vm::submit,
                sentCount = sentCount,
                onImages = vm::addImages,
                onFiles = vm::addFiles,
                hasAttachments = hasSendableImages(attachments.size, preparing),
                busy = sending || upload != null,
                enabled = live,
                sessionKey = sessionKey,
                initialText = vm.initialDraft,
                injectedPrompt = if (injectedToken > 0) (injectedToken to injectedText) else null,
                onTextChange = {
                    currentDraft = it
                    vm.updateDraft(it)
                },
                onOptimize = vm::optimizePrompt,
                optimizing = optimizing,
                onCancelOptimize = vm::cancelOptimize,
                modifier = Modifier.padding(vertical = 4.dp),
            )
        }
    }

    editingShortcut?.let { sc ->
        ShortcutDialog(
            editing = sc.takeIf { it !== NEW_SHORTCUT },
            onSave = { shortcutStore.save(it); editingShortcut = null },
            onDelete = { shortcutStore.remove(it.id); editingShortcut = null },
            onDismiss = { editingShortcut = null },
        )
    }

    if (recapOpen) {
        val recap by vm.recap.collectAsStateWithLifecycle()
        // Restored after the process was gone: the summary is gone too, so there is nothing to show.
        recap?.let { RecapSheet(it, onAgain = { vm.openRecap(again = true) }) { recapOpen = false } }
    }
    refs?.let { found ->
        RefsSheet(found, refsLoading, onOpen = { vm.closeRefs(); openRef(it) }, onDismiss = vm::closeRefs)
    }
    refChoice?.let { found ->
        RefsSheet(found, false, onOpen = { refChoice = null; openRef(it) }, onDismiss = { refChoice = null })
    }
    if (usageOpen) ui.usage?.let { u ->
        io.celox.leitstand.ui.usage.UsageSheet(u, ui.hostname ?: "") { usageOpen = false }
    }
    if (renaming != TabDialog.None) {
        val current = ui.tabs.firstOrNull { it.id == vm.tabId }?.title?.ifBlank { null } ?: ui.title.orEmpty()
        val mine = ui.tabs.firstOrNull { it.id == vm.tabId }
        TabActionsUi(
            current,
            TabActions(
                onRename = { name: String -> vm.renameTab(vm.tabId, name) }.takeIf { ItermBridge.CAP_RENAME in ui.caps },
                onClose = null,
                onColor = { c: Int? -> vm.colorTab(vm.tabId, c) }.takeIf { ItermBridge.CAP_COLOR in ui.caps },
            ),
            renaming, { renaming = it }, color = mine?.color,
        )
    }

    if (tabSheetOpen && ui.tabs.isNotEmpty()) {
        ModalBottomSheet(onDismissRequest = { tabSheetOpen = false }) {
            MirrorTabPicker(
                tabs = ui.tabs,
                usage = ui.usage,
                currentTabId = vm.tabId,
                onSelect = { chosen ->
                    tabSheetOpen = false
                    if (chosen.id != vm.tabId) onSwitchTab(chosen.id)
                },
                onRenameTab = if (ItermBridge.CAP_RENAME in ui.caps) ({ t, name -> vm.renameTab(t.id, name) }) else null,
                onCloseTab = if (ItermBridge.CAP_CLOSE in ui.caps) ({ t -> tabSheetOpen = false; vm.closeTab(t.id) }) else null,
                onColorTab = if (ItermBridge.CAP_COLOR in ui.caps) ({ t, c -> vm.colorTab(t.id, c) }) else null,
                onKeepTab = if (ItermBridge.CAP_KEEP in ui.caps) ({ t, on -> vm.keepTab(t.id, on) }) else null,
            )
        }
    }
}

/** What the mirror is sized for; [fullHeight] is the area's height without the soft keyboard. */
@Immutable
private data class MirrorSizing(
    val phone: Boolean,
    val phoneFont: Float,
    val desktopZoom: Float,
    val area: IntSize,
    val fullHeight: Int,
)

/**
 * termlib's terminal at the frame's size and a font chosen here ([MirrorLayout]); termlib gets a
 * box of exactly cols×rows cells at that font, so it neither picks its own size nor draws its
 * „forced size“ frame. The box may be larger than the view: it starts at the top left and pans.
 * The terminal ignores the system font scale (see [MirrorLayout]). Holds the emulator while composed.
 */
@Composable
private fun MirrorTerminalView(
    terminal: MirrorTerminal?,
    cursor: Pair<Int, Int>,
    view: MirrorViewport,
    sizing: MirrorSizing,
    live: Boolean,
    onPullDown: () -> Unit,
    onZoomed: (Float) -> Unit,
    modifier: Modifier,
) {
    if (terminal == null) return
    DisposableEffect(terminal) {
        terminal.holdTerminal()
        onDispose { terminal.dropTerminal() }
    }
    val emulator = terminal.emulator ?: return
    val area = sizing.area
    if (area.width <= 0 || area.height <= 0) return
    val density = LocalDensity.current.density
    val font = remember(terminal.cols, terminal.rows, sizing, density) { mirrorFont(terminal.cols, terminal.rows, sizing, density) }
    val cell = remember(font, density) { monospaceCell(font * density) }
    val (contentW, contentH) = MirrorLayout.contentPx(terminal.cols, terminal.rows, cell)
    SideEffect { view.bounds(contentW, contentH, area) }
    LaunchedEffect(cursor, contentW, contentH, area) {
        if (System.currentTimeMillis() - view.touchedAt < FOLLOW_PAUSE_MS) return@LaunchedEffect
        view.panX = MirrorLayout.follow(view.panX, cursor.first * cell.width, (cursor.first + 1) * cell.width, area.width, contentW)
        view.panY = MirrorLayout.follow(view.panY, cursor.second * cell.height, (cursor.second + 1) * cell.height, area.height, contentH)
    }
    val currentZoomed by rememberUpdatedState(onZoomed)
    val currentPullDown by rememberUpdatedState(onPullDown)
    val currentLive by rememberUpdatedState(live)
    Box(modifier.clipToBounds().mirrorGestures(view, live = { currentLive }, onPullDown = { currentPullDown() }) { currentZoomed(it) }) {
        Box(
            Modifier
                .layout { measurable, constraints ->
                    // Exactly the cells, even when that is larger than the view (it pans).
                    val p = measurable.measure(Constraints.fixed(contentW, contentH))
                    layout(constraints.maxWidth, constraints.maxHeight) { p.place(0, 0) }
                }
                .graphicsLayer {
                    translationX = view.panX
                    translationY = view.panY
                    scaleX = view.pinch
                    scaleY = view.pinch
                    transformOrigin = view.origin
                }
                .testTag(MIRROR_CONTENT_TAG),
        ) {
            CompositionLocalProvider(LocalDensity provides Density(density, 1f)) {
                Terminal(
                    emulator,
                    Modifier.fillMaxSize(),
                    initialFontSize = font.sp,
                    minFontSize = font.sp,
                    maxFontSize = font.sp,
                    backgroundColor = TermlibBackendFactory.Background,
                    foregroundColor = TermlibBackendFactory.Foreground,
                )
            }
        }
    }
}

/** The live terminal's font for [cols]×[rows] (also the history's, so both read the same). */
private fun mirrorFont(cols: Int, rows: Int, sizing: MirrorSizing, density: Float): Float =
    if (sizing.phone) MirrorLayout.localPhoneFont(cols, sizing.area.width, sizing.phoneFont, density, ::monospaceCell)
    else MirrorLayout.desktopFont(rows, sizing.fullHeight, sizing.desktopZoom, density, ::monospaceCell)

/** Pan offsets (≤ 0), the scale of a pinch in progress and when the user last moved the view. */
@Stable
private class MirrorViewport {
    var panX by mutableFloatStateOf(0f)
    var panY by mutableFloatStateOf(0f)
    var pinch by mutableFloatStateOf(1f)
    var origin by mutableStateOf(TransformOrigin(0f, 0f))
    var touchedAt = 0L
    var contentW = 0
    var contentH = 0
    var area = IntSize.Zero

    val canPan get() = contentW > area.width || contentH > area.height

    fun bounds(w: Int, h: Int, view: IntSize) {
        contentW = w; contentH = h; area = view
        panBy(0f, 0f)
    }

    fun panBy(dx: Float, dy: Float) {
        val x = MirrorLayout.clampPan(panX + dx, contentW, area.width)
        val y = MirrorLayout.clampPan(panY + dy, contentH, area.height)
        if (x != panX) panX = x
        if (y != panY) panY = y
    }
}

/**
 * Two fingers: zoom (shown scaled while the fingers move; [onZoomed] gets the factor once they
 * lift) and move. One finger, once past the touch slop, decides once: pulling down while the view
 * is at its top and the mirror is [live] ([pullOpensHistory]) calls [onPullDown] and spends the
 * rest of the gesture (a second finger then does not zoom the hidden view); otherwise it moves the
 * view when the screen is larger than the view. A tap still reaches the terminal (keyboard).
 * Watches the Initial pass, so the terminal never sees a gesture handled here.
 */
private fun Modifier.mirrorGestures(view: MirrorViewport, live: () -> Boolean, onPullDown: () -> Unit, onZoomed: (Float) -> Unit): Modifier = pointerInput(view) {
    awaitEachGesture {
        awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
        var pinching = false
        var panning = false
        var pulled = false
        var decided = false
        var travelled = Offset.Zero
        do {
            val event = awaitPointerEvent(PointerEventPass.Initial)
            val pressed = event.changes.count { it.pressed }
            if (pulled) {
                // History is opening: the rest of this gesture (a second finger too) is spent.
                event.changes.forEach { it.consume() }
            } else if (pressed >= 2) {
                if (!pinching) {
                    val c = event.calculateCentroid(useCurrent = true)
                    val w = view.contentW.coerceAtLeast(1).toFloat()
                    val h = view.contentH.coerceAtLeast(1).toFloat()
                    view.origin = TransformOrigin(((c.x - view.panX) / w).coerceIn(0f, 1f), ((c.y - view.panY) / h).coerceIn(0f, 1f))
                }
                pinching = true
                view.pinch = (view.pinch * event.calculateZoom()).coerceIn(0.3f, 4f)
                val pan = event.calculatePan()
                view.panBy(pan.x, pan.y)
                event.changes.forEach { it.consume() }
            } else if (!pinching && pressed == 1) {
                val change = event.changes.first { it.pressed }
                val delta = change.positionChange()
                travelled += delta
                if (!decided && travelled.getDistance() > viewConfiguration.touchSlop) {
                    decided = true
                    if (pullOpensHistory(travelled, viewConfiguration.touchSlop, view.panY, live())) {
                        pulled = true
                        onPullDown()
                    } else if (view.canPan) {
                        panning = true
                    }
                }
                if (pulled) change.consume()
                if (panning) {
                    view.panBy(delta.x, delta.y)
                    change.consume()
                }
            }
        } while (event.changes.any { it.pressed })
        if (pinching || panning) view.touchedAt = System.currentTimeMillis()
        if (pinching) {
            val factor = view.pinch
            view.pinch = 1f
            if (abs(factor - 1f) > 0.02f) onZoomed(factor)
        }
    }
}

@Composable
private fun ReconnectingBadge(modifier: Modifier) {
    Surface(
        color = MaterialTheme.colorScheme.secondaryContainer,
        shape = MaterialTheme.shapes.medium,
        modifier = modifier.padding(8.dp),
    ) {
        Row(Modifier.padding(horizontal = 10.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            LoadingIndicator(Modifier.size(20.dp))
            Spacer(Modifier.width(6.dp))
            Text(
                stringResource(R.string.mirror_reconnecting),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSecondaryContainer,
            )
        }
    }
}

@Composable
private fun StatusCard(title: String, body: String?, action: String, onAction: () -> Unit, modifier: Modifier) {
    Card(
        modifier = modifier.padding(24.dp),
        shape = MaterialTheme.shapes.extraLarge,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHighest),
    ) {
        Column(Modifier.padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(title, style = MaterialTheme.typography.titleLarge)
            if (body != null) {
                Spacer(Modifier.height(8.dp))
                Text(body, style = MaterialTheme.typography.bodyMedium)
            }
            Spacer(Modifier.height(16.dp))
            Button(onClick = onAction) { Text(action) }
        }
    }
}

const val MIRROR_TOOL_GLYPH_TAG = "mirror-tool-glyph"
const val MIRROR_TITLE_SWITCH_TAG = "mirror-title-switch"
const val MIRROR_OTHER_WAITING_TAG = "mirror-other-waiting"
fun mirrorPickerTabTag(id: String) = "mirror-picker-tab-$id"

/**
 * Top bar title: the tool's glyph in its colour (once known), then the tab's title. When the host
 * has more than one open tab ([canSwitch]), tapping opens the tab switcher and [otherWaiting] > 0
 * shows an amber badge so a waiting sibling agent is never missed.
 */
@Composable
fun MirrorTitle(
    title: String,
    tool: Tool?,
    otherWaiting: Int = 0,
    canSwitch: Boolean = false,
    onClick: (() -> Unit)? = null,
) {
    val clickable = canSwitch && onClick != null
    val mod = if (clickable) {
        Modifier
            .clip(MaterialTheme.shapes.medium)
            .clickable(role = Role.Button, onClickLabel = stringResource(R.string.mirror_switch_tab), onClick = onClick)
            .padding(horizontal = 4.dp, vertical = 4.dp)
            .testTag(MIRROR_TITLE_SWITCH_TAG)
    } else Modifier
    Row(modifier = mod, verticalAlignment = Alignment.CenterVertically) {
        if (tool != null) {
            Icon(
                toolStyle(tool).icon, contentDescription = stringResource(toolName(tool)), tint = toolColor(tool),
                modifier = Modifier.size(22.dp).testTag(MIRROR_TOOL_GLYPH_TAG),
            )
            Spacer(Modifier.width(8.dp))
        }
        Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
        if (clickable) {
            Icon(
                Icons.Filled.ArrowDropDown,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(20.dp),
            )
        }
        if (otherWaiting > 0) {
            val desc = pluralStringResource(R.plurals.mirror_other_waiting, otherWaiting, otherWaiting)
            Spacer(Modifier.width(6.dp))
            Surface(
                color = MaterialTheme.colorScheme.tertiary,
                shape = MaterialTheme.shapes.small,
                modifier = Modifier.testTag(MIRROR_OTHER_WAITING_TAG).semantics { contentDescription = desc },
            ) {
                Text(
                    "$otherWaiting",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onTertiary,
                    maxLines = 1,
                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                )
            }
        }
    }
}

/** Compact sheet of the host's open iTerm2 tabs (waiting ones first) for switching in place. */
@Composable
fun MirrorTabPicker(
    tabs: List<ItermTab>,
    currentTabId: String,
    onSelect: (ItermTab) -> Unit,
    modifier: Modifier = Modifier,
    /** Long press „Umbenennen“; null (the helper lacks cap `rename`) hides it. */
    onRenameTab: ((ItermTab, String) -> Unit)? = null,
    /** Long press „Schließen“; null (no cap `close`) hides it. */
    onCloseTab: ((ItermTab) -> Unit)? = null,
    /** Long press „Farbe“; null (no cap `color`) hides it. */
    onColorTab: ((ItermTab, Int?) -> Unit)? = null,
    /** Long press „Fire“; null (no cap `keep`) hides it. */
    onKeepTab: ((ItermTab, Boolean) -> Unit)? = null,
    usage: List<io.celox.leitstand.iterm.ProviderUsage>? = null,
) {
    val quotas = sessionQuotas(usage)
    Column(
        modifier.fillMaxWidth().padding(horizontal = 16.dp).navigationBarsPadding().padding(bottom = 16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            stringResource(R.string.mirror_switch_tab),
            style = MaterialTheme.typography.titleMedium,
            modifier = Modifier.padding(horizontal = 4.dp, vertical = 4.dp),
        )
        LazyColumn(
            modifier = Modifier.fillMaxWidth().heightIn(max = 420.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            items(tabs, key = { it.id }) { tab ->
                TabRow(
                    tab = tab,
                    onClick = { onSelect(tab) },
                    selected = tab.id == currentTabId,
                    quota = quotas[tab.tool],
                    tagPrefix = "mirror-picker-tab-",
                    actions = tabActions(tab, onRenameTab, onCloseTab, onColorTab, onKeepTab),
                )
            }
        }
    }
}

const val MIRROR_MENU_TAG = "mirror-menu"
const val MIRROR_PHONE_FORMAT_TAG = "mirror-phone-format"
const val MIRROR_RENAME_TAG = "mirror-rename"
const val MIRROR_COLOR_TAG = "mirror-color"
const val MIRROR_USAGE_TAG = "mirror-usage"
const val MIRROR_RECAP_TAG = "mirror-recap"
const val MIRROR_REFS_TAG = "mirror-refs"

/**
 * The ⋮ menu of the mirror: the session's summary, its pictures, files and links, changes of the tab's folder, renaming and colouring the tab, and
 * at the bottom Auto-Format (checked while on). Entries whose action is null are left out.
 */
@Composable
fun MirrorMenu(
    phoneFormat: Boolean,
    onPhoneFormat: (Boolean) -> Unit,
    onOpenChanges: (() -> Unit)?,
    onRename: (() -> Unit)?,
    onColor: (() -> Unit)? = null,
    onUsage: (() -> Unit)? = null,
    onRecap: (() -> Unit)? = null,
    onRefs: (() -> Unit)? = null,
) {
    var open by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { open = true }, modifier = Modifier.testTag(MIRROR_MENU_TAG)) {
            Icon(Icons.Filled.MoreVert, contentDescription = stringResource(R.string.mirror_more))
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            if (onRecap != null) DropdownMenuItem(
                text = { Text(stringResource(R.string.recap_menu)) },
                leadingIcon = { Icon(Icons.Filled.AutoAwesome, contentDescription = null) },
                onClick = { open = false; onRecap() },
                modifier = Modifier.testTag(MIRROR_RECAP_TAG),
            )
            if (onRefs != null) DropdownMenuItem(
                text = { Text(stringResource(R.string.refs_menu)) },
                leadingIcon = { Icon(Icons.Filled.PhotoLibrary, contentDescription = null) },
                onClick = { open = false; onRefs() },
                modifier = Modifier.testTag(MIRROR_REFS_TAG),
            )
            if (onOpenChanges != null) DropdownMenuItem(
                text = { Text(stringResource(R.string.changes_open)) },
                leadingIcon = { Icon(Icons.Filled.Difference, contentDescription = null) },
                onClick = { open = false; onOpenChanges() },
                modifier = Modifier.testTag(MIRROR_CHANGES_TAG),
            )
            if (onRename != null) DropdownMenuItem(
                text = { Text(stringResource(R.string.mirror_rename)) },
                leadingIcon = { Icon(Icons.Filled.Edit, contentDescription = null) },
                onClick = { open = false; onRename() },
                modifier = Modifier.testTag(MIRROR_RENAME_TAG),
            )
            if (onColor != null) DropdownMenuItem(
                text = { Text(stringResource(R.string.mirror_color)) },
                leadingIcon = { Icon(Icons.Filled.Palette, contentDescription = null) },
                onClick = { open = false; onColor() },
                modifier = Modifier.testTag(MIRROR_COLOR_TAG),
            )
            if (onUsage != null) DropdownMenuItem(
                text = { Text(stringResource(R.string.usage_menu)) },
                leadingIcon = { Icon(Icons.Filled.DataUsage, contentDescription = null) },
                onClick = { open = false; onUsage() },
                modifier = Modifier.testTag(MIRROR_USAGE_TAG),
            )
            DropdownMenuItem(
                text = { Text(stringResource(R.string.mirror_phone_format)) },
                leadingIcon = { Icon(if (phoneFormat) Icons.Filled.PhoneAndroid else Icons.Outlined.DesktopWindows, contentDescription = null) },
                trailingIcon = { Checkbox(checked = phoneFormat, onCheckedChange = null) },
                onClick = { open = false; onPhoneFormat(!phoneFormat) },
                modifier = Modifier.testTag(MIRROR_PHONE_FORMAT_TAG).semantics { toggleableState = ToggleableState(phoneFormat) },
            )
        }
    }
}
