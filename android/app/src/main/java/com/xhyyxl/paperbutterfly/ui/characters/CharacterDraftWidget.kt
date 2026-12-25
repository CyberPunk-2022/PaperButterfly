package com.xhyyxl.paperbutterfly.ui.characters

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.xhyyxl.paperbutterfly.data.entity.CharacterProfileEntity
import com.xhyyxl.paperbutterfly.data.entity.ModelProfileEntity
import com.xhyyxl.paperbutterfly.data.entity.ProviderProfileEntity
import com.xhyyxl.paperbutterfly.domain.CharacterDraft
import com.xhyyxl.paperbutterfly.localization.appText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
internal fun CharacterDraftWidget(
    draft: CharacterDraft, created: Boolean,
    models: List<ModelProfileEntity>, providers: List<ProviderProfileEntity>,
    onConfirm: suspend (CharacterProfileEntity) -> Unit
) {
    val colors = MaterialTheme.colorScheme
    if (created) {
        Row(Modifier.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Icon(Icons.Outlined.CheckCircle, null, Modifier.size(18.dp), tint = colors.primary)
            Text(appText("已创建，可在「角色」中查看"), style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
        }
        return
    }
    val profile = remember(draft) {
        CharacterProfileEntity(name = draft.name, setting = draft.setting, greeting = draft.greeting,
            scene = draft.scene, behaviorGuidelines = draft.behaviorGuidelines.ifBlank { null },
            storyOutline = draft.storyOutline.ifBlank { null })
    }
    var preview by rememberSaveable { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    Surface(modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
        shape = RoundedCornerShape(20.dp), border = BorderStroke(1.dp, colors.primary.copy(alpha = 0.16f)),
        color = colors.surface) {
        Column(Modifier.background(Brush.linearGradient(listOf(colors.primary.copy(alpha = 0.08f), colors.surface)))
            .padding(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Column(Modifier.fillMaxWidth().clickable(enabled = !saving) { preview = true },
                verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    CharacterAvatar(draft.name, null, 48.dp, colors.primary.copy(alpha = 0.14f), colors.primary)
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Text(appText("角色草稿"), style = MaterialTheme.typography.labelMedium, color = colors.primary)
                        Text(draft.name, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold,
                            maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                    Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, null, tint = colors.onSurfaceVariant)
                }
                Text(draft.setting, maxLines = 3, overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
                Row(Modifier.height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                    Spacer(Modifier.width(3.dp).fillMaxHeight().background(colors.primary.copy(alpha = 0.6f), RoundedCornerShape(2.dp)))
                    Text(draft.greeting, maxLines = 3, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyLarge)
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                FilledTonalButton({ preview = true }, Modifier.weight(1f), enabled = !saving,
                    shape = RoundedCornerShape(12.dp), contentPadding = PaddingValues(8.dp)) { Text(appText("预览编辑")) }
                Button(onClick = {
                    if (!saving) {
                        saving = true
                        scope.launch {
                            try {
                                val available = models.filter { model -> providers.any { it.id == model.providerId } }
                                val selected = available.firstOrNull { it.isDefault } ?: available.firstOrNull()
                                onConfirm(profile.copy(modelProfileId = selected?.id, createdAt = System.currentTimeMillis()))
                            } catch (cancelled: CancellationException) {
                                throw cancelled
                            } catch (failure: Exception) {
                                error = failure.message ?: appText("操作失败")
                            } finally { saving = false }
                        }
                    }
                }, modifier = Modifier.weight(1f), enabled = !saving, shape = RoundedCornerShape(12.dp),
                    contentPadding = PaddingValues(8.dp)) { Text(appText("直接创建")) }
            }
            error?.let { Text(it, color = colors.error, style = MaterialTheme.typography.bodySmall) }
        }
    }
    if (preview) CharacterEditor(character = profile, models = models, providers = providers,
        onDismiss = { preview = false }, onSave = { onConfirm(it.copy(createdAt = System.currentTimeMillis())) },
        draftPreview = true)
}
