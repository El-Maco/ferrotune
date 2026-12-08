package com.ferrotune.feature.library.data

import com.ferrotune.core.network.ViewSortConfig
import com.ferrotune.core.network.KeyedViewSortKey
import com.ferrotune.core.network.ViewSortKey
import com.ferrotune.core.network.ViewSortPreferencesRepository
import com.ferrotune.core.testing.FakePreferencesApi
import com.ferrotune.core.testing.testServerPreferences
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Test

class ViewSortPreferencesRepositoryTest {

    private val historyDefault = ViewSortConfig("lastPlayed", "desc")

    @Test
    fun `defaults are returned when no preference is stored`() = runTest {
        val repository = ViewSortPreferencesRepository(testServerPreferences(FakePreferencesApi()))

        repository.ensureLoaded()

        assertEquals(historyDefault, repository.config(ViewSortKey.HISTORY, historyDefault))
    }

    @Test
    fun `load parses stored per-view sorts`() = runTest {
        val api = FakePreferencesApi().apply {
            preferenceValues[ViewSortKey.ALBUM_DETAIL.preferenceKey] = JsonPrimitive(
                """{"field":"year","direction":"desc"}""",
            )
            preferenceValues[ViewSortKey.HISTORY.preferenceKey] = JsonPrimitive(
                """{"field":"playCount","direction":"asc"}""",
            )
        }
        val repository = ViewSortPreferencesRepository(testServerPreferences(api))

        repository.ensureLoaded()

        assertEquals(
            ViewSortConfig("year", "desc"),
            repository.config(ViewSortKey.ALBUM_DETAIL, ViewSortConfig("custom", "asc")),
        )
        assertEquals(
            ViewSortConfig("playCount", "asc"),
            repository.config(ViewSortKey.HISTORY, historyDefault),
        )
    }

    @Test
    fun `malformed and unknown-shaped preferences fall back to defaults`() = runTest {
        val api = FakePreferencesApi().apply {
            preferenceValues[ViewSortKey.ALBUM_DETAIL.preferenceKey] = JsonPrimitive("not json")
            preferenceValues[ViewSortKey.HISTORY.preferenceKey] = JsonPrimitive("""{"field":"name"}""")
        }
        val repository = ViewSortPreferencesRepository(testServerPreferences(api))

        repository.ensureLoaded()

        assertEquals(
            ViewSortConfig("custom", "asc"),
            repository.config(ViewSortKey.ALBUM_DETAIL, ViewSortConfig("custom", "asc")),
        )
        assertEquals(historyDefault, repository.config(ViewSortKey.HISTORY, historyDefault))
    }

    @Test
    fun `setSort persists the native key and updates local state`() = runTest {
        val api = FakePreferencesApi()
        val repository = ViewSortPreferencesRepository(testServerPreferences(api))

        repository.setSort(ViewSortKey.PLAYLISTS, "dateAdded", "desc")

        assertEquals(listOf(ViewSortKey.PLAYLISTS.preferenceKey), api.writtenKeys)
        val stored = api.preferenceValues[ViewSortKey.PLAYLISTS.preferenceKey] as JsonPrimitive
        assertEquals("""{"field":"dateAdded","direction":"desc"}""", stored.content)
        assertEquals(
            ViewSortConfig("dateAdded", "desc"),
            repository.config(ViewSortKey.PLAYLISTS, ViewSortConfig("name", "asc")),
        )
    }

    @Test
    fun `keyed sorts keep one entry per item and drop items back on their default`() = runTest {
        val api = FakePreferencesApi()
        val repository = ViewSortPreferencesRepository(testServerPreferences(api))
        val default = ViewSortConfig("custom", "asc")

        repository.setSort(KeyedViewSortKey.PLAYLIST, "a", ViewSortConfig("name", "desc"), default)
        repository.setSort(KeyedViewSortKey.PLAYLIST, "b", ViewSortConfig("playCount", "desc"), default)

        assertEquals(ViewSortConfig("name", "desc"), repository.config(KeyedViewSortKey.PLAYLIST, "a", default))
        assertEquals(default, repository.config(KeyedViewSortKey.PLAYLIST, "c", default))
        assertEquals(default, repository.config(KeyedViewSortKey.SMART_PLAYLIST, "a", default))

        repository.setSort(KeyedViewSortKey.PLAYLIST, "a", default, default)

        val stored = api.preferenceValues[KeyedViewSortKey.PLAYLIST.preferenceKey] as JsonPrimitive
        assertEquals("""{"b":{"field":"playCount","direction":"desc"}}""", stored.content)
    }

    @Test
    fun `never reads or writes web-owned sort keys`() = runTest {
        val api = FakePreferencesApi().apply {
            preferenceValues["library-sort"] = JsonPrimitive(
                """{"field":"playCount","direction":"desc"}""",
            )
            preferenceValues["playlist-sort"] = JsonPrimitive(
                """{"field":"name","direction":"desc"}""",
            )
        }
        val repository = ViewSortPreferencesRepository(testServerPreferences(api))

        repository.ensureLoaded()

        assertEquals(historyDefault, repository.config(ViewSortKey.HISTORY, historyDefault))
        assertEquals(
            ViewSortConfig("custom", "asc"),
            repository.config(KeyedViewSortKey.PLAYLIST, "any", ViewSortConfig("custom", "asc")),
        )

        repository.setSort(ViewSortKey.HISTORY, "name", "asc")

        assertEquals(listOf(ViewSortKey.HISTORY.preferenceKey), api.writtenKeys)
    }
}
