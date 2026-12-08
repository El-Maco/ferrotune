package com.ferrotune.feature.library.data

import com.ferrotune.core.network.generated.ArtistSortField
import com.ferrotune.core.network.generated.AlbumSortField
import com.ferrotune.core.network.generated.SongSortField
import com.ferrotune.core.network.generated.GenreSortField
import com.ferrotune.core.network.apiValue
import androidx.paging.PagingSource
import com.ferrotune.core.network.FerrotuneApiProvider
import com.ferrotune.core.network.dto.StarRequest
import com.ferrotune.core.network.generated.AlbumResponse
import com.ferrotune.core.network.generated.ArtistResponse
import com.ferrotune.core.network.generated.CollectionSongsParams
import com.ferrotune.core.network.generated.CreateSmartPlaylistRequest
import com.ferrotune.core.network.generated.CreateSmartPlaylistResponse
import com.ferrotune.core.network.generated.DirectoryChildPaged
import com.ferrotune.core.network.generated.DirectoryPagedResponse
import com.ferrotune.core.network.generated.FerrotuneAlbumResponse
import com.ferrotune.core.network.generated.FerrotuneArtistResponse
import com.ferrotune.core.network.generated.FerrotunePlayHistoryEntry
import com.ferrotune.core.network.generated.FerrotuneSearchContent
import com.ferrotune.core.network.generated.FerrotuneSimilarSongsResponse
import com.ferrotune.core.network.generated.FerrotuneSongResponse
import com.ferrotune.core.network.generated.GenreResponse
import com.ferrotune.core.network.generated.GetDirectoryPagedParams
import com.ferrotune.core.network.generated.LibraryInfo
import com.ferrotune.core.network.generated.SearchParams
import com.ferrotune.core.network.generated.SmartPlaylistRulesApi
import com.ferrotune.core.network.generated.SongResponse
import com.ferrotune.core.network.toQueryMap
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Read access to the library: paged browse lists, details, favorites,
 * history, and the favorite mutations that back them.
 */
@Singleton
class LibraryRepository @Inject constructor(
    private val apiProvider: FerrotuneApiProvider,
) {
    fun songs(
        query: String = MATCH_ALL,
        sort: SongSortField = SongSortField.NAME,
        sortDir: SortDir = SortDir.ASC,
        starredOnly: Boolean = false,
        genre: String? = null,
        filter: String? = null,
        filters: LibraryFilters = LibraryFilters.NONE,
    ): PagingSource<Int, SongResponse> = SearchSongsPagingSource(
        apiProvider,
        SearchParams(
            query = query,
            songSort = sort.apiValue,
            inlineImages = INLINE_IMAGES,
            songSortDir = sortDir.apiValue,
            starredOnly = starredOnly.takeIf { it },
            genre = genre,
            titleFilter = filter,
        ).let(filters::applyTo),
    )

    fun albums(
        query: String = MATCH_ALL,
        sort: AlbumSortField = AlbumSortField.NAME,
        sortDir: SortDir = SortDir.ASC,
        starredOnly: Boolean = false,
        filters: LibraryFilters = LibraryFilters.NONE,
    ): PagingSource<Int, AlbumResponse> = SearchAlbumsPagingSource(
        apiProvider,
        SearchParams(
            query = query,
            albumSort = sort.apiValue,
            inlineImages = INLINE_IMAGES,
            albumSortDir = sortDir.apiValue,
            starredOnly = starredOnly.takeIf { it },
        ).let(filters.forAlbums()::applyTo),
    )

    fun artists(
        query: String = MATCH_ALL,
        sort: ArtistSortField = ArtistSortField.NAME,
        sortDir: SortDir = SortDir.ASC,
        starredOnly: Boolean = false,
        filter: String? = null,
        filters: LibraryFilters = LibraryFilters.NONE,
    ): PagingSource<Int, ArtistResponse> = SearchArtistsPagingSource(
        apiProvider,
        SearchParams(
            query = query,
            artistSort = sort.apiValue,
            inlineImages = INLINE_IMAGES,
            artistSortDir = sortDir.apiValue,
            starredOnly = starredOnly.takeIf { it },
            artistFilter = filter,
        ).let(filters.forArtists()::applyTo),
    )

    fun history(
        filter: String? = null,
        sort: SongSortField? = null,
        sortDir: SortDir? = null,
    ): PagingSource<Int, FerrotunePlayHistoryEntry> =
        HistoryPagingSource(apiProvider, filter = filter, sort = sort, sortDir = sortDir)

    /** Starred song/album/artist totals for the Favorites tab labels. */
    suspend fun favoritesCounts(): FavoritesCounts {
        val response = apiProvider.requireApi().search(
            mapOf(
                "query" to MATCH_ALL,
                "songCount" to "0",
                "albumCount" to "0",
                "artistCount" to "0",
                "starredOnly" to "true",
            ),
        )
        return FavoritesCounts(
            songs = response.searchResult.songTotal ?: 0,
            albums = response.searchResult.albumTotal ?: 0,
            artists = response.searchResult.artistTotal ?: 0,
        )
    }

    fun albumSongs(
        albumId: String,
        sort: SongSortField? = null,
        sortDir: SortDir? = null,
        filter: String? = null,
    ): PagingSource<Int, SongResponse> = CollectionSongsPagingSource { offset, count ->
        apiProvider.requireApi().albumSongs(
            albumId,
            CollectionSongsParams(
                offset = offset.toLong(),
                count = count.toLong(),
                sort = sort?.apiValue,
                sortDir = sortDir?.apiValue,
                filter = filter,
            ).toQueryMap(),
        )
    }

    fun artistSongs(
        artistId: String,
        sort: SongSortField? = null,
        sortDir: SortDir? = null,
        filter: String? = null,
    ): PagingSource<Int, SongResponse> = CollectionSongsPagingSource { offset, count ->
        apiProvider.requireApi().artistSongs(
            artistId,
            CollectionSongsParams(
                offset = offset.toLong(),
                count = count.toLong(),
                sort = sort?.apiValue,
                sortDir = sortDir?.apiValue,
                filter = filter,
            ).toQueryMap(),
        )
    }

    fun artistAlbums(artistId: String): PagingSource<Int, AlbumResponse> =
        ArtistAlbumsPagingSource(apiProvider, artistId)

    suspend fun album(albumId: String): FerrotuneAlbumResponse =
        apiProvider.requireApi().album(albumId)

    suspend fun artist(artistId: String): FerrotuneArtistResponse =
        apiProvider.requireApi().artist(artistId)

    suspend fun song(songId: String): FerrotuneSongResponse =
        apiProvider.requireApi().song(songId)

    /**
     * One request for the search "All" tab: the first few artists, albums, and
     * songs plus each type's total for the tab labels (web search overview).
     */
    suspend fun searchOverview(query: String): FerrotuneSearchContent =
        apiProvider.requireApi().search(
            SearchParams(
                query = query,
                artistCount = 6,
                albumCount = 6,
                songCount = 10,
                songSort = SongSortField.NAME.apiValue,
                songSortDir = SortDir.ASC.apiValue,
                inlineImages = INLINE_IMAGES,
            ).toQueryMap(),
        ).searchResult

    /** Saves [filters] as a private smart playlist (web "Save as Smart Playlist"). */
    suspend fun createSmartPlaylist(name: String, filters: LibraryFilters): CreateSmartPlaylistResponse =
        apiProvider.requireApi().createSmartPlaylist(
            CreateSmartPlaylistRequest(
                name = name,
                isPublic = false,
                rules = SmartPlaylistRulesApi(conditions = filters.toSmartPlaylistConditions(), logic = "and"),
            ),
        )

    /** Music libraries the account can browse (web Files root). */
    suspend fun libraries(): List<LibraryInfo> = apiProvider.requireApi().libraries().libraries

    fun directory(
        libraryId: Long,
        path: String,
        sort: String,
        sortDir: String,
        filter: String?,
        onFirstPage: (DirectoryPagedResponse) -> Unit,
    ): PagingSource<Int, DirectoryChildPaged> = DirectoryPagingSource(
        apiProvider,
        GetDirectoryPagedParams(
            libraryId = libraryId,
            path = path.ifEmpty { null },
            sort = sort,
            sortDir = sortDir,
            filter = filter,
        ),
        onFirstPage,
    )

    suspend fun genres(
        filter: String? = null,
        sort: GenreSortField? = null,
        sortDir: SortDir? = null,
    ): List<GenreResponse> =
        apiProvider.requireApi().genres(filter, sort?.apiValue, sortDir?.apiValue).genres.genre

    suspend fun similarSongs(songId: String, count: Int = 99): FerrotuneSimilarSongsResponse =
        apiProvider.requireApi().similarSongs(songId, count)

    suspend fun activeServerUrl(): String = apiProvider.requireAccount().serverUrl

    suspend fun setStarred(
        songIds: List<String> = emptyList(),
        albumIds: List<String> = emptyList(),
        artistIds: List<String> = emptyList(),
        starred: Boolean,
    ) {
        val api = apiProvider.requireApi()
        val request = StarRequest(id = songIds, albumId = albumIds, artistId = artistIds)
        if (starred) api.star(request) else api.unstar(request)
    }

    companion object {
        const val MATCH_ALL = "*"
        const val INLINE_IMAGES = "medium"
    }
}

/** Starred totals shown in the Favorites tab labels. */
data class FavoritesCounts(
    val songs: Long,
    val albums: Long,
    val artists: Long,
)

/**
 * The search query for a list filter, like the web library and favorites
 * pages: the typed text, or match-all when it is blank. Album searches have no
 * title filter, so the text must go through the query.
 */
fun String.searchQuery(): String = trim().ifEmpty { LibraryRepository.MATCH_ALL }
