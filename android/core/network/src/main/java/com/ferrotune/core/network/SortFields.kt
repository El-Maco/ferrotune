package com.ferrotune.core.network

import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.serializer

/**
 * Wire name of a generated sort field enum (`SongSortField`, `AlbumSortField`,
 * `ArtistSortField`, `GenreSortField`, `PlaylistsSortField`), i.e. its
 * `@SerialName`, which is what the server's `sort` parameters take.
 */
@OptIn(ExperimentalSerializationApi::class)
inline val <reified E : Enum<E>> E.apiValue: String
    get() = serializer<E>().descriptor.getElementName(ordinal)

/** The generated sort field whose wire name is [value], or null. */
inline fun <reified E : Enum<E>> sortFieldOf(value: String?): E? =
    enumValues<E>().firstOrNull { it.apiValue == value }

/** Every wire name of the generated sort field enum [E]. */
inline fun <reified E : Enum<E>> sortFieldKeys(): Set<String> =
    enumValues<E>().mapTo(LinkedHashSet()) { it.apiValue }

const val SORT_ASC = "asc"
const val SORT_DESC = "desc"

/** Fields whose first choice lists the biggest or newest value first (web `DESCENDING_FIELDS`). */
private val DESCENDING_SORT_FIELDS = setOf(
    "dateAdded",
    "addedToPlaylist",
    "playCount",
    "playStarts",
    "listeningTime",
    "recentPlays",
    "recentListeningTime",
    "likes",
    "lastPlayed",
    "bitRate",
    "starred",
    "rating",
    "songCount",
    "albumCount",
    "size",
)

/** Orders with a fixed meaning (track, album or playlist order, or the server's pick). */
private val UNDIRECTED_SORT_FIELDS = setOf("custom", "recommended", "trackNumber")

/** Direction a field starts in when picked (web `defaultSortDirection`). */
fun defaultSortDirection(field: String): String =
    if (field in DESCENDING_SORT_FIELDS) SORT_DESC else SORT_ASC

/** Whether choosing [field] again flips its direction (web `sortHasDirection`). */
fun sortHasDirection(field: String): Boolean = field !in UNDIRECTED_SORT_FIELDS

/**
 * The sort after choosing [field] in a sort menu (web `nextSortConfig`):
 * the active field flips direction, a new field starts in its default one,
 * and fixed orders are always ascending.
 */
fun ViewSortConfig.select(field: String): ViewSortConfig = when {
    !sortHasDirection(field) -> ViewSortConfig(field, SORT_ASC)
    field == this.field -> ViewSortConfig(field, if (direction == SORT_ASC) SORT_DESC else SORT_ASC)
    else -> ViewSortConfig(field, defaultSortDirection(field))
}
