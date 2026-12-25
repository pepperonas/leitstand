package io.celox.leitstand.ui.iterm

import android.view.KeyEvent
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.celox.leitstand.R
import io.celox.leitstand.iterm.Interaction
import io.celox.leitstand.iterm.Tool
import io.celox.leitstand.session.KeyEncoder
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private const val SLASH_PALETTE_ENABLED = false

internal data class AgentCommandSpec(val command: String, val label: Int, val arguments: Boolean = false)

internal fun commands(tool: Tool?): List<AgentCommandSpec> = buildList {
    if (tool == null || tool == Tool.Shell) return@buildList
    add(AgentCommandSpec("/plan", R.string.cmd_plan, true))
    if (tool != Tool.Codex) add(AgentCommandSpec("/btw", R.string.cmd_btw, true))
    // Claude Code takes the model as an argument (/model opus); Codex opens its own picker.
    if (tool != Tool.Agy) add(AgentCommandSpec("/model", R.string.cmd_model, tool == Tool.Claude))
    when (tool) {
        Tool.Codex -> {
            add(AgentCommandSpec("/status", R.string.cmd_status))
            add(AgentCommandSpec("/review", R.string.cmd_review))
        }
        Tool.Claude -> {
            add(AgentCommandSpec("/context", R.string.cmd_context))
            add(AgentCommandSpec("/compact", R.string.cmd_compact, true))
            add(AgentCommandSpec("/diff", R.string.cmd_diff))
            add(AgentCommandSpec("/resume", R.string.cmd_resume))
        }
        Tool.Agy -> {
            add(AgentCommandSpec("/keybindings", R.string.cmd_bindings))
            add(AgentCommandSpec("?", R.string.cmd_help))
        }
    }
    add(AgentCommandSpec("/", R.string.cmd_native))
}

internal fun commandInput(spec: AgentCommandSpec, text: String): String {
    val arg = if (spec.arguments) text.filterNot { it.isISOControl() }.trim() else ""
    // A command that takes an argument ends with a space, so what is typed next is the argument.
    return spec.command + if (spec.arguments) " $arg" else ""
}

/** Key codes of the digits in [range], each labelled with the digit itself. */
private fun digitKeys(range: Iterable<Int>) = range.map { it.toString() to KeyEvent.KEYCODE_0 + it }

/** The row shown while an agent asks a question: arrows, Enter/Esc/Tab, then 1–9 for numbered menus. */
internal fun choiceKeys(): List<Pair<String, Int>> =
    listOf("↑" to 19, "↓" to 20, "←" to 21, "→" to 22, "Enter" to 66, "Esc" to 111, "Tab" to 61) + digitKeys(1..9)

private typealias KeyRow = List<Pair<String, Int>>

/**
 * The keys sheet, most used first: confirm/cancel, digits (they answer numbered menus and tips),
 * then the arrows as a cross with Home/End and the page keys around them. Block → row → key.
 */
internal val panelTop: List<List<KeyRow>> = listOf(
    listOf(listOf("Esc" to 111, "Tab" to 61, "⌫" to 67, "Del" to 112, "Enter" to 66)),
    listOf(digitKeys(1..5), digitKeys(6..9) + digitKeys(0..0)),
    listOf(listOf("Home" to 122, "↑" to 19, "End" to 123, "PgUp" to 92),
        listOf("←" to 21, "↓" to 20, "→" to 22, "PgDn" to 93)),
)

/** Below the modifiers: letters (only useful with Ctrl or Alt), then the rarely needed F-keys. */
internal val panelBottom: List<List<KeyRow>> = listOf(
    ('A'..'Z').map { it.toString() to KeyEvent.KEYCODE_A + (it - 'A') }.chunked(6),
    (1..12).map { "F$it" to KeyEvent.KEYCODE_F1 + it - 1 }.chunked(6),
)

internal fun encoded(code: Int, shift: Boolean = false, ctrl: Boolean = false, alt: Boolean = false) =
    KeyEncoder.forKey(code, ctrl, alt, shift)?.toString(Charsets.US_ASCII)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AgentControls(
    vm: MirrorViewModel, tool: Tool?, enabled: Boolean, draft: String,
    replaceDraft: (String) -> Unit, notice: suspend (String) -> Unit,
    bar: @Composable (Boolean) -> Unit,
) {
    val mode by vm.interaction.collectAsState()
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("agent-controls", 0) }
    val id = "${vm.hostId}.${tool?.wire}"
    val changedNotice = stringResource(R.string.control_changed)
    val noChangeNotice = stringResource(R.string.control_no_change)
    val scope = rememberCoroutineScope()
    var smart by remember(id) { mutableStateOf(prefs.getBoolean("smart.$id", true)) }
    val state = if (smart) mode else Interaction.Normal
    var panel by remember(vm, tool) { mutableStateOf("") }
    var selected by remember(vm, tool) { mutableStateOf<AgentCommandSpec?>(null) }
    var answer by rememberSaveable(vm.tabId) { mutableStateOf("") }
    var argument by rememberSaveable(vm.tabId) { mutableStateOf("") }
    var pending by remember(vm) { mutableStateOf(false) }
    var opening by remember(vm, state) { mutableStateOf(false) }
    var target by remember { mutableLongStateOf(0L) }
    val generation = vm.controlGeneration()
    val canSend = enabled && !pending
    fun open(value: String) {
        target = generation
        selected = null
        panel = value
    }
    fun transmit(text: String, expected: Long, ok: () -> Unit = {}) {
        if (!canSend || pending) return
        pending = true
        scope.launch {
            try {
                if (vm.control(text, expected)) ok()
                else notice(changedNotice)
            } finally { pending = false }
        }
    }
    val specs = remember(tool) { if (SLASH_PALETTE_ENABLED) commands(tool) else emptyList() }
    var previousDraft by remember(vm) { mutableStateOf(draft) }
    LaunchedEffect(draft) {
        if (previousDraft.isEmpty() && draft == "/" && state == Interaction.Normal && specs.isNotEmpty() && enabled && panel.isEmpty()) open("commands")
        previousDraft = draft
    }
    LaunchedEffect(enabled, generation) {
        if (!enabled || target != generation) panel = ""
    }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        if (state == Interaction.Normal && specs.isNotEmpty()) {
            FilledTonalButton(onClick = { open("commands") }, enabled = canSend,
                contentPadding = PaddingValues(0.dp), modifier = Modifier.size(48.dp)) {
                Text("/", style = MaterialTheme.typography.titleLarge)
            }
        }
        Box(Modifier.weight(1f)) {
            when (state) {
                Interaction.Queued -> Button(onClick = {
                    opening = true
                    transmit(encoded(KeyEvent.KEYCODE_DPAD_LEFT, shift = true)!!, generation)
                    scope.launch {
                        delay(2000)
                        opening = false
                        if (vm.controlGeneration() == generation) notice(noChangeNotice)
                    }
                }, enabled = canSend && !opening) { Text(stringResource(R.string.action_question) + "  ⇧←") }
                Interaction.Choice, Interaction.Approval -> Row(Modifier.horizontalScroll(rememberScrollState())) {
                    for ((text, key) in choiceKeys()) {
                        TextButton(onClick = { transmit(encoded(key)!!, generation) }, enabled = canSend,
                            modifier = Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp), contentPadding = PaddingValues(6.dp)) {
                            Text(text)
                        }
                    }
                    if (state == Interaction.Choice) TextButton(onClick = { open("answer") }) { Text(stringResource(R.string.control_answer)) }
                }
                else -> bar(canSend)
            }
        }
        TextButton(onClick = { open("keys") }, contentPadding = PaddingValues(4.dp), enabled = canSend) {
            Text(stringResource(R.string.control_keys))
        }
    }
    if (panel.isEmpty()) return
    ControlSheet(half = panel == "keys", onDismiss = { panel = "" }) {
        when (panel) {
            "keys" -> {
                KeyPanel(canSend) { transmit(it, target) }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.control_smart), Modifier.weight(1f))
                    Switch(smart, { smart = it; prefs.edit().putBoolean("smart.$id", it).apply() })
                }
                TextButton(onClick = { open("answer") }) { Text(stringResource(R.string.control_answer)) }
            }
            "answer" -> {
                Text(stringResource(R.string.control_answer), style = MaterialTheme.typography.titleLarge)
                OutlinedTextField(answer, { answer = it }, Modifier.fillMaxWidth(), enabled = !pending)
                Button(onClick = {
                    transmit("\u001b[200~" + pasteSafe(answer) + "\u001b[201~", target) {
                        answer = ""; panel = ""
                    }
                }, enabled = canSend && answer.isNotBlank()) { Text(stringResource(R.string.control_insert)) }
            }
            else -> {
                val spec = selected
                val key = "favorites.$id"
                var pins by remember(id) { mutableStateOf(prefs.getStringSet(key, emptySet()).orEmpty().toSet()) }
                val recent = prefs.getString("recent.$id", null)
                var search by rememberSaveable { mutableStateOf("") }
                if (spec == null) {
                    Text(stringResource(R.string.control_commands), style = MaterialTheme.typography.titleLarge)
                    OutlinedTextField(search, { search = it }, Modifier.fillMaxWidth(), singleLine = true,
                        placeholder = { Text(stringResource(R.string.control_search)) })
                    specs.sortedBy { when (it.command) { in pins -> 0; recent -> 1; else -> 2 } }.forEach { item ->
                        val label = stringResource(item.label)
                        if ((item.command + " " + label).contains(search.trim(), true)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                TextButton(onClick = { selected = item; argument = "" }, modifier = Modifier.weight(1f)) {
                                    Text(item.command + "   " + label, Modifier.fillMaxWidth())
                                }
                                val pinned = item.command in pins
                                IconButton(onClick = {
                                    pins = if (pinned) pins - item.command else pins + item.command
                                    prefs.edit().putStringSet(key, pins).apply()
                                }, enabled = pinned || pins.size < 4) { Text(if (pinned) "★" else "☆") }
                            }
                        }
                    }
                } else {
                    Text(stringResource(spec.label), style = MaterialTheme.typography.titleLarge)
                    if (spec.arguments) OutlinedTextField(argument, { argument = it }, Modifier.fillMaxWidth(),
                        singleLine = true, enabled = !pending, label = { Text(stringResource(R.string.control_argument)) })
                    val payload = commandInput(spec, argument)
                    Text(payload, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
                    Text(stringResource(R.string.control_preview), style = MaterialTheme.typography.bodyMedium)
                    Button(onClick = {
                        transmit(payload, target) {
                            prefs.edit().putString("recent.$id", spec.command).apply()
                            if (draft == "/") replaceDraft("")
                            panel = ""
                        }
                    }, enabled = canSend && (spec.command != "/btw" || argument.isNotBlank())) {
                        Text(stringResource(R.string.control_insert))
                    }
                    TextButton(onClick = { selected = null }) { Text(stringResource(R.string.control_commands)) }
                }
            }
        }
    }
}

/** Below this window height, half of it would not hold the digits and the arrows. */
private const val HALF_SHEET_MIN_HEIGHT_DP = 640

/**
 * [half]: opens over the lower half only, so the agent's screen stays readable while keys are
 * tapped; pulling it up shows the rest. A window too low for that (landscape) opens it in full,
 * as do the panels with a text field.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ControlSheet(half: Boolean, onDismiss: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    val full = !half || LocalConfiguration.current.screenHeightDp < HALF_SHEET_MIN_HEIGHT_DP
    // A new sheet per height: a state cannot change its resting positions while it is open.
    key(full) {
        ModalBottomSheet(onDismissRequest = onDismiss,
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = full)) {
            // No padding above: the drag handle brings its own, and half a screen is tight.
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).imePadding()
                .padding(start = 16.dp, end = 16.dp, bottom = 16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp), content = content)
        }
    }
}

@Composable
internal fun KeyPanel(enabled: Boolean, send: (String) -> Unit) {
    var shift by remember { mutableStateOf(false) }
    var ctrl by remember { mutableStateOf(false) }
    var alt by remember { mutableStateOf(false) }
    @Composable
    fun Block(rows: List<KeyRow>) {
        val columns = rows.maxOf { it.size }
        Column {
            rows.forEach { row ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    row.forEach { (text, key) ->
                        val bytes = encoded(key, shift, ctrl, alt)
                        FilledTonalButton(onClick = {
                            if (bytes != null) send(bytes)
                            shift = false; ctrl = false; alt = false
                        }, enabled = enabled && bytes != null, contentPadding = PaddingValues(horizontal = 2.dp),
                            colors = if (key == KeyEvent.KEYCODE_ENTER) ButtonDefaults.buttonColors()
                                else ButtonDefaults.filledTonalButtonColors(),
                            modifier = Modifier.weight(1f)) { Text(text, maxLines = 1, softWrap = false) }
                    }
                    // A short last row keeps the column width of the rows above.
                    repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
    }
    Column(Modifier.widthIn(max = 480.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        panelTop.forEach { Block(it) }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(shift, { shift = !shift }, { Text("⇧ Shift") })
            FilterChip(ctrl, { ctrl = !ctrl }, { Text("Ctrl") })
            FilterChip(alt, { alt = !alt }, { Text("Alt") })
        }
        panelBottom.forEach { Block(it) }
    }
}
