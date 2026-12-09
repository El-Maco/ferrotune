package com.ferrotune.feature.library.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Album
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Radio
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.ferrotune.core.designsystem.components.CoverArt
import com.ferrotune.core.designsystem.components.SheetDragHandle
import com.ferrotune.core.network.generated.LidarrAlbumResult
import com.ferrotune.core.network.generated.LidarrArtistDetailResponse
import com.ferrotune.core.network.generated.LidarrArtistResult
import com.ferrotune.core.network.generated.LidarrMonitorMode

private val monitorOptions = listOf(
    LidarrMonitorMode.NONE to "Add unmonitored",
    LidarrMonitorMode.MISSING to "Missing albums",
    LidarrMonitorMode.ALL to "Everything",
    LidarrMonitorMode.FUTURE to "Future releases",
    LidarrMonitorMode.LATEST to "Latest release",
    LidarrMonitorMode.FIRST to "First release",
)

private fun artistStats(artist: LidarrArtistResult): String =
    "${artist.albumCount} album${if (artist.albumCount == 1L) "" else "s"}" +
        if (artist.trackCount > 0) " · ${artist.trackFileCount}/${artist.trackCount} tracks" else ""

private fun albumSubtitle(album: LidarrAlbumResult): String =
    listOfNotNull(
        album.artistName.takeIf { it.isNotBlank() },
        album.albumType,
        album.year?.toString(),
    ).joinToString(" · ")

@Composable
private fun LidarrBadge(text: String, tone: LidarrBadgeTone = LidarrBadgeTone.NEUTRAL) {
    val color = when (tone) {
        LidarrBadgeTone.LIBRARY -> MaterialTheme.colorScheme.primary
        LidarrBadgeTone.LIDARR -> MaterialTheme.colorScheme.secondary
        LidarrBadgeTone.NEUTRAL -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    Surface(
        shape = RoundedCornerShape(999.dp),
        color = color.copy(alpha = 0.14f),
    ) {
        Text(
            text,
            style = MaterialTheme.typography.labelSmall,
            color = color,
            modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
        )
    }
}

private enum class LidarrBadgeTone { LIBRARY, LIDARR, NEUTRAL }

/**
 * Lidarr rows for the library search page. Lives inside the existing
 * LazyColumn so the search page keeps one scroll container.
 */
fun LazyListScope.lidarrSearchItems(
    state: LidarrSearchUiState,
    viewModel: LidarrSearchViewModel,
) {
    if (state.query.trim().length < 2) {
        item(key = "lidarr-hint") {
            Text(
                "Type at least 2 characters to search Lidarr.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(16.dp),
            )
        }
        return
    }
    if (state.loading) {
        item(key = "lidarr-loading") {
            Row(
                modifier = Modifier.fillMaxWidth().padding(24.dp),
                horizontalArrangement = Arrangement.Center,
            ) { CircularProgressIndicator(modifier = Modifier.size(24.dp)) }
        }
        return
    }
    state.error?.let { message ->
        item(key = "lidarr-error") {
            Text(
                message,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.padding(16.dp),
            )
        }
        return
    }
    if (state.artists.isEmpty() && state.albums.isEmpty()) {
        item(key = "lidarr-empty") {
            Text(
                "No Lidarr results. Nothing matched \u201C${state.query.trim()}\u201D in its MusicBrainz catalog.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(16.dp),
            )
        }
        return
    }

    item(key = "lidarr-source") {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Icon(Icons.Filled.Radio, contentDescription = null, modifier = Modifier.size(16.dp))
            Text(
                "Results from Lidarr's MusicBrainz catalog",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }

    if (state.artists.isNotEmpty()) {
        item(key = "lidarr-artists-title") { SectionTitle("Artists") }
        items(state.artists, key = { "lidarr-artist-${it.foreignArtistId}" }) { artist ->
            LidarrArtistRow(artist) { viewModel.openArtist(artist.foreignArtistId) }
        }
    }

    if (state.albums.isNotEmpty()) {
        item(key = "lidarr-albums-title") { SectionTitle("Releases") }
        items(state.albums, key = { "lidarr-album-${it.foreignAlbumId}" }) { album ->
            LidarrAlbumRow(
                album = album,
                onAdd = { viewModel.addRelease(album) },
                onToggle = { viewModel.toggleAlbum(album) },
                onSearch = { viewModel.searchAlbum(album) },
            )
        }
    }
}

@Composable
private fun LidarrArtistRow(artist: LidarrArtistResult, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        CoverArt(
            model = artist.imageUrl,
            contentDescription = null,
            seed = artist.artistName,
            shape = CircleShape,
            placeholder = Icons.Filled.Person,
            modifier = Modifier.size(56.dp),
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(artist.artistName, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                artistStats(artist),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                if (artist.inLibrary) LidarrBadge("In library", LidarrBadgeTone.LIBRARY)
                if (artist.inLidarr) {
                    LidarrBadge(if (artist.monitored) "Monitored" else "In Lidarr", LidarrBadgeTone.LIDARR)
                } else {
                    LidarrBadge("Not in Lidarr")
                }
            }
        }
        Icon(Icons.Filled.Person, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun LidarrAlbumRow(
    album: LidarrAlbumResult,
    onAdd: () -> Unit,
    onToggle: () -> Unit,
    onSearch: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        CoverArt(
            model = album.imageUrl,
            contentDescription = null,
            seed = "${album.artistName} ${album.title}",
            placeholder = Icons.Filled.Album,
            modifier = Modifier.size(48.dp),
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(album.title, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                albumSubtitle(album),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                if (album.inLibrary) LidarrBadge("In library", LidarrBadgeTone.LIBRARY)
                if (album.inLidarr) {
                    LidarrBadge(if (album.monitored) "Monitored" else "In Lidarr", LidarrBadgeTone.LIDARR)
                } else {
                    LidarrBadge("Not in Lidarr")
                }
            }
        }
        if (album.inLidarr) {
            IconButton(onClick = onToggle) {
                Icon(
                    if (album.monitored) Icons.Filled.Check else Icons.Filled.Add,
                    contentDescription = if (album.monitored) "Unmonitor" else "Monitor",
                )
            }
            IconButton(onClick = onSearch) {
                Icon(Icons.Filled.Search, contentDescription = "Search in Lidarr")
            }
        } else {
            OutlinedButton(onClick = onAdd) { Text("Add release") }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun LidarrArtistSheet(
    detail: LidarrArtistDetailResponse?,
    loading: Boolean,
    onDismiss: () -> Unit,
    viewModel: LidarrSearchViewModel,
) {
    if (detail == null && !loading) return
    ModalBottomSheet(onDismissRequest = onDismiss, dragHandle = { SheetDragHandle() }) {
        if (loading || detail == null) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(32.dp),
                horizontalArrangement = Arrangement.Center,
            ) { CircularProgressIndicator(modifier = Modifier.size(28.dp)) }
            return@ModalBottomSheet
        }
        val artist = detail.artist
        var mode by remember(detail) { mutableStateOf(LidarrMonitorMode.NONE) }
        var selected by remember(detail) { mutableStateOf(setOf<String>()) }
        val chooseReleases = selected.isNotEmpty()

        Column(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                CoverArt(
                    model = artist.imageUrl,
                    contentDescription = null,
                    seed = artist.artistName,
                    shape = CircleShape,
                    placeholder = Icons.Filled.Person,
                    modifier = Modifier.size(64.dp),
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(artist.artistName, style = MaterialTheme.typography.titleLarge)
                    Text(
                        if (artist.inLidarr) {
                            "${artist.trackFileCount}/${artist.trackCount} tracks in Lidarr"
                        } else {
                            "Not in Lidarr yet"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        if (artist.inLibrary) LidarrBadge("In your library", LidarrBadgeTone.LIBRARY)
                        if (artist.inLidarr) {
                            LidarrBadge(if (artist.monitored) "Monitored" else "Unmonitored", LidarrBadgeTone.LIDARR)
                        }
                    }
                }
            }

            val overview = artist.overview
            if (!overview.isNullOrBlank()) {
                Text(
                    overview,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 4,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            if (artist.inLidarr) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { viewModel.toggleArtist(detail) }) {
                        Text(if (artist.monitored) "Unmonitor artist" else "Monitor artist")
                    }
                    OutlinedButton(onClick = { viewModel.searchMissing(detail) }) {
                        Text("Search missing")
                    }
                }
            } else {
                Text("What should Lidarr monitor?", style = MaterialTheme.typography.titleSmall)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    monitorOptions.forEach { (value, label) ->
                        FilterChip(
                            selected = !chooseReleases && mode == value,
                            onClick = {
                                mode = value
                                selected = emptySet()
                            },
                            label = { Text(label) },
                        )
                    }
                }
            }

            Text(
                if (artist.inLidarr) "Releases" else "Choose releases (optional)",
                style = MaterialTheme.typography.titleSmall,
            )
            detail.albums.forEach { album ->
                val isSelected = album.foreignAlbumId in selected
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (artist.inLidarr) {
                        Icon(Icons.Filled.Album, contentDescription = null, modifier = Modifier.size(20.dp))
                    } else {
                        Checkbox(
                            checked = isSelected,
                            onCheckedChange = {
                                selected = if (isSelected) selected - album.foreignAlbumId else selected + album.foreignAlbumId
                            },
                        )
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(album.title, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(
                            listOfNotNull(album.albumType, album.year?.toString()).joinToString(" · "),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    if (artist.inLidarr) {
                        OutlinedButton(onClick = { viewModel.toggleAlbum(album) }) {
                            Text(if (album.monitored) "Unmonitor" else "Monitor")
                        }
                    }
                }
            }

            if (!artist.inLidarr) {
                Button(
                    onClick = { viewModel.addArtist(detail, mode, selected.toList()) },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                    Text(
                        if (chooseReleases) "Add and monitor ${selected.size} release${if (selected.size == 1) "" else "s"}" else "Add to Lidarr",
                        modifier = Modifier.padding(start = 6.dp),
                    )
                }
            }
        }
    }
}
