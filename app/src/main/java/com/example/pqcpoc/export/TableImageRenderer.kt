package com.example.pqcpoc.export

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface

/** Draws a Table onto a Bitmap. Size depends only on content, not on the phone's screen. */
object TableImageRenderer {
    private const val MAX_CELL_CHARS = 64

    fun render(table: Table): Bitmap {
        val text = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = Typeface.MONOSPACE; textSize = 26f; color = Color.BLACK
        }
        val bold = Paint(text).apply { typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD) }
        val grid = Paint().apply { color = Color.DKGRAY; strokeWidth = 2f; style = Paint.Style.STROKE }
        val fill = Paint().apply { style = Paint.Style.FILL }
        val charW = text.measureText("M")
        val lineH = text.fontSpacing
        val margin = 32f
        val padX = 12f
        val padY = 8f

        val header = table.columns.map { wrapCell(it, MAX_CELL_CHARS) }
        val body = table.rows.map { row -> row.cells.map { wrapCell(it, MAX_CELL_CHARS) } }
        val colWidths = table.columns.indices.map { c ->
            val maxChars = (listOf(header[c]) + body.map { it[c] }).flatten().maxOf { it.length }
            maxChars * charW + 2 * padX
        }
        fun rowHeight(cells: List<List<String>>) = cells.maxOf { it.size } * lineH + 2 * padY
        val headerH = rowHeight(header)
        val bodyHs = body.map { rowHeight(it) }
        val topLines = listOf(table.title) + table.headerLines
        val bottomLines = table.footerLines
        val textW = (topLines + bottomLines).maxOfOrNull { it.length * charW } ?: 0f
        val width = (maxOf(colWidths.sum(), textW) + 2 * margin).toInt()
        val height = (2 * margin + (topLines.size + bottomLines.size) * lineH + 2 * padY + headerH + bodyHs.sum()).toInt()

        val bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        canvas.drawColor(Color.WHITE)
        var y = margin

        topLines.forEachIndexed { i, line ->
            y += lineH
            canvas.drawText(line, margin, y - text.descent(), if (i == 0) bold else text)
        }
        y += padY

        fun drawRow(cells: List<List<String>>, h: Float, paint: Paint, background: Int, highlight: Pair<Int, Int>?) {
            var x = margin
            cells.forEachIndexed { c, lines ->
                val w = colWidths[c]
                fill.color = if (highlight != null && highlight.first == c) highlight.second else background
                canvas.drawRect(x, y, x + w, y + h, fill)
                canvas.drawRect(x, y, x + w, y + h, grid)
                lines.forEachIndexed { i, line ->
                    canvas.drawText(line, x + padX, y + padY + (i + 1) * lineH - text.descent(), paint)
                }
                x += w
            }
            y += h
        }

        drawRow(header, headerH, bold, StatusColors.HEADER, null)
        table.rows.forEachIndexed { i, row ->
            val status = row.status
            val col = table.statusColumn
            val highlight = if (col != null && status != null) col to StatusColors.argb(status) else null
            drawRow(body[i], bodyHs[i], text, Color.WHITE, highlight)
        }

        y += padY
        bottomLines.forEach { line ->
            y += lineH
            canvas.drawText(line, margin, y - text.descent(), text)
        }
        return bmp
    }
}
