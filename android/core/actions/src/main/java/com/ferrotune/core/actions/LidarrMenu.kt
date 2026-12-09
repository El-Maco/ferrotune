package com.ferrotune.core.actions

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Radio
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ferrotune.core.designsystem.components.MediaAction
import com.ferrotune.core.network.generated.LidarrMatchResponse

private fun lidarrStateLabel(state: String?): String = when (state) {
    "complete" -> "Complete"
    "partial" -> "Partial"
    "missing" -> "Missing"
    "unmonitored" -> "Unmonitored"
    else -> "In Lidarr"
}

/**
 * Lidarr rows for a media sheet. Returns nothing unless the admin enabled the
 * integration and this local entity is linked to Lidarr.
 */
@Composable
fun lidarrMenuActions(
    entityType: String,
    entityId: String,
    entityName: String,
    viewModel: LidarrViewModel = hiltViewModel(),
): List<MediaAction> {
    val status by viewModel.status.collectAsStateWithLifecycle()
    val mutationVersion by viewModel.mutationVersion.collectAsStateWithLifecycle()
    val match by produceState<LidarrMatchResponse?>(
        initialValue = null,
        entityType,
        entityId,
        status?.available,
        mutationVersion,
    ) {
        value = if (status?.available == true) viewModel.match(entityType, entityId) else null
    }
    val linked = match?.takeIf { it.matched } ?: return emptyList()
    val albumId = linked.lidarrAlbumId
    val artistId = linked.lidarrArtistId
    val monitored = linked.monitored == true
    val isSong = entityType == "song"

    return buildList {
        when {
            albumId != null && (isSong || entityType == "album") -> {
                add(
                    MediaAction(
                        label = if (isSong) {
                            if (monitored) "Unmonitor album in Lidarr" else "Monitor album in Lidarr"
                        } else {
                            if (monitored) "Unmonitor in Lidarr" else "Monitor in Lidarr"
                        },
                        icon = if (monitored) Icons.Filled.VisibilityOff else Icons.Filled.Visibility,
                        separatorBefore = true,
                    ) { viewModel.setAlbumMonitored(albumId, !monitored) },
                )
                add(
                    MediaAction(
                        label = if (isSong) "Search album in Lidarr" else "Search now in Lidarr",
                        icon = Icons.Filled.Search,
                    ) { viewModel.searchAlbum(albumId) },
                )
            }

            artistId != null -> {
                add(
                    MediaAction(
                        label = if (monitored) "Unmonitor in Lidarr" else "Monitor in Lidarr",
                        icon = if (monitored) Icons.Filled.VisibilityOff else Icons.Filled.Visibility,
                        separatorBefore = true,
                    ) { viewModel.setArtistMonitored(artistId, !monitored) },
                )
                add(
                    MediaAction(label = "Search now in Lidarr", icon = Icons.Filled.Search) {
                        viewModel.searchArtist(artistId)
                    },
                )
            }
        }
        add(
            MediaAction(
                label = if (isSong) "Delete track file…" else "Remove from Lidarr…",
                icon = Icons.Filled.Delete,
                separatorBefore = true,
                destructive = true,
            ) { viewModel.showRemoval(entityType, entityId, entityName) },
        )
    }
}

/** Compact status chip for album/artist detail headers. */
@Composable
fun LidarrStatusBadge(
    entityType: String,
    entityId: String,
    modifier: Modifier = Modifier,
    viewModel: LidarrViewModel = hiltViewModel(),
) {
    val status by viewModel.status.collectAsStateWithLifecycle()
    val mutationVersion by viewModel.mutationVersion.collectAsStateWithLifecycle()
    val match by produceState<LidarrMatchResponse?>(
        initialValue = null,
        entityType,
        entityId,
        status?.available,
        mutationVersion,
    ) {
        value = if (status?.available == true) viewModel.match(entityType, entityId) else null
    }
    val linked = match?.takeIf { it.matched } ?: return

    Surface(
        shape = RoundedCornerShape(999.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f),
        modifier = modifier,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Icon(
                Icons.Filled.Radio,
                contentDescription = null,
                modifier = Modifier.size(12.dp),
                tint = MaterialTheme.colorScheme.primary,
            )
            Text(
                "Lidarr · ${lidarrStateLabel(linked.state)}",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
