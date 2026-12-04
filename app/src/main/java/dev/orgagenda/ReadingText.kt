package dev.orgagenda

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.*
import androidx.compose.ui.text.font.*
import androidx.compose.ui.text.style.TextDecoration
import dev.orgagenda.core.*

@Composable
internal fun ReadingText(
    text: String,
    style: TextStyle,
    modifier: Modifier = Modifier,
    literal: Boolean = false,
    color: Color = Color.Unspecified,
    snapshot: Snapshot,
    sourcePath: String,
    onLink: (String) -> Unit,
) {
    val runs =
        remember(text, literal) { if (literal) listOf(InlineRun(text)) else inlineMarkup(text) }
    val parts =
        remember(runs, sourcePath) {
            buildList<Pair<String?, List<InlineRun>>> {
                var i = 0
                while (i < runs.size) {
                    val start = i++
                    val address = runs[start].target?.let { imageAddress(sourcePath, it) }
                    while (
                        i < runs.size &&
                            (if (address == null)
                                runs[i].target?.let { imageAddress(sourcePath, it) } == null
                            else runs[i].target == runs[start].target)
                    ) i++
                    add(address to runs.subList(start, i))
                }
            }
        }
    Column(modifier) {
        for ((image, part) in parts) {
            if (image == null)
                SelectionContainer {
                    Text(
                        annotatedRuns(part, MaterialTheme.colorScheme, onLink),
                        style = style,
                        color = color,
                    )
                }
            else
                ReaderImage(snapshot, image, part.joinToString("") { it.text }) {
                    onLink(part.first().target!!)
                }
        }
    }
}

internal fun annotatedRuns(
    runs: List<InlineRun>,
    colors: ColorScheme,
    onLink: (String) -> Unit,
): AnnotatedString {
    return buildAnnotatedString {
        for (run in runs) {
            val mono = '~' in run.marks || '=' in run.marks
            val decorations = buildList {
                if ('+' in run.marks) add(TextDecoration.LineThrough)
                if ('_' in run.marks || run.target != null) add(TextDecoration.Underline)
            }
            val span =
                SpanStyle(
                    fontFamily = if (mono) FontFamily.Monospace else null,
                    fontWeight = if ('*' in run.marks) FontWeight.Bold else null,
                    fontStyle = if ('/' in run.marks) FontStyle.Italic else null,
                    background = if (mono) colors.surfaceVariant else Color.Unspecified,
                    textDecoration =
                        if (decorations.isEmpty()) null else TextDecoration.combine(decorations),
                )
            withStyle(span) {
                val target = run.target
                if (target == null) append(run.text)
                else
                    withLink(
                        LinkAnnotation.Clickable(
                            target,
                            TextLinkStyles(SpanStyle(color = colors.primary)),
                        ) {
                            onLink(target)
                        }
                    ) {
                        append(run.text)
                    }
            }
        }
    }
}
