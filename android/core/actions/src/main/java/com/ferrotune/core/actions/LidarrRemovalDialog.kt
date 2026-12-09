package com.ferrotune.core.actions

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ferrotune.core.network.generated.LidarrFileAction
import com.ferrotune.core.network.generated.LidarrRemovalPreviewResponse

/**
 * Shell-level removal dialog. Menus only set [LidarrUiController.removalTarget]
 * so the dialog outlives the sheet that opened it.
 */
@Composable
fun LidarrRemovalDialogHost(viewModel: LidarrViewModel = hiltViewModel()) {
    val target by viewModel.removalTarget.collectAsStateWithLifecycle()
    val preview by viewModel.preview.collectAsStateWithLifecycle()
    val loading by viewModel.previewLoading.collectAsStateWithLifecycle()
    val removing by viewModel.removing.collectAsStateWithLifecycle()

    val current = target ?: return
    LaunchedEffect(current) {
        viewModel.loadRemovalPreview(current)
    }

    var removeFromLidarr by remember(current) { mutableStateOf(true) }
    var deleteFiles by remember(current) { mutableStateOf(true) }
    var fileAction by remember(current) { mutableStateOf(LidarrFileAction.RECYCLE) }
    var unmonitorAlbum by remember(current) { mutableStateOf(true) }
    var addExclusion by remember(current) { mutableStateOf(false) }

    LaunchedEffect(preview) {
        preview?.let {
            removeFromLidarr = it.canRemoveFromLidarr
            deleteFiles = it.canDeleteFiles
            addExclusion = it.defaultAddImportListExclusion
        }
    }

    val value = preview
    val isSong = current.entityType == "song"
    val deleteAllowed = value?.canDeleteFiles == true
    val removeAllowed = value?.canRemoveFromLidarr == true
    val permanentAllowed = value?.permanentDeleteAllowed == true
    val effectiveDelete = if (isSong) deleteAllowed && deleteFiles else deleteAllowed && removeFromLidarr && deleteFiles
    val action = if (effectiveDelete) fileAction else LidarrFileAction.KEEP
    val canConfirm = value != null && !loading && !removing &&
        (if (isSong) {
            effectiveDelete || (unmonitorAlbum && value.lidarrAlbumId != null)
        } else {
            removeFromLidarr || effectiveDelete
        }) &&
        (action != LidarrFileAction.PERMANENT || permanentAllowed)

    AlertDialog(
        onDismissRequest = viewModel::dismissRemoval,
        title = {
            Text(
                when {
                    isSong -> "Delete track file \u201C${current.entityName}\u201D?"
                    current.entityType == "artist" -> "Remove artist \u201C${current.entityName}\u201D?"
                    else -> "Remove album \u201C${current.entityName}\u201D?"
                },
            )
        },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                if (loading) {
                    Text("Loading removal details…")
                } else if (value == null) {
                    Text("Could not load the removal preview.", color = MaterialTheme.colorScheme.error)
                } else if (!value.matched) {
                    Text("This item is not linked to Lidarr.")
                } else {
                    Text(
                        "${value.localSongCount} track${if (value.localSongCount == 1L) "" else "s"} · ${formatBytes(value.localSizeBytes)}",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    Text(
                        if (value.matchType == "path") "Matched by file path" else "Matched by name",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (value.albumMayBeReadded) {
                        Text(
                            "Lidarr may re-create this album as unmonitored on its next artist refresh. With files deleted it will not download again; unmonitor instead to keep it listed.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.tertiary,
                        )
                    }

                    if (!isSong) {
                        CheckRow(
                            checked = removeFromLidarr,
                            enabled = removeAllowed,
                            label = "Remove from Lidarr",
                            description = "Removes the record and its monitoring. Lidarr never deletes files.",
                            onCheckedChange = { removeFromLidarr = it },
                        )
                    }

                    if (isSong || removeFromLidarr) {
                        CheckRow(
                            checked = if (isSong) effectiveDelete else deleteFiles,
                            enabled = deleteAllowed && !isSong,
                            label = if (isSong) "Delete track file" else "Delete files from disk",
                            description = value.fileDeletionBlockedReason
                                ?: "Hidden from the library now; permanently deleted after the recycle-bin window.",
                            onCheckedChange = { deleteFiles = it },
                        )
                        if (effectiveDelete) {
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                FilterChip(
                                    selected = fileAction == LidarrFileAction.RECYCLE,
                                    onClick = { fileAction = LidarrFileAction.RECYCLE },
                                    label = { Text("Recycle bin") },
                                )
                                FilterChip(
                                    selected = fileAction == LidarrFileAction.PERMANENT,
                                    onClick = { fileAction = LidarrFileAction.PERMANENT },
                                    enabled = permanentAllowed,
                                    label = { Text("Delete permanently") },
                                )
                            }
                        }
                    }

                    if (isSong) {
                        CheckRow(
                            checked = unmonitorAlbum,
                            enabled = true,
                            label = "Also unmonitor this album in Lidarr",
                            description = "Recommended; otherwise Lidarr may download the missing track again.",
                            onCheckedChange = { unmonitorAlbum = it },
                        )
                    }

                    if (!isSong && removeFromLidarr) {
                        CheckRow(
                            checked = addExclusion,
                            enabled = true,
                            label = "Add to Lidarr import list exclusions",
                            description = "Stops import lists from adding this back.",
                            onCheckedChange = { addExclusion = it },
                        )
                    }

                    if (!deleteAllowed) {
                        Text(
                            "File deletion is unavailable until the Lidarr path mapping is fixed.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = canConfirm,
                onClick = {
                    viewModel.remove(
                        target = current,
                        removeFromLidarr = if (isSong) false else removeFromLidarr,
                        fileAction = action,
                        addImportListExclusion = !isSong && removeFromLidarr && addExclusion,
                        unmonitorAlbum = isSong && unmonitorAlbum,
                    ) { success ->
                        if (success) viewModel.dismissRemoval()
                    }
                },
            ) {
                Text(
                    when {
                        isSong -> "Delete track file"
                        current.entityType == "artist" -> "Remove artist"
                        else -> "Remove album"
                    },
                )
            }
        },
        dismissButton = {
            TextButton(onClick = viewModel::dismissRemoval) { Text("Cancel") }
        },
    )
}

@Composable
private fun CheckRow(
    checked: Boolean,
    enabled: Boolean,
    label: String,
    description: String,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Checkbox(
            checked = checked,
            enabled = enabled,
            onCheckedChange = onCheckedChange,
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(label, style = MaterialTheme.typography.bodyMedium)
            Text(
                description,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 2.dp),
            )
        }
    }
}

private fun formatBytes(bytes: Long): String {
    if (bytes <= 0) return "0 B"
    val units = listOf("B", "KB", "MB", "GB", "TB")
    var value = bytes.toDouble()
    var index = 0
    while (value >= 1024 && index < units.lastIndex) {
        value /= 1024
        index++
    }
    return if (index == 0) "${value.toLong()} ${units[index]}" else String.format("%.1f %s", value, units[index])
}
