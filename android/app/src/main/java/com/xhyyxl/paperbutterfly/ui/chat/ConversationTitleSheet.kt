package com.xhyyxl.paperbutterfly.ui.chat

import com.xhyyxl.paperbutterfly.localization.appText
import android.icu.text.BreakIterator
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardCapitalization
import com.xhyyxl.paperbutterfly.ui.settings.EditorForm
import com.xhyyxl.paperbutterfly.ui.settings.SettingsGroup
import com.xhyyxl.paperbutterfly.ui.settings.SettingsInput
import com.xhyyxl.paperbutterfly.ui.theme.AppEditorSheet
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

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
    AppEditorSheet(onDismiss = onDismiss, canDismiss = !isSaving) {
        EditorForm(
            title = appText("修改标题"),
            onCancel = onDismiss,
            canCancel = !isSaving,
            canSave = normalizedTitle.isNotEmpty() && !isSaving,
            onSave = {
                isSaving = true
                scope.launch {
                    try {
                        onSave(normalizedTitle)
                        onDismiss()
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (error: Exception) {
                        errorMessage = error.message ?: appText("未知错误")
                    } finally {
                        isSaving = false
                    }
                }
            }
        ) {
            SettingsGroup {
                SettingsInput(
                    title, { title = it }, appText("对话标题"), enabled = !isSaving,
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                    modifier = Modifier.semantics { contentDescription = appText("对话标题") }
                )
            }
        }
    }

    errorMessage?.let { error ->
        AlertDialog(
            onDismissRequest = { errorMessage = null },
            title = { Text(appText("保存失败")) },
            text = { Text(error) },
            confirmButton = {
                TextButton(onClick = { errorMessage = null }) { Text(appText("好")) }
            }
        )
    }
}

private fun normalizedConversationTitle(title: String): String {
    val trimmedTitle = title.trim()
    val characters = BreakIterator.getCharacterInstance().apply { setText(trimmedTitle) }
    val maxLength = characters.next(30)
    return if (maxLength == BreakIterator.DONE) trimmedTitle else trimmedTitle.take(maxLength)
}
