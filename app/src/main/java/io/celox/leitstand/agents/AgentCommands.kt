package io.celox.leitstand.agents

import android.content.Context
import androidx.core.content.edit
import io.celox.leitstand.iterm.Tool
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * The full command each agent is started with (Settings → „Agenten-Befehle“): the default, or what
 * the user typed. The app always sends the full command, never a shell alias. Not secret, hence not
 * in StorageNames.
 *
 * The default asks before every change ([DEFAULTS]); „Ohne Rückfragen“ ([unattended]) switches the
 * defaults to [UNATTENDED]. A typed command is used as typed either way.
 */
class AgentCommands(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private val _unattended = MutableStateFlow(prefs.getBoolean(KEY_UNATTENDED, false))

    /** True: the defaults start agents without confirmations. Off unless the user turns it on. */
    val unattended: StateFlow<Boolean> = _unattended.asStateFlow()

    private val _commands = MutableStateFlow(read())

    /** The command per tool as it will be started; [Tool.Shell] is always empty (only the tab). */
    val commands: StateFlow<Map<Tool, String>> = _commands.asStateFlow()

    fun commandFor(tool: Tool): String = _commands.value.getValue(tool)

    /** The command used while nothing is typed for [tool]. */
    fun defaultFor(tool: Tool): String = defaultsFor(_unattended.value).getValue(tool)

    fun setUnattended(on: Boolean) {
        prefs.edit { putBoolean(KEY_UNATTENDED, on) }
        _unattended.value = on
        _commands.value = read()
    }

    /**
     * Stores [command] for [tool]. Line breaks, other control and format characters become spaces
     * (the helper refuses them), the ends are trimmed, the text is cut at [MAX_LENGTH]; blank means
     * „use the default“.
     */
    fun set(tool: Tool, command: String) {
        if (tool == Tool.Shell) return
        val clean = clean(command)
        // The current default typed out is not a choice: it must follow the switch later.
        val keep = clean.isNotEmpty() && clean != defaultFor(tool)
        prefs.edit { if (keep) putString(key(tool), clean) else remove(key(tool)) }
        _commands.value = read()
    }

    fun reset(tool: Tool) {
        prefs.edit { remove(key(tool)) }
        _commands.value = read()
    }

    private fun read(): Map<Tool, String> {
        val defaults = defaultsFor(_unattended.value)
        return Tool.entries.associateWith { tool ->
            prefs.getString(key(tool), null)?.let(::clean)?.ifEmpty { null } ?: defaults.getValue(tool)
        }
    }

    companion object {
        const val PREFS = "leitstand_agent_commands"

        /** The helper's limit for `command`. */
        const val MAX_LENGTH = 500

        private const val KEY_UNATTENDED = "unattended"

        /** The agent asks before it changes files or runs commands. */
        val DEFAULTS: Map<Tool, String> = mapOf(
            Tool.Claude to "claude",
            Tool.Codex to "codex",
            Tool.Agy to "agy",
            Tool.Shell to "",
        )

        /**
         * Start without confirmations; every flag checked against the tool's own `--help` (Codex:
         * the documented name of its `--yolo` alias, see docs/e2e-checkliste.md).
         */
        val UNATTENDED: Map<Tool, String> = mapOf(
            Tool.Claude to "claude --dangerously-skip-permissions",
            Tool.Codex to "codex --dangerously-bypass-approvals-and-sandbox",
            Tool.Agy to "agy --mode=accept-edits --dangerously-skip-permissions",
            Tool.Shell to "",
        )

        fun defaultsFor(unattended: Boolean): Map<Tool, String> = if (unattended) UNATTENDED else DEFAULTS

        /** Flags with which the agent acts without asking; such a start gets the warning first. */
        private val NO_CONFIRMATION = listOf(
            "--dangerously-skip-permissions", "--dangerously-bypass-approvals-and-sandbox",
            "--yolo", "--full-auto", "--accept-edits", "--mode=accept-edits", "--mode=yolo",
            "--permission-mode=bypassPermissions", "bypassPermissions", "--allow-dangerously-skip-permissions",
        )

        /** True if [command] starts the agent without confirmations (a known flag is in it). */
        fun skipsConfirmations(command: String): Boolean {
            val words = command.split(' ').filter { it.isNotEmpty() }
            return words.any { w -> NO_CONFIRMATION.any { f -> w == f || w.startsWith("$f=") } }
        }

        private fun key(tool: Tool) = "cmd_${tool.wire}"

        /** Control and format characters become spaces (the helper refuses them); inner spacing stays. */
        internal fun clean(command: String): String =
            command.map { if (it.isISOControl() || Character.getType(it) == Character.FORMAT.toInt()) ' ' else it }
                .joinToString("").trim().take(MAX_LENGTH).trim()
    }
}
