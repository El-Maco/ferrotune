package com.ferrotune.feature.playlists.ui

import androidx.lifecycle.SavedStateHandle
import com.ferrotune.core.actions.UserMessages
import com.ferrotune.core.network.KeyedViewSortKey
import com.ferrotune.core.network.ViewSortPreferencesRepository
import com.ferrotune.core.testing.FakeApiProvider
import com.ferrotune.core.testing.FakePlaybackStarter
import com.ferrotune.core.testing.FakePreferencesApi
import com.ferrotune.core.testing.testServerPreferences
import com.ferrotune.feature.playlists.data.PlaylistRepository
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
class SmartPlaylistDetailViewModelTest {

    @Before
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun viewModel(
        api: FakePreferencesApi = FakePreferencesApi(),
    ): SmartPlaylistDetailViewModel {
        val provider = FakeApiProvider(api)
        return SmartPlaylistDetailViewModel(
            repository = PlaylistRepository(provider),
            sessionStarter = FakePlaybackStarter(),
            viewSortPreferences = ViewSortPreferencesRepository(testServerPreferences(provider.api)),
            messages = UserMessages(),
            savedStateHandle = SavedStateHandle(mapOf("smartPlaylistId" to "sp-1")),
        )
    }

    @Test
    fun `restores this smart playlist's own sort`() {
        val api = FakePreferencesApi().apply {
            preferenceValues[KeyedViewSortKey.SMART_PLAYLIST.preferenceKey] = JsonPrimitive(
                """{"sp-1":{"field":"duration","direction":"desc"}}""",
            )
            // A regular playlist with the same id keeps its sort to itself.
            preferenceValues[KeyedViewSortKey.PLAYLIST.preferenceKey] = JsonPrimitive(
                """{"sp-1":{"field":"artist","direction":"asc"}}""",
            )
        }

        val state = viewModel(api).uiState.value

        assertEquals("duration", state.sort)
        assertEquals("desc", state.sortDir)
    }

    @Test
    fun `sort changes are persisted for this smart playlist`() {
        val api = FakePreferencesApi()
        val viewModel = viewModel(api)

        viewModel.selectSort("artist")
        viewModel.toggleSortDir()

        val stored = api.preferenceValues[KeyedViewSortKey.SMART_PLAYLIST.preferenceKey] as JsonPrimitive
        assertEquals("""{"sp-1":{"field":"artist","direction":"desc"}}""", stored.content)
    }
}
