package com.example.pqcpoc.export

import com.example.pqcpoc.model.Status

data class TableRow(val cells: List<String>, val status: Status? = null)

/** A renderable table. If statusColumn and a row's status are set, that cell is coloured. */
data class Table(
    val title: String,
    val headerLines: List<String>,
    val columns: List<String>,
    val rows: List<TableRow>,
    val statusColumn: Int?,
    val footerLines: List<String>,
) {
    init {
        require(columns.isNotEmpty()) { "Table needs at least one column" }
        require(rows.all { it.cells.size == columns.size }) { "Every row needs ${columns.size} cells" }
    }

    fun toText(): String = buildString {
        appendLine(title)
        headerLines.forEach { appendLine(it) }
        appendLine()
        val all = listOf(columns) + rows.map { it.cells }
        val widths = columns.indices.map { c -> all.flatMap { it[c].lines() }.maxOf { it.length } }
        fun appendRow(cells: List<String>) {
            val split = cells.map { it.lines() }
            for (i in 0 until split.maxOf { it.size }) {
                appendLine(split.mapIndexed { c, ls -> ls.getOrElse(i) { "" }.padEnd(widths[c]) }.joinToString(" | ").trimEnd())
            }
        }
        appendRow(columns)
        appendLine(widths.joinToString("-+-") { "-".repeat(it) })
        rows.forEach { appendRow(it.cells) }
        if (footerLines.isNotEmpty()) {
            appendLine()
            footerLines.forEach { appendLine(it) }
        }
    }

    /** Title, header and footer lines become `# ` comment lines so the CSV identifies the device and stack. */
    fun toCsv(): String = buildString {
        (listOf(title) + headerLines).forEach { appendLine("# $it") }
        (listOf(columns) + rows.map { it.cells }).forEach { r -> appendLine(r.joinToString(",") { csvEscape(it) }) }
        footerLines.forEach { appendLine("# $it") }
    }

    private fun csvEscape(s: String) =
        if (s.any { it == ',' || it == '"' || it == '\n' || it == '\r' }) "\"" + s.replace("\"", "\"\"") + "\"" else s
}

/** Splits a cell on newlines, then hard-wraps each line at maxChars. Always returns at least one line. */
fun wrapCell(cell: String, maxChars: Int): List<String> {
    require(maxChars > 0)
    return cell.lines().flatMap { line -> if (line.isEmpty()) listOf("") else line.chunked(maxChars) }
}
