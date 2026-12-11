package com.linguareader.app

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.linguareader.app.skin.LocalDesignTokens

@Composable
internal fun ResourceNavigationRow(title: String, onClick: () -> Unit, icon: ImageVector? = null, enabled: Boolean = true, subtitle: String? = null) {
    val t = LocalDesignTokens.current
    HorizontalDivider(color = t.colors.outline)
    Row(Modifier.fillMaxWidth().clickable(enabled = enabled, role = Role.Button, onClick = onClick)
        .heightIn(min = 64.dp).padding(vertical = t.spacing.s),
        horizontalArrangement = Arrangement.spacedBy(t.spacing.s), verticalAlignment = Alignment.CenterVertically) {
        if (icon != null) Icon(icon, null, tint = t.colors.accent, modifier = Modifier.size(t.iconSize))
        Column(Modifier.weight(1f)) {
            Text(title, style = t.typography.body, color = if (enabled) t.colors.ink else t.colors.inkFaint)
            if (subtitle != null) Text(subtitle, style = t.typography.caption, color = t.colors.inkSoft)
        }
        Icon(Icons.Outlined.ChevronRight, null, tint = t.colors.inkSoft)
    }
}
