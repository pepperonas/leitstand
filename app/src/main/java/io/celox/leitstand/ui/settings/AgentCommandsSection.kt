package io.celox.leitstand.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.celox.leitstand.R
import io.celox.leitstand.agents.AgentCommands
import io.celox.leitstand.iterm.Tool
import io.celox.leitstand.ui.iterm.toolColor
import io.celox.leitstand.ui.iterm.toolName
import io.celox.leitstand.ui.iterm.toolStyle

fun agentCommandTag(tool: Tool) = "agent-command-${tool.wire}"
fun agentResetTag(tool: Tool) = "agent-reset-${tool.wire}"

/** One field per agent with the full start command, and „Zurücksetzen“ to the default. */
@Composable
fun AgentCommandsSection(commands: AgentCommands) {
    Text(
        stringResource(R.string.settings_agents_intro),
        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    listOf(Tool.Claude, Tool.Codex, Tool.Agy).forEach { tool ->
        val default = AgentCommands.DEFAULTS.getValue(tool)
        // The field keeps what is typed (trailing spaces too); the store gets it cleaned.
        var text by rememberSaveable(tool) { mutableStateOf(commands.commandFor(tool)) }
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
}
