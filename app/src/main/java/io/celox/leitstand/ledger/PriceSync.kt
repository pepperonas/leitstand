package io.celox.leitstand.ledger

import io.celox.leitstand.update.ReleaseSource
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Renews the price book when the history is opened: at most once a day, and only while the update check is allowed, because
 * it asks the same server. A plain GET without anything about the user. [file] keeps the last good book.
 */
class PriceSync(
    private val file: File,
    private val scope: CoroutineScope,
    private val allowed: () -> Boolean,
    private val fetch: (String) -> String? = { ReleaseSource.httpGet(it, PriceBook.MAX_CHARS) },
    private val clock: () -> Long = System::currentTimeMillis,
    private val io: CoroutineDispatcher = Dispatchers.IO,
) {
    private val busy = AtomicBoolean()
    private var loaded = false

    fun refresh() {
        if (!busy.compareAndSet(false, true)) return
        scope.launch(io) { try { run() } finally { busy.set(false) } }
    }

    internal fun run() {
        if (!loaded) {
            loaded = true
            runCatching { file.takeIf { it.length() in 1..PriceBook.MAX_CHARS.toLong() }?.readText() }.getOrNull()?.let(PriceBook::parse)?.let(Prices::renew)
        }
        val age = clock() - file.lastModified()
        if (!allowed() || (file.exists() && age in 0 until DAY_MS)) return
        val text = fetch(URL) ?: return
        val book = PriceBook.parse(text) ?: return
        Prices.renew(book)
        runCatching {
            val part = File(file.path + ".part")
            part.writeText(text)
            part.renameTo(file)
            file.setLastModified(clock())
        }
    }

    companion object {
        const val URL = "https://leitstand.celox.io/prices.json"
        const val DAY_MS = 20 * 60 * 60 * 1000L     // a little less than a day, or a daily look would skip every other one
    }
}
