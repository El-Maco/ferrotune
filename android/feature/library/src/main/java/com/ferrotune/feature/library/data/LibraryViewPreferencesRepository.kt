package com.ferrotune.feature.library.data

import com.ferrotune.core.network.generated.ArtistSortField
import com.ferrotune.core.network.generated.AlbumSortField
import com.ferrotune.core.network.generated.SongSortField
import com.ferrotune.core.network.generated.GenreSortField
import com.ferrotune.core.network.sortFieldOf
import com.ferrotune.core.network.apiValue
import com.ferrotune.core.network.FerrotuneJson
import com.ferrotune.core.network.ServerPreferences
import com.ferrotune.core.network.mapState
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject

data class LibrarySortConfig(
    val songs: SortConfig = SortConfig(SongSortField.NAME.apiValue, SortDir.ASC.apiValue),
    val albums: SortConfig = SortConfig(AlbumSortField.NAME.apiValue, SortDir.ASC.apiValue),
    val artists: SortConfig = SortConfig(ArtistSortField.NAME.apiValue, SortDir.ASC.apiValue),
    val genres: SortConfig = SortConfig(GenreSortField.NAME.apiValue, SortDir.ASC.apiValue),
) {
    fun songSort(): SongSortField = sortFieldOf<SongSortField>(songs.field)
        ?: SongSortField.NAME
    fun songDir(): SortDir = SortDir.entries.firstOrNull { it.apiValue == songs.direction }
        ?: SortDir.ASC
    fun albumSort(): AlbumSortField = sortFieldOf<AlbumSortField>(albums.field)
        ?: AlbumSortField.NAME
    fun albumDir(): SortDir = SortDir.entries.firstOrNull { it.apiValue == albums.direction }
        ?: SortDir.ASC
    fun artistSort(): ArtistSortField = sortFieldOf<ArtistSortField>(artists.field)
        ?: ArtistSortField.NAME
    fun artistDir(): SortDir = SortDir.entries.firstOrNull { it.apiValue == artists.direction }
        ?: SortDir.ASC
    fun genreSort(): GenreSortField = sortFieldOf<GenreSortField>(genres.field) ?: GenreSortField.NAME
    fun genreDir(): SortDir = SortDir.fromApiValue(genres.direction) ?: SortDir.ASC
}

data class SortConfig(val field: String, val direction: String)

/**
 * Server-synced library view preferences (per-tab sort field and direction
 * for songs, albums, artists and genres),
 * stored as JSON under the native-only `library-sort-native` preference key.
 *
 * The web client keeps one key per tab (`library-song-sort`, …), so the
 * native app keeps its own per-tab object here.
 */
@Singleton
class LibraryViewPreferencesRepository @Inject constructor(
    private val preferences: ServerPreferences,
) {
    val sort: StateFlow<LibrarySortConfig> = preferences.snapshot.mapState { snapshot ->
        (snapshot.preferences[PREFERENCE_KEY] as? JsonPrimitive)?.contentOrNull?.let(::parse)
            ?: LibrarySortConfig()
    }

    /** Best-effort; never throws. */
    suspend fun ensureLoaded(): LibrarySortConfig {
        runCatching { preferences.ensureLoaded() }
        return sort.value
    }

    suspend fun setSongSort(sort: SongSortField, direction: SortDir) {
        persist(this.sort.value.copy(songs = SortConfig(sort.apiValue, direction.apiValue)))
    }

    suspend fun setAlbumSort(sort: AlbumSortField, direction: SortDir) {
        persist(this.sort.value.copy(albums = SortConfig(sort.apiValue, direction.apiValue)))
    }

    suspend fun setArtistSort(sort: ArtistSortField, direction: SortDir) {
        persist(this.sort.value.copy(artists = SortConfig(sort.apiValue, direction.apiValue)))
    }

    suspend fun setGenreSort(sort: GenreSortField, direction: SortDir) {
        persist(this.sort.value.copy(genres = SortConfig(sort.apiValue, direction.apiValue)))
    }

    /** Best-effort server write: a failed one (offline) keeps the choice for this session. */
    private suspend fun persist(config: LibrarySortConfig) {
        runCatching { preferences.set(PREFERENCE_KEY, JsonPrimitive(encode(config))) }
    }

    private fun encode(config: LibrarySortConfig): String = JsonObject(
        mapOf(
            "songs" to encodeSort(config.songs),
            "albums" to encodeSort(config.albums),
            "artists" to encodeSort(config.artists),
            "genres" to encodeSort(config.genres),
        ),
    ).toString()

    private fun encodeSort(sort: SortConfig): JsonObject = JsonObject(
        mapOf(
            "field" to JsonPrimitive(sort.field),
            "direction" to JsonPrimitive(sort.direction),
        ),
    )

    private fun parse(raw: String): LibrarySortConfig? = runCatching {
        val root = FerrotuneJson.parseToJsonElement(raw).jsonObject
        LibrarySortConfig(
            songs = decodeSort(root["songs"]?.jsonObject, SongSortField.NAME.apiValue),
            albums = decodeSort(root["albums"]?.jsonObject, AlbumSortField.NAME.apiValue),
            artists = decodeSort(root["artists"]?.jsonObject, ArtistSortField.NAME.apiValue),
            genres = decodeSort(root["genres"]?.jsonObject, GenreSortField.NAME.apiValue),
        )
    }.getOrNull()

    private fun decodeSort(
        element: JsonObject?,
        defaultField: String,
        defaultDirection: String = SortDir.ASC.apiValue,
    ): SortConfig = SortConfig(
        field = (element?.get("field") as? JsonPrimitive)?.contentOrNull ?: defaultField,
        direction = (element?.get("direction") as? JsonPrimitive)?.contentOrNull
            ?: defaultDirection,
    )

    companion object {
        const val PREFERENCE_KEY = "library-sort-native"
    }
}
