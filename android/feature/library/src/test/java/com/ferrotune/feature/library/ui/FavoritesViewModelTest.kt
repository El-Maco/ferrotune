package com.ferrotune.feature.library.ui

import com.ferrotune.core.actions.UserMessages
import com.ferrotune.core.network.ViewModePreferencesRepository
import com.ferrotune.core.network.ViewSortKey
import com.ferrotune.core.network.ViewSortPreferencesRepository
import com.ferrotune.core.testing.FakeApiProvider
import com.ferrotune.core.testing.FakePlaybackStarter
import com.ferrotune.core.testing.FakePreferencesApi
import com.ferrotune.core.testing.testServerPreferences
import com.ferrotune.core.network.generated.AlbumSortField
import com.ferrotune.core.network.generated.ArtistSortField
import com.ferrotune.feature.library.data.LibraryRepository
import com.ferrotune.core.network.generated.SongSortField
import com.ferrotune.feature.library.data.SortDir
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.serialization.json.JsonPrimitive
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class FavoritesViewModelTest {

    @Before
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun viewModel(api: FakePreferencesApi = FakePreferencesApi()): FavoritesViewModel {
        val provider = FakeApiProvider(api)
        return FavoritesViewModel(
            repository = LibraryRepository(provider),
            sessionStarter = FakePlaybackStarter(),
            viewSortPreferences = ViewSortPreferencesRepository(testServerPreferences(provider.api)),
            messages = UserMessages(),
            viewModePreferences = ViewModePreferencesRepository(testServerPreferences(provider.api)),
        )
    }

    @Test
    fun `stored per-tab sort preferences are applied on load`() {
        val api = FakePreferencesApi().apply {
            preferenceValues[ViewSortKey.FAVORITE_SONGS.preferenceKey] = JsonPrimitive(
                """{"field":"playCount","direction":"desc"}""",
            )
            preferenceValues[ViewSortKey.FAVORITE_ALBUMS.preferenceKey] = JsonPrimitive(
                """{"field":"year","direction":"desc"}""",
            )
            preferenceValues[ViewSortKey.FAVORITE_ARTISTS.preferenceKey] = JsonPrimitive(
                """{"field":"albumCount","direction":"desc"}""",
            )
        }

        val state = viewModel(api).uiState.value

        assertEquals(SongSortField.PLAY_COUNT, state.songSort)
        assertEquals(SortDir.DESC, state.songSortDir)
        assertEquals(AlbumSortField.YEAR, state.albumSort)
        assertEquals(SortDir.DESC, state.albumSortDir)
        assertEquals(ArtistSortField.ALBUM_COUNT, state.artistSort)
        assertEquals(SortDir.DESC, state.artistSortDir)
    }

    @Test
    fun `selectSort persists the active tab's preference`() {
        val api = FakePreferencesApi()
        val viewModel = viewModel(api)

        viewModel.selectTab(FavoritesTab.ALBUMS)
        viewModel.selectSort("year")

        assertEquals(AlbumSortField.YEAR, viewModel.uiState.value.albumSort)
        assertEquals(listOf(ViewSortKey.FAVORITE_ALBUMS.preferenceKey), api.writtenKeys)
        val stored = api.preferenceValues[ViewSortKey.FAVORITE_ALBUMS.preferenceKey] as JsonPrimitive
        assertEquals("""{"field":"year","direction":"asc"}""", stored.content)
    }

    @Test
    fun `toggleSortDirection persists the active tab's preference`() {
        val api = FakePreferencesApi()
        val viewModel = viewModel(api)

        viewModel.toggleSortDirection()

        assertEquals(SortDir.ASC, viewModel.uiState.value.songSortDir)
        val stored = api.preferenceValues[ViewSortKey.FAVORITE_SONGS.preferenceKey] as JsonPrimitive
        assertEquals("""{"field":"starred","direction":"asc"}""", stored.content)
    }

    @Test
    fun `unknown stored fields fall back to defaults`() {
        val api = FakePreferencesApi().apply {
            preferenceValues[ViewSortKey.FAVORITE_SONGS.preferenceKey] = JsonPrimitive(
                """{"field":"nonsense","direction":"sideways"}""",
            )
        }

        val state = viewModel(api).uiState.value

        assertEquals(SongSortField.STARRED, state.songSort)
        assertEquals(SortDir.DESC, state.songSortDir)
    }

    @Test
    fun `every tab opens most recently favorited first`() {
        val state = viewModel(FakePreferencesApi()).uiState.value

        assertEquals(SongSortField.STARRED, state.songSort)
        assertEquals(AlbumSortField.STARRED, state.albumSort)
        assertEquals(ArtistSortField.STARRED, state.artistSort)
        assertEquals(SortDir.DESC, state.artistSortDir)
    }

    @Test
    fun `a newly picked field starts in its default direction`() {
        val viewModel = viewModel(FakePreferencesApi())
        viewModel.selectTab(FavoritesTab.ARTISTS)

        viewModel.selectSort("name")
        assertEquals(SortDir.ASC, viewModel.uiState.value.artistSortDir)
        viewModel.selectSort("songCount")
        assertEquals(SortDir.DESC, viewModel.uiState.value.artistSortDir)
    }
}
