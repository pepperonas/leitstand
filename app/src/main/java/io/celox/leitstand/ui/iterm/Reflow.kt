package io.celox.leitstand.ui.iterm

import io.celox.leitstand.iterm.Run

/** A Mac screen broken into phone lines; [cursorLine] is the line holding the cursor (-1: none). */
internal data class Reflowed(val lines: List<List<Run>>, val cursorLine: Int)

/** Characters a separator row is drawn with; such a row is cut to the width, never wrapped. */
private const val RULE_CHARS = "─━═—-_▔▁╌┄"

/** One character (a code point) on the screen, its width in cells and its style (text unused). */
private class Cell(val text: String, val width: Int, val style: Run) {
    val blank get() = text == " " && style.bg == null && !style.inverse
}

/**
 * Breaks the rows of a terminal screen ([lines], as the helper sends them) into lines of at most
 * [width] cells, for reading on a phone while the Mac's terminal keeps its own size:
 *
 * - each row wraps at a space when it can (else mid-word), continuation lines keep the row's indent;
 * - blank cells at the end of a row go, so do empty rows below the content (but not the cursor's);
 * - several empty rows in a row become one;
 * - a separator row (`────…`) is cut to [width] instead of filling several lines.
 */
internal fun reflow(lines: List<List<Run>>, width: Int, cursorRow: Int = -1, cursorCol: Int = 0): Reflowed {
    val w = width.coerceAtLeast(2)
    val rows = lines.map { trimEnd(cellsOf(it)) }
    val last = maxOf(rows.indexOfLast { it.isNotEmpty() }, cursorRow.coerceAtMost(rows.lastIndex))
    val out = mutableListOf<List<Run>>()
    var cursorLine = -1
    var previousEmpty = false
    for (i in 0..last) {
        val cells = rows[i]
        if (cells.isEmpty() && i != cursorRow) {
            if (previousEmpty) continue
            previousEmpty = true
            out += emptyList<Run>()
            continue
        }
        previousEmpty = cells.isEmpty()
        val wrapped = if (isRule(cells, w)) listOf(ruleLine(cells, w)) else wrap(cells, w)
        if (i == cursorRow) cursorLine = out.size + (cursorCol.coerceAtLeast(0) / w).coerceAtMost(wrapped.lastIndex.coerceAtLeast(0))
        out += wrapped.map(::runsOf)
    }
    if (out.isEmpty()) out += emptyList<Run>()
    return Reflowed(out, cursorLine)
}

private fun cellsOf(runs: List<Run>): List<Cell> = buildList {
    for (run in runs) {
        val style = run.copy(text = "")
        var i = 0
        while (i < run.text.length) {
            val cp = run.text.codePointAt(i)
            val n = Character.charCount(cp)
            add(Cell(run.text.substring(i, i + n), cellWidth(cp), style))
            i += n
        }
    }
}

private fun trimEnd(cells: List<Cell>): List<Cell> = cells.dropLastWhile { it.blank }

private fun isRule(cells: List<Cell>, width: Int): Boolean {
    val ink = cells.filterNot { it.text == " " }
    return ink.size > width && ink.all { it.text.length == 1 && it.text[0] in RULE_CHARS && it.text == ink[0].text }
}

private fun ruleLine(cells: List<Cell>, width: Int): List<Cell> {
    val first = cells.first { it.text != " " }
    return List(width) { first }
}

private fun wrap(cells: List<Cell>, width: Int): List<List<Cell>> {
    if (widthOf(cells) <= width) return listOf(cells)
    val indentCount = cells.takeWhile { it.text == " " }.size.coerceAtMost(width / 3)
    val indent = cells.take(indentCount)
    val result = mutableListOf<List<Cell>>()
    var rest = cells
    var first = true
    while (rest.isNotEmpty()) {
        val prefix = if (first) emptyList() else indent
        val room = width - widthOf(prefix)
        if (widthOf(rest) <= room) {
            result += prefix + rest
            break
        }
        // As many cells as fit, then back to the last space if that keeps at least half the line.
        var used = 0
        var cut = 0
        while (cut < rest.size && used + rest[cut].width <= room) used += rest[cut++].width
        if (cut == 0) cut = 1 // a wide character on a line of one cell: it goes anyway
        val start = if (first) indentCount else 0
        val space = (minOf(cut, rest.size - 1) downTo start + 1).firstOrNull { rest[it].text == " " }
        val end = if (space != null && space >= cut / 2) space else cut
        result += prefix + rest.subList(0, end).dropLastWhile { it.blank }
        rest = rest.subList(end, rest.size).dropWhile { it.text == " " }
        first = false
    }
    return result
}

private fun widthOf(cells: List<Cell>) = cells.sumOf { it.width }

private fun runsOf(cells: List<Cell>): List<Run> {
    val runs = mutableListOf<Run>()
    val text = StringBuilder()
    var style: Run? = null
    for (c in cells) {
        if (c.style != style) {
            style?.let { runs += it.copy(text = text.toString()) }
            text.clear()
            style = c.style
        }
        text.append(c.text)
    }
    style?.let { runs += it.copy(text = text.toString()) }
    return runs
}

/** Cells a code point takes in a terminal: two for East Asian wide characters and emoji. */
internal fun cellWidth(cp: Int): Int = if (
    cp in 0x1100..0x115F || cp in 0x2E80..0xA4CF || cp in 0xAC00..0xD7A3 || cp in 0xF900..0xFAFF ||
    cp in 0xFE10..0xFE6F || cp in 0xFF00..0xFF60 || cp in 0xFFE0..0xFFE6 || cp in 0x1F300..0x1FAFF ||
    cp in 0x20000..0x3FFFD
) 2 else 1
