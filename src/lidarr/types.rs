//! Wire types for the subset of the Lidarr v1 API used by Ferrotune.
//!
//! These structs are deliberately tolerant: Lidarr adds fields between
//! releases, so unknown fields are ignored and most values are optional.

use serde::{Deserialize, Serialize};

#[derive(Debug, Clone, Default, Deserialize, Serialize)]
#[serde(default, rename_all = "camelCase")]
pub struct MediaCover {
    pub cover_type: Option<String>,
    pub url: Option<String>,
    pub remote_url: Option<String>,
}

impl MediaCover {
    /// Prefer the externally reachable URL so browsers can render it without
    /// the Lidarr API key.
    pub fn best_url(&self) -> Option<&str> {
        self.remote_url
            .as_deref()
            .filter(|url| !url.trim().is_empty())
            .or_else(|| self.url.as_deref().filter(|url| !url.trim().is_empty()))
    }
}

#[derive(Debug, Clone, Default, Deserialize, Serialize)]
#[serde(default, rename_all = "camelCase")]
pub struct ArtistStatistics {
    pub album_count: i64,
    pub track_file_count: i64,
    pub track_count: i64,
    pub total_track_count: i64,
    pub size_on_disk: i64,
    pub percent_of_tracks: f64,
}

#[derive(Debug, Clone, Default, Deserialize, Serialize)]
#[serde(default, rename_all = "camelCase")]
pub struct AlbumStatistics {
    pub track_file_count: i64,
    pub track_count: i64,
    pub total_track_count: i64,
    pub size_on_disk: i64,
    pub percent_of_tracks: f64,
}

#[derive(Debug, Clone, Default, Deserialize, Serialize)]
#[serde(default, rename_all = "camelCase")]
pub struct AddArtistOptions {
    pub monitor: Option<String>,
    pub albums_to_monitor: Vec<String>,
    pub monitored: bool,
    pub search_for_missing_albums: bool,
}

#[derive(Debug, Clone, Default, Deserialize, Serialize)]
#[serde(default, rename_all = "camelCase")]
pub struct ArtistResource {
    pub id: i64,
    pub artist_name: Option<String>,
    pub sort_name: Option<String>,
    pub foreign_artist_id: Option<String>,
    pub overview: Option<String>,
    pub disambiguation: Option<String>,
    pub artist_type: Option<String>,
    pub monitored: bool,
    pub monitor_new_items: Option<String>,
    pub quality_profile_id: i64,
    pub metadata_profile_id: i64,
    pub root_folder_path: Option<String>,
    pub path: Option<String>,
    pub ended: bool,
    pub images: Vec<MediaCover>,
    #[serde(rename = "statistics")]
    pub stats: Option<ArtistStatistics>,
    pub add_options: Option<AddArtistOptions>,
    pub tags: Vec<i64>,
    pub genres: Vec<String>,
}

impl ArtistResource {
    pub fn name(&self) -> &str {
        self.artist_name.as_deref().unwrap_or_default()
    }

    pub fn image_url(&self) -> Option<&str> {
        pick_image(&self.images)
    }
}

#[derive(Debug, Clone, Default, Deserialize, Serialize)]
#[serde(default, rename_all = "camelCase")]
pub struct AlbumResource {
    pub id: i64,
    pub title: Option<String>,
    pub disambiguation: Option<String>,
    pub artist_id: i64,
    pub foreign_album_id: Option<String>,
    pub monitored: bool,
    pub album_type: Option<String>,
    pub secondary_types: Vec<String>,
    pub release_date: Option<String>,
    pub duration: i64,
    pub medium_count: i64,
    pub images: Vec<MediaCover>,
    pub artist: Option<ArtistResource>,
    #[serde(rename = "statistics")]
    pub stats: Option<AlbumStatistics>,
    pub genres: Vec<String>,
}

impl AlbumResource {
    pub fn name(&self) -> &str {
        self.title.as_deref().unwrap_or_default()
    }

    pub fn artist_name(&self) -> &str {
        self.artist.as_ref().map(ArtistResource::name).unwrap_or("")
    }

    pub fn foreign_artist_id(&self) -> Option<&str> {
        self.artist
            .as_ref()
            .and_then(|artist| artist.foreign_artist_id.as_deref())
    }

    pub fn year(&self) -> Option<i32> {
        self.release_date
            .as_deref()
            .and_then(|date| date.get(..4))
            .and_then(|year| year.parse::<i32>().ok())
    }

    pub fn image_url(&self) -> Option<&str> {
        pick_image(&self.images)
    }
}

fn pick_image(images: &[MediaCover]) -> Option<&str> {
    images
        .iter()
        .find(|image| {
            matches!(
                image.cover_type.as_deref(),
                Some("poster" | "cover" | "fanart" | "logo")
            ) && image.best_url().is_some()
        })
        .and_then(MediaCover::best_url)
        .or_else(|| images.iter().find_map(MediaCover::best_url))
}

#[derive(Debug, Clone, Default, Deserialize, Serialize)]
#[serde(default, rename_all = "camelCase")]
pub struct TrackFileResource {
    pub id: i64,
    pub artist_id: i64,
    pub album_id: i64,
    pub path: Option<String>,
    pub size: i64,
}

#[derive(Debug, Clone, Default, Deserialize, Serialize)]
#[serde(default, rename_all = "camelCase")]
pub struct ProfileResource {
    pub id: i64,
    pub name: Option<String>,
}

impl ProfileResource {
    pub fn display_name(&self) -> String {
        self.name
            .clone()
            .unwrap_or_else(|| format!("Profile {}", self.id))
    }
}

#[derive(Debug, Clone, Default, Deserialize, Serialize)]
#[serde(default, rename_all = "camelCase")]
pub struct RootFolderResource {
    pub id: i64,
    pub path: Option<String>,
    pub accessible: bool,
    pub free_space: Option<i64>,
}

#[derive(Debug, Clone, Default, Deserialize, Serialize)]
#[serde(default, rename_all = "camelCase")]
pub struct SystemStatusResource {
    pub version: Option<String>,
    pub app_name: Option<String>,
    pub instance_name: Option<String>,
    pub branch: Option<String>,
}

#[derive(Debug, Clone, Default, Deserialize, Serialize)]
#[serde(default, rename_all = "camelCase")]
pub struct CommandResource {
    pub id: i64,
    pub name: Option<String>,
    pub command_name: Option<String>,
    pub status: Option<String>,
    pub message: Option<String>,
}
