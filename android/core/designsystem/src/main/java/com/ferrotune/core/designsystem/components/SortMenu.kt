package com.ferrotune.core.designsystem.components

import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Sort
import androidx.compose.material.icons.automirrored.filled.ViewList
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

/**
 * One sort menu row. [hasDirection] is false for fixed orders (track,
 * album or playlist order, recommended): they show a check instead of an
 * arrow and choosing them again does nothing.
 */
data class SortOption(
    val key: String,
    val label: String,
    val hasDirection: Boolean = true,
)

/**
 * Sort rows for the ⋯ action sheet (the web drawer's "Sort" group): the
 * active field shows its direction, and choosing it again flips the
 * direction, matching the web toolbar's `handleSort`. [onSelect] gets a
 * newly chosen field, which starts in its default direction
 * (`ViewSortConfig.select()`).
 */
@Composable
fun SortSheetSection(
    options: List<SortOption>,
    selectedKey: String,
    ascending: Boolean,
    onSelect: (String) -> Unit,
    onToggleDirection: () -> Unit,
) {
    MediaActionSeparator()
    Text(
        text = "Sort by",
        style = MaterialTheme.typography.labelMedium,
        fontWeight = FontWeight.SemiBold,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
    )
    options.forEach { option ->
        val selected = option.key == selectedKey
        MediaActionRow(
            icon = Icons.AutoMirrored.Filled.Sort,
            label = option.label,
            onClick = {
                when {
                    !selected -> onSelect(option.key)
                    option.hasDirection -> onToggleDirection()
                }
            },
            trailing = if (selected) {
                {
                    Icon(
                        imageVector = when {
                            !option.hasDirection -> Icons.Filled.Check
                            ascending -> Icons.Filled.ArrowUpward
                            else -> Icons.Filled.ArrowDownward
                        },
                        contentDescription = when {
                            !option.hasDirection -> "Selected"
                            ascending -> "Ascending"
                            else -> "Descending"
                        },
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(18.dp),
                    )
                }
            } else {
                null
            },
        )
    }
}

/**
 * "View as" rows for a ⋯ sheet: the web toolbar's grid/list toggle. Placed
 * above [SortSheetSection] on collection pages.
 */
@Composable
fun ViewModeSheetSection(
    isList: Boolean,
    onSelect: (isList: Boolean) -> Unit,
) {
    MediaActionSeparator()
    Text(
        text = "View as",
        style = MaterialTheme.typography.labelMedium,
        fontWeight = FontWeight.SemiBold,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
    )
    listOf(false to "Grid", true to "List").forEach { (list, label) ->
        MediaActionRow(
            icon = if (list) Icons.AutoMirrored.Filled.ViewList else Icons.Filled.GridView,
            label = label,
            onClick = { onSelect(list) },
            trailing = if (list == isList) {
                {
                    Icon(
                        imageVector = Icons.Filled.Check,
                        contentDescription = "Selected",
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(18.dp),
                    )
                }
            } else {
                null
            },
        )
    }
}

