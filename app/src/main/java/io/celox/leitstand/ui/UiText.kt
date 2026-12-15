package io.celox.leitstand.ui

import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource

/** A string resource plus format args, resolved in the UI (ViewModels hold no Context). */
class UiText(@param:StringRes val id: Int, vararg val args: Any) {
    @Composable fun resolve(): String = stringResource(id, *args)
    fun resolve(context: android.content.Context): String = context.getString(id, *args)
}
