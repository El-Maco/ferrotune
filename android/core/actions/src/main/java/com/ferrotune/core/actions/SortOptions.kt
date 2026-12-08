package com.ferrotune.core.actions

import com.ferrotune.core.designsystem.components.SortOption
import com.ferrotune.core.network.apiValue
import com.ferrotune.core.network.generated.AlbumSortField
import com.ferrotune.core.network.generated.ArtistSortField
import com.ferrotune.core.network.generated.GenreSortField
import com.ferrotune.core.network.generated.PlaylistsSortField
import com.ferrotune.core.network.generated.SongSortField
import com.ferrotune.core.network.sortHasDirection

/**
 * Sort menus for every list, matching the web client's `lib/sorting.ts`.
 * Fields are the server's generated sort enums, so a menu can't offer a field
 * the server would ignore, and the `when` label tables are exhaustive, so a new
 * server field doesn't compile until it has a label.
 */
object SortOptions {
    /** Library songs and favorite songs. */
    val librarySongs: List<SortOption> = songOptions(listOf(SongSortField.RECOMMENDED) + COMMON_SONG_FIELDS)

    /** History and genre detail: no order of their own. */
    val songs: List<SortOption> = songOptions(COMMON_SONG_FIELDS)

    val albumSongs: List<SortOption> = songOptions(listOf(SongSortField.TRACK_NUMBER) + COMMON_SONG_FIELDS)

    /** "custom" on an artist groups songs by album. */
    val artistSongs: List<SortOption> =
        songOptions(listOf(SongSortField.CUSTOM) + COMMON_SONG_FIELDS, customLabel = "Album order")

    val playlistSongs: List<SortOption> = songOptions(
        listOf(SongSortField.CUSTOM) + COMMON_SONG_FIELDS.flatMap { field ->
            if (field == SongSortField.DATE_ADDED) listOf(field, SongSortField.ADDED_TO_PLAYLIST) else listOf(field)
        },
    )

    /** "custom" on a smart playlist is the order its rules define. */
    val smartPlaylistSongs: List<SortOption> = songOptions(listOf(SongSortField.CUSTOM) + COMMON_SONG_FIELDS)

    val albums: List<SortOption> = AlbumSortField.entries.map { field ->
        option(field.apiValue, albumLabel(field))
    }

    /**
     * Home album sections sort in memory without per-user data, so they can't
     * order by favorited or last played.
     */
    val homeAlbums: List<SortOption> = albums.filter {
        it.key != AlbumSortField.STARRED.apiValue && it.key != AlbumSortField.LAST_PLAYED.apiValue
    }

    val artists: List<SortOption> = ArtistSortField.entries.map { field ->
        option(field.apiValue, artistLabel(field))
    }

    val genres: List<SortOption> = GenreSortField.entries.map { field ->
        option(field.apiValue, genreLabel(field))
    }

    val playlists: List<SortOption> = PlaylistsSortField.entries.map { field ->
        option(field.apiValue, playlistsLabel(field))
    }

    /** Song fields every song list can sort by, in menu order. */
    private val COMMON_SONG_FIELDS: List<SongSortField>
        get() = listOf(
            SongSortField.NAME,
            SongSortField.ARTIST,
            SongSortField.ALBUM,
            SongSortField.YEAR,
            SongSortField.GENRE,
            SongSortField.DATE_ADDED,
            SongSortField.PLAY_COUNT,
            SongSortField.PLAY_STARTS,
            SongSortField.LISTENING_TIME,
            SongSortField.RECENT_PLAYS,
            SongSortField.RECENT_LISTENING_TIME,
            SongSortField.LIKES,
            SongSortField.LAST_PLAYED,
            SongSortField.DURATION,
            SongSortField.BIT_RATE,
            SongSortField.FORMAT,
            SongSortField.STARRED,
            SongSortField.RATING,
        )

    private fun songOptions(fields: List<SongSortField>, customLabel: String? = null): List<SortOption> =
        fields.map { field ->
            val label = if (field == SongSortField.CUSTOM && customLabel != null) customLabel else songLabel(field)
            option(field.apiValue, label)
        }

    private fun option(key: String, label: String) = SortOption(key, label, hasDirection = sortHasDirection(key))

    fun songLabel(field: SongSortField): String = when (field) {
        SongSortField.RECOMMENDED -> "Recommended"
        SongSortField.CUSTOM -> "Playlist order"
        SongSortField.TRACK_NUMBER -> "Track number"
        SongSortField.NAME -> "Title"
        SongSortField.ARTIST -> "Artist"
        SongSortField.ALBUM -> "Album"
        SongSortField.YEAR -> "Year"
        SongSortField.GENRE -> "Genre"
        SongSortField.DATE_ADDED -> "Date added"
        SongSortField.ADDED_TO_PLAYLIST -> "Added to playlist"
        SongSortField.PLAY_COUNT -> "Play count"
        SongSortField.PLAY_STARTS -> "Play starts"
        SongSortField.LISTENING_TIME -> "Listening time"
        SongSortField.RECENT_PLAYS -> "Recent plays (30 days)"
        SongSortField.RECENT_LISTENING_TIME -> "Recent listening time (30 days)"
        SongSortField.LIKES -> "Likes"
        SongSortField.LAST_PLAYED -> "Last played"
        SongSortField.DURATION -> "Duration"
        SongSortField.BIT_RATE -> "Bit rate"
        SongSortField.FORMAT -> "Format"
        SongSortField.STARRED -> "Favorited"
        SongSortField.RATING -> "Rating"
    }

    private fun albumLabel(field: AlbumSortField): String = when (field) {
        AlbumSortField.RECOMMENDED -> "Recommended"
        AlbumSortField.NAME -> "Name"
        AlbumSortField.ARTIST -> "Artist"
        AlbumSortField.YEAR -> "Year"
        AlbumSortField.GENRE -> "Genre"
        AlbumSortField.DATE_ADDED -> "Date added"
        AlbumSortField.SONG_COUNT -> "Song count"
        AlbumSortField.DURATION -> "Duration"
        AlbumSortField.LAST_PLAYED -> "Last played"
        AlbumSortField.STARRED -> "Favorited"
    }

    private fun artistLabel(field: ArtistSortField): String = when (field) {
        ArtistSortField.RECOMMENDED -> "Recommended"
        ArtistSortField.NAME -> "Name"
        ArtistSortField.ALBUM_COUNT -> "Album count"
        ArtistSortField.SONG_COUNT -> "Song count"
        ArtistSortField.LAST_PLAYED -> "Last played"
        ArtistSortField.STARRED -> "Favorited"
    }

    private fun genreLabel(field: GenreSortField): String = when (field) {
        GenreSortField.NAME -> "Name"
        GenreSortField.SONG_COUNT -> "Song count"
        GenreSortField.ALBUM_COUNT -> "Album count"
    }

    private fun playlistsLabel(field: PlaylistsSortField): String = when (field) {
        PlaylistsSortField.NAME -> "Name"
        PlaylistsSortField.SONG_COUNT -> "Song count"
        PlaylistsSortField.DURATION -> "Duration"
        PlaylistsSortField.DATE_ADDED -> "Date created"
    }
}
