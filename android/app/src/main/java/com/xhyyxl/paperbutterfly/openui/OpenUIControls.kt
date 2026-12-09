package com.xhyyxl.paperbutterfly.openui

import com.xhyyxl.paperbutterfly.localization.appText
import android.graphics.Typeface
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.Placeable
import androidx.compose.ui.platform.*
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.*
import org.json.JSONObject

internal val LocalCardSend = staticCompositionLocalOf<((String) -> Unit)?> { null }

@Composable
internal fun Glyph(glyph: String, size: Int, color: Color, modifier: Modifier = Modifier) {
    val assets = LocalContext.current.assets
    val font =
        remember(assets) { FontFamily(Typeface.createFromAsset(assets, "openui-lucide.ttf")) }
    Text(glyph, modifier = modifier, fontFamily = font, fontSize = size.sp, color = color)
}

@Composable
internal fun CardInput(
    p: JSONObject,
    multiline: Boolean,
    enabled: Boolean,
    change: (String, Any?) -> Unit,
) {
    val stored = if (p.isNull("value")) "" else p.optString("value")
    val numeric = p.optString("type") == "number" || (!p.has("type") && p.opt("value") is Number)
    var draft by remember { mutableStateOf<String?>(null) }
    var focused by remember { mutableStateOf(false) }
    var touched by remember { mutableStateOf(false) }
    LaunchedEffect(stored) {
        if (
            !focused ||
                (numeric && draft?.replace(",", "")?.toDoubleOrNull() != stored.toDoubleOrNull())
        )
            draft = null
    }
    val rows = if (multiline) p.optInt("rows", 3).coerceIn(1, 24) else 1
    val error = p.optString("error").takeIf { touched && it.isNotEmpty() }
    OutlinedTextField(
        value = draft ?: stored,
        onValueChange = { raw ->
            val text = raw.take(1000)
            draft = text
            if (!numeric) change(p.getString("binding"), text)
            else if (text.isBlank()) change(p.getString("binding"), JSONObject.NULL)
            else
                text
                    .replace(",", "")
                    .toDoubleOrNull()
                    ?.takeIf { it.isFinite() && kotlin.math.abs(it) <= 1e15 }
                    ?.let { change(p.getString("binding"), it) }
        },
        modifier =
            Modifier.fillMaxWidth().onFocusChanged {
                if (focused && !it.isFocused) {
                    draft = null
                    touched = true
                }
                focused = it.isFocused
            },
        enabled = enabled,
        label = if (p.has("label")) ({ Text(p.getString("label")) }) else null,
        placeholder = { Text(p.optString("placeholder")) },
        isError = error != null,
        supportingText = if (error != null) ({ Text(error) }) else null,
        singleLine = !multiline,
        minLines = rows,
        maxLines = if (multiline) Int.MAX_VALUE else 1,
        keyboardOptions =
            KeyboardOptions(keyboardType = if (numeric) KeyboardType.Decimal else KeyboardType.Text),
    )
}

@Composable
internal fun CardAction(
    p: JSONObject,
    enabled: Boolean,
    change: (String, Any?) -> Unit,
    iconOnly: Boolean = false,
    content: (@Composable () -> Unit)? = null,
) {
    val send = LocalCardSend.current
    val uri = LocalUriHandler.current
    val clipboard = LocalClipboardManager.current
    val steps = p.optJSONArray("plan").items().filterIsInstance<JSONObject>()
    var feedback by remember { mutableStateOf("") }
    val colors = MaterialTheme.colorScheme
    val tint =
        when (p.optString("color")) {
            "success" -> Color(0xff247c4b)
            "danger" -> colors.error
            else -> colors.primary
        }
    val variant = p.optString("variant", if (iconOnly) "ghost" else "solid")
    val size = p.optString("size", "md")
    val canAct =
        enabled &&
            !p.optBoolean("disabled") &&
            (send != null || steps.none { it.optString("type") == "send" })
    val act: () -> Unit = {
        feedback = p.optString("formError")
        if (feedback.isEmpty())
            for (step in steps) when (step.getString("type")) {
                "reset" ->
                    step.getJSONArray("targets").items().forEach { change(it.toString(), null) }
                "set" -> change(step.getString("target"), step.get("value"))
                "send" -> send?.invoke(step.getString("text"))
                "copy" -> clipboard.setText(AnnotatedString(step.getString("text")))
                "open" ->
                    try {
                        uri.openUri(step.getString("text"))
                    } catch (_: IllegalArgumentException) {
                        feedback = appText("无法打开链接")
                    }
            }
    }
    Column {
        if (content != null) Box(Modifier.clickable(enabled = canAct, onClick = act)) { content() }
        else
            Button(
                onClick = act,
                enabled = canAct,
                shape = if (iconOnly) CircleShape else RoundedCornerShape(9.dp),
                modifier =
                    if (iconOnly) Modifier.size(44.dp)
                    else if (p.optBoolean("block")) Modifier.fillMaxWidth() else Modifier,
                border = if (variant == "outline") BorderStroke(1.dp, tint) else null,
                colors =
                    ButtonDefaults.buttonColors(
                        containerColor =
                            when (variant) {
                                "solid" -> tint
                                "soft" -> tint.copy(alpha = .13f)
                                else -> Color.Transparent
                            },
                        contentColor = if (variant == "solid") Color.White else tint,
                    ),
                contentPadding =
                    PaddingValues(
                        horizontal = if (size == "sm") 9.dp else 14.dp,
                        vertical =
                            when (size) {
                                "sm" -> 5.dp
                                "lg" -> 12.dp
                                else -> 8.dp
                            },
                    ),
            ) {
                if (p.has("glyph")) {
                    Glyph(
                        p.getString("glyph"),
                        16,
                        LocalContentColor.current,
                        Modifier.semantics {
                            contentDescription = p.optString("label", p.optString("icon"))
                        },
                    )
                    if (!iconOnly) Spacer(Modifier.width(5.dp))
                }
                if (!iconOnly)
                    Text(
                        p.optString("label"),
                        fontSize =
                            when (size) {
                                "sm" -> 13.sp
                                "lg" -> 18.sp
                                else -> 15.sp
                            },
                    )
            }
        if (feedback.isNotEmpty() && (feedback == p.optString("formError") || feedback == "无法打开链接"))
            Text(feedback, color = colors.error, style = MaterialTheme.typography.bodySmall)
    }
}

/** Measure whole lines using their actual children's heights, including the active font scale. */
@Composable
internal fun InlineFlow(maxLines: Int, content: @Composable () -> Unit) {
    Layout(content = content) { children, constraints ->
        val gap = 2.dp.roundToPx()
        val rows = mutableListOf<List<Placeable>>()
        var row = mutableListOf<Placeable>()
        var width = 0
        for (child in children) {
            val piece = child.measure(constraints.copy(minWidth = 0, minHeight = 0))
            if (row.isNotEmpty() && width + gap + piece.width > constraints.maxWidth) {
                rows.add(row)
                if (rows.size >= maxLines) {
                    row = mutableListOf()
                    break
                }
                row = mutableListOf()
                width = 0
            }
            if (row.isNotEmpty()) width += gap
            row.add(piece)
            width += piece.width
        }
        if (row.isNotEmpty()) rows.add(row)
        val heights = rows.map { line -> line.maxOf { it.height } }
        val widest =
            rows.maxOfOrNull { line -> line.sumOf { it.width } + gap * (line.size - 1) } ?: 0
        layout(
            constraints.constrainWidth(widest),
            constraints.constrainHeight(heights.sum() + gap * (rows.size - 1).coerceAtLeast(0)),
        ) {
            var y = 0
            rows.forEachIndexed { index, line ->
                var x = 0
                for (piece in line) {
                    piece.placeRelative(x, y + (heights[index] - piece.height) / 2)
                    x += piece.width + gap
                }
                y += heights[index] + gap
            }
        }
    }
}
