package com.ferrotune.feature.home.ui

import com.ferrotune.core.media.queueSort
import com.ferrotune.core.network.ViewSortConfig
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material.icons.filled.TrendingUp
import androidx.compose.ui.graphics.vector.ImageVector
import com.ferrotune.core.designsystem.components.HeartPlusIcon
import com.ferrotune.core.media.QueueStartSpec
import com.ferrotune.feature.home.data.HomePlaylistType
import com.ferrotune.feature.home.data.HomeSectionConfig
import com.ferrotune.feature.home.data.HomeSectionKind
import com.ferrotune.feature.home.data.HomeTileActionMode
import com.ferrotune.feature.home.data.HomeTileConfig
import com.ferrotune.feature.home.data.HomeTileKind
import com.ferrotune.feature.home.data.defaultHomeSection
import com.ferrotune.feature.home.data.mostPlayedRecentlySince
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive

/** Where a dashboard tile or section header navigates on tap. */
sealed interface HomeLinkTarget {
    data object Favorites : HomeLinkTarget
    data object History : HomeLinkTarget
    data class Section(val sectionId: String) : HomeLinkTarget
    data class Playlist(val id: String) : HomeLinkTarget
    data class SmartPlaylist(val id: String) : HomeLinkTarget
    data class Album(val id: String) : HomeLinkTarget
    data class Artist(val id: String) : HomeLinkTarget
    data class SongRadio(val id: String) : HomeLinkTarget
    data class Genre(val name: String) : HomeLinkTarget
}

/**
 * Web-parity mapping from a queue source descriptor to the page its card
 * should open on tap (matching `getQueueSourceHref`).
 */
fun queueSourceLinkTarget(
    sourceType: String,
    sourceId: String?,
    sourceName: String?,
    sections: List<HomeSectionConfig> = emptyList(),
): HomeLinkTarget? {
    fun section(kind: HomeSectionKind): HomeLinkTarget.Section {
        val id = sections.firstOrNull { it.kind == kind }?.id ?: defaultHomeSection(kind).id
        return HomeLinkTarget.Section(id)
    }
    return when (sourceType) {
        "album" -> sourceId?.let { HomeLinkTarget.Album(it) }
        "artist" -> sourceId?.let { HomeLinkTarget.Artist(it) }
        "playlist" -> sourceId?.let { HomeLinkTarget.Playlist(it) }
        "smartPlaylist" -> sourceId?.let { HomeLinkTarget.SmartPlaylist(it) }
        "songRadio" -> sourceId?.let { HomeLinkTarget.SongRadio(it) }
        "favorites" -> HomeLinkTarget.Favorites
        "history" -> HomeLinkTarget.History
        "forgottenFavorites" -> section(HomeSectionKind.FORGOTTEN_FAVORITES)
        "mostPlayedRecently" -> section(HomeSectionKind.MOST_PLAYED_RECENTLY)
        "similarTracks" -> section(HomeSectionKind.SIMILAR_TRACKS)
        "albumList" -> when (sourceId) {
            "random" -> section(HomeSectionKind.DISCOVER)
            "newest" -> section(HomeSectionKind.RECENTLY_ADDED)
            "frequent" -> section(HomeSectionKind.TOP_ALBUMS)
            "recent" -> section(HomeSectionKind.RECENT_ALBUMS)
            else -> null
        }
        "genre" -> sourceName?.let { HomeLinkTarget.Genre(it) }
        else -> null
    }
}

sealed interface HomeTileAction {
    data class Link(val target: HomeLinkTarget) : HomeTileAction
    data class Queue(val spec: QueueStartSpec) : HomeTileAction
    data class SwitchAccount(val accountKey: String?) : HomeTileAction
}

data class HomeTilePresentation(
    val id: String,
    val label: String,
    val subtitle: String,
    val icon: ImageVector,
    val action: HomeTileAction,
    val isIncomplete: Boolean = false,
    /** Web `iconClassName` tint as ARGB (e.g. `text-red-500` for Favorites). */
    val iconColor: Long = EMERALD_500,
)

private const val EMERALD_500 = 0xFF10B981

/** Web home tile icon colors by tile kind. */
fun homeTileIconColor(kind: HomeTileKind): Long = when (kind) {
    HomeTileKind.FAVORITES -> 0xFFEF4444
    HomeTileKind.HISTORY -> 0xFF0EA5E9
    HomeTileKind.FORGOTTEN_FAVORITES -> 0xFFF59E0B
    HomeTileKind.MOST_PLAYED_RECENTLY -> 0xFFF43F5E
    HomeTileKind.CONTINUE_LISTENING -> EMERALD_500
    HomeTileKind.RECENTLY_ADDED -> 0xFF0EA5E9
    HomeTileKind.DISCOVER -> 0xFF8B5CF6
    HomeTileKind.SIMILAR_TRACKS -> EMERALD_500
    HomeTileKind.PLAYLIST -> EMERALD_500
    HomeTileKind.ACCOUNT_SWITCH -> 0xFF84CC16
}

private data class BaseTileDefinition(
    val label: String,
    val actionTarget: String,
    val icon: ImageVector,
    val link: (HomeSectionConfig?) -> HomeLinkTarget,
    val sectionKind: HomeSectionKind?,
)

private fun baseDefinition(kind: HomeTileKind): BaseTileDefinition? = when (kind) {
    HomeTileKind.FAVORITES -> BaseTileDefinition(
        label = "Favorites",
        actionTarget = "favorite songs",
        icon = Icons.Filled.Favorite,
        link = { HomeLinkTarget.Favorites },
        sectionKind = null,
    )

    HomeTileKind.HISTORY -> BaseTileDefinition(
        label = "Recently Played",
        actionTarget = "listening history",
        icon = Icons.Filled.History,
        link = { HomeLinkTarget.History },
        sectionKind = null,
    )

    HomeTileKind.FORGOTTEN_FAVORITES -> BaseTileDefinition(
        label = "Forgotten Favorites",
        actionTarget = "favorite songs",
        icon = Icons.Filled.History,
        link = { HomeLinkTarget.Section(requireNotNull(it).id) },
        sectionKind = HomeSectionKind.FORGOTTEN_FAVORITES,
    )

    HomeTileKind.MOST_PLAYED_RECENTLY -> BaseTileDefinition(
        label = "Most Played Recently",
        actionTarget = "tracks",
        icon = Icons.Filled.TrendingUp,
        link = { HomeLinkTarget.Section(requireNotNull(it).id) },
        sectionKind = HomeSectionKind.MOST_PLAYED_RECENTLY,
    )

    HomeTileKind.CONTINUE_LISTENING -> BaseTileDefinition(
        label = "Continue Listening",
        actionTarget = "sources",
        icon = Icons.Filled.PlayArrow,
        link = { HomeLinkTarget.Section(requireNotNull(it).id) },
        sectionKind = HomeSectionKind.CONTINUE_LISTENING,
    )

    HomeTileKind.RECENTLY_ADDED -> BaseTileDefinition(
        label = "Recently Added",
        actionTarget = "albums",
        icon = Icons.Filled.Schedule,
        link = { HomeLinkTarget.Section(requireNotNull(it).id) },
        sectionKind = HomeSectionKind.RECENTLY_ADDED,
    )

    HomeTileKind.DISCOVER -> BaseTileDefinition(
        label = "Discover",
        actionTarget = "albums",
        icon = Icons.Filled.AutoAwesome,
        link = { HomeLinkTarget.Section(requireNotNull(it).id) },
        sectionKind = HomeSectionKind.DISCOVER,
    )

    HomeTileKind.SIMILAR_TRACKS -> BaseTileDefinition(
        label = "Similar To What You've Heard",
        actionTarget = "songs",
        icon = Icons.Filled.GraphicEq,
        link = { HomeLinkTarget.Section(requireNotNull(it).id) },
        sectionKind = HomeSectionKind.SIMILAR_TRACKS,
    )

    HomeTileKind.PLAYLIST, HomeTileKind.ACCOUNT_SWITCH -> null
}

/** Mirrors the web client's per-tile presentation and queue source mapping. */
fun homeTilePresentation(
    tile: HomeTileConfig,
    sections: List<HomeSectionConfig> = emptyList(),
): HomeTilePresentation =
    basePresentation(tile, sections).copy(iconColor = homeTileIconColor(tile.kind))

private fun basePresentation(
    tile: HomeTileConfig,
    sections: List<HomeSectionConfig>,
): HomeTilePresentation {
    val action = tile.effectiveAction ?: HomeTileActionMode.OPEN

    if (tile.kind == HomeTileKind.PLAYLIST) {
        val playlistName = tile.playlistName ?: "Choose playlist"
        val typeLabel = if (tile.playlistType == HomePlaylistType.SMART_PLAYLIST) {
            "smart playlist"
        } else {
            "playlist"
        }
        val incomplete = tile.playlistId.isNullOrBlank() || tile.playlistType == null
        val icon = if (action == HomeTileActionMode.SHUFFLE) {
            Icons.Filled.Shuffle
        } else {
            Icons.AutoMirrored.Filled.QueueMusic
        }
        val tileAction = if (action == HomeTileActionMode.OPEN) {
            val target = when {
                incomplete -> null
                tile.playlistType == HomePlaylistType.SMART_PLAYLIST ->
                    HomeLinkTarget.SmartPlaylist(tile.playlistId)

                else -> HomeLinkTarget.Playlist(tile.playlistId)
            }
            target?.let { HomeTileAction.Link(it) }
                ?: HomeTileAction.Queue(
                    QueueStartSpec(
                        sourceType = tile.playlistType?.apiValue ?: "playlist",
                        sourceId = tile.playlistId,
                        sourceName = playlistName,
                        shuffle = false,
                    ),
                )
        } else {
            HomeTileAction.Queue(
                QueueStartSpec(
                    sourceType = tile.playlistType?.apiValue ?: "playlist",
                    sourceId = tile.playlistId,
                    sourceName = playlistName,
                    shuffle = action == HomeTileActionMode.SHUFFLE,
                ),
            )
        }
        return HomeTilePresentation(
            id = tile.id,
            label = playlistName,
            subtitle = subtitle(action, typeLabel),
            icon = icon,
            action = tileAction,
            isIncomplete = incomplete,
        )
    }

    if (tile.kind == HomeTileKind.ACCOUNT_SWITCH) {
        return HomeTilePresentation(
            id = tile.id,
            label = tile.accountLabel ?: "Choose account",
            subtitle = "Switch to account",
            icon = Icons.Filled.Person,
            action = HomeTileAction.SwitchAccount(tile.accountKey),
            isIncomplete = tile.accountKey.isNullOrBlank(),
        )
    }

    val definition = requireNotNull(baseDefinition(tile.kind))
    val section = definition.sectionKind?.let { kind ->
        sections.firstOrNull { it.kind == kind } ?: defaultHomeSection(kind)
    }

    if (action == HomeTileActionMode.OPEN) {
        return HomeTilePresentation(
            id = tile.id,
            label = definition.label,
            subtitle = subtitle(HomeTileActionMode.OPEN, definition.actionTarget),
            icon = definition.icon,
            action = HomeTileAction.Link(definition.link(section)),
        )
    }

    val shuffle = action == HomeTileActionMode.SHUFFLE
    val spec = when (tile.kind) {
        HomeTileKind.FAVORITES -> QueueStartSpec(
            sourceType = "favorites",
            sourceName = "Favorites",
            shuffle = shuffle,
        )

        HomeTileKind.HISTORY -> QueueStartSpec(
            sourceType = "history",
            sourceName = "Recently Played",
            shuffle = shuffle,
        )

        else -> homeSectionQueueSpec(
            requireNotNull(section) { "Queue action requires a section-backed tile" },
            shuffle = shuffle,
        )
    }
    return HomeTilePresentation(
        id = tile.id,
        label = definition.label,
        subtitle = subtitle(action, definition.actionTarget),
        icon = if (shuffle) Icons.Filled.Shuffle else definition.icon,
        action = HomeTileAction.Queue(spec),
    )
}

/** Queue source for a section, matching the web client's materialization. */
fun homeSectionQueueSpec(
    section: HomeSectionConfig,
    shuffle: Boolean,
    extraFilters: Map<String, JsonElement> = emptyMap(),
    sort: ViewSortConfig? = null,
): QueueStartSpec {
    val filters = mutableMapOf<String, JsonElement>()
    val sourceType: String
    val sourceId: String?
    val sourceName: String
    when (section.kind) {
        HomeSectionKind.CONTINUE_LISTENING -> {
            sourceType = "continueListening"
            sourceId = null
            sourceName = "Continue Listening"
        }

        HomeSectionKind.MOST_PLAYED_RECENTLY -> {
            sourceType = "mostPlayedRecently"
            sourceId = null
            sourceName = "Most Played Recently"
            filters["since"] = JsonPrimitive(mostPlayedRecentlySince(section.mostPlayedDays))
        }

        HomeSectionKind.MOST_LIKED -> {
            sourceType = "mostLiked"
            sourceId = null
            sourceName = "Most Liked"
        }

        HomeSectionKind.RECENTLY_ADDED -> {
            sourceType = "albumList"
            sourceId = "newest"
            sourceName = "Recently Added"
        }

        HomeSectionKind.FORGOTTEN_FAVORITES -> {
            sourceType = "forgottenFavorites"
            sourceId = null
            sourceName = "Forgotten Favorites"
        }

        HomeSectionKind.DISCOVER -> {
            sourceType = "albumList"
            sourceId = "random"
            sourceName = "Discover"
        }

        HomeSectionKind.SIMILAR_TRACKS -> {
            sourceType = "similarTracks"
            sourceId = null
            sourceName = "Similar To What You've Heard"
        }

        HomeSectionKind.TOP_ALBUMS -> {
            sourceType = "albumList"
            sourceId = "frequent"
            sourceName = "Top Albums"
            filters["since"] = JsonPrimitive(mostPlayedRecentlySince(section.topAlbumsPeriodDays))
        }

        HomeSectionKind.RECENT_ALBUMS -> {
            sourceType = "albumList"
            sourceId = "recent"
            sourceName = "Recently Played Albums"
        }

        HomeSectionKind.PLAYLIST_SONGS -> {
            sourceType = section.playlistType?.apiValue ?: "playlist"
            sourceId = section.playlistId
            sourceName = section.playlistName ?: "Playlist"
        }
    }
    return QueueStartSpec(
        sourceType = sourceType,
        sourceId = sourceId,
        sourceName = sourceName,
        filters = filters + extraFilters,
        sort = sort?.let { queueSort(it.field, it.direction) },
        shuffle = shuffle,
    )
}

/** Queue for tapping one song of a section: the section's queue started at that song. */
fun homeSectionSongQueueSpec(
    section: HomeSectionConfig,
    extraFilters: Map<String, JsonElement>,
    songId: String,
    position: Int,
    sort: ViewSortConfig? = null,
): QueueStartSpec = homeSectionQueueSpec(section, shuffle = false, extraFilters = extraFilters, sort = sort)
    .copy(startSongId = songId, startIndex = position)

fun homeSectionLabel(section: HomeSectionConfig): String = when (section.kind) {
    HomeSectionKind.CONTINUE_LISTENING -> "Continue Listening"
    HomeSectionKind.MOST_PLAYED_RECENTLY -> "Most Played Recently"
    HomeSectionKind.MOST_LIKED -> "Most Liked"
    HomeSectionKind.RECENTLY_ADDED -> "Recently Added"
    HomeSectionKind.FORGOTTEN_FAVORITES -> "Forgotten Favorites"
    HomeSectionKind.DISCOVER -> "Discover Something New"
    HomeSectionKind.SIMILAR_TRACKS -> "Similar To What You've Heard"
    HomeSectionKind.TOP_ALBUMS -> "Top Albums"
    HomeSectionKind.RECENT_ALBUMS -> "Recently Played Albums"
    HomeSectionKind.PLAYLIST_SONGS -> section.playlistName ?: "Playlist Songs"
}

fun homeSectionIcon(section: HomeSectionConfig): ImageVector = when (section.kind) {
    HomeSectionKind.CONTINUE_LISTENING -> Icons.Filled.PlayArrow
    HomeSectionKind.MOST_PLAYED_RECENTLY -> Icons.Filled.TrendingUp
    HomeSectionKind.MOST_LIKED -> HeartPlusIcon
    HomeSectionKind.RECENTLY_ADDED -> Icons.Filled.Schedule
    HomeSectionKind.FORGOTTEN_FAVORITES -> Icons.Filled.History
    HomeSectionKind.DISCOVER -> Icons.Filled.AutoAwesome
    HomeSectionKind.SIMILAR_TRACKS -> Icons.Filled.GraphicEq
    HomeSectionKind.TOP_ALBUMS -> Icons.Filled.TrendingUp
    HomeSectionKind.RECENT_ALBUMS -> Icons.Filled.History
    HomeSectionKind.PLAYLIST_SONGS -> Icons.AutoMirrored.Filled.QueueMusic
}

private fun subtitle(action: HomeTileActionMode, target: String): String = when (action) {
    HomeTileActionMode.PLAY -> "Play $target"
    HomeTileActionMode.SHUFFLE -> "Shuffle $target"
    HomeTileActionMode.OPEN -> "Open $target"
}
