package dev.orgagenda

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.orgagenda.core.*

internal class TableDisplay(
    val scroll: ScrollState,
    makeRows: () -> List<List<AnnotatedString>>,
    measureWidths: (List<List<AnnotatedString>>) -> List<Dp>,
) {
    val rows by lazy(makeRows)
    val widths by lazy { measureWidths(rows) }
}

@Composable
internal fun tableDisplay(
    table: ReaderTable,
    style: TextStyle,
    onLink: (String) -> Unit,
): TableDisplay {
    val callback = rememberUpdatedState(onLink)
    val colors = MaterialTheme.colorScheme
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    val scroll = androidx.compose.foundation.rememberScrollState()
    return remember(table, style, colors, measurer, density, scroll) {
        TableDisplay(
            scroll,
            {
                table.rows.map { row ->
                    row.cells.map { cell ->
                        annotatedRuns(inlineMarkup(cell), colors) { callback.value(it) }
                    }
                }
            },
        ) { rows ->
            val pixels = IntArray(rows.maxOfOrNull { it.size } ?: 0)
            for (row in rows) for ((i, cell) in row.withIndex()) pixels[i] =
                maxOf(pixels[i], measurer.measure(cell, style = style, softWrap = false).size.width)
            with(density) { pixels.map { it.toDp() + 20.dp } }
        }
    }
}

@Composable
internal fun OrgTableRow(display: TableDisplay, index: Int, style: TextStyle, selected: Boolean) {
    val cells = display.rows[index]
    if (cells.isEmpty()) {
        HorizontalDivider(thickness = 2.dp)
        return
    }
    Column(Modifier.fillMaxWidth()) {
        Row(
            Modifier.horizontalScroll(display.scroll)
                .then(
                    if (selected) Modifier.background(MaterialTheme.colorScheme.secondaryContainer)
                    else Modifier
                )
        ) {
            display.widths.forEachIndexed { i, width ->
                Text(
                    cells.getOrNull(i) ?: AnnotatedString(""),
                    Modifier.width(width).padding(horizontal = 8.dp, vertical = 5.dp),
                    style = style,
                    softWrap = false,
                    maxLines = 1,
                )
            }
        }
        HorizontalDivider()
    }
}
