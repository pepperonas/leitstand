package io.celox.leitstand.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import io.celox.leitstand.R
import io.celox.leitstand.agents.AgentCommands
import io.celox.leitstand.iterm.Tool
import io.celox.leitstand.ui.iterm.toolColor
import io.celox.leitstand.ui.iterm.toolName
import io.celox.leitstand.ui.iterm.toolStyle

fun agentCommandTag(tool: Tool) = "agent-command-${tool.wire}"
fun agentResetTag(tool: Tool) = "agent-reset-${tool.wire}"
const val AGENT_UNATTENDED_TAG = "agent-unattended"

/**
 * „Ohne Rückfragen“ (off by default), then one field per agent with the full start command, and
 * „Zurücksetzen“ to the default.
 */
@Composable
fun AgentCommandsSection(commands: AgentCommands) {
    val unattended by commands.unattended.collectAsState()
    Text(
        stringResource(R.string.settings_agents_intro),
        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp).testTag(AGENT_UNATTENDED_TAG)
            .toggleable(value = unattended, role = Role.Switch, onValueChange = commands::setUnattended),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(stringResource(R.string.settings_agents_unattended), style = MaterialTheme.typography.bodyLarge)
            Text(
                stringResource(R.string.settings_agents_unattended_hint),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Spacer(Modifier.width(16.dp))
        Switch(checked = unattended, onCheckedChange = null)
    }
    listOf(Tool.Claude, Tool.Codex, Tool.Agy).forEach { tool ->
        AgentCommandField(commands, tool, unattended)
    }
}

@Composable
private fun AgentCommandField(commands: AgentCommands, tool: Tool, unattended: Boolean) {
    // Read through [unattended] so the field follows the switch.
    val default = AgentCommands.defaultsFor(unattended).getValue(tool)
    // The field keeps what is typed (trailing spaces too); the store gets it cleaned. A new
    // default (switch flipped) starts it over from the stored command.
    var text by rememberSaveable(tool, default) { mutableStateOf(commands.commandFor(tool)) }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        OutlinedTextField(
            value = text,
            onValueChange = { v ->
                text = v.take(AgentCommands.MAX_LENGTH)
                commands.set(tool, text)
            },
            label = { Text(stringResource(toolName(tool))) },
            leadingIcon = { Icon(toolStyle(tool).icon, contentDescription = null, tint = toolColor(tool)) },
            placeholder = { Text(default) },
            supportingText = if (text.isBlank()) ({ Text(stringResource(R.string.settings_agents_default, default)) }) else null,
            singleLine = true,
            modifier = Modifier.fillMaxWidth().testTag(agentCommandTag(tool)),
        )
        TextButton(
            onClick = { commands.reset(tool); text = commands.commandFor(tool) },
            enabled = text != default,
            modifier = Modifier.align(Alignment.End).heightIn(min = 48.dp).testTag(agentResetTag(tool)),
        ) { Text(stringResource(R.string.settings_agents_reset)) }
    }
}
