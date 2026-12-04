package com.xhyyxl.paperbutterfly.ui.chat

import android.icu.text.BreakIterator
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ConversationTitleSheet(
    initialTitle: String,
    onSave: suspend (String) -> Unit,
    onDismiss: () -> Unit
) {
    var title by rememberSaveable(initialTitle) { mutableStateOf(initialTitle) }
    var isSaving by remember { mutableStateOf(false) }
    var errorMessage by rememberSaveable { mutableStateOf<String?>(null) }
    val normalizedTitle = remember(title) { normalizedConversationTitle(title) }
    val scope = rememberCoroutineScope()
    val colors = MaterialTheme.colorScheme
    val sheetState = rememberModalBottomSheetState(
        skipPartiallyExpanded = true,
        confirmValueChange = { !isSaving }
    )

    ModalBottomSheet(
        onDismissRequest = { if (!isSaving) onDismiss() },
        modifier = Modifier.fillMaxHeight().safeDrawingPadding(),
        sheetState = sheetState,
        containerColor = colors.background,
        scrimColor = Color.Black.copy(alpha = 0.2f),
        dragHandle = null
    ) {
        CenterAlignedTopAppBar(
            title = { Text("修改标题", style = MaterialTheme.typography.titleMedium) },
            navigationIcon = {
                SheetToolbarButton(label = "取消", enabled = !isSaving, onClick = onDismiss)
            },
            actions = {
                SheetToolbarButton(
                    label = "保存",
                    enabled = normalizedTitle.isNotEmpty() && !isSaving,
                    onClick = {
                        if (!isSaving) {
                            isSaving = true
                            scope.launch {
                                try {
                                    onSave(normalizedTitle)
                                    onDismiss()
                                } catch (cancelled: CancellationException) {
                                    throw cancelled
                                } catch (error: Exception) {
                                    errorMessage = error.message ?: "未知错误"
                                } finally {
                                    isSaving = false
                                }
                            }
                        }
                    }
                )
            },
            windowInsets = WindowInsets(0, 0, 0, 0),
            colors = TopAppBarDefaults.centerAlignedTopAppBarColors(
                containerColor = colors.background
            )
        )
        TextField(
            value = title,
            onValueChange = { title = it },
            modifier = Modifier.fillMaxWidth().padding(start = 16.dp, top = 40.dp, end = 16.dp)
                .semantics { contentDescription = "对话标题" },
            placeholder = { Text("对话标题") },
            enabled = !isSaving,
            singleLine = true,
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
            shape = CircleShape,
            colors = TextFieldDefaults.colors(
                focusedContainerColor = colors.surfaceContainerLow,
                unfocusedContainerColor = colors.surfaceContainerLow,
                disabledContainerColor = colors.surfaceContainerLow,
                focusedIndicatorColor = Color.Transparent,
                unfocusedIndicatorColor = Color.Transparent,
                disabledIndicatorColor = Color.Transparent
            )
        )
    }

    errorMessage?.let { error ->
        AlertDialog(
            onDismissRequest = { errorMessage = null },
            title = { Text("保存失败") },
            text = { Text(error) },
            confirmButton = {
                TextButton(onClick = { errorMessage = null }) { Text("好") }
            }
        )
    }
}

@Composable
private fun SheetToolbarButton(label: String, enabled: Boolean, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    TextButton(
        enabled = enabled,
        onClick = onClick,
        modifier = Modifier.padding(horizontal = 16.dp).heightIn(min = 44.dp)
            .shadow(8.dp, CircleShape).clip(CircleShape),
        shape = CircleShape,
        colors = ButtonDefaults.textButtonColors(
            containerColor = colors.surfaceContainerLow,
            contentColor = colors.onSurface,
            disabledContainerColor = colors.surfaceContainerLow,
            disabledContentColor = colors.onSurface.copy(alpha = 0.33f)
        ),
        contentPadding = PaddingValues(horizontal = 16.dp)
    ) { Text(label, style = MaterialTheme.typography.titleMedium) }
}

private fun normalizedConversationTitle(title: String): String {
    val trimmedTitle = title.trim()
    val characters = BreakIterator.getCharacterInstance().apply { setText(trimmedTitle) }
    val maxLength = characters.next(30)
    return if (maxLength == BreakIterator.DONE) trimmedTitle else trimmedTitle.take(maxLength)
}
