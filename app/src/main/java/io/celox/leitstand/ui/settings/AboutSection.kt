package io.celox.leitstand.ui.settings

import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Code
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Favorite
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Language
import androidx.compose.material.icons.automirrored.outlined.LibraryBooks
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.AssistChipDefaults
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import io.celox.leitstand.BuildConfig
import io.celox.leitstand.R

/**
 * Who made the app, where it lives, under which licence — and a way to say thanks. Every fact
 * comes from [AboutLinks] or BuildConfig. The mascot picture is drawn by scripts/art.py.
 */
internal const val ABOUT_MASCOT_TAG = "about-mascot"

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AboutSection(onOpenFailed: () -> Unit) {
    val context = LocalContext.current
    var showNotices by rememberSaveable { mutableStateOf(false) }
    var noticeOf by rememberSaveable { mutableStateOf<String?>(null) }
    fun open(url: String) {
        if (!context.openUrl(url)) onOpenFailed()
    }

    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        // Decorative: the name next to it says what it is.
        Image(
            painterResource(R.drawable.about_mascot),
            contentDescription = null,
            modifier = Modifier.size(96.dp).clip(RoundedCornerShape(24.dp)).testTag(ABOUT_MASCOT_TAG),
        )
        Column {
            Text(stringResource(R.string.app_name), style = MaterialTheme.typography.titleLarge)
            Text(
                stringResource(R.string.about_version, BuildConfig.VERSION_NAME, BuildConfig.VERSION_CODE),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
    Text(stringResource(R.string.about_description), style = MaterialTheme.typography.bodyLarge)
    Text(
        stringResource(R.string.about_made_by, AboutLinks.AUTHOR),
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )

    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(0.dp)) {
        LinkChip(AboutLinks.PRODUCT_LABEL, Icons.Outlined.Language) { open(AboutLinks.PRODUCT_URL) }
        LinkChip(stringResource(R.string.about_link_source), Icons.Outlined.Code) { open(AboutLinks.REPO_URL) }
        LinkChip(stringResource(R.string.about_link_changelog), Icons.Outlined.History) { open(AboutLinks.CHANGELOG_URL) }
        LinkChip(AboutLinks.LICENSE_NAME, Icons.Outlined.Description) { open(AboutLinks.LICENSE_URL) }
        LinkChip(AboutLinks.WEBSITE_LABEL, Icons.Outlined.Language) { open(AboutLinks.WEBSITE_URL) }
    }
    Text(
        stringResource(R.string.about_license),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    TextButton(
        onClick = { showNotices = true },
        contentPadding = PaddingValues(start = 0.dp, end = 12.dp),
        modifier = Modifier.heightIn(min = 48.dp),
    ) {
        Icon(Icons.AutoMirrored.Outlined.LibraryBooks, contentDescription = null, modifier = Modifier.size(ButtonDefaults.IconSize))
        Spacer(Modifier.size(ButtonDefaults.IconSpacing))
        Text(stringResource(R.string.about_open_source))
    }

    Button(
        onClick = { open(AboutLinks.donateUrl()) },
        colors = ButtonDefaults.buttonColors(
            containerColor = MaterialTheme.colorScheme.tertiaryContainer,
            contentColor = MaterialTheme.colorScheme.onTertiaryContainer,
        ),
        modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
    ) {
        Icon(Icons.Outlined.Favorite, contentDescription = null, modifier = Modifier.size(ButtonDefaults.IconSize))
        Spacer(Modifier.size(ButtonDefaults.IconSpacing))
        Text(stringResource(R.string.about_donate))
    }
    Text(
        stringResource(R.string.about_donate_hint),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )

    if (showNotices) {
        OpenSourceDialog(
            onSelect = { n -> if (n.noticeAsset != null) noticeOf = n.name else open(n.url) },
            onDismiss = { showNotices = false },
        )
    }
    AboutLinks.OPEN_SOURCE.firstOrNull { it.name == noticeOf }?.let { n ->
        NoticeDialog(n, onOpen = { open(n.url) }, onDismiss = { noticeOf = null })
    }
}

/**
 * The third-party components the app ships, each with its licence. A row shows the bundled notice
 * (MIT-style licences) or opens the licence page.
 */
@Composable
private fun OpenSourceDialog(onSelect: (OpenSourceNotice) -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.about_open_source)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(
                    stringResource(R.string.about_open_source_intro),
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(bottom = 8.dp),
                )
                AboutLinks.OPEN_SOURCE.forEach { n ->
                    ListItem(
                        headlineContent = { Text(n.name) },
                        supportingContent = { Text(n.license) },
                        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).clip(MaterialTheme.shapes.medium)
                            .clickable(role = Role.Button) { onSelect(n) },
                    )
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.close)) } },
    )
}

/** The licence text that ships with the app, copyright line first. */
@Composable
private fun NoticeDialog(notice: OpenSourceNotice, onOpen: () -> Unit, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val text = remember(notice) {
        notice.noticeAsset?.let { a -> runCatching { context.assets.open(a).bufferedReader().use { it.readText() } }.getOrNull() }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(notice.name) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(notice.license, style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(bottom = 8.dp))
                Text(text ?: notice.url, style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.close)) } },
        dismissButton = { TextButton(onClick = onOpen) { Text(stringResource(R.string.about_open_website)) } },
    )
}

@Composable
private fun LinkChip(label: String, icon: ImageVector, onClick: () -> Unit) {
    AssistChip(
        onClick = onClick,
        label = { Text(label) },
        leadingIcon = { Icon(icon, contentDescription = null, modifier = Modifier.size(AssistChipDefaults.IconSize)) },
    )
}
