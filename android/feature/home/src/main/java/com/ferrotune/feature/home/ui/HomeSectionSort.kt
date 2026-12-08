package com.ferrotune.feature.home.ui

import com.ferrotune.core.actions.SortOptions
import com.ferrotune.core.designsystem.components.SortOption
import com.ferrotune.core.network.SORT_ASC
import com.ferrotune.core.network.SORT_DESC
import com.ferrotune.core.network.ViewSortConfig
import com.ferrotune.core.network.sortHasDirection
import com.ferrotune.feature.home.data.HomeSectionConfig
import com.ferrotune.feature.home.data.HomeSectionKind

/** A Home section's sort menu and the order it opens in. */
data class HomeSectionSort(val options: List<SortOption>, val default: ViewSortConfig)

/**
 * The sorts a section's "View all" page offers, like the web home-section
 * page; null where the server doesn't sort the section (similar tracks keep
 * their similarity order, and the album history and playlist sections have
 * their own order).
 */
fun homeSectionSort(section: HomeSectionConfig): HomeSectionSort? = when (section.kind) {
    HomeSectionKind.CONTINUE_LISTENING -> HomeSectionSort(
        options = listOf(SortOption("lastPlayed", "Last played"), SortOption("name", "Name")),
        default = ViewSortConfig("lastPlayed", SORT_DESC),
    )

    HomeSectionKind.MOST_PLAYED_RECENTLY -> HomeSectionSort(SortOptions.songs, ViewSortConfig("playCount", SORT_DESC))

    HomeSectionKind.MOST_LIKED -> HomeSectionSort(SortOptions.songs, ViewSortConfig("likes", SORT_DESC))

    // The server sorts forgotten favorites by a subset of fields; "recommended" is its seeded shuffle.
    HomeSectionKind.FORGOTTEN_FAVORITES -> HomeSectionSort(
        options = listOf(SortOption("recommended", "Shuffled", hasDirection = sortHasDirection("recommended"))) +
            SortOptions.songs.filter { it.key in FORGOTTEN_FAVORITES_SORT_FIELDS },
        default = ViewSortConfig("playCount", SORT_DESC),
    )

    HomeSectionKind.RECENTLY_ADDED -> HomeSectionSort(
        options = SortOptions.homeAlbums.filter { it.key != "recommended" },
        default = ViewSortConfig("dateAdded", SORT_DESC),
    )

    HomeSectionKind.DISCOVER -> HomeSectionSort(SortOptions.homeAlbums, ViewSortConfig("recommended", SORT_ASC))

    HomeSectionKind.SIMILAR_TRACKS,
    HomeSectionKind.TOP_ALBUMS,
    HomeSectionKind.RECENT_ALBUMS,
    HomeSectionKind.PLAYLIST_SONGS,
    -> null
}

private val FORGOTTEN_FAVORITES_SORT_FIELDS =
    setOf("name", "artist", "album", "year", "duration", "dateAdded", "playCount", "lastPlayed")
