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
 */
class AgentCommands(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private val _commands = MutableStateFlow(read())

    /** The command per tool as it will be started; [Tool.Shell] is always empty (only the tab). */
    val commands: StateFlow<Map<Tool, String>> = _commands.asStateFlow()

    fun commandFor(tool: Tool): String = _commands.value.getValue(tool)

    /**
     * Stores [command] for [tool]. Line breaks, other control and format characters become spaces
     * (the helper refuses them), the ends are trimmed, the text is cut at [MAX_LENGTH]; blank means
     * „use the default“.
     */
    fun set(tool: Tool, command: String) {
        if (tool == Tool.Shell) return
        val clean = clean(command)
        prefs.edit { if (clean.isEmpty()) remove(key(tool)) else putString(key(tool), clean) }
        _commands.value = read()
    }

    fun reset(tool: Tool) {
        prefs.edit { remove(key(tool)) }
        _commands.value = read()
    }

    private fun read(): Map<Tool, String> = Tool.entries.associateWith { tool ->
        prefs.getString(key(tool), null)?.let(::clean)?.ifEmpty { null } ?: DEFAULTS.getValue(tool)
    }

    companion object {
        const val PREFS = "leitstand_agent_commands"

        /** The helper's limit for `command`. */
        const val MAX_LENGTH = 500

        /**
         * Start without confirmations; every flag checked against the tool's own `--help` (Codex:
         * the documented name of its `--yolo` alias, see docs/e2e-checkliste.md).
         */
        val DEFAULTS: Map<Tool, String> = mapOf(
            Tool.Claude to "claude --dangerously-skip-permissions",
            Tool.Codex to "codex --dangerously-bypass-approvals-and-sandbox",
            Tool.Agy to "agy --mode=accept-edits --dangerously-skip-permissions",
            Tool.Shell to "",
        )

        private fun key(tool: Tool) = "cmd_${tool.wire}"

        /** Control and format characters become spaces (the helper refuses them); inner spacing stays. */
        internal fun clean(command: String): String =
            command.map { if (it.isISOControl() || Character.getType(it) == Character.FORMAT.toInt()) ' ' else it }
                .joinToString("").trim().take(MAX_LENGTH).trim()
    }
}
