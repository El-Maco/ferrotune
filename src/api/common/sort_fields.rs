//! The sort fields each kind of list accepts.
//!
//! These enums are the single list of sort fields the server understands.
//! They are exported through ts-rs (and from there to Kotlin), so the web and
//! Android sort menus are typed against them and cannot offer a field the
//! server would silently ignore. Query parameters stay plain strings on the
//! wire; endpoints parse them with [`SortField::parse`] and fall back to the
//! list's default order for unknown values.

use serde::{Deserialize, Serialize};
use ts_rs::TS;

/// A sort field enum that can be parsed from its wire name.
pub trait SortField: Sized + Copy + 'static {
    /// Every field, in menu order.
    const ALL: &'static [Self];

    /// The camelCase wire name.
    fn as_str(self) -> &'static str;

    /// Parses a wire name; `None` for unknown or missing values.
    fn parse(value: Option<&str>) -> Option<Self> {
        let value = value?;
        Self::ALL
            .iter()
            .copied()
            .find(|field| field.as_str() == value)
    }
}

macro_rules! sort_field_enum {
    ($(#[$meta:meta])* $name:ident { $($variant:ident => $wire:literal),+ $(,)? }) => {
        $(#[$meta])*
        #[derive(Debug, Clone, Copy, PartialEq, Eq, Hash, Serialize, Deserialize, TS)]
        #[ts(export, export_to = "../client/src/lib/api/generated/")]
        pub enum $name {
            $(#[serde(rename = $wire)] $variant),+
        }

        impl SortField for $name {
            const ALL: &'static [Self] = &[$(Self::$variant),+];

            fn as_str(self) -> &'static str {
                match self {
                    $(Self::$variant => $wire),+
                }
            }
        }
    };
}

sort_field_enum! {
    /// Song list sort fields. Every song list endpoint (library search,
    /// album/artist/genre songs, playlists, smart playlists, history, home
    /// sections) and the queues started from them accept these.
    /// `custom`, `trackNumber` and `addedToPlaylist` only mean something in
    /// views with their own order (playlists, albums).
    SongSortField {
        Recommended => "recommended",
        Custom => "custom",
        TrackNumber => "trackNumber",
        Name => "name",
        Artist => "artist",
        Album => "album",
        Year => "year",
        Genre => "genre",
        DateAdded => "dateAdded",
        AddedToPlaylist => "addedToPlaylist",
        PlayCount => "playCount",
        PlayStarts => "playStarts",
        ListeningTime => "listeningTime",
        RecentPlays => "recentPlays",
        RecentListeningTime => "recentListeningTime",
        Likes => "likes",
        LastPlayed => "lastPlayed",
        Duration => "duration",
        BitRate => "bitRate",
        Format => "format",
        Starred => "starred",
        Rating => "rating",
    }
}

sort_field_enum! {
    /// Album list sort fields (library and favorite albums, `albumSort`).
    AlbumSortField {
        Recommended => "recommended",
        Name => "name",
        Artist => "artist",
        Year => "year",
        Genre => "genre",
        DateAdded => "dateAdded",
        SongCount => "songCount",
        Duration => "duration",
        LastPlayed => "lastPlayed",
        Starred => "starred",
    }
}

sort_field_enum! {
    /// Artist list sort fields (library and favorite artists, `artistSort`).
    ArtistSortField {
        Recommended => "recommended",
        Name => "name",
        AlbumCount => "albumCount",
        SongCount => "songCount",
        LastPlayed => "lastPlayed",
        Starred => "starred",
    }
}

sort_field_enum! {
    /// Genre list sort fields (`GET /api/genres?sort=`).
    GenreSortField {
        Name => "name",
        SongCount => "songCount",
        AlbumCount => "albumCount",
    }
}

sort_field_enum! {
    /// Playlist browser sort fields (`GET /api/playlists/browse?sort=`).
    PlaylistsSortField {
        Name => "name",
        SongCount => "songCount",
        Duration => "duration",
        DateAdded => "dateAdded",
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn wire_names_round_trip_through_serde() {
        for field in SongSortField::ALL {
            let json = serde_json::to_string(field).unwrap();
            assert_eq!(json, format!("\"{}\"", field.as_str()));
            assert_eq!(SongSortField::parse(Some(field.as_str())), Some(*field));
        }
        assert_eq!(AlbumSortField::parse(Some("playCount")), None);
        assert_eq!(GenreSortField::parse(None), None);
    }
}
