package com.xhyyxl.paperbutterfly.openui

import android.icu.text.BreakIterator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.constrainHeight
import com.xhyyxl.paperbutterfly.ui.chat.markdown.MarkdownInlineText
import com.xhyyxl.paperbutterfly.ui.chat.markdown.buildMarkdownAnnotatedString
import kotlin.math.roundToInt

internal const val OPEN_UI_POP_MS = 390
internal const val OPEN_UI_GROWTH_MS = 160
private const val OPEN_UI_CHARACTER_MS = 20
internal val LocalOpenUIEntrance = staticCompositionLocalOf<State<Float>?> { null }
internal val LocalOpenUIEntranceTimes = staticCompositionLocalOf<List<Int>> { emptyList() }
internal val LocalOpenUISurfaceMeasured = staticCompositionLocalOf<((Int) -> Unit)?> { null }
internal val LocalOpenUIStageLayout = staticCompositionLocalOf<OpenUIStageLayout?> { null }

internal class OpenUIStageLayout {
    var card: LayoutCoordinates? = null
    val elements = mutableMapOf<Any, Pair<Int, LayoutCoordinates>>()

    fun bottomThrough(step: Int): Float {
        val parent = card?.takeIf { it.isAttached } ?: return 0f
        return elements.values.fold(0f) { bottom, (phase, element) ->
            if (phase <= step && element.isAttached) {
                maxOf(bottom, parent.localPositionOf(element, Offset.Zero).y + element.size.height)
            } else bottom
        }
    }

    fun region(step: Int, heightLimit: Float): Rect? {
        val parent = card?.takeIf { it.isAttached } ?: return null
        var top = Float.POSITIVE_INFINITY
        var bottom = Float.NEGATIVE_INFINITY
        for ((phase, element) in elements.values) {
            if (phase != step || !element.isAttached || element.size.height == 0) continue
            val y = parent.localPositionOf(element, Offset.Zero).y
            top = minOf(top, y)
            bottom = maxOf(bottom, y + element.size.height)
        }
        if (top >= bottom) return null
        val end = minOf(bottom, top + heightLimit)
        return Rect(0f, maxOf(top, end - 1f), 1f, end)
    }
}

@Composable
internal fun Modifier.openUIReveal(step: Int?, tracksBounds: Boolean = true): Modifier {
    val elapsed = LocalOpenUIEntrance.current ?: return this
    if (step == null) return this
    val start = LocalOpenUIEntranceTimes.current.getOrElse(step) { 0 }
    val revealed by remember(elapsed, start) { derivedStateOf { elapsed.value > start } }
    val layer = graphicsLayer {
        val t = ((elapsed.value - start) / OPEN_UI_POP_MS).coerceIn(0f, 1f)
        alpha = smooth(t / 0.34f)
        translationY = 8.dp.toPx() * (1f - smooth(t / 0.62f))
        scaleX = when {
            t < 0.46f -> 0.88f + 0.175f * smooth(t / 0.46f)
            t < 0.75f -> 1.055f - 0.065f * smooth((t - 0.46f) / 0.29f)
            else -> 0.99f + 0.01f * smooth((t - 0.75f) / 0.25f)
        }
        scaleY = scaleX
        transformOrigin = TransformOrigin.Center
    }
    val bounds = if (tracksBounds) trackOpenUIBounds(step) else this
    return bounds.then(layer).then(if (revealed) Modifier else Modifier.clearAndSetSemantics {})
}

internal fun Modifier.openUICardViewport(height: State<Float>?): Modifier {
    if (height == null) return this
    return clipToBounds().layout { measurable, constraints ->
        // Keep columns, charts and embedded views measured at their final size.
        val card = measurable.measure(constraints)
        val visible = constraints.constrainHeight(minOf(card.height, height.value.roundToInt()))
        layout(card.width, visible) { card.placeRelative(0, 0) }
    }
}

@Composable
private fun Modifier.trackOpenUIBounds(step: Int): Modifier {
    val layout = LocalOpenUIStageLayout.current ?: return this
    val id = remember { Any() }
    DisposableEffect(layout, id) {
        onDispose { layout.elements.remove(id) }
    }
    return onGloballyPositioned { layout.elements[id] = step to it }
}

@Composable
internal fun OpenUITypingText(
    text: String,
    step: Int?,
    style: TextStyle,
    color: Color = MaterialTheme.colorScheme.onSurface,
    maxLines: Int = Int.MAX_VALUE,
    offset: Int = 0,
    markdown: Boolean = true,
) {
    val elapsed = LocalOpenUIEntrance.current
    val start = step?.let { LocalOpenUIEntranceTimes.current.getOrNull(it) }
    val codeBackground = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f)
    if (elapsed != null && step != null && start != null) {
        val annotated = remember(text, markdown, codeBackground) {
            if (markdown) buildMarkdownAnnotatedString(text, codeBackground) else AnnotatedString(text)
        }
        val ends = remember(annotated.text) {
            val iterator = BreakIterator.getCharacterInstance()
            iterator.setText(annotated.text)
            generateSequence { iterator.next().takeUnless { it == BreakIterator.DONE } }.toList()
        }
        val visible by remember(elapsed, start, offset, ends) {
            derivedStateOf { ((elapsed.value - start) / OPEN_UI_CHARACTER_MS).toInt().minus(offset).coerceIn(0, ends.size) }
        }
        if (visible < ends.size) {
            val end = ends.getOrNull(visible - 1) ?: 0
            val masked = buildAnnotatedString {
                append(annotated)
                addStyle(SpanStyle(color = Color.Transparent, background = Color.Transparent), end, annotated.length)
            }
            Text(masked, color = color, style = style, maxLines = maxLines,
                modifier = Modifier.trackOpenUIBounds(step).clearAndSetSemantics {
                    if (end > 0) this.text = annotated.subSequence(0, end)
                })
            return
        }
    }
    val modifier = if (elapsed != null && step != null) Modifier.trackOpenUIBounds(step) else Modifier
    if (markdown) MarkdownInlineText(text, style, modifier, color, maxLines)
    else Text(text, color = color, style = style, maxLines = maxLines, modifier = modifier)
}

private fun smooth(value: Float): Float {
    val t = value.coerceIn(0f, 1f)
    return t * t * (3f - 2f * t)
}

internal fun org.json.JSONObject.entrance(key: String): Int? = optInt(key, -1).takeIf { it >= 0 }
