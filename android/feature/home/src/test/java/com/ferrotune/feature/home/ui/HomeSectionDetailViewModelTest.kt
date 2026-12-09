package com.ferrotune.feature.home.ui

import androidx.lifecycle.SavedStateHandle
import com.ferrotune.core.actions.UserMessages
import com.ferrotune.core.network.ViewSortPreferencesRepository
import com.ferrotune.core.network.generated.HomeForgottenFavoritesSection
import com.ferrotune.core.testing.FakeApiProvider
import com.ferrotune.core.testing.FakePlaybackStarter
import com.ferrotune.core.testing.testServerPreferences
import com.ferrotune.feature.home.data.HomeLayoutPreferencesRepository
import com.ferrotune.feature.home.data.HomeRepository
import com.ferrotune.feature.home.data.HomeSectionLoader
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.serialization.json.JsonPrimitive
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class HomeSectionDetailViewModelTest {

    /** Forgotten favorites with [total] songs, paged like the server. */
    private class PagedForgottenApi(private val total: Int) : FakeHomeApi() {
        val requests = mutableListOf<Map<String, String>>()

        override suspend fun forgottenFavorites(
            params: Map<String, String>,
        ): HomeForgottenFavoritesSection {
            requests += params
            val offset = params.getValue("offset").toInt()
            val end = minOf(total, offset + params.getValue("size").toInt())
            return HomeForgottenFavoritesSection(
                song = (offset until end).map { testSong("song-$it") },
                total = total.toLong(),
                seed = params["seed"]?.toLong() ?: 42,
            )
        }
    }

    @Before
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun viewModel(api: FakeHomeApi, starter: FakePlaybackStarter = FakePlaybackStarter()) =
        FakeApiProvider(api).let { provider ->
            HomeSectionDetailViewModel(
                savedStateHandle = SavedStateHandle(mapOf("sectionId" to "forgotten-favorites")),
                repository = HomeRepository(provider),
                layoutRepository = HomeLayoutPreferencesRepository(testServerPreferences(provider.api)),
                sectionLoader = HomeSectionLoader(HomeRepository(provider)),
                sessionStarter = starter,
                messages = UserMessages(),
                viewSortPreferences = ViewSortPreferencesRepository(testServerPreferences(provider.api)),
            )
        }

    @Test
    fun `pages through every song past the first page with the first page's seed`() {
        val api = PagedForgottenApi(total = 250)
        val viewModel = viewModel(api)

        assertEquals(100, viewModel.uiState.value.songs.size)
        assertEquals(250L, viewModel.uiState.value.total)
        assertFalse(viewModel.uiState.value.endReached)

        viewModel.loadMore()
        viewModel.loadMore()

        val state = viewModel.uiState.value
        assertEquals(250, state.songs.size)
        assertEquals("song-249", state.songs.last().id)
        assertTrue(state.endReached)
        assertEquals(listOf("0", "100", "200"), api.requests.map { it["offset"] })
        // The first page picks the shuffle; later pages continue it.
        assertEquals(listOf(null, "42", "42"), api.requests.map { it["seed"] })

        viewModel.loadMore()
        assertEquals(3, api.requests.size)
    }

    @Test
    fun `shuffle plays the whole section from the server, not the loaded page`() {
        val starter = FakePlaybackStarter()
        val viewModel = viewModel(PagedForgottenApi(total = 250), starter)

        viewModel.playAll(shuffle = true)

        val spec = starter.specs.single()
        assertEquals("forgottenFavorites", spec.sourceType)
        assertEquals(null, spec.songIds)
        assertTrue(spec.shuffle)
        assertEquals(JsonPrimitive(42L), spec.filters["seed"])
    }
}
