//! Shared sorting utilities for songs, albums, and artists.
//!
//! This module provides server-side sorting to match client expectations.
//! All sorting should be done server-side to ensure queue materialization
//! uses the same order as the displayed list.

use crate::api::common::sort_fields::{AlbumSortField, SortField};

use crate::db::models::{Album, Song};
use serde::Deserialize;

fn compare_option_nulls_last<T: Ord>(
    a: &Option<T>,
    b: &Option<T>,
    descending: bool,
) -> std::cmp::Ordering {
    match (a, b) {
        (None, None) => std::cmp::Ordering::Equal,
        (None, Some(_)) => std::cmp::Ordering::Greater,
        (Some(_), None) => std::cmp::Ordering::Less,
        (Some(a_value), Some(b_value)) => {
            if descending {
                b_value.cmp(a_value)
            } else {
                a_value.cmp(b_value)
            }
        }
    }
}

/// Sort configuration passed from client
#[derive(Debug, Clone, Deserialize, Default)]
#[serde(rename_all = "camelCase")]
#[allow(dead_code)]
pub struct SortParams {
    /// Sort field: name, artist, album, year, dateAdded, playCount, duration, custom
    #[serde(default)]
    pub sort: Option<String>,
    /// Sort direction: asc or desc
    #[serde(default)]
    pub sort_dir: Option<String>,
}

/// Filter configuration passed from client
#[derive(Debug, Clone, Deserialize, Default)]
#[serde(rename_all = "camelCase")]
#[allow(dead_code)]
pub struct FilterParams {
    /// Text filter to match against title, artist, album
    #[serde(default)]
    pub filter: Option<String>,
}

/// Combined sort and filter params
#[derive(Debug, Clone, Deserialize, Default)]
#[serde(rename_all = "camelCase")]
#[allow(dead_code)]
pub struct SortFilterParams {
    /// Sort field: name, artist, album, year, dateAdded, playCount, duration, custom
    #[serde(default)]
    pub sort: Option<String>,
    /// Sort direction: asc or desc
    #[serde(default)]
    pub sort_dir: Option<String>,
    /// Text filter to match against title, artist, album
    #[serde(default)]
    pub filter: Option<String>,
}

/// Sort songs by the specified field and direction.
/// This matches the client-side sorting logic in sort-songs.ts.
pub fn sort_songs(mut songs: Vec<Song>, sort: Option<&str>, sort_dir: Option<&str>) -> Vec<Song> {
    let field = sort.unwrap_or("custom");
    let direction = sort_dir.unwrap_or("asc");
    let descending = direction == "desc";

    // "custom" means preserve original order (no sorting)
    if field == "custom" {
        if direction == "desc" {
            songs.reverse();
        }
        return songs;
    }

    // For "recommended" sort, compute a relevance score for each song
    if field == "recommended" {
        use std::time::{SystemTime, UNIX_EPOCH};
        let now_secs = SystemTime::now()
            .duration_since(UNIX_EPOCH)
            .unwrap_or_default()
            .as_secs() as f64;
        let hour_seed = (now_secs / 3600.0) as i64;

        let mut scored: Vec<(f64, usize)> = songs
            .iter()
            .enumerate()
            .map(|(i, song)| {
                // Recency score (0-40): recently played songs score higher
                let recency = song
                    .last_played
                    .map(|lp| {
                        let diff_days = (now_secs - lp.timestamp() as f64) / 86400.0;
                        ((30.0 - diff_days) / 30.0).clamp(0.0, 1.0) * 40.0
                    })
                    .unwrap_or(0.0);
                // Frequency score (0-25)
                let frequency = (song.play_count.unwrap_or(0) as f64 * 3.0).min(25.0);
                // Freshness score (0-15): recently added songs score higher
                let freshness = {
                    let diff_days = (now_secs - song.created_at.timestamp() as f64) / 86400.0;
                    ((30.0 - diff_days) / 30.0).clamp(0.0, 1.0) * 15.0
                };
                // Pseudo-random component (0-20), seeded by hour
                let random = ((song.id.as_bytes()[0] as i64)
                    .wrapping_mul(hour_seed)
                    .unsigned_abs()
                    % 200) as f64
                    * 0.1;
                (recency + frequency + freshness + random, i)
            })
            .collect();
        scored.sort_by(|a, b| b.0.partial_cmp(&a.0).unwrap_or(std::cmp::Ordering::Equal));
        if direction == "asc" {
            scored.reverse();
        }
        let indices: Vec<usize> = scored.into_iter().map(|(_, i)| i).collect();
        // Reorder songs by computed indices
        let mut indexed: Vec<(usize, Song)> = songs.into_iter().enumerate().collect();
        let mut pos_map: Vec<usize> = vec![0; indexed.len()];
        for (new_pos, &orig_idx) in indices.iter().enumerate() {
            pos_map[orig_idx] = new_pos;
        }
        indexed.sort_by_key(|(orig_idx, _)| pos_map[*orig_idx]);
        return indexed.into_iter().map(|(_, song)| song).collect();
    }

    songs.sort_by(|a, b| {
        let cmp = match field {
            "name" | "title" => a.title.to_lowercase().cmp(&b.title.to_lowercase()),
            "artist" => a
                .artist_name
                .to_lowercase()
                .cmp(&b.artist_name.to_lowercase()),
            "album" => {
                let a_album = a.album_name.as_deref().unwrap_or("");
                let b_album = b.album_name.as_deref().unwrap_or("");
                a_album.to_lowercase().cmp(&b_album.to_lowercase())
            }
            "year" => a.year.unwrap_or(0).cmp(&b.year.unwrap_or(0)),
            "dateAdded" | "created" => a.created_at.cmp(&b.created_at),
            "playCount" => a.play_count.unwrap_or(0).cmp(&b.play_count.unwrap_or(0)),
            "playStarts" => a.play_starts.unwrap_or(0).cmp(&b.play_starts.unwrap_or(0)),
            "listeningTime" => a
                .listening_seconds
                .unwrap_or(0)
                .cmp(&b.listening_seconds.unwrap_or(0)),
            "likes" => a
                .like_count
                .unwrap_or(0)
                .cmp(&b.like_count.unwrap_or(0))
                .then_with(|| a.last_liked.cmp(&b.last_liked)),
            "lastPlayed" => compare_option_nulls_last(&a.last_played, &b.last_played, descending),
            "duration" => a.duration.cmp(&b.duration),
            "size" => a.file_size.cmp(&b.file_size),
            "genre" => {
                let a_genre = a.genre.as_deref().unwrap_or("");
                let b_genre = b.genre.as_deref().unwrap_or("");
                a_genre.to_lowercase().cmp(&b_genre.to_lowercase())
            }
            "bitRate" | "bitrate" => a.bitrate.unwrap_or(0).cmp(&b.bitrate.unwrap_or(0)),
            "format" => a
                .file_format
                .to_lowercase()
                .cmp(&b.file_format.to_lowercase()),
            "starred" => compare_option_nulls_last(&a.starred_at, &b.starred_at, descending),
            "rating" => {
                // Rating uses user_rating which is not on the Song model directly.
                // Songs without ratings sort last.
                std::cmp::Ordering::Equal
            }
            // Track number sort: by disc number first, then track number
            "trackNumber" => {
                let disc_cmp = a.disc_number.cmp(&b.disc_number);
                if disc_cmp != std::cmp::Ordering::Equal {
                    disc_cmp
                } else {
                    a.track_number
                        .unwrap_or(0)
                        .cmp(&b.track_number.unwrap_or(0))
                }
            }
            _ => a.title.to_lowercase().cmp(&b.title.to_lowercase()),
        };
        if descending && !matches!(field, "lastPlayed" | "starred") {
            cmp.reverse()
        } else {
            cmp
        }
    });

    songs
}

/// Filter songs by a text query (matches title, artist, album).
pub fn filter_songs(songs: Vec<Song>, filter: Option<&str>) -> Vec<Song> {
    match filter {
        Some(query) if !query.trim().is_empty() => {
            let query = query.to_lowercase();
            songs
                .into_iter()
                .filter(|song| {
                    song.title.to_lowercase().contains(&query)
                        || song.artist_name.to_lowercase().contains(&query)
                        || song
                            .album_name
                            .as_deref()
                            .unwrap_or("")
                            .to_lowercase()
                            .contains(&query)
                })
                .collect()
        }
        _ => songs,
    }
}

/// Apply both filtering and sorting to songs.
pub fn filter_and_sort_songs(
    songs: Vec<Song>,
    filter: Option<&str>,
    sort: Option<&str>,
    sort_dir: Option<&str>,
) -> Vec<Song> {
    let filtered = filter_songs(songs, filter);
    sort_songs(filtered, sort, sort_dir)
}

/// [`filter_and_sort_songs`] that also sorts by the user's recent statistics
/// (`recentPlays`, `recentListeningTime`), which in-memory songs don't carry:
/// by the value, then title (case-insensitive) in the same direction, then id,
/// like the library and collection pages order them in SQL.
pub async fn filter_and_sort_songs_for_user(
    database: &crate::db::Database,
    user_id: i64,
    songs: Vec<Song>,
    filter: Option<&str>,
    sort: Option<&str>,
    sort_dir: Option<&str>,
) -> crate::error::Result<Vec<Song>> {
    use crate::db::repo::listening::{recent_stats_map, RecentStat};

    let descending = sort_dir == Some("desc");
    if sort == Some("rating") {
        // Ratings aren't on the song model: rated songs by rating, unrated last
        let mut songs = filter_songs(songs, filter);
        let ids: Vec<String> = songs.iter().map(|song| song.id.clone()).collect();
        let ratings = crate::api::common::starring::get_ratings_map(
            database,
            user_id,
            crate::db::models::ItemType::Song,
            &ids,
        )
        .await?;
        songs.sort_by(|a, b| {
            compare_option_nulls_last(&ratings.get(&a.id), &ratings.get(&b.id), descending)
                .then_with(|| a.title.to_lowercase().cmp(&b.title.to_lowercase()))
                .then_with(|| a.id.cmp(&b.id))
        });
        return Ok(songs);
    }
    let Some(stat) = sort.and_then(RecentStat::from_sort_field) else {
        return Ok(filter_and_sort_songs(songs, filter, sort, sort_dir));
    };
    let mut songs = filter_songs(songs, filter);
    let ids: Vec<String> = songs.iter().map(|song| song.id.clone()).collect();
    let values = recent_stats_map(database, user_id, &ids, stat).await?;
    let value = |song: &Song| values.get(&song.id).copied().unwrap_or(0);
    songs.sort_by(|a, b| {
        let ordered = value(a)
            .cmp(&value(b))
            .then_with(|| a.title.to_lowercase().cmp(&b.title.to_lowercase()));
        let ordered = if descending {
            ordered.reverse()
        } else {
            ordered
        };
        ordered.then_with(|| a.id.cmp(&b.id))
    });
    Ok(songs)
}

/// Sort albums by the specified field and direction.
pub fn sort_albums(
    mut albums: Vec<Album>,
    sort: Option<&str>,
    sort_dir: Option<&str>,
) -> Vec<Album> {
    let field = sort.unwrap_or("custom");
    let direction = sort_dir.unwrap_or("asc");
    let descending = direction == "desc";

    if matches!(field, "custom" | "recommended") {
        if descending && field == "custom" {
            albums.reverse();
        }
        return albums;
    }

    // Album lists sorted here have no per-user data, so favorited and last
    // played keep the list's own order (`HOME_ALBUM_SORT_FIELDS` on the web).
    let field = AlbumSortField::parse(Some(field));
    if matches!(
        field,
        Some(AlbumSortField::Starred | AlbumSortField::LastPlayed)
    ) {
        return albums;
    }

    albums.sort_by(|a, b| {
        let by_name = || a.name.to_lowercase().cmp(&b.name.to_lowercase());
        let cmp = match field {
            Some(AlbumSortField::Artist) => a
                .artist_name
                .to_lowercase()
                .cmp(&b.artist_name.to_lowercase())
                .then_with(by_name),
            Some(AlbumSortField::Year) => a.year.unwrap_or(0).cmp(&b.year.unwrap_or(0)),
            Some(AlbumSortField::DateAdded) => a.created_at.cmp(&b.created_at),
            Some(AlbumSortField::SongCount) => a.song_count.cmp(&b.song_count),
            Some(AlbumSortField::Duration) => a.duration.cmp(&b.duration),
            Some(AlbumSortField::Genre) => a
                .genre
                .as_deref()
                .unwrap_or("")
                .to_lowercase()
                .cmp(&b.genre.as_deref().unwrap_or("").to_lowercase()),
            _ => by_name(),
        };

        if descending {
            cmp.reverse()
        } else {
            cmp
        }
    });

    albums
}

/// Filter albums by a text query (matches album, artist, or genre).
pub fn filter_albums(albums: Vec<Album>, filter: Option<&str>) -> Vec<Album> {
    match filter {
        Some(query) if !query.trim().is_empty() => {
            let query = query.to_lowercase();
            albums
                .into_iter()
                .filter(|album| {
                    album.name.to_lowercase().contains(&query)
                        || album.artist_name.to_lowercase().contains(&query)
                        || album
                            .genre
                            .as_deref()
                            .unwrap_or("")
                            .to_lowercase()
                            .contains(&query)
                })
                .collect()
        }
        _ => albums,
    }
}

/// Apply both filtering and sorting to albums.
pub fn filter_and_sort_albums(
    albums: Vec<Album>,
    filter: Option<&str>,
    sort: Option<&str>,
    sort_dir: Option<&str>,
) -> Vec<Album> {
    let filtered = filter_albums(albums, filter);
    sort_albums(filtered, sort, sort_dir)
}

/// Sort songs using SortFilterParams struct
#[allow(dead_code)]
pub fn apply_sort_filter(songs: Vec<Song>, params: &SortFilterParams) -> Vec<Song> {
    filter_and_sort_songs(
        songs,
        params.filter.as_deref(),
        params.sort.as_deref(),
        params.sort_dir.as_deref(),
    )
}

/// Convert JSON sort object to sort params (for queue materialization)
pub fn parse_sort_from_json(sort: Option<&serde_json::Value>) -> (Option<String>, Option<String>) {
    match sort {
        Some(s) => {
            let obj = s.as_object();
            let field = obj
                .and_then(|o| o.get("field"))
                .and_then(|v| v.as_str())
                .map(|s| s.to_string());
            let direction = obj
                .and_then(|o| o.get("direction"))
                .and_then(|v| v.as_str())
                .map(|s| s.to_string());
            (field, direction)
        }
        None => (None, None),
    }
}

/// Sort songs using JSON sort configuration (for queue materialization)
#[allow(dead_code)]
pub fn sort_songs_from_json(songs: Vec<Song>, sort: Option<&serde_json::Value>) -> Vec<Song> {
    let (field, direction) = parse_sort_from_json(sort);
    sort_songs(songs, field.as_deref(), direction.as_deref())
}

#[cfg(test)]
mod tests {
    use super::*;
    use chrono::Utc;

    fn make_song(id: &str, title: &str, artist: &str, album: &str, year: Option<i32>) -> Song {
        Song {
            id: id.to_string(),
            title: title.to_string(),
            album_id: Some("album1".to_string()),
            album_name: Some(album.to_string()),
            artist_id: "artist1".to_string(),
            artist_name: artist.to_string(),
            track_number: Some(1),
            disc_number: 1,
            year,
            genre: None,
            duration: 180,
            bitrate: Some(320),
            file_path: "/music/test.mp3".to_string(),
            file_size: 5000000,
            file_format: "mp3".to_string(),
            created_at: Utc::now(),
            updated_at: Utc::now(),
            cover_art_hash: None,
            cover_art_width: None,
            cover_art_height: None,
            original_replaygain_track_gain: None,
            original_replaygain_track_peak: None,
            computed_replaygain_track_gain: None,
            computed_replaygain_track_peak: None,
            play_count: Some(0),
            last_played: None,
            starred_at: None,
            play_starts: None,
            listening_seconds: None,
            like_count: None,
            last_liked: None,
        }
    }

    #[test]
    fn test_sort_by_name() {
        let songs = vec![
            make_song("1", "Zebra", "Artist", "Album", None),
            make_song("2", "Apple", "Artist", "Album", None),
            make_song("3", "Mango", "Artist", "Album", None),
        ];

        let sorted = sort_songs(songs, Some("name"), Some("asc"));
        assert_eq!(sorted[0].title, "Apple");
        assert_eq!(sorted[1].title, "Mango");
        assert_eq!(sorted[2].title, "Zebra");
    }

    #[test]
    fn test_sort_by_year_desc() {
        let songs = vec![
            make_song("1", "Song1", "Artist", "Album", Some(2020)),
            make_song("2", "Song2", "Artist", "Album", Some(2023)),
            make_song("3", "Song3", "Artist", "Album", Some(2021)),
        ];

        let sorted = sort_songs(songs, Some("year"), Some("desc"));
        assert_eq!(sorted[0].year, Some(2023));
        assert_eq!(sorted[1].year, Some(2021));
        assert_eq!(sorted[2].year, Some(2020));
    }

    #[test]
    fn test_sort_by_last_played_desc_keeps_never_played_last() {
        let now = Utc::now();
        let mut older = make_song("1", "Older", "Artist", "Album", None);
        older.last_played = Some(now - chrono::Duration::days(2));
        let never_played = make_song("2", "Never", "Artist", "Album", None);
        let mut newer = make_song("3", "Newer", "Artist", "Album", None);
        newer.last_played = Some(now);

        let sorted = sort_songs(
            vec![older, never_played, newer],
            Some("lastPlayed"),
            Some("desc"),
        );

        assert_eq!(sorted[0].title, "Newer");
        assert_eq!(sorted[1].title, "Older");
        assert_eq!(sorted[2].title, "Never");
    }

    #[test]
    fn test_sort_by_last_played_asc_keeps_never_played_last() {
        let now = Utc::now();
        let mut older = make_song("1", "Older", "Artist", "Album", None);
        older.last_played = Some(now - chrono::Duration::days(2));
        let never_played = make_song("2", "Never", "Artist", "Album", None);
        let mut newer = make_song("3", "Newer", "Artist", "Album", None);
        newer.last_played = Some(now);

        let sorted = sort_songs(
            vec![newer, never_played, older],
            Some("lastPlayed"),
            Some("asc"),
        );

        assert_eq!(sorted[0].title, "Older");
        assert_eq!(sorted[1].title, "Newer");
        assert_eq!(sorted[2].title, "Never");
    }

    #[test]
    fn test_sort_by_starred_desc_keeps_unstarred_last() {
        let now = Utc::now();
        let mut older = make_song("1", "Older", "Artist", "Album", None);
        older.starred_at = Some(now - chrono::Duration::days(2));
        let unstarred = make_song("2", "Unstarred", "Artist", "Album", None);
        let mut newer = make_song("3", "Newer", "Artist", "Album", None);
        newer.starred_at = Some(now);

        let sorted = sort_songs(vec![older, unstarred, newer], Some("starred"), Some("desc"));

        assert_eq!(sorted[0].title, "Newer");
        assert_eq!(sorted[1].title, "Older");
        assert_eq!(sorted[2].title, "Unstarred");
    }

    #[test]
    fn test_sort_by_starred_asc_keeps_unstarred_last() {
        let now = Utc::now();
        let mut older = make_song("1", "Older", "Artist", "Album", None);
        older.starred_at = Some(now - chrono::Duration::days(2));
        let unstarred = make_song("2", "Unstarred", "Artist", "Album", None);
        let mut newer = make_song("3", "Newer", "Artist", "Album", None);
        newer.starred_at = Some(now);

        let sorted = sort_songs(vec![newer, unstarred, older], Some("starred"), Some("asc"));

        assert_eq!(sorted[0].title, "Older");
        assert_eq!(sorted[1].title, "Newer");
        assert_eq!(sorted[2].title, "Unstarred");
    }

    #[test]
    fn test_filter_songs() {
        let songs = vec![
            make_song("1", "Hello World", "Artist1", "Album1", None),
            make_song("2", "Goodbye", "Artist2", "Album2", None),
            make_song("3", "World Tour", "Artist3", "Hello Album", None),
        ];

        let filtered = filter_songs(songs, Some("hello"));
        assert_eq!(filtered.len(), 2);
        assert!(filtered.iter().any(|s| s.title == "Hello World"));
        assert!(filtered
            .iter()
            .any(|s| s.album_name.as_deref() == Some("Hello Album")));
    }
}
