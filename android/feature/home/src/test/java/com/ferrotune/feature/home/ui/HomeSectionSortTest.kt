package com.ferrotune.feature.home.ui

import com.ferrotune.core.network.ViewSortConfig
import com.ferrotune.feature.home.data.HomeSectionConfig
import com.ferrotune.feature.home.data.HomeSectionKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeSectionSortTest {

    private fun sort(kind: HomeSectionKind) = homeSectionSort(HomeSectionConfig(id = kind.name, kind = kind))

    @Test
    fun `sections open in the web's default order`() {
        assertEquals(ViewSortConfig("lastPlayed", "desc"), sort(HomeSectionKind.CONTINUE_LISTENING)?.default)
        assertEquals(ViewSortConfig("playCount", "desc"), sort(HomeSectionKind.MOST_PLAYED_RECENTLY)?.default)
        assertEquals(ViewSortConfig("likes", "desc"), sort(HomeSectionKind.MOST_LIKED)?.default)
        assertEquals(ViewSortConfig("dateAdded", "desc"), sort(HomeSectionKind.RECENTLY_ADDED)?.default)
        assertEquals("recommended", sort(HomeSectionKind.DISCOVER)?.default?.field)
    }

    @Test
    fun `sections the server doesn't sort have no menu`() {
        assertNull(sort(HomeSectionKind.SIMILAR_TRACKS))
        assertNull(sort(HomeSectionKind.TOP_ALBUMS))
        assertNull(sort(HomeSectionKind.RECENT_ALBUMS))
        assertNull(sort(HomeSectionKind.PLAYLIST_SONGS))
    }

    @Test
    fun `forgotten favorites offer the server's subset and a shuffle`() {
        val options = sort(HomeSectionKind.FORGOTTEN_FAVORITES)!!.options
        assertEquals("Shuffled", options.first().label)
        assertFalse(options.any { it.key == "rating" || it.key == "likes" })
        assertTrue(options.any { it.key == "playCount" })
    }

    @Test
    fun `album sections can't sort by per-user data`() {
        val keys = sort(HomeSectionKind.RECENTLY_ADDED)!!.options.map { it.key }
        assertFalse("starred" in keys || "lastPlayed" in keys || "recommended" in keys)
        assertTrue("recommended" in sort(HomeSectionKind.DISCOVER)!!.options.map { it.key })
    }
}
