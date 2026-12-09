package com.xhyyxl.paperbutterfly.openui

import com.xhyyxl.paperbutterfly.localization.appText
import android.animation.ValueAnimator
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.xhyyxl.paperbutterfly.domain.ChatWidget
import com.xhyyxl.paperbutterfly.ui.chat.markdown.MarkdownInlineText
import kotlin.math.*
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject

internal fun JSONArray?.items(): List<Any> =
    if (this == null) emptyList() else (0 until length()).map(::get)

private fun JSONObject.space(key: String, default: Double) =
    (optDouble(key, default) * 4).coerceIn(0.0, 32.0).dp

private fun chartColors(dark: Boolean) =
    if (dark)
        listOf(
            Color(0xff63afff),
            Color(0xff60d3ad),
            Color(0xffb99aff),
            Color(0xffffbb69),
            Color(0xfffa99b5),
            Color(0xff7bc7d1),
        )
    else
        listOf(
            Color(0xff087bd8),
            Color(0xff008664),
            Color(0xff7650c2),
            Color(0xffab650c),
            Color(0xffaf426b),
            Color(0xff307c86),
        )

private fun number(value: Double) = ChatWidget.formatted(value)

private fun JSONObject.heading() = optString("label")

@Composable
fun OpenUICard(
    program: String,
    interactive: Boolean,
    onSend: ((String) -> Unit)? = null,
    animateEntrance: Boolean = false,
    onPresented: (() -> Unit)? = null,
    readyToPresent: Boolean = true,
    onStage: ((Int) -> Unit)? = null,
) {
    val staged = remember(program) { animateEntrance }
    val playEntrance = staged && animateEntrance && ValueAnimator.areAnimatorsEnabled()
    var changes by remember(program) { mutableStateOf(emptyMap<String, Any>()) }
    var entranceFailed by remember(program) { mutableStateOf(false) }
    var entranceFinished by remember(program) { mutableStateOf(false) }
    var interactiveUpdate by remember(program) { mutableStateOf(false) }
    var revealedHeight by remember(program) { mutableFloatStateOf(0f) }
    var contentHeight by remember(program) { mutableIntStateOf(0) }
    val viewportHeight = animateFloatAsState(revealedHeight, tween(OPEN_UI_GROWTH_MS, easing = LinearOutSlowInEasing), label = "Card height")
    val ownLayout = remember(program) { OpenUIStageLayout() }
    val layout = LocalOpenUIStageLayout.current ?: ownLayout
    val bottomPadding = with(LocalDensity.current) { 8.dp.toPx() }
    val measured = remember(program) { mutableStateMapOf<Int, Boolean>() }
    val elapsed = remember(program) { Animatable(0f) }
    val currentOnPresented by rememberUpdatedState(onPresented)
    val currentOnStage by rememberUpdatedState(onStage)
    val result = remember(program, changes) { OpenUIRuntime.result(program, JSONObject(changes)) }
    val root = result?.optJSONObject("tree")
    val entrance = result?.optJSONObject("entrance")
    val times = remember(entrance) { entrance?.optJSONArray("times").items().filterIsInstance<Number>().map { it.toInt() } }
    LaunchedEffect(program, readyToPresent, animateEntrance) {
        if (!staged || !animateEntrance || !readyToPresent || entranceFinished) return@LaunchedEffect
        val surfaces = entrance?.optInt("surfaces") ?: 0
        val ready = withTimeoutOrNull(3000) { snapshotFlow { measured.size }.first { it >= surfaces } }
        if (ready == null) {
            entranceFailed = true
        } else if (playEntrance && root != null) {
            delay(32)
            val duration = maxOf(entrance?.optInt("duration", OPEN_UI_POP_MS) ?: OPEN_UI_POP_MS,
                (times.lastOrNull() ?: 0) + OPEN_UI_GROWTH_MS + 16)
            var reportedStep = -1
            elapsed.animateTo(duration.toFloat(), tween(duration, easing = LinearEasing)) {
                val index = times.binarySearch(value.toInt())
                val step = if (index >= 0) index else (-index - 2).coerceAtLeast(0)
                if (step != reportedStep) {
                    reportedStep = step
                    val target = if (step == times.lastIndex) contentHeight.toFloat() else
                        minOf(contentHeight.toFloat(), layout.bottomThrough(step) + bottomPadding)
                    revealedHeight = maxOf(revealedHeight, target)
                    currentOnStage?.invoke(step)
                }
            }
        }
        entranceFinished = true
        currentOnPresented?.invoke()
    }
    if (root == null || entranceFailed) {
        Text(remember(program) { OpenUIRuntime.summary(program) } ?: ChatWidget.UNAVAILABLE_TEXT)
    } else {
        val growing = playEntrance && !entranceFinished && !interactiveUpdate
        CompositionLocalProvider(
            LocalCardSend provides onSend,
            LocalOpenUIEntrance provides if (growing) elapsed.asState() else null,
            LocalOpenUIEntranceTimes provides times,
            LocalOpenUIStageLayout provides layout.takeIf { growing },
            LocalOpenUISurfaceMeasured provides if (staged && animateEntrance) { { id -> measured[id] = true } } else null,
        ) {
            Box(
                Modifier.openUICardViewport(viewportHeight.takeIf { growing })
                    .onSizeChanged { contentHeight = it.height }
                    .onGloballyPositioned { layout.card = it },
                propagateMinConstraints = true,
            ) {
                Node(root, interactive) { field, value ->
                    interactiveUpdate = true
                    changes = if (value == null) changes - field else changes + (field to value)
                }
            }
        }
    }
}

@Composable
private fun Item(item: Any?, enabled: Boolean, change: (String, Any?) -> Unit) {
    when (item) {
        is JSONObject ->
            if (item.has("name") && item.has("props")) Node(item, enabled, change)
            else Text(item.toString())
        is JSONArray ->
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                item.items().forEach { Item(it, enabled, change) }
            }
        is String -> MarkdownInlineText(item, LocalTextStyle.current)
        null,
        JSONObject.NULL -> Unit
        else -> Text(item.toString())
    }
}

@Composable
private fun Node(node: JSONObject, enabled: Boolean, change: (String, Any?) -> Unit) {
    val step = node.entrance("entranceStep")
    val surface = node.getJSONObject("props").has("surfaceGroup")
    val name = node.getString("name")
    if (step != null && !surface && name != "Chart" && name != "ListItem" && !node.has("entranceTextBatches")) {
        val reveal = if (name == "Title" || name == "Caption" || name == "Label")
            Modifier.openUIReveal(step, style = OpenUIRevealStyle.Fade, duration = 150)
            else Modifier.openUIReveal(step)
        Box(reveal, propagateMinConstraints = true) { NodeContent(node, enabled, change) }
    } else NodeContent(node, enabled, change)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun NodeContent(node: JSONObject, enabled: Boolean, change: (String, Any?) -> Unit) {
    val name = node.getString("name")
    val p = node.getJSONObject("props")
    val children = p.optJSONArray("children").items()
    val gap = p.space("gap", 2.0)
    val colors = MaterialTheme.colorScheme
    val dark = colors.surface.luminance() < 0.5f
    val palette = chartColors(dark)
    val color =
        p.optJSONArray(if (dark) "darkInk" else "lightInk")?.let {
            Color(
                (it.getDouble(0) / 255).toFloat(),
                (it.getDouble(1) / 255).toFloat(),
                (it.getDouble(2) / 255).toFloat(),
                it.optDouble(3, 1.0).toFloat(),
            )
        }
            ?: when (p.optString("color")) {
                "purple" -> if (dark) Color(0xffd6adff) else Color(0xff733a99)
                "pink" -> if (dark) Color(0xffffa3cc) else Color(0xff9e2b5e)
                "chart1",
                "chart2",
                "chart3",
                "chart4",
                "chart5",
                "chart6" -> palette[p.getString("color").last().digitToInt() - 1]
                "faint" -> colors.outline
                "canvas" -> colors.background
                "surface" -> colors.surface
                "success" -> if (dark) Color(0xff8ad6a5) else Color(0xff197047)
                "primary",
                "info" -> colors.primary
                "danger" -> colors.error
                "warning" -> colors.tertiary
                "muted" -> colors.onSurfaceVariant
                else -> colors.onSurface
            }
    val t = MaterialTheme.typography
    val text = p.optString("text")
    val content: @Composable () -> Unit = { children.forEach { Item(it, enabled, change) } }
    when (name) {
        "Image",
        "SearchImage" -> OpenUIPhoto(p)
        "Link" -> {
            val uri = androidx.compose.ui.platform.LocalUriHandler.current
            Text(
                text,
                Modifier.clickable(enabled = enabled) {
                    runCatching { uri.openUri(p.getString("url")) }
                },
                color = colors.primary,
                textDecoration = TextDecoration.Underline,
            )
        }
        "Box",
        "Pressable" -> {
            val shape = RoundedCornerShape(surfaceRadius(p, if (name == "Pressable") 9 else 0).dp)
            val rgba = p.optJSONArray("bgRGBA")
            val background =
                if (rgba != null)
                    Color(
                        rgba.getInt(0),
                        rgba.getInt(1),
                        rgba.getInt(2),
                        (255 * rgba.optDouble(3, 1.0)).toInt(),
                    )
                else if (p.optString("background") == "canvas") colors.background
                else Color.Transparent
            val view = androidx.compose.ui.platform.LocalConfiguration.current
            val inner: @Composable () -> Unit = {
                BoxWithConstraints {
                    fun length(
                        key: String,
                        parent: androidx.compose.ui.unit.Dp,
                    ): androidx.compose.ui.unit.Dp? {
                        val text = p.optString(key)
                        val units =
                            listOf(
                                "rem" to 16f,
                                "em" to 16f,
                                "px" to 1f,
                                "%" to parent.value / 100f,
                                "vw" to view.screenWidthDp / 100f,
                                "vh" to view.screenHeightDp / 100f,
                            )
                        val unit = units.firstOrNull { text.endsWith(it.first) }
                        val n =
                            (unit?.let { text.removeSuffix(it.first) } ?: text).toFloatOrNull()
                                ?: return null
                        val pixels = n * (unit?.second ?: 1f)
                        return if (pixels.isFinite()) pixels.coerceIn(0f, 3600f).dp else null
                    }
                    val w = length("width", maxWidth)
                    val h = length("height", maxHeight)
                    var bounds: Modifier = Modifier
                    w?.let { bounds = bounds.width(it) }
                    h?.let { bounds = bounds.height(it) }
                    Box(bounds, propagateMinConstraints = true) {
                        val border = if (p.optBoolean("border") || p.optBoolean("selected"))
                            Modifier.border(
                                1.dp, if (p.optBoolean("selected")) colors.primary else colors.outlineVariant, shape
                            ) else Modifier
                        Box(Modifier.matchParentSize().openUIReveal(node.entrance("entranceDecoration"), tracksBounds = false)
                            .background(background, shape).then(border))
                        Box(Modifier.padding(p.space("padding", 0.0)), propagateMinConstraints = true) {
                            Node(
                                JSONObject()
                                    .put("name", if (p.optString("direction") == "row") "Row" else "Col")
                                    .put("props", p),
                                enabled,
                                change,
                            )
                        }
                    }
                }
            }
            if (name == "Pressable" && p.has("plan"))
                CardAction(p, enabled, change, content = inner)
            else inner()
        }
        "Col",
        "Form" ->
            Column(
                Modifier.fillMaxWidth(),
                verticalArrangement =
                    when (p.optString("justify")) {
                        "between" -> Arrangement.SpaceBetween
                        "center" -> Arrangement.spacedBy(gap, Alignment.CenterVertically)
                        "end" -> Arrangement.spacedBy(gap, Alignment.Bottom)
                        else -> Arrangement.spacedBy(gap)
                    },
                horizontalAlignment =
                    when (p.optString("align")) {
                        "center" -> Alignment.CenterHorizontally
                        "end" -> Alignment.End
                        else -> Alignment.Start
                    },
            ) {
                children.forEach { item ->
                    val weight =
                        (item as? JSONObject)
                            ?.optJSONObject("props")
                            ?.optDouble("flex", 0.0)
                            ?.toFloat() ?: 0f
                    var child: Modifier = Modifier
                    if (weight > 0) child = child.weight(weight)
                    if (p.optString("align") == "stretch") child = child.fillMaxWidth()
                    Box(child) { Item(item, enabled, change) }
                }
            }
        "Card" -> {
            val shape = RoundedCornerShape(14.dp)
            val background = if (p.optString("variant") == "soft") colors.surfaceContainerHigh else colors.surface
            Box(Modifier.fillMaxWidth()) {
                Box(Modifier.matchParentSize().openUIReveal(node.entrance("entranceDecoration"), tracksBounds = false)
                    .background(background, shape).border(1.dp, colors.outlineVariant, shape))
                CompositionLocalProvider(LocalContentColor provides contentColorFor(background)) {
                    Column(
                        Modifier.fillMaxWidth().padding(p.space("padding", 3.0)),
                        verticalArrangement = Arrangement.spacedBy(gap),
                    ) { content() }
                }
            }
        }
        "Row" -> {
            val arrangement =
                when (p.optString("justify")) {
                    "between" -> Arrangement.SpaceBetween
                    "center" -> Arrangement.spacedBy(gap, Alignment.CenterHorizontally)
                    "end" -> Arrangement.spacedBy(gap, Alignment.End)
                    else -> Arrangement.spacedBy(gap)
                }
            val alignment =
                when (p.optString("align")) {
                    "start" -> Alignment.Top
                    "end" -> Alignment.Bottom
                    else -> Alignment.CenterVertically
                }
            if (p.optBoolean("wrap"))
                FlowRow(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = arrangement,
                    verticalArrangement = Arrangement.spacedBy(gap),
                ) {
                    children.forEach {
                        Box(Modifier.align(alignment)) { Item(it, enabled, change) }
                    }
                }
            else
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = arrangement,
                    verticalAlignment = alignment,
                ) {
                    children.forEach { node ->
                        if ((node as? JSONObject)?.optString("name") == "Spacer")
                            Spacer(Modifier.weight(1f))
                        else {
                            val weight =
                                (node as? JSONObject)
                                    ?.optJSONObject("props")
                                    ?.optDouble("flex", 0.0)
                                    ?.toFloat() ?: 0f
                            if (weight > 0)
                                Box(Modifier.weight(weight)) { Item(node, enabled, change) }
                            else Item(node, enabled, change)
                        }
                    }
                }
        }
        "Grid" ->
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                val columns =
                    if (p.has("minChildWidth"))
                        ((maxWidth + gap) /
                                (p.optDouble("minChildWidth", 100.0).coerceIn(64.0, 260.0).dp +
                                    gap))
                            .toInt()
                            .coerceIn(1, 6)
                    else p.optInt("columns", 2).coerceIn(1, 6)
                Column(verticalArrangement = Arrangement.spacedBy(gap)) {
                    children.chunked(columns).forEach { row ->
                        Row(horizontalArrangement = Arrangement.spacedBy(gap)) {
                            row.forEach { Box(Modifier.weight(1f)) { Item(it, enabled, change) } }
                            repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
                        }
                    }
                }
            }
        "Carousel" ->
            Row(
                Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(gap),
            ) {
                children.forEach {
                    Box(Modifier.width(p.optDouble("itemWidth", 200.0).coerceIn(100.0, 360.0).dp)) {
                        Item(it, enabled, change)
                    }
                }
            }
        "Popover",
        "Flashcard" -> {
            var open by remember { mutableStateOf(false) }
            Column {
                OutlinedButton(onClick = { open = !open }, enabled = enabled) {
                    Item(
                        p.opt(if (name == "Popover") "trigger" else if (open) "back" else "front"),
                        enabled,
                        change,
                    )
                }
                if (open && name == "Popover") Item(p.opt("content"), enabled, change)
                if (!open && p.has("hint")) Text(p.getString("hint"), style = t.bodySmall)
            }
        }
        "Divider" -> HorizontalDivider()
        "Spacer" -> Spacer(Modifier.size(4.dp))
        "Title" -> {
            val style = when (p.optString("size")) {
                "3xl" -> t.displayMedium
                "2xl" -> t.displaySmall
                "md" -> t.titleMedium
                "xl" -> t.headlineMedium
                "sm" -> t.titleSmall
                else -> t.titleLarge
            }.copy(fontWeight = FontWeight.Bold)
            Text(text, style = style, color = color)
        }
        "Caption",
        "Label" ->
            Text(
                text,
                color = if (p.has("color")) color else colors.onSurfaceVariant,
                style = if (name == "Caption") t.bodySmall else t.labelLarge,
            )
        "Badge" ->
            Surface(color = color.copy(alpha = .10f), shape = RoundedCornerShape(50)) {
                Row(
                    Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    if (p.has("glyph")) Glyph(p.getString("glyph"), 12, color)
                    Text(text, style = t.labelMedium, color = color)
                }
            }
        "Markdown" -> com.xhyyxl.paperbutterfly.ui.chat.markdown.MarkdownMessageText(text)
        "Text" -> {
            val style =
                (when (p.optString("size")) {
                        "xs" -> t.bodySmall
                        "sm" -> t.bodyMedium
                        "lg" -> t.titleLarge
                        else -> t.bodyLarge
                    })
                    .copy(
                        fontStyle =
                            if (p.optBoolean("italic")) FontStyle.Italic else FontStyle.Normal,
                        fontWeight =
                            when (p.optString("weight")) {
                                "semibold" -> FontWeight.SemiBold
                                "medium" -> FontWeight.Medium
                                else -> FontWeight.Normal
                            },
                        fontFeatureSettings = if (p.optBoolean("tabularNums")) "tnum" else null,
                        textDecoration =
                            if (p.optBoolean("lineThrough")) TextDecoration.LineThrough
                            else TextDecoration.None,
                    )
            val parts = p.optJSONArray("text")
            val maxLines = when (p.optString("color")) {
                "warning", "danger" -> Int.MAX_VALUE
                else -> p.optInt("maxLines", Int.MAX_VALUE).coerceAtLeast(1)
            }
            if (parts == null)
                OpenUIProse(
                    text,
                    node.entrance("entranceStep").takeIf { node.has("entranceTextBatches") },
                    style,
                    color = color,
                    maxLines = maxLines,
                    batches = node.optInt("entranceTextBatches", 1),
                )
            else
                InlineFlow(maxLines) {
                    parts.items().forEach {
                        if (it is String)
                            MarkdownInlineText(
                                it,
                                style,
                                color = color,
                                maxLines = maxLines,
                            )
                        else Item(it, enabled, change)
                    }
                }
        }
        "Quote" ->
            Row {
                VerticalDivider(Modifier.height(36.dp))
                Column(Modifier.padding(start = 9.dp)) {
                    Text(text, fontStyle = FontStyle.Italic)
                    if (p.has("cite")) Text(p.getString("cite"), style = t.bodySmall)
                }
            }
        "Code" -> {
            val clipboard = androidx.compose.ui.platform.LocalClipboardManager.current
            Column {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(p.optString("language"), Modifier.weight(1f), style = t.labelSmall)
                    TextButton(
                        onClick = {
                            clipboard.setText(
                                androidx.compose.ui.text.AnnotatedString(p.optString("code"))
                            )
                        }
                    ) {
                        Text(appText("复制代码"))
                    }
                }
                Text(
                    p.optString("code"),
                    Modifier.horizontalScroll(rememberScrollState()).padding(8.dp),
                    fontFamily = FontFamily.Monospace,
                )
            }
        }
        "List" ->
            Column {
                val items = p.optJSONArray("items").items()
                items.forEachIndexed { i, item ->
                    val step = node.optJSONArray("entranceRows")?.optInt(i, -1)?.takeIf { it >= 0 }
                    val structured = (item as? JSONObject)?.optString("name") == "ListItem"
                    Row(Modifier.openUIReveal(step.takeUnless { structured }, style = OpenUIRevealStyle.Fade, duration = 150),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        val meta = (item as? JSONObject)?.optJSONObject("props")
                        val marker = meta?.optString("marker").orEmpty()
                        if (
                            marker.isNotEmpty() ||
                                p.optString("marker") != "none" ||
                                p.optBoolean("timeline")
                        )
                            Column(Modifier.openUIReveal(step.takeIf { structured }, style = OpenUIRevealStyle.Fade, duration = 150),
                                horizontalAlignment = Alignment.CenterHorizontally) {
                                if (!meta?.optString("markerGlyph").isNullOrEmpty())
                                    Glyph(meta!!.getString("markerGlyph"), 16, colors.primary)
                                else
                                    Text(
                                        marker.ifEmpty {
                                            if (p.optString("marker") == "number") "${i+1}."
                                            else "•"
                                        },
                                        color = colors.onSurfaceVariant,
                                    )
                                if (p.optBoolean("timeline") && i < items.lastIndex)
                                    VerticalDivider(Modifier.height(18.dp))
                            }
                        Box(Modifier.padding(bottom = 6.dp)) { Item(item, enabled, change) }
                    }
                }
            }
        "ListItem" ->
            Column {
                MarkdownInlineText(p.optString("title"), style = t.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                    modifier = Modifier.openUIReveal(node.entrance("entranceStep"), style = OpenUIRevealStyle.Fade, duration = 150))
                if (p.has("description")) MarkdownInlineText(p.getString("description"), style = t.bodyMedium,
                    modifier = Modifier.openUIReveal(node.entrance("entranceDetail"), style = OpenUIRevealStyle.Fade, duration = 150))
                content()
            }
        "Table" -> {
            val columns = p.getJSONArray("columns").items()
            val rows = p.getJSONArray("rows").items().filterIsInstance<JSONArray>()
            val count = maxOf(columns.size, rows.maxOfOrNull { it.length() } ?: 0, 1)
            val spacing = 12.dp
            val minColumnWidth = with(LocalDensity.current) { 88.sp.toDp() }
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                val gaps = spacing * (count - 1)
                val viewport = if (constraints.hasBoundedWidth) maxWidth else minColumnWidth * count + gaps
                val width = with(LocalDensity.current) {
                    val usablePixels = viewport.roundToPx() - spacing.roundToPx() * (count - 1)
                    maxOf(minColumnWidth.roundToPx(), usablePixels / count).toDp()
                }
                val header = node.entrance("entranceHeader")
                val rowSpacing = Arrangement.spacedBy(spacing)
                Column(
                    Modifier.width(viewport).horizontalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Row(Modifier.openUIReveal(header, style = OpenUIRevealStyle.Fade, duration = 150),
                        horizontalArrangement = rowSpacing) {
                        columns.forEach { label ->
                            Box(Modifier.width(width)) {
                                Text(label.toString(), style = t.labelLarge)
                            }
                        }
                    }
                    rows.forEachIndexed { index, row ->
                        val step = node.optJSONArray("entranceRows")?.optInt(index, -1)?.takeIf { it >= 0 }
                        Row(Modifier.openUIReveal(step, style = OpenUIRevealStyle.Fade, duration = 150),
                            horizontalArrangement = rowSpacing) {
                            for (i in 0 until row.length()) {
                                val cell = row.get(i)
                                Box(Modifier.width(width), contentAlignment =
                                    if (cell is Number) Alignment.TopEnd else Alignment.TopStart) {
                                    Item(cell, enabled, change)
                                }
                            }
                        }
                    }
                }
            }
        }
        "Icon" ->
            Glyph(
                p.optString("glyph"),
                when (p.optString("size")) {
                    "sm" -> 14
                    "lg" -> 24
                    "xl" -> 32
                    else -> 18
                },
                color,
                Modifier.semantics { contentDescription = p.optString("name") },
            )
        "Chart" -> if (p.optString("presentation") == "ranking") RankingChart(node, p) else DataChart(node, p)
        "Checkbox" ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Checkbox(
                    p.optBoolean("checked"),
                    { change(p.getString("binding"), it) },
                    enabled = enabled,
                )
                Text(
                    p.heading(),
                    textDecoration =
                        if (p.optBoolean("lineThrough") && p.optBoolean("checked"))
                            TextDecoration.LineThrough
                        else TextDecoration.None,
                )
            }
        "Slider" -> {
            val low = p.getDouble("min")
            val high = p.getDouble("max")
            val step = p.optDouble("step", 1.0)
            val value = p.getDouble("value")
            Column {
                Row {
                    Text(p.heading(), Modifier.weight(1f))
                    Text(
                        ChatWidget.formatted(value, p.optString("unit").trim()),
                        style = t.labelLarge,
                    )
                }
                Slider(
                    value = ((value - low) / (high - low)).toFloat().coerceIn(0f, 1f),
                    onValueChange = {
                        change(
                            p.getString("binding"),
                            (low + round(it * (high - low) / step) * step).coerceIn(low, high),
                        )
                    },
                    enabled = enabled,
                    modifier = Modifier.semantics { contentDescription = p.heading() },
                )
                FlowRow(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    p.optJSONArray("marks").items().filterIsInstance<JSONObject>().forEach { mark ->
                        TextButton(
                            onClick = { change(p.getString("binding"), mark.getDouble("value")) },
                            enabled = enabled,
                        ) {
                            Text(mark.getString("label"))
                        }
                    }
                }
            }
        }
        "Input",
        "TextArea" -> CardInput(p, name == "TextArea", enabled, change)
        "Select",
        "SegmentedControl",
        "RadioGroup" -> {
            val options =
                p.getJSONArray("options").items().map {
                    if (it is JSONObject)
                        it.getString("value") to it.optString("label", it.getString("value"))
                    else it.toString() to it.toString()
                }
            var open by remember { mutableStateOf(false) }
            Column {
                if (p.heading().isNotBlank()) Text(p.heading(), style = t.labelLarge)
                if (name == "Select") {
                    Box {
                        OutlinedButton({ open = true }, enabled = enabled) {
                            Text(
                                options.find { it.first == p.optString("value") }?.second
                                    ?: p.optString("placeholder", appText("选择"))
                            )
                        }
                        DropdownMenu(open, { open = false }) {
                            options.forEach { (v, label) ->
                                DropdownMenuItem(
                                    text = { Text(label) },
                                    onClick = {
                                        change(p.getString("binding"), v)
                                        open = false
                                    },
                                )
                            }
                        }
                    }
                } else if (name == "RadioGroup" && p.optString("variant") != "pills") {
                    options.forEachIndexed { idx, (value, label) ->
                        val selected = value == p.optString("value")
                        Row(
                            Modifier.fillMaxWidth()
                                .then(
                                    if (p.optString("variant") == "cards")
                                        Modifier.border(
                                                1.dp,
                                                if (selected) colors.primary
                                                else colors.outlineVariant,
                                                RoundedCornerShape(8.dp),
                                            )
                                            .padding(horizontal = 8.dp)
                                    else Modifier
                                )
                                .clickable(
                                    enabled = enabled,
                                    role = androidx.compose.ui.semantics.Role.RadioButton,
                                ) {
                                    change(p.getString("binding"), value)
                                }
                                .heightIn(min = 48.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            RadioButton(selected, onClick = null, enabled = enabled)
                            Column {
                                Text(label)
                                val note =
                                    p.getJSONArray("options")
                                        .optJSONObject(idx)
                                        ?.optString("description")
                                        .orEmpty()
                                if (note.isNotEmpty()) Text(note, style = t.bodySmall)
                            }
                        }
                    }
                } else
                    FlowRow(
                        modifier = if (p.optBoolean("block")) Modifier.fillMaxWidth() else Modifier,
                        horizontalArrangement =
                            if (p.optBoolean("block")) Arrangement.SpaceEvenly
                            else Arrangement.spacedBy(5.dp),
                    ) {
                        options.forEach { (v, label) ->
                            FilterChip(
                                p.optString("value") == v,
                                { change(p.getString("binding"), v) },
                                label = { Text(label) },
                                enabled = enabled,
                            )
                        }
                    }
            }
        }
        "Button",
        "IconButton" -> CardAction(p, enabled, change, iconOnly = name == "IconButton")
        else ->
            if (p.has("surfaceGroup"))
                OpenUISurface(node, p.getString("surfaceGroup"), dark, enabled, change)
    }
}

@Composable
private fun RankingChart(node: JSONObject, p: JSONObject) {
    val rows = p.getJSONArray("data").items().filterIsInstance<JSONObject>()
    val keys = p.getJSONArray("series").items().map { it.toString() }
    val category = p.getString("x")
    val maximum = rows.maxOf { row -> keys.maxOf(row::getDouble) }
    val colors = MaterialTheme.colorScheme
    val palette = chartColors(colors.surface.luminance() < 0.5f)
    val elapsed = LocalOpenUIEntrance.current
    val times = LocalOpenUIEntranceTimes.current
    val rowSteps = node.optJSONArray("entranceRows")
    val valueWidth = with(LocalDensity.current) { 54.sp.toDp() }
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (keys.size > 1) {
            Row(
                Modifier.openUIReveal(node.entrance("entranceStep"), style = OpenUIRevealStyle.Fade, duration = 150),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                keys.forEachIndexed { index, key ->
                    Text("● $key", color = palette[index], style = MaterialTheme.typography.labelSmall)
                }
            }
        }
        rows.forEachIndexed { index, row ->
            val step = rowSteps?.optInt(index, -1)?.takeIf { it >= 0 }
            val start = step?.let(times::getOrNull)
            Column(
                Modifier.openUIReveal(step, style = OpenUIRevealStyle.Row, duration = 150),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(row.getString(category), style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium))
                keys.forEachIndexed { series, key ->
                    val value = row.getDouble(key)
                    val label = number(value)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Canvas(Modifier.weight(1f).height(7.dp)) {
                            val t = if (elapsed == null || start == null) 1f
                                else ((elapsed.value - start - 40) / 210f).coerceIn(0f, 1f)
                            val growth = 1f - (1f - t) * (1f - t)
                            val width = if (maximum > 0) size.width * (value / maximum).toFloat() * growth else 0f
                            drawRoundRect(palette[series], size = Size(width, size.height),
                                cornerRadius = androidx.compose.ui.geometry.CornerRadius(size.height / 2))
                        }
                        Text(label, Modifier.width(valueWidth).semantics {
                            if (keys.size > 1) contentDescription = "$key $label"
                        }, style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum",
                            textAlign = androidx.compose.ui.text.style.TextAlign.End),
                            maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                    }
                }
            }
        }
    }
}

@Composable
private fun DataChart(node: JSONObject, p: JSONObject) {
    val rows = p.getJSONArray("data").items().filterIsInstance<JSONObject>()
    val keys = p.getJSONArray("series").items().map { it.toString() }
    val x = p.getString("x")
    val type = p.getString("type")
    val radial = type == "pie" || type == "donut"
    val scatter = type == "scatter"
    val stacked = p.optBoolean("stacked") && type in listOf("bar", "area")
    val palette = chartColors(MaterialTheme.colorScheme.surface.luminance() < 0.5f)
    val ink = MaterialTheme.colorScheme.outline
    val total = rows.sumOf { max(0.0, it.getDouble(keys.first())) }
    val minY =
        min(
            0.0,
            rows.minOf { row ->
                if (stacked) keys.sumOf { min(0.0, row.getDouble(it)) }
                else keys.minOf(row::getDouble)
            },
        )
    val maxY =
        max(
            0.0,
            rows.maxOf { row ->
                if (stacked) keys.sumOf { max(0.0, row.getDouble(it)) }
                else keys.maxOf(row::getDouble)
            },
        )
    val firstX = if (scatter) rows.minOf { it.getDouble(x) } else 0.0
    val lastX = if (scatter) rows.maxOf { it.getDouble(x) } else 0.0
    val shownKeys = if (radial) keys.take(1) else keys
    val plotStep = node.entrance("entranceStep")
    val timing = node.optJSONObject("entranceChart")
    val plotDuration = timing?.optInt("plotDuration", 320) ?: 320
    val rowDuration = timing?.optInt("rowDuration", 180) ?: 180
    val rowSteps = node.optJSONArray("entranceRows")
    val plotStart = plotStep?.let { LocalOpenUIEntranceTimes.current.getOrNull(it) }
    val elapsed = LocalOpenUIEntrance.current
    fun label(row: JSONObject, key: String): String {
        val value = row.getDouble(key)
        return if (radial && p.optString("format") == "percent")
            (if (total > 0) number(100 * max(0.0, value) / total) else "0") + "%"
        else number(value)
    }
    Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
        Column(
            Modifier.openUIReveal(plotStep, style = OpenUIRevealStyle.Fade, duration = 100),
            verticalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            if (!radial) Text(number(maxY), style = MaterialTheme.typography.labelSmall)
            Canvas(
                Modifier.fillMaxWidth()
                    .height(
                        if (radial) 180.dp else p.optDouble("height", 180.0).coerceIn(64.0, 600.0).dp
                    )
                    .semantics {
                        contentDescription =
                            rows.joinToString("；") { r ->
                                r.optString(x) +
                                    " " +
                                    shownKeys.joinToString { k -> k + " " + label(r, k) }
                            }
                    }
            ) {
                if (radial) {
                    val diameter = min(size.width, size.height) - 4.dp.toPx()
                    val stroke = diameter * .21f
                    val ring = type == "donut"
                    val diameterForArc = if (ring) diameter - stroke else diameter
                    val topLeft =
                        Offset((size.width - diameterForArc) / 2, (size.height - diameterForArc) / 2)
                    val bounds = Size(diameterForArc, diameterForArc)
                    var start = -90f
                    if (total == 0.0)
                        drawCircle(
                            ink.copy(alpha = .25f),
                            diameter * .4f,
                            style = androidx.compose.ui.graphics.drawscope.Stroke(2.dp.toPx()),
                        )
                    else
                        rows.forEachIndexed { i, r ->
                            val sweep = (max(0.0, r.getDouble(keys.first())) / total * 360).toFloat()
                            if (sweep > 0)
                                drawArc(
                                    palette[i % palette.size],
                                    start,
                                    sweep,
                                    !ring,
                                    topLeft,
                                    bounds,
                                    style =
                                        if (ring) androidx.compose.ui.graphics.drawscope.Stroke(stroke)
                                        else androidx.compose.ui.graphics.drawscope.Fill,
                                )
                            start += sweep
                        }
                } else {
                    val progress = if (elapsed == null || plotStart == null) 1f else {
                        val axisLead = 48
                        ((elapsed.value - plotStart - axisLead) / (plotDuration - axisLead)).coerceIn(0f, 1f)
                    }
                    val pad = 4.dp.toPx()
                    fun y(value: Double) =
                        pad +
                            (size.height - 2 * pad) *
                                (1 - (value - minY) / ((maxY - minY).takeIf { it > 0 } ?: 1.0))
                                    .toFloat()
                    val slot = size.width / rows.size
                    fun px(i: Int): Float =
                        if (!scatter) (i + .5f) * slot
                        else if (lastX == firstX) size.width / 2
                        else
                            pad +
                                (size.width - 2 * pad) *
                                    ((rows[i].getDouble(x) - firstX) / (lastX - firstX)).toFloat()
                    val zero = y(0.0)
                    drawLine(ink, Offset(0f, zero), Offset(size.width, zero), 1.dp.toPx())
                    val positive = DoubleArray(rows.size)
                    val negative = DoubleArray(rows.size)
                    keys.forEachIndexed { k, key ->
                        val base = ArrayList<Offset>()
                        val points = ArrayList<Offset>()
                        rows.forEachIndexed { i, r ->
                            val v = r.getDouble(key)
                            val cumulative = if (v >= 0) positive else negative
                            val low = if (stacked) cumulative[i] else 0.0
                            if (stacked) cumulative[i] += v
                            base += Offset(px(i), y(low))
                            points += Offset(px(i), y(low + v))
                        }
                        val tone = palette[k % palette.size]
                        when (type) {
                            "scatter" -> points.forEach { drawCircle(tone, 3.dp.toPx(), it) }
                            "bar" ->
                                points.forEachIndexed { i, v ->
                                    val width = slot * .76f / (if (stacked) 1 else keys.size)
                                    val left = i * slot + slot * .12f + (if (stacked) 0f else k * width)
                                    val delay = 0.22f * i / max(1, rows.lastIndex)
                                    val portion = ((progress - delay) / (1f - delay)).coerceIn(0f, 1f)
                                    val growth = 1f - (1f - portion) * (1f - portion)
                                    val from = zero + (base[i].y - zero) * growth
                                    val to = zero + (v.y - zero) * growth
                                    drawRect(tone, Offset(left, min(from, to)), Size(width, abs(to - from)))
                                }
                            else -> clipRect(right = size.width * progress) {
                                if (type == "area") {
                                    val path =
                                        Path().apply {
                                            moveTo(base.first().x, base.first().y)
                                            points.forEach { lineTo(it.x, it.y) }
                                            base.asReversed().forEach { lineTo(it.x, it.y) }
                                            close()
                                        }
                                    drawPath(path, tone.copy(alpha = if (stacked) .4f else .16f))
                                }
                                points.zipWithNext().forEach { (a, b) ->
                                    drawLine(tone, a, b, 2.dp.toPx())
                                }
                                if (points.size == 1) drawCircle(tone, 3.dp.toPx(), points.first())
                            }
                        }
                    }
                }
            }
            if (!radial) {
                Row {
                    Text(
                        if (scatter) number(firstX) else rows.first().optString(x),
                        Modifier.weight(1f),
                        style = MaterialTheme.typography.labelSmall,
                    )
                    if (rows.size > 1)
                        Text(
                            if (scatter) number(lastX) else rows.last().optString(x),
                            style = MaterialTheme.typography.labelSmall,
                        )
                }
                keys.forEachIndexed { i, k ->
                    Text(
                        "● " + k,
                        color = palette[i % palette.size],
                        style = MaterialTheme.typography.labelMedium,
                    )
                }
            }
        }
        if (rows.size <= 6 || radial)
            rows.forEachIndexed { i, row ->
                val step = rowSteps?.optInt(i, -1)?.takeIf { it >= 0 }
                Row(
                    Modifier.fillMaxWidth().testTag("openui.chart.detail")
                        .openUIReveal(step, style = OpenUIRevealStyle.Row, duration = rowDuration),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (radial)
                        Text(
                            "●",
                            color = palette[i % palette.size],
                            style = MaterialTheme.typography.bodySmall,
                        )
                    Text(
                        row.optString(x),
                        Modifier.weight(1f),
                        style = MaterialTheme.typography.bodySmall,
                    )
                    Text(
                        shownKeys.joinToString(" · ") { k ->
                            (if (shownKeys.size == 1) "" else "$k ") + label(row, k)
                        },
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
    }
}
