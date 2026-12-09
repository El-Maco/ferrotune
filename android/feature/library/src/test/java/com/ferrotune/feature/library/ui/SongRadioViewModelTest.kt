package com.ferrotune.feature.library.ui

import androidx.lifecycle.SavedStateHandle
import com.ferrotune.core.actions.UserMessages
import com.ferrotune.core.network.generated.FerrotuneSimilarSongsResponse
import com.ferrotune.core.network.generated.FerrotuneSongResponse
import com.ferrotune.core.testing.FakeApiProvider
import com.ferrotune.core.testing.FakeFerrotuneApi
import com.ferrotune.core.testing.FakePlaybackStarter
import com.ferrotune.feature.library.data.LibraryRepository
import com.ferrotune.feature.library.testSong
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SongRadioViewModelTest {

    private class RadioApi : FakeFerrotuneApi() {
        var requestedCount: Int? = null

        override suspend fun song(id: String) = FerrotuneSongResponse(song = testSong(id))

        // The server returns the seed among its picks now and then.
        override suspend fun similarSongs(id: String, count: Int): FerrotuneSimilarSongsResponse {
            requestedCount = count
            return FerrotuneSimilarSongsResponse(
                songs = listOf(testSong("a"), testSong(id), testSong("b"), testSong("c")),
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

    private fun viewModel(api: RadioApi, starter: FakePlaybackStarter) = SongRadioViewModel(
        repository = LibraryRepository(FakeApiProvider(api)),
        sessionStarter = starter,
        messages = UserMessages(),
        savedStateHandle = SavedStateHandle(mapOf("songId" to "seed")),
    )

    @Test
    fun `plays the listed songs after the seed, like the web radio page`() {
        val api = RadioApi()
        val starter = FakePlaybackStarter()
        val viewModel = viewModel(api, starter)

        viewModel.play(startSongId = "b")

        val spec = starter.specs.single()
        assertEquals(99, api.requestedCount)
        assertEquals("songRadio", spec.sourceType)
        assertEquals(listOf("seed", "a", "b", "c"), spec.songIds)
        assertEquals("b", spec.startSongId)
        assertEquals(2, spec.startIndex)
    }

    @Test
    fun `play all starts at the seed`() {
        val starter = FakePlaybackStarter()
        val viewModel = viewModel(RadioApi(), starter)

        viewModel.play(shuffle = true)

        val spec = starter.specs.single()
        assertEquals(0, spec.startIndex)
        assertEquals(true, spec.shuffle)
        assertEquals(listOf("seed", "a", "b", "c"), spec.songIds)
    }
}
