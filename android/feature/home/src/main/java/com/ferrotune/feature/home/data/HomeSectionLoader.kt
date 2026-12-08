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
    /**
     * Discovery state the server needs to rebuild this exact list as a queue
     * (seeded shuffles, similar-track seed song), merged into the section's
     * queue filters like the web home page does.
     */
    val queueFilters: Map<String, JsonElement> = emptyMap(),
)

/** Fetches one dashboard section's preview items, honoring its settings. */
@Singleton
class HomeSectionLoader @Inject constructor(
    private val repository: HomeRepository,
) {
    /** [sort] is the section page's chosen order; Home itself shows each section's own. */
    suspend fun load(
        section: HomeSectionConfig,
        size: Long = HomeRepository.DEFAULT_SECTION_SIZE,
        sort: ViewSortConfig? = null,
    ): HomeSectionData = when (section.kind) {
        HomeSectionKind.CONTINUE_LISTENING -> HomeSectionData(
            entries = repository.continueListening(size, sort).entries,
        )

        HomeSectionKind.MOST_PLAYED_RECENTLY -> HomeSectionData(
            songs = repository.mostPlayedRecently(
                since = mostPlayedRecentlySince(section.mostPlayedDays),
                size = size,
                sort = sort,
            ).song,
        )

        HomeSectionKind.MOST_LIKED -> HomeSectionData(
            songs = repository.mostLiked(size = size, sort = sort).song,
        )

        HomeSectionKind.RECENTLY_ADDED -> HomeSectionData(
            albums = repository.albumList(type = "newest", size = size, sort = sort).album,
        )

        HomeSectionKind.FORGOTTEN_FAVORITES -> repository.forgottenFavorites(size = size, sort = sort).let {
            HomeSectionData(
                songs = it.song,
                seed = it.seed,
                queueFilters = mapOf("seed" to JsonPrimitive(it.seed)),
            )
        }

        HomeSectionKind.DISCOVER -> repository.albumList(type = "random", size = size, sort = sort).let {
            HomeSectionData(
                albums = it.album,
                seed = it.seed,
                queueFilters = it.seed?.let { seed -> mapOf("seed" to JsonPrimitive(seed)) }.orEmpty(),
            )
        }

        HomeSectionKind.SIMILAR_TRACKS -> repository.similarTracks(size).let {
            HomeSectionData(
                songs = it.song,
                seed = it.seed,
                queueFilters = buildMap {
                    put("seed", JsonPrimitive(it.seed))
                    put("count", JsonPrimitive(it.count))
                    put("excludeRecentDays", JsonPrimitive(it.excludeRecentDays))
                    it.seedSongId?.let { id -> put("seedSongId", JsonPrimitive(id)) }
                },
            )
        }

        HomeSectionKind.TOP_ALBUMS -> HomeSectionData(
            albums = repository.albumList(
                type = "frequent",
                size = size,
                since = mostPlayedRecentlySince(section.topAlbumsPeriodDays),
            ).album,
        )

        HomeSectionKind.RECENT_ALBUMS -> HomeSectionData(
            albums = repository.albumList(type = "recent", size = size).album,
        )

        HomeSectionKind.PLAYLIST_SONGS -> HomeSectionData(
            songs = when (section.playlistType) {
                HomePlaylistType.SMART_PLAYLIST ->
                    repository.smartPlaylistSongs(requireNotNull(section.playlistId), size)

                else -> repository.playlistSongs(requireNotNull(section.playlistId), size)
            },
        )
    }
}
