package com.ferrotune.feature.home.data

import com.ferrotune.core.network.ViewSortConfig
import com.ferrotune.core.network.generated.AlbumResponse
import com.ferrotune.core.network.generated.ContinueListeningEntry
import com.ferrotune.core.network.generated.SongResponse
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive

data class HomeSectionData(
    val songs: List<SongResponse> = emptyList(),
    val albums: List<AlbumResponse> = emptyList(),
    val entries: List<ContinueListeningEntry> = emptyList(),
    val seed: Long? = null,
    /** Items in the whole section, when the server reports it. */
    val total: Long? = null,
    /**
     * Discovery state the server needs to rebuild this exact list as a queue
     * (seeded shuffles, similar-track seed song), merged into the section's
     * queue filters like the web home page does.
     */
    val queueFilters: Map<String, JsonElement> = emptyMap(),
)

/** Fetches one dashboard section's items, honoring its settings. */
@Singleton
class HomeSectionLoader @Inject constructor(
    private val repository: HomeRepository,
) {
    /**
     * One page of [section]. [sort] is the section page's chosen order; Home
     * itself shows each section's own. Pages after the first pass the first
     * page as [first], so seeded shuffles and the similar-tracks seed song stay
     * the same across pages.
     */
    suspend fun load(
        section: HomeSectionConfig,
        size: Long = HomeRepository.DEFAULT_SECTION_SIZE,
        sort: ViewSortConfig? = null,
        offset: Long = 0,
        first: HomeSectionData? = null,
    ): HomeSectionData = when (section.kind) {
        HomeSectionKind.CONTINUE_LISTENING -> repository.continueListening(size, sort, offset).let {
            HomeSectionData(entries = it.entries, total = it.total)
        }

        HomeSectionKind.MOST_PLAYED_RECENTLY -> repository.mostPlayedRecently(
            since = mostPlayedRecentlySince(section.mostPlayedDays),
            size = size,
            sort = sort,
            offset = offset,
        ).let { HomeSectionData(songs = it.song, total = it.total) }

        HomeSectionKind.MOST_LIKED -> repository.mostLiked(size = size, sort = sort, offset = offset).let {
            HomeSectionData(songs = it.song, total = it.total)
        }

        HomeSectionKind.RECENTLY_ADDED -> repository.albumList(
            type = "newest",
            size = size,
            sort = sort,
            offset = offset,
        ).let { HomeSectionData(albums = it.album, total = it.total) }

        HomeSectionKind.FORGOTTEN_FAVORITES -> repository.forgottenFavorites(
            size = size,
            sort = sort,
            offset = offset,
            seed = first?.seed,
        ).let {
            HomeSectionData(
                songs = it.song,
                total = it.total,
                seed = it.seed,
                queueFilters = mapOf("seed" to JsonPrimitive(it.seed)),
            )
        }

        HomeSectionKind.DISCOVER -> repository.albumList(
            type = "random",
            size = size,
            seed = first?.seed,
            sort = sort,
            offset = offset,
        ).let {
            HomeSectionData(
                albums = it.album,
                total = it.total,
                seed = it.seed,
                queueFilters = it.seed?.let { seed -> mapOf("seed" to JsonPrimitive(seed)) }.orEmpty(),
            )
        }

        HomeSectionKind.SIMILAR_TRACKS -> repository.similarTracks(
            size = size,
            offset = offset,
            continuation = first?.queueFilters.orEmpty().mapValues { (_, value) ->
                (value as JsonPrimitive).content
            },
        ).let {
            HomeSectionData(
                songs = it.song,
                total = it.total,
                seed = it.seed,
                queueFilters = buildMap {
                    put("seed", JsonPrimitive(it.seed))
                    put("count", JsonPrimitive(it.count))
                    put("excludeRecentDays", JsonPrimitive(it.excludeRecentDays))
                    it.seedSongId?.let { id -> put("seedSongId", JsonPrimitive(id)) }
                },
            )
        }

        HomeSectionKind.TOP_ALBUMS -> repository.albumList(
            type = "frequent",
            size = size,
            since = mostPlayedRecentlySince(section.topAlbumsPeriodDays),
            offset = offset,
        ).let { HomeSectionData(albums = it.album, total = it.total) }

        HomeSectionKind.RECENT_ALBUMS -> repository.albumList(type = "recent", size = size, offset = offset).let {
            HomeSectionData(albums = it.album, total = it.total)
        }

        HomeSectionKind.PLAYLIST_SONGS -> when (section.playlistType) {
            HomePlaylistType.SMART_PLAYLIST -> repository.smartPlaylistSongs(
                requireNotNull(section.playlistId),
                size = size,
                offset = offset,
                seed = first?.seed,
            ).let { HomeSectionData(songs = it.songs, total = it.totalCount, seed = it.seed) }

            else -> HomeSectionData(
                songs = repository.playlistSongs(requireNotNull(section.playlistId), size, offset),
            )
        }
    }
}
