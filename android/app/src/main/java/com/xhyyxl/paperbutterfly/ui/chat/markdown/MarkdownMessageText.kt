package com.xhyyxl.paperbutterfly.ui.chat.markdown

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntSize
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.constrainHeight
import androidx.compose.ui.unit.constrainWidth
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.xhyyxl.paperbutterfly.domain.ChatImageCards
import com.xhyyxl.paperbutterfly.domain.ChatWebImage
import com.xhyyxl.paperbutterfly.domain.ChatWidget
import com.xhyyxl.paperbutterfly.openui.LocalOpenUIStageLayout
import com.xhyyxl.paperbutterfly.openui.OpenUIStageLayout

@Composable
fun MarkdownMessageText(
    markdown: String,
    modifier: Modifier = Modifier,
    widgetsEnabled: Boolean = false,
    isStreaming: Boolean = false,
    images: List<ChatWebImage> = emptyList(),
    comparesImages: Boolean = false,
    onCardSend: ((String) -> Unit)? = null,
    preparedBlocks: List<MarkdownBlock>? = null,
    pendingCard: Pair<Int, String>? = null,
    followPendingCard: Boolean = false,
    onCardPresented: (Pair<Int, String>) -> Unit = {},
) {
    val blocks = preparedBlocks ?: remember(markdown, widgetsEnabled, isStreaming) {
        MarkdownBlockParser.parse(markdown, widgetsEnabled, isStreaming)
    }
    val visibleBlocks = if (pendingCard != null) blocks.take(pendingCard.first + 1) else blocks
    val remainingImages = remember(visibleBlocks, images) {
        val (remaining, inline) = galleryOrder(visibleBlocks, images)
        remaining + inline
    }
    val showCards = widgetsEnabled && com.xhyyxl.paperbutterfly.openui.OpenUIRuntime.enabled(androidx.compose.ui.platform.LocalContext.current)
    Column(
        verticalArrangement = Arrangement.spacedBy(10.dp),
        modifier = modifier
    ) {
        if (remainingImages.isNotEmpty()) {
            key(remainingImages.map { it.url }) {
                ChatImageGallery(remainingImages, comparison = comparesImages && remainingImages.size == 2)
            }
        }
        visibleBlocks.forEachIndexed { index, block ->
            if (block is MarkdownBlock.OpenUI) {
                val id = index to block.program
                key(id) {
                    if (showCards) {
                        val staging = id == pendingCard
                        OpenUICardPosition(staging, staging && followPendingCard) { ready, onStage ->
                            com.xhyyxl.paperbutterfly.openui.OpenUICard(
                                block.program, !isStreaming && !staging, onCardSend,
                                animateEntrance = staging,
                                onPresented = { onCardPresented(id) },
                                readyToPresent = ready,
                                onStage = onStage,
                            )
                        }
                    } else {
                        Text(com.xhyyxl.paperbutterfly.openui.OpenUIRuntime.summary(block.program) ?: ChatWidget.UNAVAILABLE_TEXT)
                    }
                }
            } else {
                MarkdownBlockView(block)
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun OpenUICardPosition(
    staging: Boolean,
    follow: Boolean,
    content: @Composable (Boolean, (Int) -> Unit) -> Unit,
) {
    val positioned = remember { mutableStateOf(!follow) }
    val requester = remember { BringIntoViewRequester() }
    val size = remember { mutableStateOf<IntSize?>(null) }
    val previewHeight = with(LocalDensity.current) { 180.dp.toPx() }
    val stageHeightLimit = with(LocalDensity.current) { 224.dp.toPx() }
    val layout = remember { OpenUIStageLayout() }
    var step by remember { mutableIntStateOf(-1) }
    LaunchedEffect(follow) {
        if (follow && !positioned.value) {
            try {
                val bounds = withTimeoutOrNull(500) { snapshotFlow { size.value }.filterNotNull().first() }
                if (bounds != null && bounds.height > 0) {
                    requester.bringIntoView(
                        Rect(0f, 0f, bounds.width.toFloat(), minOf(previewHeight, bounds.height.toFloat()))
                    )
                }
            } finally {
                positioned.value = true
            }
        }
    }
    LaunchedEffect(step, follow) {
        if (follow && step >= 0) {
            snapshotFlow { size.value?.height }.filterNotNull().collectLatest { height ->
                if (height > 0) {
                    layout.region(step, stageHeightLimit)?.let { region ->
                        val bottom = minOf(region.bottom, height.toFloat())
                        requester.bringIntoView(Rect(0f, maxOf(bottom - 1f, 0f), 1f, bottom))
                    }
                }
            }
        }
    }
    Box(
        Modifier.bringIntoViewRequester(requester)
            .onSizeChanged { size.value = it }
    ) {
        CompositionLocalProvider(LocalOpenUIStageLayout provides layout.takeIf { staging }) {
            content(positioned.value || !follow) { step = it }
        }
    }
}

@Composable
private fun MarkdownBlockView(block: MarkdownBlock) {
    when (block) {
        is MarkdownBlock.Heading -> {
            val style = when (block.level) {
                1 -> MaterialTheme.typography.titleMedium.copy(fontSize = 20.sp, lineHeight = 25.sp)
                2 -> MaterialTheme.typography.titleMedium
                else -> MaterialTheme.typography.bodyMedium
            }
            MarkdownInlineText(
                text = block.text,
                style = style.copy(fontWeight = FontWeight.Bold)
            )
        }

        is MarkdownBlock.Paragraph -> {
            MarkdownInlineText(
                text = block.text,
                style = MaterialTheme.typography.bodyLarge
            )
        }

        is MarkdownBlock.ListBlock -> {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                block.items.forEachIndexed { index, item ->
                    Row {
                        Text(
                            text = if (block.isOrdered) "${index + 1}." else "•",
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        MarkdownInlineText(
                            text = item,
                            style = MaterialTheme.typography.bodyLarge,
                            modifier = Modifier.weight(1f, fill = false)
                        )
                    }
                }
            }
        }

        is MarkdownBlock.Quote -> {
            Row(modifier = Modifier.padding(start = 2.dp).height(IntrinsicSize.Min)) {
                Surface(
                    color = MaterialTheme.colorScheme.primary.copy(alpha = 0.7f),
                    shape = RoundedCornerShape(percent = 50),
                    modifier = Modifier
                        .width(3.dp)
                        .fillMaxHeight()
                ) {}
                Spacer(modifier = Modifier.width(8.dp))
                MarkdownInlineText(
                    text = block.text,
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f, fill = false)
                )
            }
        }

        is MarkdownBlock.CodeBlock -> {
            Surface(
                shape = RoundedCornerShape(8.dp),
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f),
                contentColor = MaterialTheme.colorScheme.onSurface
            ) {
                SelectionContainer {
                    Text(
                        text = block.code,
                        style = MaterialTheme.typography.bodyLarge.copy(
                            fontFamily = FontFamily.Monospace
                        ),
                        modifier = Modifier
                            .horizontalScroll(rememberScrollState())
                            .padding(10.dp)
                    )
                }
            }
        }

        is MarkdownBlock.Table -> {
            MarkdownTable(block)
        }

        is MarkdownBlock.Widget -> Text(block.spec.plainText)
        is MarkdownBlock.OpenUI -> Unit

        MarkdownBlock.UnavailableWidget -> Text(
            ChatWidget.UNAVAILABLE_TEXT,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )

        MarkdownBlock.Divider -> {
            HorizontalDivider(
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.15f)
            )
        }
    }
}

/**
 * 行内 Markdown 文本：支持 **粗体**、*斜体*、`行内代码`、~~删除线~~。
 */
@Composable
internal fun MarkdownInlineText(
    text: String,
    style: androidx.compose.ui.text.TextStyle,
    modifier: Modifier = Modifier,
    color: androidx.compose.ui.graphics.Color = MaterialTheme.colorScheme.onSurface,
    maxLines: Int = Int.MAX_VALUE
) {
    val codeBackground = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f)
    val annotated = remember(text, codeBackground) {
        buildMarkdownAnnotatedString(text, codeBackground)
    }

    if (annotated.getStringAnnotations("URL",0,annotated.length).isEmpty()) {
        SelectionContainer {
            Text(text=annotated, style=style.copy(color=color), modifier=modifier, maxLines=maxLines)
        }
    } else {
        val handler=androidx.compose.ui.platform.LocalUriHandler.current
        androidx.compose.foundation.text.ClickableText(text=annotated,style=style.copy(color=color),modifier=modifier,maxLines=maxLines) { offset ->
            annotated.getStringAnnotations("URL",offset,offset).firstOrNull()?.let {
                try { handler.openUri(it.item) } catch (_: IllegalArgumentException) { }
            }
        }
    }
}

/**
 * 行内解析：递归下降处理 **、`、*、~~，未闭合的标记按原文输出。
 */
internal fun buildMarkdownAnnotatedString(
    text: String,
    codeBackground: androidx.compose.ui.graphics.Color
): AnnotatedString {
    return buildAnnotatedString {
        appendInline(text, codeBackground)
    }
}

private val inlineLink = Regex("""\[([^\]\n]+)]\((https?://[^\s()]+)\)""",RegexOption.IGNORE_CASE)

private fun AnnotatedString.Builder.appendInline(
    text: String,
    codeBackground: androidx.compose.ui.graphics.Color
) {
    var i = 0
    while (i < text.length) {
        when {
            // 行内代码（优先，内部不再解析样式）
            text[i] == '`' -> {
                val end = text.indexOf('`', i + 1)
                if (end > i + 1) {
                    withStyle(
                        SpanStyle(
                            fontFamily = FontFamily.Monospace,
                            background = codeBackground
                        )
                    ) {
                        append(text.substring(i + 1, end))
                    }
                    i = end + 1
                } else {
                    append('`')
                    i++
                }
            }

            text[i] == '[' -> {
                val link=inlineLink.matchAt(text,i)
                if (link==null) { append(text[i++]); continue }
                pushStringAnnotation("URL",link.groupValues[2])
                withStyle(SpanStyle(textDecoration=TextDecoration.Underline)) { appendInline(link.groupValues[1],codeBackground) }
                pop()
                i=link.range.last+1
            }

            // 粗体 **text**
            text.startsWith("**", i) -> {
                val end = text.indexOf("**", i + 2)
                if (end > i + 2) {
                    withStyle(SpanStyle(fontWeight = FontWeight.Bold)) {
                        appendInline(text.substring(i + 2, end), codeBackground)
                    }
                    i = end + 2
                } else {
                    append("**")
                    i += 2
                }
            }

            // 删除线 ~~text~~
            text.startsWith("~~", i) -> {
                val end = text.indexOf("~~", i + 2)
                if (end > i + 2) {
                    withStyle(SpanStyle(textDecoration = TextDecoration.LineThrough)) {
                        appendInline(text.substring(i + 2, end), codeBackground)
                    }
                    i = end + 2
                } else {
                    append("~~")
                    i += 2
                }
            }

            // 斜体 *text*（开标记后不能是空格，避免 2 * 3 * 4 误判）
            text[i] == '*' && i + 1 < text.length && !text[i + 1].isWhitespace() -> {
                val end = findClosingStar(text, i + 1)
                if (end != -1) {
                    withStyle(SpanStyle(fontStyle = FontStyle.Italic)) {
                        appendInline(text.substring(i + 1, end), codeBackground)
                    }
                    i = end + 1
                } else {
                    append('*')
                    i++
                }
            }

            else -> {
                append(text[i])
                i++
            }
        }
    }
}

/** 找到配对闭合 *（闭合标记前一个字符不能是空格） */
private fun findClosingStar(text: String, fromIndex: Int): Int {
    var i = fromIndex
    while (i < text.length) {
        if (text[i] == '*' && i > 0 && !text[i - 1].isWhitespace()) {
            return i
        }
        i++
    }
    return -1
}

@Composable
private fun MarkdownTable(block: MarkdownBlock.Table) {
    val colors = MaterialTheme.colorScheme
    val bodyStyle = MaterialTheme.typography.bodyMedium
    val columns = block.headers.size
    val rows = listOf(block.headers) + block.rows

    Surface(
        shape = RoundedCornerShape(8.dp),
        color = colors.onSurface.copy(alpha = 0.06f),
        contentColor = colors.onSurface
    ) {
        Layout(
            modifier = Modifier.horizontalScroll(rememberScrollState()).padding(10.dp),
            content = {
                HorizontalDivider(color = colors.onSurface.copy(alpha = 0.15f))
                rows.forEachIndexed { rowIndex, row ->
                    val style = if (rowIndex == 0) bodyStyle.copy(fontWeight = FontWeight.SemiBold) else bodyStyle
                    repeat(columns) { column ->
                        MarkdownInlineText(text = row.getOrElse(column) { "" }, style = style)
                    }
                }
            }
        ) { measurables, constraints ->
            val cells = measurables.drop(1).map { it.measure(Constraints()) }.chunked(columns)
            val columnGap = 14.dp.roundToPx()
            val rowGap = 8.dp.roundToPx()
            val columnWidths = List(columns) { column -> cells.maxOf { it[column].width } }
            val rowHeights = cells.map { row -> row.maxOf { it.height } }
            val tableWidth = columnWidths.sum() + columnGap * (columns - 1)
            val divider = measurables.first().measure(Constraints.fixedWidth(tableWidth))
            val tableHeight = rowHeights.sum() + rowGap * cells.size + divider.height

            layout(constraints.constrainWidth(tableWidth), constraints.constrainHeight(tableHeight)) {
                var y = 0
                cells.forEachIndexed { rowIndex, row ->
                    var x = 0
                    row.forEachIndexed { column, cell ->
                        cell.placeRelative(x, y)
                        x += columnWidths[column] + columnGap
                    }
                    y += rowHeights[rowIndex] + rowGap
                    if (rowIndex == 0) {
                        divider.placeRelative(0, y)
                        y += divider.height + rowGap
                    }
                }
            }
        }
    }
}
