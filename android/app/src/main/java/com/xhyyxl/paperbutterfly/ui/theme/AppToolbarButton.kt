package com.xhyyxl.paperbutterfly.ui.theme

import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp

@Composable
internal fun AppToolbarButton(
    icon: ImageVector,
    label: String,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    onClick: () -> Unit
) {
    val colors = MaterialTheme.colorScheme
    IconButton(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier.size(44.dp).shadow(8.dp, CircleShape).clip(CircleShape),
        colors = IconButtonDefaults.iconButtonColors(
            containerColor = colors.surfaceContainerLow,
            contentColor = colors.onSurface,
            disabledContainerColor = colors.surfaceContainerLow,
            disabledContentColor = colors.onSurface.copy(alpha = 0.33f)
        )
    ) {
        Icon(icon, contentDescription = label, modifier = Modifier.size(22.dp))
    }
}
