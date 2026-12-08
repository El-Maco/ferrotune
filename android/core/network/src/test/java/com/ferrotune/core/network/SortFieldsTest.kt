package com.ferrotune.core.network

import com.ferrotune.core.network.generated.GenreSortField
import com.ferrotune.core.network.generated.SongSortField
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SortFieldsTest {

    @Test
    fun `wire names come from the generated enums`() {
        assertEquals("recentListeningTime", SongSortField.RECENT_LISTENING_TIME.apiValue)
        assertEquals(GenreSortField.ALBUM_COUNT, sortFieldOf<GenreSortField>("albumCount"))
        assertNull(sortFieldOf<GenreSortField>("playCount"))
        assertEquals(setOf("name", "songCount", "albumCount"), sortFieldKeys<GenreSortField>())
    }

    @Test
    fun `counts, dates and ratings start descending`() {
        listOf("playCount", "dateAdded", "lastPlayed", "starred", "rating", "songCount", "albumCount", "likes")
            .forEach { assertEquals(it, SORT_DESC, defaultSortDirection(it)) }
        listOf("name", "artist", "year", "duration", "format")
            .forEach { assertEquals(it, SORT_ASC, defaultSortDirection(it)) }
    }

    @Test
    fun `select starts new fields in their default direction and flips the active one`() {
        val byName = ViewSortConfig("name", SORT_ASC)

        assertEquals(ViewSortConfig("playCount", SORT_DESC), byName.select("playCount"))
        assertEquals(ViewSortConfig("name", SORT_DESC), byName.select("name"))
        assertEquals(ViewSortConfig("playCount", SORT_ASC), ViewSortConfig("playCount", SORT_DESC).select("playCount"))
    }

    @Test
    fun `fixed orders have no direction`() {
        listOf("custom", "recommended", "trackNumber").forEach { field ->
            assertFalse(sortHasDirection(field))
            assertEquals(ViewSortConfig(field, SORT_ASC), ViewSortConfig(field, SORT_ASC).select(field))
        }
        assertTrue(sortHasDirection("name"))
    }
}
