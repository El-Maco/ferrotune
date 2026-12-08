package com.ferrotune.core.actions

import com.ferrotune.core.network.generated.AlbumSortField
import com.ferrotune.core.network.generated.ArtistSortField
import com.ferrotune.core.network.generated.GenreSortField
import com.ferrotune.core.network.generated.PlaylistsSortField
import com.ferrotune.core.network.generated.SongSortField
import com.ferrotune.core.network.sortFieldKeys
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SortOptionsTest {

    private val songKeys = sortFieldKeys<SongSortField>()

    @Test
    fun `song menus only offer fields the server sorts by`() {
        listOf(
            SortOptions.librarySongs,
            SortOptions.songs,
            SortOptions.albumSongs,
            SortOptions.artistSongs,
            SortOptions.playlistSongs,
            SortOptions.smartPlaylistSongs,
        ).forEach { options ->
            assertTrue(songKeys.containsAll(options.map { it.key }))
            assertEquals(options.size, options.map { it.key }.toSet().size)
        }
    }

    @Test
    fun `each list offers its own order first and the common fields after`() {
        assertEquals("recommended", SortOptions.librarySongs.first().key)
        assertEquals("trackNumber", SortOptions.albumSongs.first().key)
        assertEquals("Album order", SortOptions.artistSongs.first().label)
        assertEquals("Playlist order", SortOptions.playlistSongs.first().label)
        assertEquals("Playlist order", SortOptions.smartPlaylistSongs.first().label)
        assertFalse(SortOptions.songs.any { it.key in setOf("custom", "recommended", "trackNumber") })
        assertTrue(SortOptions.playlistSongs.any { it.key == "addedToPlaylist" })
        assertFalse(SortOptions.smartPlaylistSongs.any { it.key == "addedToPlaylist" })
    }

    @Test
    fun `collection menus offer every field their server sort supports`() {
        assertEquals(sortFieldKeys<AlbumSortField>(), SortOptions.albums.map { it.key }.toSet())
        assertEquals(sortFieldKeys<ArtistSortField>(), SortOptions.artists.map { it.key }.toSet())
        assertEquals(sortFieldKeys<GenreSortField>(), SortOptions.genres.map { it.key }.toSet())
        assertEquals(sortFieldKeys<PlaylistsSortField>(), SortOptions.playlists.map { it.key }.toSet())
        assertFalse(SortOptions.homeAlbums.any { it.key == "starred" || it.key == "lastPlayed" })
    }

    @Test
    fun `fixed orders show no direction`() {
        assertFalse(SortOptions.albumSongs.first().hasDirection)
        assertFalse(SortOptions.librarySongs.first().hasDirection)
        assertTrue(SortOptions.songs.all { it.hasDirection })
    }
}
