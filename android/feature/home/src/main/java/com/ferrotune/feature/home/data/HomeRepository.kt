package com.ferrotune.feature.home.data

import com.ferrotune.core.network.ViewSortConfig
import com.ferrotune.core.network.FerrotuneApiProvider
import com.ferrotune.core.network.dto.PeriodReviewQuery
import com.ferrotune.core.network.generated.DiscoveryResponse
import com.ferrotune.core.network.generated.FerrotuneAlbumListResponse
import com.ferrotune.core.network.generated.HomeContinueListeningSection
import com.ferrotune.core.network.generated.HomeForgottenFavoritesSection
import com.ferrotune.core.network.generated.ListeningStatsResponse
import com.ferrotune.core.network.generated.MostLikedResponse
import com.ferrotune.core.network.generated.MostPlayedRecentlyResponse
import com.ferrotune.core.network.generated.PeriodReviewResponse
import com.ferrotune.core.network.generated.SongResponse
import com.ferrotune.core.network.generated.StatsResponse
import com.ferrotune.core.network.generated.UserInfo
import com.ferrotune.core.network.toQueryMap
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class HomeRepository @Inject constructor(
    private val apiProvider: FerrotuneApiProvider,
) {
    suspend fun continueListening(
        size: Long = DEFAULT_SECTION_SIZE,
        sort: ViewSortConfig? = null,
    ): HomeContinueListeningSection = apiProvider.requireApi().continueListening(
        mapOf(
            "size" to size.toString(),
            "offset" to "0",
            "inlineImages" to INLINE_IMAGES,
        ) + sort.params(),
    )

    suspend fun mostPlayedRecently(
        since: String,
        size: Long = DEFAULT_SECTION_SIZE,
        sort: ViewSortConfig? = null,
    ): MostPlayedRecentlyResponse = apiProvider.requireApi().mostPlayedRecently(
        mapOf(
            "size" to size.toString(),
            "offset" to "0",
            "since" to since,
            "inlineImages" to INLINE_IMAGES,
        ) + sort.params(),
    )

    /** The user's liked songs, most likes first. */
    suspend fun mostLiked(size: Long = DEFAULT_SECTION_SIZE, sort: ViewSortConfig? = null): MostLikedResponse =
        apiProvider.requireApi().mostLiked(
            mapOf(
                "size" to size.toString(),
                "offset" to "0",
                "inlineImages" to INLINE_IMAGES,
            ) + sort.params(),
        )

    suspend fun forgottenFavorites(
        size: Long = DEFAULT_SECTION_SIZE,
        sort: ViewSortConfig? = null,
    ): HomeForgottenFavoritesSection = apiProvider.requireApi().forgottenFavorites(
        mapOf(
            "size" to size.toString(),
            "offset" to "0",
            "inlineImages" to INLINE_IMAGES,
        ) + sort.params(),
    )

    suspend fun albumList(
        type: String,
        size: Long = DEFAULT_SECTION_SIZE,
        since: String? = null,
        seed: Long? = null,
        sort: ViewSortConfig? = null,
    ): FerrotuneAlbumListResponse = apiProvider.requireApi().albums(
        buildMap {
            put("type", type)
            put("size", size.toString())
            put("offset", "0")
            put("inlineImages", INLINE_IMAGES)
            since?.let { put("since", it) }
            seed?.let { put("seed", it.toString()) }
            putAll(sort.params())
        },
    )

    suspend fun similarTracks(
        size: Long = DEFAULT_SECTION_SIZE,
    ): DiscoveryResponse = apiProvider.requireApi().discoverySimilarSongs(
        mapOf(
            "size" to size.toString(),
            "offset" to "0",
            "inlineImages" to INLINE_IMAGES,
        ),
    )

    suspend fun playlistSongs(
        playlistId: String,
        size: Long = DEFAULT_SECTION_SIZE,
    ): List<SongResponse> = apiProvider.requireApi().playlistSongs(
        playlistId,
        mapOf(
            "offset" to "0",
            "count" to size.toString(),
            "entryType" to "song",
            "inlineImages" to INLINE_IMAGES,
        ),
    ).entries.mapNotNull { it.song }

    suspend fun smartPlaylistSongs(
        smartPlaylistId: String,
        size: Long = DEFAULT_SECTION_SIZE,
    ): List<SongResponse> = apiProvider.requireApi().smartPlaylistSongs(
        smartPlaylistId,
        mapOf(
            "offset" to "0",
            "count" to size.toString(),
            "inlineImages" to INLINE_IMAGES,
        ),
    ).songs

    suspend fun stats(): StatsResponse = apiProvider.requireApi().stats()

    suspend fun currentUser(): UserInfo = apiProvider.requireApi().currentUser()

    suspend fun listeningStats(): ListeningStatsResponse =
        apiProvider.requireApi().listeningStats()

    /**
     * No inline thumbnails: the review lists up to 100 entries per tab, so
     * embedding them cost megabytes per open. Rows load their cover URL
     * (cached) only for the tab on screen.
     */
    suspend fun periodReview(year: Int? = null, month: Int? = null): PeriodReviewResponse =
        apiProvider.requireApi().periodReview(
            PeriodReviewQuery(year = year, month = month).toQueryMap(),
        )

    suspend fun activeServerUrl(): String = apiProvider.requireAccount().serverUrl

    companion object {
        const val DEFAULT_SECTION_SIZE = 15L
        const val INLINE_IMAGES = "medium"
    }
}

/** A section's `sort`/`sortDir` query parameters, when it has a chosen sort. */
private fun ViewSortConfig?.params(): Map<String, String> =
    this?.let { mapOf("sort" to it.field, "sortDir" to it.direction) }.orEmpty()
