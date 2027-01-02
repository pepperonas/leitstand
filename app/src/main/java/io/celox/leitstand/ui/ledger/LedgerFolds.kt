package io.celox.leitstand.ui.ledger

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.edit

/** The cards of the history that fold. The names are stored: renaming one opens it again. */
enum class LedgerSection { Cost, Tools, Lines, Kinds, Models, Projects }

/** Which cards are folded: open by default, kept across app starts. Not secret. */
class LedgerFolds(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    var folded: Set<LedgerSection> by mutableStateOf(
        prefs.getStringSet(KEY, null).orEmpty().mapNotNull { name -> LedgerSection.entries.firstOrNull { it.name == name } }.toSet(),
    )
        private set

    fun toggle(section: LedgerSection) {
        folded = if (section in folded) folded - section else folded + section
        prefs.edit { putStringSet(KEY, folded.map { it.name }.toSet()) }
    }

    private companion object {
        const val PREFS = "leitstand_ledger"
        const val KEY = "folded"
    }
}

@Composable
fun rememberLedgerFolds(): LedgerFolds {
    val context = LocalContext.current
    return remember(context) { LedgerFolds(context) }
}
