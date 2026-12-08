package com.ferrotune.feature.playlists.ui

import com.ferrotune.core.actions.UserMessages
import com.ferrotune.core.network.ViewModePreferencesRepository
import com.ferrotune.core.network.ViewSortPreferencesRepository
import com.ferrotune.core.network.generated.PlaylistBrowseItem
import com.ferrotune.core.network.generated.PlaylistBrowseResponse
import com.ferrotune.core.network.generated.PlaylistsSortField
import com.ferrotune.core.network.generated.GetPreferenceResponse
import com.ferrotune.core.network.generated.PlaylistFolderResponse
import com.ferrotune.core.network.generated.PlaylistFoldersResponse
import com.ferrotune.core.network.generated.PlaylistInFolder
import com.ferrotune.core.network.generated.PreferencesResponse
import com.ferrotune.core.network.generated.RecentPlaylistsResponse
import com.ferrotune.core.network.generated.SetPreferenceRequest
import com.ferrotune.core.network.generated.SmartPlaylistsResponse
import com.ferrotune.core.testing.FakeApiProvider
import com.ferrotune.core.testing.FakeFerrotuneApi
import com.ferrotune.core.testing.FakePlaybackStarter
import com.ferrotune.core.testing.testServerPreferences
import com.ferrotune.feature.playlists.data.PlaylistRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

private class FakeBrowseApi(
    var folders: List<PlaylistFolderResponse> = emptyList(),
    var playlists: List<PlaylistInFolder> = emptyList(),
) : FakeFerrotuneApi() {
    override suspend fun playlistFolders() = PlaylistFoldersResponse(folders, playlists)

    override suspend fun recentlyPlayedPlaylists() = RecentPlaylistsResponse(emptyList())

    override suspend fun smartPlaylists() = SmartPlaylistsResponse(emptyList())

    /** folderId, filter, sort, sortDir of every browse request. */
    val browseCalls = mutableListOf<List<String?>>()

    /** The server's listing; by default the folder level's folders and playlists as stored. */
    var browse: (folderId: String?) -> PlaylistBrowseResponse = { folderId ->
        PlaylistBrowseResponse(
            folders = folders.filter { it.parentId == folderId },
            items = playlists.filter { it.folderId == folderId }
                .map { PlaylistBrowseItem(playlist = it, smartPlaylist = null) },
        )
    }

    override suspend fun browsePlaylists(
        folderId: String?,
        filter: String?,
        sort: String?,
        sortDir: String?,
    ): PlaylistBrowseResponse {
        browseCalls += listOf(folderId, filter, sort, sortDir)
        return browse(folderId)
    }

    val savedPreferences = mutableMapOf<String, JsonElement>()

    override suspend fun preferences() = PreferencesResponse(accentColor = "rust", preferences = savedPreferences.toMap())

    override suspend fun setPreference(key: String, request: SetPreferenceRequest): GetPreferenceResponse {
        savedPreferences[key] = request.value
        return GetPreferenceResponse(key, request.value)
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
class PlaylistsViewModelTest {

    private val dispatcher = UnconfinedTestDispatcher()

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun folder(
        id: String,
        name: String = "Folder $id",
        parentId: String? = null,
    ) = PlaylistFolderResponse(
        id = id,
        name = name,
        parentId = parentId,
        position = 0,
        createdAt = "2026-01-01T00:00:00.000Z",
        hasCoverArt = false,
    )

    private fun playlist(id: String, name: String, folderId: String? = null, songCount: Long = 0) = PlaylistInFolder(
        id = id,
        name = name,
        folderId = folderId,
        owner = "tester",
        public = false,
        position = 0,
        songCount = songCount,
        duration = 0,
        sharedWithMe = false,
        canEdit = true,
        created = "2026-01-01T00:00:00.000Z",
        changed = "2026-01-01T00:00:00.000Z",
    )

    private fun viewModel(
        api: FakeBrowseApi = FakeBrowseApi(),
        starter: FakePlaybackStarter = FakePlaybackStarter(),
    ) = PlaylistsViewModel(
        repository = PlaylistRepository(FakeApiProvider(api)),
        sessionStarter = starter,
        messages = UserMessages(),
        viewModePreferences = ViewModePreferencesRepository(testServerPreferences(api)),
        viewSortPreferences = ViewSortPreferencesRepository(testServerPreferences(api)),
    )

    @Test
    fun `list mode restores and saves the playlists view preference`() {
        val api = FakeBrowseApi().apply { savedPreferences["playlists-view-native"] = JsonPrimitive("list") }
        val viewModel = viewModel(api)
        assertTrue(viewModel.asList.value)

        viewModel.setListMode(false)

        assertFalse(viewModel.asList.value)
        assertEquals(JsonPrimitive("grid"), api.savedPreferences["playlists-view-native"])
    }

    @Test
    fun `load builds the tree and starts at the root`() {
        val viewModel = viewModel(
            FakeBrowseApi(
                folders = listOf(folder("a"), folder("b", parentId = "a")),
                playlists = listOf(playlist("p1", "Root")),
            ),
        )

        val state = viewModel.uiState.value
        assertNull(state.currentFolderId)
        assertEquals(listOf("Root"), state.tree.rootPlaylists.map { it.name })
        assertEquals(listOf("a"), state.tree.folders.map { it.folder.id })
    }

    @Test
    fun `openFolder drills in and navigateUp returns to the parent`() {
        val viewModel = viewModel(
            FakeBrowseApi(folders = listOf(folder("a"), folder("b", parentId = "a"))),
        )

        viewModel.openFolder("a")
        assertEquals("a", viewModel.uiState.value.currentFolderId)

        viewModel.openFolder("b")
        assertEquals("b", viewModel.uiState.value.currentFolderId)

        viewModel.navigateUp()
        assertEquals("a", viewModel.uiState.value.currentFolderId)

        viewModel.navigateUp()
        assertNull(viewModel.uiState.value.currentFolderId)
    }

    @Test
    fun `navigateUp is a no-op at the root`() {
        val viewModel = viewModel()

        viewModel.navigateUp()

        assertNull(viewModel.uiState.value.currentFolderId)
    }

    @Test
    fun `reload keeps the open folder while it still exists`() {
        val api = FakeBrowseApi(folders = listOf(folder("a")))
        val viewModel = viewModel(api)
        viewModel.openFolder("a")

        viewModel.load()

        assertEquals("a", viewModel.uiState.value.currentFolderId)
    }

    @Test
    fun `reload resets the open folder when it disappears`() {
        val api = FakeBrowseApi(folders = listOf(folder("a")))
        val viewModel = viewModel(api)
        viewModel.openFolder("a")

        api.folders = emptyList()
        viewModel.load()

        assertNull(viewModel.uiState.value.currentFolderId)
    }

    @Test
    fun `browser shows the server's listing for the open folder, folders first`() {
        val api = FakeBrowseApi(
            folders = listOf(folder("f", name = "Zeta folder"), folder("sub", parentId = "f")),
            playlists = listOf(playlist("2", "beta"), playlist("1", "Alpha"), playlist("3", "inner", folderId = "f")),
        )
        val viewModel = viewModel(api)

        // The server's order, not a local one.
        assertEquals(
            listOf("folder-f", "playlist-2", "playlist-1"),
            viewModel.uiState.value.browserItems().map { it.key },
        )
        assertEquals(listOf(null, null, "name", "asc"), api.browseCalls.last())

        viewModel.openFolder("f")
        assertEquals(
            listOf("folder-sub", "playlist-3"),
            viewModel.uiState.value.browserItems().map { it.key },
        )
        assertEquals(listOf("f", null, "name", "asc"), api.browseCalls.last())
    }

    @Test
    fun `filter and sort go to the server`() {
        val api = FakeBrowseApi(playlists = listOf(playlist("1", "Alpha")))
        val viewModel = viewModel(api)

        viewModel.setFilter(" alp ")
        dispatcher.scheduler.advanceUntilIdle()
        assertEquals(listOf(null, "alp", "name", "asc"), api.browseCalls.last())

        // Counts and dates start biggest/newest first; picking again flips.
        viewModel.selectSort(PlaylistsSortField.SONG_COUNT)
        assertEquals(listOf(null, "alp", "songCount", "desc"), api.browseCalls.last())
        viewModel.toggleSortDirection()
        assertEquals(listOf(null, "alp", "songCount", "asc"), api.browseCalls.last())
    }

    @Test
    fun `sort is remembered`() {
        val api = FakeBrowseApi().apply {
            savedPreferences["playlists-sort-native"] = JsonPrimitive("""{"field":"dateAdded","direction":"desc"}""")
        }
        val viewModel = viewModel(api)

        assertEquals(PlaylistsSortField.DATE_ADDED, viewModel.uiState.value.sort)
        assertFalse(viewModel.uiState.value.ascending)
        assertEquals(listOf(null, null, "dateAdded", "desc"), api.browseCalls.single())

        viewModel.selectSort(PlaylistsSortField.NAME)

        assertEquals(
            JsonPrimitive("""{"field":"name","direction":"asc"}"""),
            api.savedPreferences["playlists-sort-native"],
        )
    }

    @Test
    fun `play all queues every playlist in the open folder as sources`() {
        val starter = FakePlaybackStarter()
        val viewModel = viewModel(
            FakeBrowseApi(
                folders = listOf(folder("f", name = "Mixes")),
                playlists = listOf(playlist("1", "One", folderId = "f"), playlist("2", "Two", folderId = "f")),
            ),
            starter,
        )
        viewModel.openFolder("f")

        viewModel.playAll(shuffle = true)

        val spec = starter.specs.single()
        assertEquals("Mixes", spec.sourceName)
        assertEquals(true, spec.shuffle)
        assertEquals(listOf("1", "2"), spec.sources.map { it.sourceId })
    }
}
