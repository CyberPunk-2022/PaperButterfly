package com.xhyyxl.paperbutterfly.ui.theme

import com.xhyyxl.paperbutterfly.localization.appText
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AppEditorSheet(
    onDismiss: () -> Unit,
    canDismiss: Boolean = true,
    content: @Composable ColumnScope.() -> Unit
) {
    val dismissAllowed = rememberUpdatedState(canDismiss)
    val sheet = rememberModalBottomSheetState(
        skipPartiallyExpanded = true,
        confirmValueChange = remember { { value -> value != SheetValue.Hidden || dismissAllowed.value } }
    )
    ModalBottomSheet(
        onDismissRequest = { if (canDismiss) onDismiss() },
        modifier = Modifier.fillMaxHeight(0.98f),
        sheetState = sheet,
        shape = RoundedCornerShape(36.dp),
        containerColor = MaterialTheme.colorScheme.background,
        tonalElevation = 0.dp,
        scrimColor = Color.Black.copy(alpha = 0.21f),
        dragHandle = null,
        windowInsets = WindowInsets.safeDrawing,
        content = content
    )
}

@Composable
internal fun AppEditorBar(
    title: String,
    onCancel: (() -> Unit)?,
    onConfirm: () -> Unit,
    confirmLabel: String = appText("保存"),
    canConfirm: Boolean = true,
    canCancel: Boolean = true
) {
    val wideAction = confirmLabel.length > 2
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 14.dp)
    ) {
        Box(Modifier.weight(1f)) {
            if (onCancel != null) EditorButton(appText("取消"), canCancel, onCancel)
        }
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium,
            textAlign = TextAlign.Center,
            modifier = Modifier.weight(if (wideAction) 1.4f else 1.7f)
        )
        Box(Modifier.weight(1f), contentAlignment = Alignment.CenterEnd) {
            EditorButton(confirmLabel, canConfirm, onConfirm)
        }
    }
}

@Composable
internal fun EditorButton(label: String, enabled: Boolean, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    TextButton(
        onClick = onClick,
        enabled = enabled,
        shape = CircleShape,
        modifier = Modifier.heightIn(min = 44.dp).shadow(5.dp, CircleShape),
        colors = ButtonDefaults.textButtonColors(
            containerColor = colors.surfaceContainerLow,
            contentColor = colors.onSurface,
            disabledContainerColor = colors.surfaceContainerLow,
            disabledContentColor = colors.onSurface.copy(alpha = 0.33f)
        )
    ) {
        Text(label, style = MaterialTheme.typography.bodyLarge)
    }
}
