package io.celox.leitstand.ui.terminal

import io.celox.leitstand.images.RemoteImages

private const val PASTE_START = "\u001B[200~"
private const val PASTE_END = "\u001B[201~"

/**
 * The text typed into a terminal for uploaded images: each path escaped for the shell, never
 * followed by Enter. With [bracketed] (the program enabled mode 2004) every path is its own
 * bracketed paste — coding agents turn a pasted path into an image attachment; otherwise the
 * escaped paths are typed, separated by one space. One space follows the last path either way.
 */
fun terminalImageInsert(paths: List<String>, bracketed: Boolean): String {
    if (paths.isEmpty()) return ""
    val escaped = paths.map(RemoteImages::escapePath)
    return if (bracketed) escaped.joinToString("") { PASTE_START + it + PASTE_END } + " "
    else escaped.joinToString(" ") + " "
}
