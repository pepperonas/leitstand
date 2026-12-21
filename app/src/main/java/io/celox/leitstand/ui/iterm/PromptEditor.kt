package io.celox.leitstand.ui.iterm

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import io.celox.leitstand.R
import io.celox.leitstand.ui.images.AttachButton
import io.celox.leitstand.images.RemoteImages

private const val PASTE_START = "\u001b[200~"
private const val PASTE_END = "\u001b[201~"

/**
 * [text] made safe to sit inside a bracketed paste: every control character except newline and tab
 * is dropped (ESC and C1 among them), so nothing in it can end the paste early. Removing only the
 * end marker is not enough: `ESC[20` + marker + `1~` leaves a marker behind after one pass.
 */
fun pasteSafe(text: String): String = text.filter { c ->
    c == '\n' || c == '\t' || !(c < ' ' || c == '\u007f' || c in '\u0080'..'\u009f')
}

/**
 * What a prompt types into the tab: one bracketed paste (the agent takes newlines as part of the
 * prompt instead of submitting each line), then Enter. Null for an empty prompt. Control characters
 * are removed first ([pasteSafe]), so the text cannot end the paste early.
 */
fun promptPayload(text: String): String? {
    val safe = pasteSafe(text)
    if (safe.isBlank()) return null
    return PASTE_START + safe + PASTE_END + "\r"
}

/** A prompt with images: [block] is written first, [submit] in a second write after [PROMPT_SUBMIT_DELAY_MS]. */
data class ImagePrompt(val block: String, val submit: String)

/** Pause between [ImagePrompt.block] and [ImagePrompt.submit]; Claude Code attaches pasted images asynchronously. */
const val PROMPT_SUBMIT_DELAY_MS = 300L

/**
 * Every path as its own bracketed paste (a path pasted alone is attached as an image, without a
 * permission question), then the text as one more paste. No byte between the pastes and no Enter in
 * [ImagePrompt.block]. Null when there is neither text nor a path.
 */
fun imagePromptPayload(text: String, paths: List<String>): ImagePrompt? {
    if (text.isBlank() && paths.isEmpty()) return null
    val block = buildString {
        for (path in paths) append(PASTE_START).append(RemoteImages.escapePath(path)).append(PASTE_END)
        if (text.isNotBlank()) append(PASTE_START).append(pasteSafe(text)).append(PASTE_END)
    }
    return ImagePrompt(block, "\r")
}

const val PROMPT_FIELD_TAG = "prompt-field"
const val PROMPT_SEND_TAG = "prompt-send"

/** Send needs no text when images are attached or still being prepared (the send waits for them). */
fun hasSendableImages(attached: Int, preparing: Boolean) = attached > 0 || preparing

const val PROMPT_ATTACH_TAG = "prompt-attach"
const val PROMPT_OPTIMIZE_TAG = "prompt-optimize"

/**
 * Paperclip (with optional AI prompt-optimize button stacked right below it), text field for long
 * prompts (system keyboard incl. dictation) and send button.
 * [onSend] gets the raw field text; the send itself runs in the view model. When [injectedPrompt]
 * arrives with a new token (e.g. `Tab` copied a suggested prompt or AI optimization finished), the
 * text is placed into the field with the cursor at the end so the user can edit or send right away.
 */
@Composable
fun PromptEditor(
    onSend: (String) -> Unit,
    sentCount: Int,
    onImages: (List<android.net.Uri>) -> Unit,
    onFiles: (List<android.net.Uri>) -> Unit,
    hasAttachments: Boolean,
    busy: Boolean,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    sessionKey: Any = Unit,
    initialText: String = "",
    injectedPrompt: Pair<Int, String>? = null,
    onTextChange: (String) -> Unit = {},
    onOptimize: ((String) -> Unit)? = null,
    optimizing: Boolean = false,
    onCancelOptimize: (() -> Unit)? = null,
) {
    var field by rememberSaveable(sessionKey, stateSaver = TextFieldValue.Saver) {
        mutableStateOf(TextFieldValue(text = initialText, selection = TextRange(initialText.length)))
    }
    var seenCount by rememberSaveable(sessionKey) { mutableIntStateOf(sentCount) }
    var seenInjected by rememberSaveable(sessionKey) { mutableIntStateOf(0) }
    val focusRequester = remember { FocusRequester() }
    val locked = busy || optimizing

    LaunchedEffect(sentCount) {
        if (sentCount > seenCount) {
            field = TextFieldValue("")
            onTextChange("")
        }
        seenCount = sentCount
    }

    LaunchedEffect(injectedPrompt) {
        if (injectedPrompt != null && injectedPrompt.first > seenInjected) {
            seenInjected = injectedPrompt.first
            val next = injectedPrompt.second
            field = TextFieldValue(text = next, selection = TextRange(next.length))
            onTextChange(next)
            runCatching { focusRequester.requestFocus() }
        }
    }

    Row(modifier.padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        if (onOptimize == null) {
            AttachButton(
                enabled = enabled && !locked,
                onImages = onImages,
                onFiles = onFiles,
                modifier = Modifier.testTag(PROMPT_ATTACH_TAG),
            )
        } else {
            val cancelLabel = stringResource(R.string.prompt_optimize_cancel)
            val canOptimize = enabled && !busy && field.text.isNotBlank()
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                AttachButton(
                    enabled = enabled && !locked,
                    onImages = onImages,
                    onFiles = onFiles,
                    modifier = Modifier.size(40.dp).testTag(PROMPT_ATTACH_TAG),
                )
                IconButton(
                    onClick = {
                        if (optimizing) onCancelOptimize?.invoke()
                        else if (canOptimize) onOptimize(field.text)
                    },
                    enabled = if (optimizing) (enabled && onCancelOptimize != null) else canOptimize,
                    modifier = Modifier.size(40.dp).testTag(PROMPT_OPTIMIZE_TAG),
                ) {
                    if (optimizing) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp).semantics { contentDescription = cancelLabel },
                            strokeWidth = 2.dp,
                        )
                    } else {
                        Icon(
                            imageVector = Icons.Filled.AutoAwesome,
                            contentDescription = stringResource(R.string.prompt_optimize),
                            tint = if (canOptimize) MaterialTheme.colorScheme.primary
                            else LocalContentColor.current.copy(alpha = 0.38f),
                        )
                    }
                }
            }
        }
        OutlinedTextField(
            value = field,
            onValueChange = {
                field = it
                onTextChange(it.text)
            },
            readOnly = locked,
            placeholder = { Text(stringResource(R.string.prompt_hint)) },
            maxLines = 6,
            shape = MaterialTheme.shapes.large,
            modifier = Modifier.weight(1f).focusRequester(focusRequester).testTag(PROMPT_FIELD_TAG),
        )
        Spacer(Modifier.width(8.dp))
        FilledIconButton(
            onClick = { onSend(field.text) },
            enabled = enabled && !locked && (field.text.isNotBlank() || hasAttachments),
            modifier = Modifier.testTag(PROMPT_SEND_TAG),
        ) {
            Icon(Icons.AutoMirrored.Filled.Send, contentDescription = stringResource(R.string.prompt_send))
        }
    }
}
