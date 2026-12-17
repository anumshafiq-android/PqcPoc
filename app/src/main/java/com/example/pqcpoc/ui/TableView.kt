package com.example.pqcpoc.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.pqcpoc.export.StatusColors
import com.example.pqcpoc.export.Table

@Composable
fun TableView(table: Table) {
    val density = LocalDensity.current
    val widths = remember(table, density) {
        table.columns.indices.map { c ->
            val chars = (listOf(table.columns[c]) + table.rows.map { it.cells[c] }).flatMap { it.lines() }.maxOf { it.length }
            with(density) { (chars.coerceIn(4, 48) * 7.3f).sp.toDp() } + 12.dp
        }
    }
    Column(Modifier.horizontalScroll(rememberScrollState())) {
        table.headerLines.forEach { MonoText(it) }
        CellsRow(table.columns, widths, bold = true, background = Color(StatusColors.HEADER), highlight = null)
        table.rows.forEach { row ->
            val col = table.statusColumn
            val status = row.status
            val highlight = if (col != null && status != null) col to Color(StatusColors.argb(status)) else null
            CellsRow(row.cells, widths, bold = false, background = Color.White, highlight = highlight)
        }
        table.footerLines.forEach { MonoText(it) }
    }
}

@Composable
fun MonoText(text: String) = Text(text, fontFamily = FontFamily.Monospace, fontSize = 12.sp)

@Composable
private fun CellsRow(cells: List<String>, widths: List<Dp>, bold: Boolean, background: Color, highlight: Pair<Int, Color>?) {
    Row(Modifier.height(IntrinsicSize.Min)) {
        cells.forEachIndexed { c, text ->
            Text(
                text,
                modifier = Modifier
                    .width(widths[c])
                    .fillMaxHeight()
                    .background(if (highlight?.first == c) highlight.second else background)
                    .border(0.5.dp, Color.Gray)
                    .padding(6.dp),
                color = Color.Black,
                fontFamily = FontFamily.Monospace,
                fontSize = 12.sp,
                fontWeight = if (bold) FontWeight.Bold else FontWeight.Normal,
            )
        }
    }
}
