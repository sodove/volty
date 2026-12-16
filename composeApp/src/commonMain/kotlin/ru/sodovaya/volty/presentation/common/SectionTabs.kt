package ru.sodovaya.volty.presentation.common

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp

@Composable
internal fun SectionTabs(
    left: String, right: String, rightSelected: Boolean,
    onLeft: () -> Unit, onRight: () -> Unit,
    modifier: Modifier = Modifier, enabled: Boolean = true,
) {
    val colors = MaterialTheme.colorScheme
    Row(modifier.fillMaxWidth().selectableGroup().clip(RoundedCornerShape(18.dp))
        .background(colors.surfaceContainerHigh).padding(4.dp)) {
        listOf(left, right).forEachIndexed { index, label ->
            val selected = (index == 1) == rightSelected
            Box(Modifier.weight(1f).clip(RoundedCornerShape(14.dp))
                .then(if (selected) Modifier.background(colors.primaryContainer) else Modifier)
                .selectable(selected, enabled = enabled, role = Role.Tab, onClick = if (index == 0) onLeft else onRight)
                .heightIn(min = 48.dp).padding(6.dp), contentAlignment = Alignment.Center) {
                Text(label, style = MaterialTheme.typography.labelLarge, textAlign = TextAlign.Center,
                    color = if (selected) colors.onPrimaryContainer else colors.onSurfaceVariant)
            }
        }
    }
}
