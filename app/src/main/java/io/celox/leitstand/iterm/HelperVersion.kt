package io.celox.leitstand.iterm

import io.celox.leitstand.BuildConfig

/** Whether the helper on a machine fits this app. */
enum class HelperState { Current, Outdated, Unknown }

/** What [ItermBridge.update] came back with. */
sealed interface UpdateResult {
    /** Installed; the helper restarts on its own and the bridge reconnects. */
    data class Done(val version: String) : UpdateResult
    /** The connection ended before the answer: the daemon may have restarted already. */
    data object Dropped : UpdateResult
    data class Failed(val message: String?) : UpdateResult
    /** A helper from before `update` (≤ 0.7.0): it must be installed by hand once more. */
    data object TooOld : UpdateResult
}

/**
 * [announced] (the helper's `hello`) against [expected] (the helper version this app was built
 * with): equal or newer is current — the app never downgrades; none or unreadable is outdated.
 */
fun helperState(announced: String?, expected: String = BuildConfig.EXPECTED_HELPER, connected: Boolean): HelperState {
    if (!connected) return HelperState.Unknown
    val have = versionParts(announced) ?: return HelperState.Outdated
    val want = versionParts(expected) ?: return HelperState.Current
    for (i in 0 until maxOf(have.size, want.size)) {
        val a = have.getOrElse(i) { 0 }
        val b = want.getOrElse(i) { 0 }
        if (a != b) return if (a > b) HelperState.Current else HelperState.Outdated
    }
    return HelperState.Current
}

private fun versionParts(v: String?): List<Int>? =
    v?.takeIf { Regex("""\d+(\.\d+)*""").matches(it) }?.split('.')?.map { it.toInt() }
