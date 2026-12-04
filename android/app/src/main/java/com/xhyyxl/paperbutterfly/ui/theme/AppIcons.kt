package com.xhyyxl.paperbutterfly.ui.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp

internal val NewConversationIcon = ImageVector.Builder(
    name = "NewConversation",
    defaultWidth = 24.dp,
    defaultHeight = 24.dp,
    viewportWidth = 24f,
    viewportHeight = 24f
).apply {
    path(
        stroke = SolidColor(Color.Black),
        strokeLineWidth = 1.7f,
        strokeLineCap = StrokeCap.Round,
        strokeLineJoin = StrokeJoin.Round
    ) {
        moveTo(12.5f, 4f)
        horizontalLineTo(6f)
        quadTo(3f, 4f, 3f, 7f)
        verticalLineTo(18f)
        quadTo(3f, 21f, 6f, 21f)
        horizontalLineTo(17f)
        quadTo(20f, 21f, 20f, 18f)
        verticalLineTo(11.5f)
        moveTo(9.1f, 14.9f)
        lineTo(10.1f, 11.6f)
        lineTo(19.2f, 2.5f)
        quadTo(20f, 1.7f, 21f, 2.7f)
        quadTo(22f, 3.7f, 21.2f, 4.5f)
        lineTo(12.1f, 13.6f)
        close()
    }
}.build()

internal val ServerRackIcon = ImageVector.Builder(
    name = "ServerRack",
    defaultWidth = 24.dp,
    defaultHeight = 24.dp,
    viewportWidth = 24f,
    viewportHeight = 24f
).apply {
    path(
        stroke = SolidColor(Color.Black),
        strokeLineWidth = 1.7f,
        strokeLineCap = StrokeCap.Round,
        strokeLineJoin = StrokeJoin.Round
    ) {
        moveTo(4f, 3f)
        horizontalLineTo(20f)
        quadTo(23f, 3f, 23f, 6f)
        verticalLineTo(18f)
        quadTo(23f, 21f, 20f, 21f)
        horizontalLineTo(4f)
        quadTo(1f, 21f, 1f, 18f)
        verticalLineTo(6f)
        quadTo(1f, 3f, 4f, 3f)
        close()
        moveTo(1f, 9f)
        horizontalLineTo(23f)
        moveTo(1f, 15f)
        horizontalLineTo(23f)
    }
    path(
        stroke = SolidColor(Color.Black),
        strokeLineWidth = 2.2f,
        strokeLineCap = StrokeCap.Round
    ) {
        moveTo(18.3f, 6f)
        horizontalLineTo(18.5f)
        moveTo(18.3f, 12f)
        horizontalLineTo(18.5f)
        moveTo(18.3f, 18f)
        horizontalLineTo(18.5f)
    }
}.build()
