package com.ferrotune.feature.library.data

import com.ferrotune.core.network.generated.GenreSortField
import com.ferrotune.core.network.generated.ArtistSortField
import com.ferrotune.core.network.generated.AlbumSortField
import com.ferrotune.core.network.generated.SongSortField
import com.ferrotune.core.network.apiValue
import com.ferrotune.core.testing.FakePreferencesApi
import com.ferrotune.core.testing.testServerPreferences
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Test

class LibraryViewPreferencesRepositoryTest {

    @Test
    fun `defaults to title asc when no preference is stored`() = runTest {
        val repository = LibraryViewPreferencesRepository(testServerPreferences(FakePreferencesApi()))

        repository.ensureLoaded()

        assertEquals(SongSortField.NAME, repository.sort.value.songSort())
        assertEquals(SortDir.ASC, repository.sort.value.songDir())
        assertEquals(AlbumSortField.NAME, repository.sort.value.albumSort())
        assertEquals(ArtistSortField.NAME, repository.sort.value.artistSort())
    }

    @Test
    fun `load parses stored per-tab sort preferences`() = runTest {
        val api = FakePreferencesApi().apply {
            preferenceValues[LibraryViewPreferencesRepository.PREFERENCE_KEY] = JsonPrimitive(
                """
                {"songs":{"field":"playCount","direction":"desc"},
                 "albums":{"field":"year","direction":"desc"},
                 "artists":{"field":"albumCount","direction":"asc"}}
                """.trimIndent(),
            )
        }
        val repository = LibraryViewPreferencesRepository(testServerPreferences(api))

        repository.ensureLoaded()

        assertEquals(SongSortField.PLAY_COUNT, repository.sort.value.songSort())
        assertEquals(SortDir.DESC, repository.sort.value.songDir())
        assertEquals(AlbumSortField.YEAR, repository.sort.value.albumSort())
        assertEquals(SortDir.DESC, repository.sort.value.albumDir())
        assertEquals(ArtistSortField.ALBUM_COUNT, repository.sort.value.artistSort())
    }

    @Test
    fun `malformed preference falls back to defaults`() = runTest {
        val api = FakePreferencesApi().apply {
            preferenceValues[LibraryViewPreferencesRepository.PREFERENCE_KEY] =
                JsonPrimitive("not json")
        }
        val repository = LibraryViewPreferencesRepository(testServerPreferences(api))

        repository.ensureLoaded()

        assertEquals(SongSortField.NAME, repository.sort.value.songSort())
    }

    @Test
    fun `tabs missing a field fall back to that tab's default`() = runTest {
        val api = FakePreferencesApi().apply {
            preferenceValues[LibraryViewPreferencesRepository.PREFERENCE_KEY] = JsonPrimitive(
                """{"songs":{"direction":"desc"},"albums":{"direction":"desc"},"artists":{}}""",
            )
        }
        val repository = LibraryViewPreferencesRepository(testServerPreferences(api))

        repository.ensureLoaded()

        val sort = repository.sort.value
        assertEquals(SongSortField.NAME.apiValue, sort.songs.field)
        assertEquals(AlbumSortField.NAME.apiValue, sort.albums.field)
        assertEquals(SortDir.DESC, sort.albumDir())
        assertEquals(ArtistSortField.NAME.apiValue, sort.artists.field)
    }

    @Test
    fun `unknown sort fields fall back to defaults`() = runTest {
        val api = FakePreferencesApi().apply {
            preferenceValues[LibraryViewPreferencesRepository.PREFERENCE_KEY] = JsonPrimitive(
                """{"songs":{"field":"nonsense","direction":"sideways"}}""",
            )
        }
        val repository = LibraryViewPreferencesRepository(testServerPreferences(api))

        repository.ensureLoaded()

        assertEquals(SongSortField.NAME, repository.sort.value.songSort())
        assertEquals(SortDir.ASC, repository.sort.value.songDir())
    }

    @Test
    fun `setters persist and update local state`() = runTest {
        val api = FakePreferencesApi()
        val repository = LibraryViewPreferencesRepository(testServerPreferences(api))

        repository.setSongSort(SongSortField.DATE_ADDED, SortDir.DESC)
        repository.setAlbumSort(AlbumSortField.SONG_COUNT, SortDir.DESC)
        repository.setArtistSort(ArtistSortField.LAST_PLAYED, SortDir.DESC)
        repository.setGenreSort(GenreSortField.ALBUM_COUNT, SortDir.DESC)

        val stored =
            api.preferenceValues[LibraryViewPreferencesRepository.PREFERENCE_KEY] as JsonPrimitive
        val text = stored.content
        assertEquals(true, text.contains("\"dateAdded\""))
        assertEquals(true, text.contains("\"songCount\""))
        assertEquals(true, text.contains("\"lastPlayed\""))
        assertEquals(SongSortField.DATE_ADDED, repository.sort.value.songSort())
        assertEquals(SortDir.DESC, repository.sort.value.songDir())
        assertEquals(AlbumSortField.SONG_COUNT, repository.sort.value.albumSort())
        assertEquals(ArtistSortField.LAST_PLAYED, repository.sort.value.artistSort())
        assertEquals(GenreSortField.ALBUM_COUNT, repository.sort.value.genreSort())
        assertEquals(SortDir.DESC, repository.sort.value.genreDir())
    }

    @Test
    fun `ignores and never writes the web client's library sort keys`() = runTest {
        val api = FakePreferencesApi().apply {
            preferenceValues["library-song-sort"] = JsonPrimitive(
                """{"field":"playCount","direction":"desc"}""",
            )
        }
        val repository = LibraryViewPreferencesRepository(testServerPreferences(api))

        repository.ensureLoaded()
        assertEquals(SongSortField.NAME, repository.sort.value.songSort())
        assertEquals(SortDir.ASC, repository.sort.value.songDir())

        repository.setSongSort(SongSortField.ALBUM, SortDir.DESC)

        assertEquals(listOf(LibraryViewPreferencesRepository.PREFERENCE_KEY), api.writtenKeys)
    }
}
