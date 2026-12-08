package com.ferrotune.feature.library.ui

import com.ferrotune.core.actions.UserMessage
import com.ferrotune.core.actions.UserMessages
import com.ferrotune.core.network.ViewModePreferencesRepository
import com.ferrotune.core.network.generated.CreateSmartPlaylistRequest
import com.ferrotune.core.network.generated.CreateSmartPlaylistResponse
import com.ferrotune.core.network.generated.FerrotuneGenresResponse
import com.ferrotune.core.network.generated.GenreResponse
import com.ferrotune.core.network.generated.GenresList
import com.ferrotune.core.testing.FakeApiProvider
import com.ferrotune.core.testing.FakeFerrotuneApi
import com.ferrotune.core.testing.FakePlaybackStarter
import com.ferrotune.core.testing.testServerPreferences
import com.ferrotune.feature.library.data.LibraryFilters
import com.ferrotune.feature.library.data.LibraryRepository
import com.ferrotune.feature.library.data.LibraryViewPreferencesRepository
import com.ferrotune.core.network.generated.SongSortField
import com.ferrotune.core.network.generated.GenreSortField
import com.ferrotune.core.network.generated.AlbumSortField
import com.ferrotune.core.network.generated.ArtistSortField
import com.ferrotune.feature.library.data.SortDir
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.serialization.json.JsonPrimitive
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class LibraryViewModelTest {

    @Before
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun viewModel(
        api: FakeFerrotuneApi = FakeFerrotuneApi(),
        starter: FakePlaybackStarter = FakePlaybackStarter(),
        messages: UserMessages = UserMessages(),
    ) = LibraryViewModel(
        LibraryRepository(FakeApiProvider(api)),
        starter,
        LibraryViewPreferencesRepository(testServerPreferences(api)),
        messages,
        ViewModePreferencesRepository(testServerPreferences(api)),
    )

    @Test
    fun `song sort selection and direction are independent per tab`() {
        val viewModel = viewModel()

        viewModel.selectSongSort(SongSortField.ARTIST)
        viewModel.toggleSongSortDir()

        assertEquals(SongSortField.ARTIST, viewModel.uiState.value.songSort)
        assertEquals(SortDir.DESC, viewModel.uiState.value.songSortDir)
        assertEquals(SortDir.ASC, viewModel.uiState.value.albumSortDir)
    }

    @Test
    fun `genres load populates state`() {
        val api = FakeFerrotuneApi(
            onGenres = { _, _, _ ->
                FerrotuneGenresResponse(
                    GenresList(listOf(GenreResponse(value = "Rock", songCount = 3, albumCount = 1)))
                )
            }
        )

        val viewModel = viewModel(api)

        assertEquals(listOf("Rock"), viewModel.uiState.value.genres.map { it.value })
        assertFalse(viewModel.uiState.value.genresLoading)
        assertNull(viewModel.uiState.value.genresError)
    }

    @Test
    fun `genres are sorted on the server`() {
        val requests = mutableListOf<List<String?>>()
        val api = FakeFerrotuneApi(
            onGenres = { filter, sort, sortDir ->
                requests += listOf(filter, sort, sortDir)
                FerrotuneGenresResponse(GenresList(emptyList()))
            },
        )
        val viewModel = viewModel(api)
        assertEquals(listOf(null, "name", "asc"), requests.last())

        viewModel.selectTab(LibraryTab.GENRES)
        // Counts start biggest first.
        viewModel.selectSort("songCount")

        assertEquals(listOf(null, "songCount", "desc"), requests.last())
        assertEquals(GenreSortField.SONG_COUNT, viewModel.uiState.value.genreSort)
    }

    @Test
    fun `newly picked library sorts start in the field's default direction`() {
        val viewModel = viewModel()

        viewModel.selectSongSort(SongSortField.PLAY_COUNT)
        assertEquals(SortDir.DESC, viewModel.uiState.value.songSortDir)
        viewModel.selectAlbumSort(AlbumSortField.ARTIST)
        assertEquals(SortDir.ASC, viewModel.uiState.value.albumSortDir)
        viewModel.selectArtistSort(ArtistSortField.STARRED)
        assertEquals(SortDir.DESC, viewModel.uiState.value.artistSortDir)
    }

    @Test
    fun `genres failure surfaces an error`() {
        val api = FakeFerrotuneApi(onGenres = { _, _, _ -> throw IllegalStateException("boom") })

        val viewModel = viewModel(api)

        assertEquals("boom", viewModel.uiState.value.genresError)
        assertFalse(viewModel.uiState.value.genresLoading)
    }

    @Test
    fun `playSong starts a library queue with the current sort`() {
        val starter = FakePlaybackStarter()
        val viewModel = viewModel(starter = starter)
        viewModel.selectSongSort(SongSortField.DATE_ADDED)

        viewModel.playSong("song-9", position = 4)

        val spec = starter.specs.single()
        assertEquals("library", spec.sourceType)
        assertEquals("song-9", spec.startSongId)
        assertEquals(4, spec.startIndex)
        assertEquals(JsonPrimitive("*"), spec.filters["query"])
        assertEquals("dateAdded", (spec.sort?.get("field") as JsonPrimitive).content)
        // Date added starts newest first.
        assertEquals("desc", (spec.sort?.get("direction") as JsonPrimitive).content)
    }

    @Test
    fun `playSong while filtering queues the same search the list shows`() {
        val starter = FakePlaybackStarter()
        val viewModel = viewModel(starter = starter)
        viewModel.setFilter(" gold ")

        viewModel.playSong("song-2", position = 1)

        val spec = starter.specs.single()
        assertEquals("search", spec.sourceType)
        assertEquals("Search: gold", spec.sourceName)
        assertEquals(JsonPrimitive("gold"), spec.filters["query"])
    }

    @Test
    fun `saving filters creates a private smart playlist with all rules required`() {
        val api = object : FakeFerrotuneApi() {
            var request: CreateSmartPlaylistRequest? = null

            override suspend fun createSmartPlaylist(request: CreateSmartPlaylistRequest): CreateSmartPlaylistResponse {
                this.request = request
                return CreateSmartPlaylistResponse(id = "sp1", name = request.name)
            }
        }
        val viewModel = viewModel(api)

        viewModel.saveAsSmartPlaylist(" 90s favorites ", LibraryFilters(minYear = 1990, maxYear = 1999, starredOnly = true))

        val request = api.request
        assertEquals("90s favorites", request?.name)
        assertEquals(false, request?.isPublic)
        assertEquals("and", request?.rules?.logic)
        assertEquals(listOf("year", "year", "starred"), request?.rules?.conditions?.map { it.field })
    }

    @Test
    fun `playSong queues the advanced filters the list shows`() {
        val starter = FakePlaybackStarter()
        val viewModel = viewModel(starter = starter)
        viewModel.setFilters(LibraryFilters(minYear = 1990, fileFormat = "flac", starredOnly = true))

        viewModel.playSong("song-2", position = 1)

        val filters = starter.specs.single().filters
        assertEquals(JsonPrimitive(1990), filters["minYear"])
        assertEquals(JsonPrimitive("flac"), filters["fileFormat"])
        assertEquals(JsonPrimitive(true), filters["starredOnly"])
        assertEquals(JsonPrimitive("*"), filters["query"])
    }

    @Test
    fun `with search terms off a filtered library still queues the whole library`() {
        val starter = FakePlaybackStarter().apply { applySearchTerms = false }
        val viewModel = viewModel(starter = starter)
        viewModel.setFilter("gold")

        viewModel.playSong("song-2", position = 1)

        val spec = starter.specs.single()
        assertEquals("library", spec.sourceType)
        assertEquals(JsonPrimitive("*"), spec.filters["query"])
        assertEquals("song-2", spec.startSongId)
    }

    @Test
    fun `playSong failure is reported as a message`() = runTest {
        val messages = UserMessages()
        val received = mutableListOf<UserMessage>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            messages.messages.toList(received)
        }
        val viewModel = viewModel(starter = FakePlaybackStarter(failure = "offline"), messages = messages)

        viewModel.playSong("song-1", position = 0)

        assertEquals(listOf(UserMessage("Couldn't start playback: offline", isError = true)), received)
    }
}
