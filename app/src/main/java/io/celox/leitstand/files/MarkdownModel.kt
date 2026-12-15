package io.celox.leitstand.files

import org.commonmark.ext.gfm.strikethrough.Strikethrough
import org.commonmark.ext.gfm.strikethrough.StrikethroughExtension
import org.commonmark.ext.gfm.tables.TableBlock
import org.commonmark.ext.gfm.tables.TableBody
import org.commonmark.ext.gfm.tables.TableCell
import org.commonmark.ext.gfm.tables.TableHead
import org.commonmark.ext.gfm.tables.TableRow
import org.commonmark.ext.gfm.tables.TablesExtension
import org.commonmark.node.BlockQuote
import org.commonmark.node.BulletList
import org.commonmark.node.Code
import org.commonmark.node.Emphasis
import org.commonmark.node.FencedCodeBlock
import org.commonmark.node.HardLineBreak
import org.commonmark.node.Heading
import org.commonmark.node.HtmlBlock
import org.commonmark.node.HtmlInline
import org.commonmark.node.Image
import org.commonmark.node.IndentedCodeBlock
import org.commonmark.node.Link
import org.commonmark.node.ListItem
import org.commonmark.node.Node
import org.commonmark.node.OrderedList
import org.commonmark.node.Paragraph
import org.commonmark.node.SoftLineBreak
import org.commonmark.node.StrongEmphasis
import org.commonmark.node.Text
import org.commonmark.node.ThematicBreak
import org.commonmark.parser.Parser

/** A run of inline text with its marks; [link] is the raw link destination. */
data class MdSpan(
    val text: String,
    val bold: Boolean = false,
    val italic: Boolean = false,
    val code: Boolean = false,
    val strike: Boolean = false,
    val link: String? = null,
)

/** Markdown as the viewer draws it: block by block, without HTML. */
sealed interface MdBlock {
    data class Heading(val level: Int, val spans: List<MdSpan>) : MdBlock
    data class Paragraph(val spans: List<MdSpan>) : MdBlock
    /** [source] is the raw image destination, [alt] the description. */
    data class Image(val source: String, val alt: String) : MdBlock
    data class Code(val text: String, val language: String?) : MdBlock
    data class Quote(val blocks: List<MdBlock>) : MdBlock
    /** [start] is the first number of an ordered list, null for bullets. */
    data class ListBlock(val start: Int?, val items: List<List<MdBlock>>) : MdBlock
    data class Table(val header: List<List<MdSpan>>, val rows: List<List<List<MdSpan>>>) : MdBlock
    data object Rule : MdBlock
}

object MarkdownModel {
    private val extensions = listOf(TablesExtension.create(), StrikethroughExtension.create())
    private val parser: Parser = Parser.builder().extensions(extensions).build()

    fun parse(markdown: String): List<MdBlock> = blocks(parser.parse(markdown))

    private fun blocks(parent: Node): List<MdBlock> {
        val out = mutableListOf<MdBlock>()
        var n = parent.firstChild
        while (n != null) {
            out += block(n)
            n = n.next
        }
        return out
    }

    private fun block(n: Node): List<MdBlock> = when (n) {
        is Heading -> listOf(MdBlock.Heading(n.level, spans(n)))
        is Paragraph -> paragraph(n)
        is FencedCodeBlock -> listOf(MdBlock.Code(n.literal.trimEnd('\n'), n.info?.takeIf { it.isNotBlank() }))
        is IndentedCodeBlock -> listOf(MdBlock.Code(n.literal.trimEnd('\n'), null))
        is BlockQuote -> listOf(MdBlock.Quote(blocks(n)))
        is BulletList -> listOf(MdBlock.ListBlock(null, items(n)))
        is OrderedList -> listOf(MdBlock.ListBlock(n.markerStartNumber ?: 1, items(n)))
        is ThematicBreak -> listOf(MdBlock.Rule)
        is TableBlock -> listOf(table(n))
        // Raw HTML is shown as source: rendering it would need a WebView.
        is HtmlBlock -> listOf(MdBlock.Code(n.literal.trimEnd('\n'), "html"))
        else -> blocks(n)
    }

    /** A paragraph's images become their own blocks, in place; the text around them stays together. */
    private fun paragraph(p: Paragraph): List<MdBlock> {
        val out = mutableListOf<MdBlock>()
        val pending = mutableListOf<MdSpan>()
        fun flush() {
            val trimmed = trim(pending)
            if (trimmed.isNotEmpty()) out += MdBlock.Paragraph(trimmed)
            pending.clear()
        }
        var c = p.firstChild
        while (c != null) {
            if (c is Image) {
                flush()
                out += MdBlock.Image(c.destination, plain(c))
            } else if (c is Link && c.firstChild is Image && c.firstChild.next == null) {
                // A badge or linked picture: the image is the content.
                flush()
                val img = c.firstChild as Image
                out += MdBlock.Image(img.destination, plain(img))
            } else {
                inline(c, Marks(), pending)
            }
            c = c.next
        }
        flush()
        return out
    }

    private fun items(list: Node): List<List<MdBlock>> {
        val out = mutableListOf<List<MdBlock>>()
        var item = list.firstChild
        while (item != null) {
            if (item is ListItem) out += blocks(item)
            item = item.next
        }
        return out
    }

    private fun table(t: TableBlock): MdBlock.Table {
        var header = emptyList<List<MdSpan>>()
        val rows = mutableListOf<List<List<MdSpan>>>()
        var section = t.firstChild
        while (section != null) {
            var row = section.firstChild
            while (row != null) {
                if (row is TableRow) {
                    val cells = mutableListOf<List<MdSpan>>()
                    var cell = row.firstChild
                    while (cell != null) {
                        if (cell is TableCell) cells += spans(cell)
                        cell = cell.next
                    }
                    when (section) {
                        is TableHead -> header = cells
                        is TableBody -> rows += cells
                    }
                }
                row = row.next
            }
            section = section.next
        }
        return MdBlock.Table(header, rows)
    }

    private data class Marks(
        val bold: Boolean = false,
        val italic: Boolean = false,
        val strike: Boolean = false,
        val link: String? = null,
    )

    private fun spans(parent: Node): List<MdSpan> {
        val out = mutableListOf<MdSpan>()
        var c = parent.firstChild
        while (c != null) {
            inline(c, Marks(), out)
            c = c.next
        }
        return trim(out)
    }

    private fun inline(n: Node, m: Marks, out: MutableList<MdSpan>) {
        fun add(text: String, code: Boolean = false) {
            if (text.isEmpty()) return
            val span = MdSpan(text, m.bold, m.italic, code, m.strike, m.link)
            val last = out.lastOrNull()
            // Neighbouring runs with the same marks are one span: fewer spans to style.
            if (last != null && last.copy(text = "") == span.copy(text = "")) out[out.size - 1] = last.copy(text = last.text + text)
            else out += span
        }
        fun children(marks: Marks) {
            var c = n.firstChild
            while (c != null) {
                inline(c, marks, out)
                c = c.next
            }
        }
        when (n) {
            is Text -> add(n.literal)
            is Code -> add(n.literal, code = true)
            is SoftLineBreak -> add(" ")
            is HardLineBreak -> add("\n")
            is Emphasis -> children(m.copy(italic = true))
            is StrongEmphasis -> children(m.copy(bold = true))
            is Strikethrough -> children(m.copy(strike = true))
            is Link -> children(m.copy(link = n.destination))
            is Image -> add(plain(n).ifEmpty { n.destination })
            is HtmlInline -> add(n.literal)
            else -> children(m)
        }
    }

    private fun plain(n: Node): String {
        val sb = StringBuilder()
        fun walk(x: Node) {
            when (x) {
                is Text -> sb.append(x.literal)
                is Code -> sb.append(x.literal)
                is SoftLineBreak, is HardLineBreak -> sb.append(' ')
                else -> {
                    var c = x.firstChild
                    while (c != null) { walk(c); c = c.next }
                }
            }
        }
        walk(n)
        return sb.toString()
    }

    /** Drops whitespace-only edges a paragraph split around an image leaves behind. */
    private fun trim(spans: List<MdSpan>): List<MdSpan> {
        val list = spans.toMutableList()
        while (list.isNotEmpty() && list.first().text.isBlank() && list.first().link == null) list.removeAt(0)
        while (list.isNotEmpty() && list.last().text.isBlank() && list.last().link == null) list.removeAt(list.size - 1)
        if (list.isNotEmpty()) {
            list[0] = list[0].copy(text = list[0].text.trimStart())
            list[list.size - 1] = list[list.size - 1].copy(text = list[list.size - 1].text.trimEnd())
        }
        return list
    }
}
