//! Optional Lidarr integration API.
//!
//! Every endpoint is admin-only: when the integration is disabled the feature
//! is completely hidden from the client and no outbound request is made.

use std::collections::HashSet;
use std::sync::Arc;
use std::time::Duration;

use crate::api::auth::FerrotuneAuthenticatedUser;
use crate::api::users::require_admin;
use crate::api::AppState;
use crate::db::repo::{browse, config as config_repo, lidarr as lidarr_repo};
use crate::error::{Error, FerrotuneApiError, FerrotuneApiResult};
use crate::lidarr::client::{self, LidarrClient, LidarrError};
use crate::lidarr::config::{
    LidarrConfig, DEFAULT_MONITOR_NEW_ITEMS, KEY_ADD_IMPORT_LIST_EXCLUSION, KEY_API_KEY,
    KEY_ENABLED, KEY_METADATA_PROFILE_ID, KEY_MONITOR_NEW_ITEMS, KEY_PATH_FERROTUNE_PREFIX,
    KEY_PATH_LIDARR_PREFIX, KEY_QUALITY_PROFILE_ID, KEY_ROOT_FOLDER, KEY_URL,
    VALID_MONITOR_NEW_ITEMS,
};
use crate::lidarr::matching;
use crate::lidarr::types::{
    AlbumResource, AlbumStatistics, ArtistResource, ArtistStatistics, TrackFileResource,
};
use axum::extract::{Path, Query, State};
use axum::Json;
use serde::{Deserialize, Serialize};
use serde_json::json;
use ts_rs::TS;

// ============================================================================
// Types
// ============================================================================

#[derive(Debug, Clone, Copy, PartialEq, Eq, Deserialize, Serialize, TS)]
#[serde(rename_all = "camelCase")]
#[ts(export, export_to = "../client/src/lib/api/generated/")]
pub enum LidarrMonitorMode {
    All,
    Future,
    Missing,
    Existing,
    Latest,
    First,
    None,
}

impl LidarrMonitorMode {
    fn as_lidarr_str(self) -> &'static str {
        match self {
            Self::All => "all",
            Self::Future => "future",
            Self::Missing => "missing",
            Self::Existing => "existing",
            Self::Latest => "latest",
            Self::First => "first",
            Self::None => "none",
        }
    }
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Deserialize, Serialize, TS)]
#[serde(rename_all = "camelCase")]
#[ts(export, export_to = "../client/src/lib/api/generated/")]
#[allow(clippy::enum_variant_names)]
pub enum LidarrCommandKind {
    ArtistSearch,
    AlbumSearch,
    MissingAlbumSearch,
}

impl LidarrCommandKind {
    fn as_lidarr_str(self) -> &'static str {
        match self {
            Self::ArtistSearch => "ArtistSearch",
            Self::AlbumSearch => "AlbumSearch",
            Self::MissingAlbumSearch => "MissingAlbumSearch",
        }
    }
}

#[derive(Debug, Serialize, TS)]
#[serde(rename_all = "camelCase")]
#[ts(export, export_to = "../client/src/lib/api/generated/")]
pub struct LidarrStatusResponse {
    /// The admin toggle.
    pub enabled: bool,
    /// URL and API key are present.
    pub configured: bool,
    /// Toggle on and credentials present: the feature can be used.
    pub available: bool,
    /// Lidarr answered the status request.
    pub connected: bool,
    pub version: Option<String>,
    pub error: Option<String>,
    pub url: String,
    pub has_api_key: bool,
    pub root_folder: String,
    #[ts(type = "number")]
    pub quality_profile_id: i64,
    #[ts(type = "number")]
    pub metadata_profile_id: i64,
    pub monitor_new_items: String,
    pub add_import_list_exclusion: bool,
    pub path_lidarr_prefix: String,
    pub path_ferrotune_prefix: String,
}

#[derive(Debug, Deserialize, TS)]
#[serde(rename_all = "camelCase")]
#[ts(export, export_to = "../client/src/lib/api/generated/")]
pub struct UpdateLidarrConfigRequest {
    pub enabled: Option<bool>,
    pub url: Option<String>,
    /// Omit to keep the stored key, send an empty string to clear it.
    pub api_key: Option<String>,
    pub path_lidarr_prefix: Option<String>,
    pub path_ferrotune_prefix: Option<String>,
    pub root_folder: Option<String>,
    #[ts(type = "number | null")]
    pub quality_profile_id: Option<i64>,
    #[ts(type = "number | null")]
    pub metadata_profile_id: Option<i64>,
    pub monitor_new_items: Option<String>,
    pub add_import_list_exclusion: Option<bool>,
}

#[derive(Debug, Deserialize, TS)]
#[serde(rename_all = "camelCase")]
#[ts(export, export_to = "../client/src/lib/api/generated/")]
pub struct LidarrTestRequest {
    pub url: Option<String>,
    pub api_key: Option<String>,
}

#[derive(Debug, Serialize, TS)]
#[serde(rename_all = "camelCase")]
#[ts(export, export_to = "../client/src/lib/api/generated/")]
pub struct LidarrTestResponse {
    pub ok: bool,
    pub version: Option<String>,
    pub error: Option<String>,
}

#[derive(Debug, Deserialize, TS)]
#[serde(rename_all = "camelCase")]
#[ts(export, export_to = "../client/src/lib/api/generated/")]
pub struct LidarrTestMappingRequest {
    pub path_lidarr_prefix: Option<String>,
    pub path_ferrotune_prefix: Option<String>,
}

#[derive(Debug, Serialize, TS)]
#[serde(rename_all = "camelCase")]
#[ts(export, export_to = "../client/src/lib/api/generated/")]
pub struct LidarrTestMappingResponse {
    #[ts(type = "number")]
    pub sampled: i64,
    #[ts(type = "number")]
    pub matched: i64,
    pub path_lidarr_prefix: String,
    pub path_ferrotune_prefix: String,
}

#[derive(Debug, Serialize, TS)]
#[serde(rename_all = "camelCase")]
#[ts(export, export_to = "../client/src/lib/api/generated/")]
pub struct LidarrProfileSummary {
    #[ts(type = "number")]
    pub id: i64,
    pub name: String,
}

#[derive(Debug, Serialize, TS)]
#[serde(rename_all = "camelCase")]
#[ts(export, export_to = "../client/src/lib/api/generated/")]
pub struct LidarrRootFolderSummary {
    #[ts(type = "number")]
    pub id: i64,
    pub path: String,
    #[ts(type = "number | null")]
    pub free_space: Option<i64>,
}

#[derive(Debug, Serialize, TS)]
#[serde(rename_all = "camelCase")]
#[ts(export, export_to = "../client/src/lib/api/generated/")]
pub struct LidarrProfilesResponse {
    pub quality_profiles: Vec<LidarrProfileSummary>,
    pub metadata_profiles: Vec<LidarrProfileSummary>,
    pub root_folders: Vec<LidarrRootFolderSummary>,
}

#[derive(Debug, Serialize, TS)]
#[serde(rename_all = "camelCase")]
#[ts(export, export_to = "../client/src/lib/api/generated/")]
pub struct LidarrSearchResponse {
    pub artists: Vec<LidarrArtistResult>,
    pub albums: Vec<LidarrAlbumResult>,
}

#[derive(Debug, Serialize, TS)]
#[serde(rename_all = "camelCase")]
#[ts(export, export_to = "../client/src/lib/api/generated/")]
pub struct LidarrArtistResult {
    pub foreign_artist_id: String,
    pub artist_name: String,
    pub sort_name: Option<String>,
    pub disambiguation: Option<String>,
    pub artist_type: Option<String>,
    pub overview: Option<String>,
    pub image_url: Option<String>,
    pub ended: bool,
    #[ts(type = "number")]
    pub lidarr_id: i64,
    pub in_lidarr: bool,
    pub monitored: bool,
    #[ts(type = "number")]
    pub album_count: i64,
    #[ts(type = "number")]
    pub track_count: i64,
    #[ts(type = "number")]
    pub track_file_count: i64,
    pub local_artist_id: Option<String>,
    pub in_library: bool,
    pub monitor_new_items: Option<String>,
}

#[derive(Debug, Serialize, TS)]
#[serde(rename_all = "camelCase")]
#[ts(export, export_to = "../client/src/lib/api/generated/")]
pub struct LidarrAlbumResult {
    pub foreign_album_id: String,
    pub title: String,
    pub album_type: Option<String>,
    pub secondary_types: Vec<String>,
    pub release_date: Option<String>,
    #[ts(type = "number | null")]
    pub year: Option<i32>,
    pub artist_name: String,
    pub foreign_artist_id: String,
    #[ts(type = "number")]
    pub artist_lidarr_id: i64,
    #[ts(type = "number")]
    pub lidarr_id: i64,
    pub in_lidarr: bool,
    pub monitored: bool,
    #[ts(type = "number")]
    pub track_count: i64,
    #[ts(type = "number")]
    pub track_file_count: i64,
    #[ts(type = "number")]
    pub duration: i64,
    pub local_album_id: Option<String>,
    pub local_artist_id: Option<String>,
    pub in_library: bool,
    pub image_url: Option<String>,
}

#[derive(Debug, Serialize, TS)]
#[serde(rename_all = "camelCase")]
#[ts(export, export_to = "../client/src/lib/api/generated/")]
pub struct LidarrArtistDetailResponse {
    pub artist: LidarrArtistResult,
    pub albums: Vec<LidarrAlbumResult>,
}

#[derive(Debug, Deserialize, TS)]
#[serde(rename_all = "camelCase")]
#[ts(export, export_to = "../client/src/lib/api/generated/")]
pub struct AddLidarrArtistRequest {
    pub foreign_artist_id: String,
    pub artist_name: Option<String>,
    pub monitor: LidarrMonitorMode,
    #[serde(default)]
    pub albums_to_monitor: Vec<String>,
    #[serde(default = "default_true")]
    pub search_for_missing_albums: bool,
}

fn default_true() -> bool {
    true
}

#[derive(Debug, Serialize, TS)]
#[serde(rename_all = "camelCase")]
#[ts(export, export_to = "../client/src/lib/api/generated/")]
pub struct AddLidarrArtistResponse {
    #[ts(type = "number")]
    pub artist_id: i64,
    pub foreign_artist_id: String,
    pub added: bool,
    #[ts(type = "number")]
    pub monitored_albums: i64,
    #[ts(type = "number | null")]
    pub command_id: Option<i64>,
}

#[derive(Debug, Deserialize, TS)]
#[serde(rename_all = "camelCase")]
#[ts(export, export_to = "../client/src/lib/api/generated/")]
pub struct LidarrArtistMonitorRequest {
    #[ts(type = "number[]")]
    pub artist_ids: Vec<i64>,
    pub monitored: bool,
}

#[derive(Debug, Deserialize, TS)]
#[serde(rename_all = "camelCase")]
#[ts(export, export_to = "../client/src/lib/api/generated/")]
pub struct LidarrAlbumMonitorRequest {
    #[ts(type = "number[]")]
    pub album_ids: Vec<i64>,
    pub monitored: bool,
}

#[derive(Debug, Deserialize, TS)]
#[serde(rename_all = "camelCase")]
#[ts(export, export_to = "../client/src/lib/api/generated/")]
pub struct LidarrCommandRequest {
    pub kind: LidarrCommandKind,
    #[ts(type = "number | null")]
    pub artist_id: Option<i64>,
    #[serde(default)]
    #[ts(type = "number[]")]
    pub album_ids: Vec<i64>,
}

#[derive(Debug, Serialize, TS)]
#[serde(rename_all = "camelCase")]
#[ts(export, export_to = "../client/src/lib/api/generated/")]
pub struct LidarrCommandResponse {
    #[ts(type = "number")]
    pub id: i64,
    pub status: Option<String>,
}

#[derive(Debug, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct LidarrSearchParams {
    pub query: String,
    pub kind: Option<String>,
}

#[derive(Debug, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct LidarrMatchParams {
    pub entity_type: String,
    pub id: String,
}

#[derive(Debug, Serialize, TS)]
#[serde(rename_all = "camelCase")]
#[ts(export, export_to = "../client/src/lib/api/generated/")]
pub struct LidarrMatchResponse {
    pub matched: bool,
    /// `path` (confirmed by file path) or `name` (name-only fallback).
    pub match_type: Option<String>,
    /// `complete`, `partial`, `missing`, or `unmonitored`.
    pub state: Option<String>,
    #[ts(type = "number | null")]
    pub lidarr_artist_id: Option<i64>,
    #[ts(type = "number | null")]
    pub lidarr_album_id: Option<i64>,
    pub foreign_artist_id: Option<String>,
    pub foreign_album_id: Option<String>,
    pub monitored: Option<bool>,
    #[ts(type = "number | null")]
    pub track_count: Option<i64>,
    #[ts(type = "number | null")]
    pub track_file_count: Option<i64>,
    #[ts(type = "number")]
    pub local_song_count: i64,
    pub local_artist_id: Option<String>,
    pub local_album_id: Option<String>,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Deserialize, Serialize, TS)]
#[serde(rename_all = "camelCase")]
#[ts(export, export_to = "../client/src/lib/api/generated/")]
pub enum LidarrRemovalEntity {
    Artist,
    Album,
    Song,
}

impl LidarrRemovalEntity {
    fn as_str(self) -> &'static str {
        match self {
            Self::Artist => "artist",
            Self::Album => "album",
            Self::Song => "song",
        }
    }
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Deserialize, Serialize, TS)]
#[serde(rename_all = "camelCase")]
#[ts(export, export_to = "../client/src/lib/api/generated/")]
pub enum LidarrFileAction {
    Keep,
    Recycle,
    Permanent,
}

#[derive(Debug, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct LidarrRemovalPreviewParams {
    pub entity_type: String,
    pub id: String,
}

#[derive(Debug, Serialize, TS)]
#[serde(rename_all = "camelCase")]
#[ts(export, export_to = "../client/src/lib/api/generated/")]
pub struct LidarrRemovalPreviewResponse {
    pub entity_type: String,
    pub id: String,
    pub entity_name: String,
    pub matched: bool,
    pub match_type: Option<String>,
    pub state: Option<String>,
    #[ts(type = "number | null")]
    pub lidarr_artist_id: Option<i64>,
    #[ts(type = "number | null")]
    pub lidarr_album_id: Option<i64>,
    pub foreign_artist_id: Option<String>,
    pub foreign_album_id: Option<String>,
    pub monitored: Option<bool>,
    #[ts(type = "number")]
    pub local_song_count: i64,
    #[ts(type = "number")]
    pub local_size_bytes: i64,
    pub can_remove_from_lidarr: bool,
    pub can_delete_files: bool,
    pub file_deletion_blocked_reason: Option<String>,
    pub permanent_delete_allowed: bool,
    pub default_add_import_list_exclusion: bool,
    pub album_may_be_readded: bool,
}

#[derive(Debug, Deserialize, TS)]
#[serde(rename_all = "camelCase")]
#[ts(export, export_to = "../client/src/lib/api/generated/")]
pub struct LidarrRemovalRequest {
    pub entity_type: LidarrRemovalEntity,
    pub id: String,
    pub remove_from_lidarr: bool,
    pub file_action: LidarrFileAction,
    #[serde(default)]
    pub add_import_list_exclusion: bool,
    #[serde(default)]
    pub unmonitor_album: bool,
}

#[derive(Debug, Serialize, TS)]
#[serde(rename_all = "camelCase")]
#[ts(export, export_to = "../client/src/lib/api/generated/")]
pub struct LidarrRemovalResponse {
    pub success: bool,
    pub lidarr_removed: bool,
    #[ts(type = "number")]
    pub recycled_songs: i64,
    #[ts(type = "number")]
    pub permanently_deleted_songs: i64,
    pub errors: Vec<String>,
    pub message: String,
}

// ============================================================================
// Endpoints
// ============================================================================

pub async fn get_status(
    user: FerrotuneAuthenticatedUser,
    State(state): State<Arc<AppState>>,
) -> FerrotuneApiResult<Json<LidarrStatusResponse>> {
    require_admin(&user)?;
    let config = LidarrConfig::load(&state.database).await?;
    Ok(Json(status_response(&config).await))
}

pub async fn update_config(
    user: FerrotuneAuthenticatedUser,
    State(state): State<Arc<AppState>>,
    Json(request): Json<UpdateLidarrConfigRequest>,
) -> FerrotuneApiResult<Json<LidarrStatusResponse>> {
    require_admin(&user)?;
    let mut config = LidarrConfig::load(&state.database).await?;

    if let Some(enabled) = request.enabled {
        config.enabled = enabled;
    }
    if let Some(url) = request.url {
        let trimmed = url.trim();
        if trimmed.is_empty() {
            config.url.clear();
        } else {
            config.url = client::normalize_url(trimmed).ok_or_else(|| {
                FerrotuneApiError::from(Error::InvalidRequest(
                    "Lidarr URL must start with http:// or https://".to_string(),
                ))
            })?;
        }
    }
    if let Some(api_key) = request.api_key {
        config.api_key = api_key.trim().to_string();
    }
    if let Some(prefix) = request.path_lidarr_prefix {
        config.path_lidarr_prefix = prefix.trim().to_string();
    }
    if let Some(prefix) = request.path_ferrotune_prefix {
        config.path_ferrotune_prefix = prefix.trim().to_string();
    }
    if let Some(root_folder) = request.root_folder {
        config.root_folder = root_folder.trim().to_string();
    }
    if let Some(id) = request.quality_profile_id {
        config.quality_profile_id = id;
    }
    if let Some(id) = request.metadata_profile_id {
        config.metadata_profile_id = id;
    }
    if let Some(monitor_new_items) = request.monitor_new_items {
        if !VALID_MONITOR_NEW_ITEMS.contains(&monitor_new_items.as_str()) {
            return Err(Error::InvalidRequest(
                "monitorNewItems must be one of all, none, new".to_string(),
            )
            .into());
        }
        config.monitor_new_items = monitor_new_items;
    }
    if let Some(add_import_list_exclusion) = request.add_import_list_exclusion {
        config.add_import_list_exclusion = add_import_list_exclusion;
    }

    save_config(&state, &config).await?;
    client::cache().invalidate_all();

    Ok(Json(status_response(&config).await))
}

pub async fn test_connection(
    user: FerrotuneAuthenticatedUser,
    State(state): State<Arc<AppState>>,
    Json(request): Json<LidarrTestRequest>,
) -> FerrotuneApiResult<Json<LidarrTestResponse>> {
    require_admin(&user)?;
    let stored = LidarrConfig::load(&state.database).await?;

    let url = request.url.unwrap_or(stored.url);
    let api_key = request.api_key.unwrap_or(stored.api_key);

    let Some(url) = client::normalize_url(&url) else {
        return Ok(Json(LidarrTestResponse {
            ok: false,
            version: None,
            error: Some("Enter a full http:// or https:// URL".to_string()),
        }));
    };
    if api_key.trim().is_empty() {
        return Ok(Json(LidarrTestResponse {
            ok: false,
            version: None,
            error: Some("Enter a Lidarr API key".to_string()),
        }));
    }

    let outcome = match LidarrClient::new(&url, &api_key) {
        Ok(client) => client.system_status(Duration::ZERO).await,
        Err(error) => Err(error),
    };

    Ok(Json(match outcome {
        Ok(status) => LidarrTestResponse {
            ok: true,
            version: status.version,
            error: None,
        },
        Err(error) => LidarrTestResponse {
            ok: false,
            version: None,
            error: Some(error.to_string()),
        },
    }))
}

pub async fn test_mapping(
    user: FerrotuneAuthenticatedUser,
    State(state): State<Arc<AppState>>,
    Json(request): Json<LidarrTestMappingRequest>,
) -> FerrotuneApiResult<Json<LidarrTestMappingResponse>> {
    require_admin(&user)?;
    let stored = LidarrConfig::load(&state.database).await?;
    let client = stored.client_for_setup()?;

    let lidarr_prefix = request
        .path_lidarr_prefix
        .unwrap_or_else(|| stored.path_lidarr_prefix.clone());
    let ferrotune_prefix = request
        .path_ferrotune_prefix
        .unwrap_or_else(|| stored.path_ferrotune_prefix.clone());

    let artists = client.list_artists().await?;
    let mut sampled = 0i64;
    let mut matched = 0i64;

    'artists: for artist in artists.into_iter().take(5) {
        let trackfiles = client.trackfiles_for_artist(artist.id).await?;
        for trackfile in trackfiles {
            let Some(path) = trackfile.path else {
                continue;
            };
            sampled += 1;
            if let Some(mapped) = matching::map_path(&path, &lidarr_prefix, &ferrotune_prefix) {
                if lidarr_repo::song_exists_at_full_path(&state.database, &mapped).await? {
                    matched += 1;
                }
            }
            if sampled >= 20 {
                break 'artists;
            }
        }
    }

    Ok(Json(LidarrTestMappingResponse {
        sampled,
        matched,
        path_lidarr_prefix: lidarr_prefix,
        path_ferrotune_prefix: ferrotune_prefix,
    }))
}

pub async fn get_profiles(
    user: FerrotuneAuthenticatedUser,
    State(state): State<Arc<AppState>>,
) -> FerrotuneApiResult<Json<LidarrProfilesResponse>> {
    require_admin(&user)?;
    let config = LidarrConfig::load(&state.database).await?;
    let client = config.client_for_setup()?;

    let (quality, metadata, roots) = tokio::try_join!(
        client.quality_profiles(),
        client.metadata_profiles(),
        client.root_folders()
    )?;

    Ok(Json(LidarrProfilesResponse {
        quality_profiles: quality
            .into_iter()
            .map(|profile| LidarrProfileSummary {
                id: profile.id,
                name: profile.display_name(),
            })
            .collect(),
        metadata_profiles: metadata
            .into_iter()
            .map(|profile| LidarrProfileSummary {
                id: profile.id,
                name: profile.display_name(),
            })
            .collect(),
        root_folders: roots
            .into_iter()
            .filter_map(|folder| {
                folder.path.map(|path| LidarrRootFolderSummary {
                    id: folder.id,
                    path,
                    free_space: folder.free_space,
                })
            })
            .collect(),
    }))
}

pub async fn search(
    user: FerrotuneAuthenticatedUser,
    State(state): State<Arc<AppState>>,
    Query(params): Query<LidarrSearchParams>,
) -> FerrotuneApiResult<Json<LidarrSearchResponse>> {
    require_admin(&user)?;
    let query = params.query.trim();
    if query.chars().count() < 2 {
        return Ok(Json(LidarrSearchResponse {
            artists: Vec::new(),
            albums: Vec::new(),
        }));
    }

    let config = LidarrConfig::load(&state.database).await?;
    let client = config.client()?;
    let kind = params.kind.as_deref().unwrap_or("all");
    let want_artists = kind != "album";
    let want_albums = kind != "artist";

    let artists_future = async {
        if want_artists {
            client.lookup_artists(query).await
        } else {
            Ok(Vec::new())
        }
    };
    let albums_future = async {
        if want_albums {
            client.lookup_albums(query).await
        } else {
            Ok(Vec::new())
        }
    };
    let (artists, albums) = tokio::try_join!(artists_future, albums_future)?;

    let mut artist_results = Vec::new();
    for artist in artists.into_iter().take(25) {
        let local = if artist.name().trim().is_empty() {
            None
        } else {
            lidarr_repo::find_artist_by_name(&state.database, artist.name()).await?
        };
        if let Some(result) = artist_result(artist, local) {
            artist_results.push(result);
        }
    }

    let mut album_results = Vec::new();
    for album in albums.into_iter().take(25) {
        if let Some(result) = album_result_for_search(&state, &album).await? {
            album_results.push(result);
        }
    }

    Ok(Json(LidarrSearchResponse {
        artists: artist_results,
        albums: album_results,
    }))
}

pub async fn get_artist_detail(
    user: FerrotuneAuthenticatedUser,
    State(state): State<Arc<AppState>>,
    Path(foreign_artist_id): Path<String>,
) -> FerrotuneApiResult<Json<LidarrArtistDetailResponse>> {
    require_admin(&user)?;
    let config = LidarrConfig::load(&state.database).await?;
    let client = config.client()?;

    let added = client.find_added_artist(&foreign_artist_id).await?;
    let (artist, albums) = match added {
        Some(artist) => {
            let albums = client.list_albums_for_artist(artist.id).await?;
            (artist, albums)
        }
        None => {
            let artist = client
                .lookup_artist_by_foreign_id(&foreign_artist_id, None)
                .await?
                .ok_or_else(|| {
                    FerrotuneApiError::from(Error::NotFound("Lidarr artist not found".to_string()))
                })?;
            let albums = client
                .lookup_albums(artist.name())
                .await?
                .into_iter()
                .filter(|album| {
                    album
                        .foreign_artist_id()
                        .is_some_and(|id| id.eq_ignore_ascii_case(&foreign_artist_id))
                })
                .collect();
            (artist, albums)
        }
    };

    let local_artist = if artist.name().trim().is_empty() {
        None
    } else {
        lidarr_repo::find_artist_by_name(&state.database, artist.name()).await?
    };
    let artist_result = artist_result(artist, local_artist.clone()).ok_or_else(|| {
        FerrotuneApiError::from(Error::InvalidRequest(
            "Lidarr artist has no MusicBrainz id".to_string(),
        ))
    })?;

    let mut album_results = Vec::new();
    for album in albums {
        if let Some(result) = album_result(&state, album, local_artist.as_ref()).await? {
            album_results.push(result);
        }
    }

    Ok(Json(LidarrArtistDetailResponse {
        artist: artist_result,
        albums: album_results,
    }))
}

pub async fn add_artist(
    user: FerrotuneAuthenticatedUser,
    State(state): State<Arc<AppState>>,
    Json(request): Json<AddLidarrArtistRequest>,
) -> FerrotuneApiResult<Json<AddLidarrArtistResponse>> {
    require_admin(&user)?;
    let config = LidarrConfig::load(&state.database).await?;
    let client = config.client()?;

    if let Some(existing) = client.find_added_artist(&request.foreign_artist_id).await? {
        let album_ids =
            album_ids_for_foreign_ids(&client, existing.id, &request.albums_to_monitor).await?;
        if !album_ids.is_empty() {
            client.set_albums_monitored(&album_ids, true).await?;
        }
        let command_id = maybe_search(
            &client,
            existing.id,
            &album_ids,
            request.monitor,
            request.search_for_missing_albums,
        )
        .await?;

        return Ok(Json(AddLidarrArtistResponse {
            artist_id: existing.id,
            foreign_artist_id: request.foreign_artist_id,
            added: false,
            monitored_albums: album_ids.len() as i64,
            command_id,
        }));
    }

    if config.root_folder.trim().is_empty()
        || config.quality_profile_id <= 0
        || config.metadata_profile_id <= 0
    {
        return Err(Error::InvalidRequest(
            "Configure a Lidarr root folder and quality/metadata profiles in Settings first"
                .to_string(),
        )
        .into());
    }

    let mut raw = client
        .lookup_artist_value_by_foreign_id(
            &request.foreign_artist_id,
            request.artist_name.as_deref(),
        )
        .await?
        .ok_or_else(|| {
            FerrotuneApiError::from(Error::NotFound("Lidarr artist not found".to_string()))
        })?;

    let object = raw.as_object_mut().ok_or_else(|| {
        FerrotuneApiError::from(Error::InvalidRequest(
            "Unexpected Lidarr artist lookup response".to_string(),
        ))
    })?;
    object.insert("qualityProfileId".into(), json!(config.quality_profile_id));
    object.insert(
        "metadataProfileId".into(),
        json!(config.metadata_profile_id),
    );
    object.insert("rootFolderPath".into(), json!(config.root_folder));
    object.insert("monitored".into(), json!(true));
    object.insert("monitorNewItems".into(), json!(config.monitor_new_items));
    object.insert("tags".into(), json!([]));
    object.insert(
        "addOptions".into(),
        json!({
            "monitor": request.monitor.as_lidarr_str(),
            "albumsToMonitor": request.albums_to_monitor,
            "monitored": true,
            "searchForMissingAlbums": false,
        }),
    );

    let added = client.add_artist(&raw).await?;
    if added.id <= 0 {
        return Err(Error::Upstream(
            "Lidarr did not return an artist id after adding it".to_string(),
        )
        .into());
    }

    let album_ids =
        album_ids_for_foreign_ids(&client, added.id, &request.albums_to_monitor).await?;
    let command_id = maybe_search(
        &client,
        added.id,
        &album_ids,
        request.monitor,
        request.search_for_missing_albums,
    )
    .await?;

    Ok(Json(AddLidarrArtistResponse {
        artist_id: added.id,
        foreign_artist_id: request.foreign_artist_id,
        added: true,
        monitored_albums: album_ids.len() as i64,
        command_id,
    }))
}

pub async fn set_artist_monitored(
    user: FerrotuneAuthenticatedUser,
    State(state): State<Arc<AppState>>,
    Json(request): Json<LidarrArtistMonitorRequest>,
) -> FerrotuneApiResult<Json<serde_json::Value>> {
    require_admin(&user)?;
    if request.artist_ids.is_empty() {
        return Err(Error::InvalidRequest("No artist IDs provided".to_string()).into());
    }
    let config = LidarrConfig::load(&state.database).await?;
    let client = config.client()?;
    client
        .set_artists_monitored(&request.artist_ids, request.monitored)
        .await?;
    Ok(Json(json!({ "success": true })))
}

pub async fn set_album_monitored(
    user: FerrotuneAuthenticatedUser,
    State(state): State<Arc<AppState>>,
    Json(request): Json<LidarrAlbumMonitorRequest>,
) -> FerrotuneApiResult<Json<serde_json::Value>> {
    require_admin(&user)?;
    if request.album_ids.is_empty() {
        return Err(Error::InvalidRequest("No album IDs provided".to_string()).into());
    }
    let config = LidarrConfig::load(&state.database).await?;
    let client = config.client()?;
    client
        .set_albums_monitored(&request.album_ids, request.monitored)
        .await?;
    Ok(Json(json!({ "success": true })))
}

pub async fn send_command(
    user: FerrotuneAuthenticatedUser,
    State(state): State<Arc<AppState>>,
    Json(request): Json<LidarrCommandRequest>,
) -> FerrotuneApiResult<Json<LidarrCommandResponse>> {
    require_admin(&user)?;
    let config = LidarrConfig::load(&state.database).await?;
    let client = config.client()?;

    match request.kind {
        LidarrCommandKind::ArtistSearch | LidarrCommandKind::MissingAlbumSearch
            if request.artist_id.is_none() =>
        {
            return Err(Error::InvalidRequest(
                "An artist id is required for this command".to_string(),
            )
            .into());
        }
        LidarrCommandKind::AlbumSearch if request.album_ids.is_empty() => {
            return Err(
                Error::InvalidRequest("At least one album id is required".to_string()).into(),
            );
        }
        _ => {}
    }

    let command = client
        .send_command(
            request.kind.as_lidarr_str(),
            request.artist_id,
            &request.album_ids,
        )
        .await?;

    Ok(Json(LidarrCommandResponse {
        id: command.id,
        status: command.status,
    }))
}

pub async fn get_match(
    user: FerrotuneAuthenticatedUser,
    State(state): State<Arc<AppState>>,
    Query(params): Query<LidarrMatchParams>,
) -> FerrotuneApiResult<Json<LidarrMatchResponse>> {
    require_admin(&user)?;
    let config = LidarrConfig::load(&state.database).await?;
    let client = config.client()?;

    let result = match params.entity_type.as_str() {
        "artist" => {
            let artist = browse::get_artist_by_id(&state.database, &params.id)
                .await?
                .ok_or_else(|| {
                    FerrotuneApiError::from(Error::NotFound("Artist not found".to_string()))
                })?;
            match_artist(&state, &config, &client, &artist).await?
        }
        "album" => {
            let album = browse::get_album_by_id(&state.database, &params.id)
                .await?
                .ok_or_else(|| {
                    FerrotuneApiError::from(Error::NotFound("Album not found".to_string()))
                })?;
            match_album(&state, &config, &client, &album).await?
        }
        "song" => {
            let song = browse::get_song_by_id(&state.database, &params.id)
                .await?
                .ok_or_else(|| {
                    FerrotuneApiError::from(Error::NotFound("Song not found".to_string()))
                })?;
            match_song(&state, &config, &client, &song).await?
        }
        _ => {
            return Err(Error::InvalidRequest(
                "entityType must be artist, album, or song".to_string(),
            )
            .into())
        }
    };

    Ok(Json(result))
}

pub async fn get_removal_preview(
    user: FerrotuneAuthenticatedUser,
    State(state): State<Arc<AppState>>,
    Query(params): Query<LidarrRemovalPreviewParams>,
) -> FerrotuneApiResult<Json<LidarrRemovalPreviewResponse>> {
    require_admin(&user)?;
    let entity_type = parse_removal_entity(&params.entity_type)?;
    let config = LidarrConfig::load(&state.database).await?;
    let client = config.client()?;
    let target = resolve_removal_target(&state, &config, &client, entity_type, &params.id).await?;
    let permanent_allowed = super::server_config::is_file_deletion_enabled(&state).await;

    Ok(Json(build_removal_preview(
        &target,
        &config,
        permanent_allowed,
    )))
}

pub async fn remove_entity(
    user: FerrotuneAuthenticatedUser,
    State(state): State<Arc<AppState>>,
    Json(request): Json<LidarrRemovalRequest>,
) -> FerrotuneApiResult<Json<LidarrRemovalResponse>> {
    require_admin(&user)?;
    let config = LidarrConfig::load(&state.database).await?;
    let client = config.client()?;

    match request.entity_type {
        LidarrRemovalEntity::Song => {
            if request.remove_from_lidarr {
                return Err(Error::InvalidRequest(
                    "Lidarr has no per-track removal. Unmonitor the album or delete the track file instead."
                        .to_string(),
                )
                .into());
            }
            if request.file_action == LidarrFileAction::Keep && !request.unmonitor_album {
                return Err(Error::InvalidRequest(
                    "Choose a file action or unmonitor the album.".to_string(),
                )
                .into());
            }
        }
        LidarrRemovalEntity::Artist | LidarrRemovalEntity::Album => {
            if !request.remove_from_lidarr && request.file_action == LidarrFileAction::Keep {
                return Err(Error::InvalidRequest(
                    "Nothing to do: choose Remove from Lidarr and/or delete files.".to_string(),
                )
                .into());
            }
            if request.file_action != LidarrFileAction::Keep && !request.remove_from_lidarr {
                return Err(Error::InvalidRequest(
                    "Deleting files requires removing the item from Lidarr first, otherwise Lidarr may download it again."
                        .to_string(),
                )
                .into());
            }
        }
    }

    let target =
        resolve_removal_target(&state, &config, &client, request.entity_type, &request.id).await?;
    let permanent_allowed = super::server_config::is_file_deletion_enabled(&state).await;
    let preview = build_removal_preview(&target, &config, permanent_allowed);

    if request.remove_from_lidarr && !preview.can_remove_from_lidarr {
        return Err(Error::InvalidRequest(
            "This item is not linked to a Lidarr record that can be removed.".to_string(),
        )
        .into());
    }
    if request.file_action != LidarrFileAction::Keep && !preview.can_delete_files {
        return Err(Error::InvalidRequest(
            preview
                .file_deletion_blocked_reason
                .clone()
                .unwrap_or_else(|| "Files cannot be matched to this Lidarr item.".to_string()),
        )
        .into());
    }
    if request.file_action == LidarrFileAction::Permanent && !permanent_allowed {
        return Err(Error::Forbidden(
            "File deletion is disabled. Enable 'Allow file deletion' in server settings."
                .to_string(),
        )
        .into());
    }
    if request.entity_type == LidarrRemovalEntity::Song
        && request.unmonitor_album
        && preview.lidarr_album_id.is_none()
    {
        return Err(Error::InvalidRequest(
            "This track is not linked to a Lidarr album.".to_string(),
        )
        .into());
    }

    let mut lidarr_removed = false;
    if request.remove_from_lidarr {
        match request.entity_type {
            LidarrRemovalEntity::Artist => {
                let artist_id = preview.lidarr_artist_id.ok_or_else(|| {
                    FerrotuneApiError::from(Error::InvalidRequest(
                        "Missing Lidarr artist id".to_string(),
                    ))
                })?;
                client
                    .delete_artist(artist_id, request.add_import_list_exclusion)
                    .await?;
                lidarr_removed = true;
            }
            LidarrRemovalEntity::Album => {
                let album_id = preview.lidarr_album_id.ok_or_else(|| {
                    FerrotuneApiError::from(Error::InvalidRequest(
                        "Missing Lidarr album id".to_string(),
                    ))
                })?;
                client
                    .delete_album(album_id, request.add_import_list_exclusion)
                    .await?;
                lidarr_removed = true;
            }
            LidarrRemovalEntity::Song => {}
        }
    }

    if request.entity_type == LidarrRemovalEntity::Song && request.unmonitor_album {
        if let Some(album_id) = preview.lidarr_album_id {
            client.set_albums_monitored(&[album_id], false).await?;
        }
    }

    let mut recycled_songs = 0i64;
    let mut permanently_deleted_songs = 0i64;
    let mut errors = Vec::new();

    match request.file_action {
        LidarrFileAction::Keep => {}
        LidarrFileAction::Recycle => {
            let result =
                crate::api::recycle_bin::mark_songs_internal(&state, &target.song_ids).await;
            recycled_songs = result.marked_count as i64;
            if recycled_songs < target.song_ids.len() as i64 {
                errors.push(format!(
                    "Marked {recycled_songs} of {} songs for deletion",
                    target.song_ids.len()
                ));
            }
        }
        LidarrFileAction::Permanent => {
            let _ = crate::api::recycle_bin::mark_songs_internal(&state, &target.song_ids).await;
            let result =
                crate::api::recycle_bin::delete_songs_internal(&state, &target.song_ids, true)
                    .await;
            permanently_deleted_songs = result.deleted_count as i64;
            errors = result.errors;
        }
    }

    let mut parts = Vec::new();
    if lidarr_removed {
        parts.push("Removed from Lidarr".to_string());
    }
    if recycled_songs > 0 {
        parts.push(format!(
            "moved {recycled_songs} song{} to the recycle bin",
            if recycled_songs == 1 { "" } else { "s" }
        ));
    }
    if permanently_deleted_songs > 0 {
        parts.push(format!(
            "permanently deleted {permanently_deleted_songs} file{}",
            if permanently_deleted_songs == 1 {
                ""
            } else {
                "s"
            }
        ));
    }
    if request.file_action == LidarrFileAction::Keep && !target.song_ids.is_empty() {
        parts.push(format!(
            "kept {} local file{}",
            target.song_ids.len(),
            if target.song_ids.len() == 1 { "" } else { "s" }
        ));
    }
    if parts.is_empty() {
        parts.push("Nothing changed".to_string());
    }

    Ok(Json(LidarrRemovalResponse {
        success: errors.is_empty(),
        lidarr_removed,
        recycled_songs,
        permanently_deleted_songs,
        errors,
        message: parts.join(" · "),
    }))
}

// ============================================================================
// Helpers
// ============================================================================

async fn save_config(state: &AppState, config: &LidarrConfig) -> FerrotuneApiResult<()> {
    let values = [
        (KEY_ENABLED, config.enabled.to_string()),
        (KEY_URL, json_string(&config.url)),
        (KEY_API_KEY, json_string(&config.api_key)),
        (
            KEY_PATH_LIDARR_PREFIX,
            json_string(&config.path_lidarr_prefix),
        ),
        (
            KEY_PATH_FERROTUNE_PREFIX,
            json_string(&config.path_ferrotune_prefix),
        ),
        (KEY_ROOT_FOLDER, json_string(&config.root_folder)),
        (
            KEY_QUALITY_PROFILE_ID,
            config.quality_profile_id.to_string(),
        ),
        (
            KEY_METADATA_PROFILE_ID,
            config.metadata_profile_id.to_string(),
        ),
        (
            KEY_MONITOR_NEW_ITEMS,
            json_string(&config.monitor_new_items),
        ),
        (
            KEY_ADD_IMPORT_LIST_EXCLUSION,
            config.add_import_list_exclusion.to_string(),
        ),
    ];

    for (key, value) in values {
        config_repo::set_config_value(&state.database, key, &value).await?;
    }
    Ok(())
}

fn json_string(value: &str) -> String {
    serde_json::to_string(value).unwrap_or_else(|_| "\"\"".to_string())
}

async fn status_response(config: &LidarrConfig) -> LidarrStatusResponse {
    let mut connected = false;
    let mut version = None;
    let mut error = None;

    if config.available() {
        match config.client() {
            Ok(client) => match client.system_status_fast().await {
                Ok(status) => {
                    connected = true;
                    version = status.version;
                }
                Err(failure) => error = Some(failure.to_string()),
            },
            Err(failure) => error = Some(failure.to_string()),
        }
    }

    LidarrStatusResponse {
        enabled: config.enabled,
        configured: config.configured(),
        available: config.available(),
        connected,
        version,
        error,
        url: config.url.clone(),
        has_api_key: !config.api_key.trim().is_empty(),
        root_folder: config.root_folder.clone(),
        quality_profile_id: config.quality_profile_id,
        metadata_profile_id: config.metadata_profile_id,
        monitor_new_items: if config.monitor_new_items.is_empty() {
            DEFAULT_MONITOR_NEW_ITEMS.to_string()
        } else {
            config.monitor_new_items.clone()
        },
        add_import_list_exclusion: config.add_import_list_exclusion,
        path_lidarr_prefix: config.path_lidarr_prefix.clone(),
        path_ferrotune_prefix: config.path_ferrotune_prefix.clone(),
    }
}

fn artist_result(
    artist: ArtistResource,
    local: Option<crate::db::entity::artists::Model>,
) -> Option<LidarrArtistResult> {
    let foreign_artist_id = artist.foreign_artist_id.clone()?;
    let stats = artist.stats.clone().unwrap_or_default();

    Some(LidarrArtistResult {
        foreign_artist_id,
        artist_name: artist.name().to_string(),
        sort_name: artist.sort_name.clone(),
        disambiguation: artist.disambiguation.clone(),
        artist_type: artist.artist_type.clone(),
        overview: artist.overview.clone(),
        image_url: artist.image_url().map(str::to_string),
        ended: artist.ended,
        lidarr_id: artist.id,
        in_lidarr: artist.id > 0,
        monitored: artist.monitored,
        album_count: stats.album_count,
        track_count: stats.track_count,
        track_file_count: stats.track_file_count,
        local_artist_id: local.as_ref().map(|local| local.id.clone()),
        in_library: local.is_some(),
        monitor_new_items: artist.monitor_new_items.clone(),
    })
}

async fn album_result_for_search(
    state: &AppState,
    album: &AlbumResource,
) -> FerrotuneApiResult<Option<LidarrAlbumResult>> {
    let artist_name = album.artist_name();
    let local_artist = if artist_name.trim().is_empty() {
        None
    } else {
        lidarr_repo::find_artist_by_name(&state.database, artist_name).await?
    };
    album_result(state, album.clone(), local_artist.as_ref()).await
}

async fn album_result(
    state: &AppState,
    album: AlbumResource,
    local_artist: Option<&crate::db::entity::artists::Model>,
) -> FerrotuneApiResult<Option<LidarrAlbumResult>> {
    let Some(foreign_album_id) = album.foreign_album_id.clone() else {
        return Ok(None);
    };

    let local_album = match (local_artist, album.name().trim().is_empty()) {
        (Some(artist), false) => {
            lidarr_repo::find_album_by_name_and_artist(&state.database, album.name(), &artist.id)
                .await?
        }
        _ => None,
    };

    let stats = album.stats.clone().unwrap_or_default();
    let artist_name = if album.artist_name().trim().is_empty() {
        local_artist
            .map(|artist| artist.name.clone())
            .unwrap_or_default()
    } else {
        album.artist_name().to_string()
    };

    Ok(Some(LidarrAlbumResult {
        foreign_album_id,
        title: album.name().to_string(),
        album_type: album.album_type.clone(),
        secondary_types: album.secondary_types.clone(),
        release_date: album.release_date.clone(),
        year: album.year(),
        artist_name,
        foreign_artist_id: album.foreign_artist_id().unwrap_or_default().to_string(),
        artist_lidarr_id: album
            .artist
            .as_ref()
            .map(|artist| artist.id)
            .unwrap_or(album.artist_id),
        lidarr_id: album.id,
        in_lidarr: album.id > 0,
        monitored: album.monitored,
        track_count: stats.track_count,
        track_file_count: stats.track_file_count,
        duration: album.duration,
        local_album_id: local_album.as_ref().map(|local| local.id.clone()),
        local_artist_id: local_artist.map(|artist| artist.id.clone()),
        in_library: local_album.is_some(),
        image_url: album.image_url().map(str::to_string),
    }))
}

async fn album_ids_for_foreign_ids(
    client: &LidarrClient,
    artist_id: i64,
    foreign_ids: &[String],
) -> FerrotuneApiResult<Vec<i64>> {
    if foreign_ids.is_empty() {
        return Ok(Vec::new());
    }

    let wanted: HashSet<&str> = foreign_ids.iter().map(String::as_str).collect();
    Ok(client
        .list_albums_for_artist(artist_id)
        .await?
        .into_iter()
        .filter(|album| {
            album
                .foreign_album_id
                .as_deref()
                .is_some_and(|id| wanted.contains(id))
        })
        .map(|album| album.id)
        .collect())
}

async fn maybe_search(
    client: &LidarrClient,
    artist_id: i64,
    album_ids: &[i64],
    monitor: LidarrMonitorMode,
    search: bool,
) -> FerrotuneApiResult<Option<i64>> {
    if !search {
        return Ok(None);
    }

    let command = if !album_ids.is_empty() {
        Some(client.send_command("AlbumSearch", None, album_ids).await?)
    } else if monitor != LidarrMonitorMode::None {
        Some(
            client
                .send_command("MissingAlbumSearch", Some(artist_id), &[])
                .await?,
        )
    } else {
        None
    };

    Ok(command.map(|command| command.id))
}

async fn find_lidarr_artist(
    client: &LidarrClient,
    name: &str,
) -> FerrotuneApiResult<Option<ArtistResource>> {
    let artists = client.list_artists().await?;
    let needle = matching::normalize_name(name);
    let mut normalized_match = None;

    for artist in artists {
        if artist.name().trim().eq_ignore_ascii_case(name.trim()) {
            return Ok(Some(artist));
        }
        if normalized_match.is_none() {
            if !needle.is_empty() && matching::normalize_name(artist.name()) == needle {
                normalized_match = Some(artist.clone());
            } else if artist
                .sort_name
                .as_deref()
                .is_some_and(|sort| matching::normalize_name(sort) == needle)
            {
                normalized_match = Some(artist);
            }
        }
    }

    Ok(normalized_match)
}

async fn find_lidarr_album(
    client: &LidarrClient,
    artist_id: i64,
    name: &str,
    year: Option<i32>,
) -> FerrotuneApiResult<Option<AlbumResource>> {
    if name.trim().is_empty() {
        return Ok(None);
    }

    let albums = client.list_albums_for_artist(artist_id).await?;
    let needle = matching::normalize_name(name);
    let mut fallback = None;

    for album in albums {
        if album.name().trim().eq_ignore_ascii_case(name.trim()) {
            if year.is_none() || album.year() == year {
                return Ok(Some(album));
            }
            if fallback.is_none() {
                fallback = Some(album);
            }
        } else if fallback.is_none() && matching::normalize_name(album.name()) == needle {
            fallback = Some(album);
        }
    }

    Ok(fallback)
}

fn paths_match(
    local_paths: &[String],
    trackfiles: &[TrackFileResource],
    config: &LidarrConfig,
) -> bool {
    let mapped: HashSet<String> = trackfiles
        .iter()
        .filter_map(|trackfile| trackfile.path.as_deref())
        .filter_map(|path| {
            matching::map_path(
                path,
                &config.path_lidarr_prefix,
                &config.path_ferrotune_prefix,
            )
        })
        .collect();

    local_paths
        .iter()
        .any(|path| mapped.contains(&matching::normalize_path(path)))
}

fn state_for(monitored: bool, stats: Option<(i64, i64)>) -> Option<String> {
    if !monitored {
        return Some("unmonitored".to_string());
    }
    stats.map(|(track_file_count, track_count)| {
        if track_file_count == 0 {
            "missing".to_string()
        } else if track_file_count < track_count {
            "partial".to_string()
        } else {
            "complete".to_string()
        }
    })
}

fn artist_stats(stats: &Option<ArtistStatistics>) -> Option<(i64, i64)> {
    stats
        .as_ref()
        .map(|stats| (stats.track_file_count, stats.track_count))
}

fn album_stats(stats: &Option<AlbumStatistics>) -> Option<(i64, i64)> {
    stats
        .as_ref()
        .map(|stats| (stats.track_file_count, stats.track_count))
}

fn unmatched(
    local_artist_id: Option<String>,
    local_album_id: Option<String>,
    local_song_count: i64,
) -> LidarrMatchResponse {
    LidarrMatchResponse {
        matched: false,
        match_type: None,
        state: None,
        lidarr_artist_id: None,
        lidarr_album_id: None,
        foreign_artist_id: None,
        foreign_album_id: None,
        monitored: None,
        track_count: None,
        track_file_count: None,
        local_song_count,
        local_artist_id,
        local_album_id,
    }
}

async fn match_artist(
    state: &AppState,
    config: &LidarrConfig,
    client: &LidarrClient,
    local: &crate::db::models::Artist,
) -> FerrotuneApiResult<LidarrMatchResponse> {
    let count = lidarr_repo::song_count_for_artist(&state.database, &local.id).await?;
    let Some(artist) = find_lidarr_artist(client, &local.name).await? else {
        return Ok(unmatched(Some(local.id.clone()), None, count));
    };

    let local_paths = lidarr_repo::song_paths_for_artist(&state.database, &local.id).await?;
    let trackfiles = client
        .trackfiles_for_artist(artist.id)
        .await
        .unwrap_or_default();
    let path_matched = paths_match(&local_paths, &trackfiles, config);
    let stats = artist.stats.clone().unwrap_or_default();

    Ok(LidarrMatchResponse {
        matched: true,
        match_type: Some(if path_matched { "path" } else { "name" }.to_string()),
        state: state_for(artist.monitored, artist_stats(&artist.stats)),
        lidarr_artist_id: Some(artist.id),
        lidarr_album_id: None,
        foreign_artist_id: artist.foreign_artist_id.clone(),
        foreign_album_id: None,
        monitored: Some(artist.monitored),
        track_count: Some(stats.track_count),
        track_file_count: Some(stats.track_file_count),
        local_song_count: count,
        local_artist_id: Some(local.id.clone()),
        local_album_id: None,
    })
}

async fn match_album(
    state: &AppState,
    config: &LidarrConfig,
    client: &LidarrClient,
    local: &crate::db::models::Album,
) -> FerrotuneApiResult<LidarrMatchResponse> {
    let count = lidarr_repo::song_count_for_album(&state.database, &local.id).await?;
    let Some(local_artist) = browse::get_artist_by_id(&state.database, &local.artist_id).await?
    else {
        return Ok(unmatched(None, Some(local.id.clone()), count));
    };
    let Some(artist) = find_lidarr_artist(client, &local_artist.name).await? else {
        return Ok(unmatched(
            Some(local_artist.id),
            Some(local.id.clone()),
            count,
        ));
    };
    let Some(album) = find_lidarr_album(client, artist.id, &local.name, local.year).await? else {
        return Ok(unmatched(
            Some(local_artist.id),
            Some(local.id.clone()),
            count,
        ));
    };

    let local_paths = lidarr_repo::song_paths_for_album(&state.database, &local.id).await?;
    let trackfiles = client
        .trackfiles_for_artist(artist.id)
        .await
        .unwrap_or_default()
        .into_iter()
        .filter(|trackfile| trackfile.album_id == album.id)
        .collect::<Vec<_>>();
    let path_matched = paths_match(&local_paths, &trackfiles, config);
    let stats = album.stats.clone().unwrap_or_default();

    Ok(LidarrMatchResponse {
        matched: true,
        match_type: Some(if path_matched { "path" } else { "name" }.to_string()),
        state: state_for(album.monitored, album_stats(&album.stats)),
        lidarr_artist_id: Some(artist.id),
        lidarr_album_id: Some(album.id),
        foreign_artist_id: artist.foreign_artist_id.clone(),
        foreign_album_id: album.foreign_album_id.clone(),
        monitored: Some(album.monitored),
        track_count: Some(stats.track_count),
        track_file_count: Some(stats.track_file_count),
        local_song_count: count,
        local_artist_id: Some(local_artist.id),
        local_album_id: Some(local.id.clone()),
    })
}

async fn match_song(
    state: &AppState,
    config: &LidarrConfig,
    client: &LidarrClient,
    song: &crate::db::models::Song,
) -> FerrotuneApiResult<LidarrMatchResponse> {
    let Some(album_id) = song.album_id.as_deref() else {
        return Ok(unmatched(Some(song.artist_id.clone()), None, 1));
    };
    let Some(album) = browse::get_album_by_id(&state.database, album_id).await? else {
        return Ok(unmatched(Some(song.artist_id.clone()), None, 1));
    };

    let mut result = match_album(state, config, client, &album).await?;
    result.local_song_count = 1;

    if let Some(lidarr_album_id) = result.lidarr_album_id {
        if let Some(lidarr_artist_id) = result.lidarr_artist_id {
            let song_path = lidarr_repo::song_full_path(&state.database, &song.id)
                .await?
                .map(|path| matching::normalize_path(&path));
            let trackfiles = client
                .trackfiles_for_artist(lidarr_artist_id)
                .await
                .unwrap_or_default();
            let path_matched = song_path.is_some_and(|song_path| {
                trackfiles.into_iter().any(|trackfile| {
                    trackfile.album_id == lidarr_album_id
                        && trackfile.path.as_deref().is_some_and(|path| {
                            matching::map_path(
                                path,
                                &config.path_lidarr_prefix,
                                &config.path_ferrotune_prefix,
                            )
                            .as_deref()
                                == Some(song_path.as_str())
                        })
                })
            });
            if path_matched {
                result.match_type = Some("path".to_string());
            }
        }
    }

    Ok(result)
}

// ============================================================================
// Removal helpers
// ============================================================================

struct RemovalTarget {
    entity_type: LidarrRemovalEntity,
    id: String,
    entity_name: String,
    song_ids: Vec<String>,
    total_size: i64,
    match_result: LidarrMatchResponse,
}

fn parse_removal_entity(value: &str) -> FerrotuneApiResult<LidarrRemovalEntity> {
    match value {
        "artist" => Ok(LidarrRemovalEntity::Artist),
        "album" => Ok(LidarrRemovalEntity::Album),
        "song" => Ok(LidarrRemovalEntity::Song),
        _ => Err(
            Error::InvalidRequest("entityType must be artist, album, or song".to_string()).into(),
        ),
    }
}

async fn resolve_removal_target(
    state: &AppState,
    config: &LidarrConfig,
    client: &LidarrClient,
    entity_type: LidarrRemovalEntity,
    id: &str,
) -> FerrotuneApiResult<RemovalTarget> {
    match entity_type {
        LidarrRemovalEntity::Artist => {
            let local = browse::get_artist_by_id(&state.database, id)
                .await?
                .ok_or_else(|| {
                    FerrotuneApiError::from(Error::NotFound("Artist not found".to_string()))
                })?;
            let match_result = match_artist(state, config, client, &local).await?;
            let targets = lidarr_repo::removal_targets_for_artist(&state.database, id).await?;
            Ok(RemovalTarget {
                entity_type,
                id: id.to_string(),
                entity_name: local.name,
                song_ids: targets.song_ids,
                total_size: targets.total_size,
                match_result,
            })
        }
        LidarrRemovalEntity::Album => {
            let local = browse::get_album_by_id(&state.database, id)
                .await?
                .ok_or_else(|| {
                    FerrotuneApiError::from(Error::NotFound("Album not found".to_string()))
                })?;
            let match_result = match_album(state, config, client, &local).await?;
            let targets = lidarr_repo::removal_targets_for_album(&state.database, id).await?;
            Ok(RemovalTarget {
                entity_type,
                id: id.to_string(),
                entity_name: local.name,
                song_ids: targets.song_ids,
                total_size: targets.total_size,
                match_result,
            })
        }
        LidarrRemovalEntity::Song => {
            let local = browse::get_song_by_id(&state.database, id)
                .await?
                .ok_or_else(|| {
                    FerrotuneApiError::from(Error::NotFound("Song not found".to_string()))
                })?;
            let match_result = match_song(state, config, client, &local).await?;
            let targets = lidarr_repo::removal_targets_for_song(&state.database, id).await?;
            Ok(RemovalTarget {
                entity_type,
                id: id.to_string(),
                entity_name: local.title,
                song_ids: targets.song_ids,
                total_size: targets.total_size,
                match_result,
            })
        }
    }
}

fn build_removal_preview(
    target: &RemovalTarget,
    config: &LidarrConfig,
    permanent_delete_allowed: bool,
) -> LidarrRemovalPreviewResponse {
    let matched = &target.match_result;
    let can_remove_from_lidarr = match target.entity_type {
        LidarrRemovalEntity::Artist => matched.lidarr_artist_id.is_some_and(|id| id > 0),
        LidarrRemovalEntity::Album => matched.lidarr_album_id.is_some_and(|id| id > 0),
        LidarrRemovalEntity::Song => false,
    };
    let path_matched = matched.match_type.as_deref() == Some("path");
    let can_delete_files = matched.matched && path_matched && !target.song_ids.is_empty();
    let file_deletion_blocked_reason = if !matched.matched {
        Some("This item is not linked to Lidarr.".to_string())
    } else if !path_matched {
        Some(
            "File paths do not confirm this match. Fix the Lidarr path mapping, or remove the Lidarr record only."
                .to_string(),
        )
    } else if target.song_ids.is_empty() {
        Some("No local songs found for this item.".to_string())
    } else {
        None
    };

    LidarrRemovalPreviewResponse {
        entity_type: target.entity_type.as_str().to_string(),
        id: target.id.clone(),
        entity_name: target.entity_name.clone(),
        matched: matched.matched,
        match_type: matched.match_type.clone(),
        state: matched.state.clone(),
        lidarr_artist_id: matched.lidarr_artist_id,
        lidarr_album_id: matched.lidarr_album_id,
        foreign_artist_id: matched.foreign_artist_id.clone(),
        foreign_album_id: matched.foreign_album_id.clone(),
        monitored: matched.monitored,
        local_song_count: target.song_ids.len() as i64,
        local_size_bytes: target.total_size,
        can_remove_from_lidarr,
        can_delete_files,
        file_deletion_blocked_reason,
        permanent_delete_allowed,
        default_add_import_list_exclusion: config.add_import_list_exclusion,
        album_may_be_readded: target.entity_type == LidarrRemovalEntity::Album
            && can_remove_from_lidarr,
    }
}

// ============================================================================
// Error mapping
// ============================================================================

impl From<LidarrError> for FerrotuneApiError {
    fn from(error: LidarrError) -> Self {
        match error {
            LidarrError::Disabled | LidarrError::NotConfigured => {
                FerrotuneApiError::from(Error::InvalidRequest(error.to_string()))
            }
            _ => FerrotuneApiError::from(Error::Upstream(error.to_string())),
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::lidarr::types::MediaCover;

    #[test]
    fn monitor_modes_map_to_lidarr_strings() {
        assert_eq!(LidarrMonitorMode::All.as_lidarr_str(), "all");
        assert_eq!(LidarrMonitorMode::Future.as_lidarr_str(), "future");
        assert_eq!(LidarrMonitorMode::Missing.as_lidarr_str(), "missing");
        assert_eq!(LidarrMonitorMode::Existing.as_lidarr_str(), "existing");
        assert_eq!(LidarrMonitorMode::Latest.as_lidarr_str(), "latest");
        assert_eq!(LidarrMonitorMode::First.as_lidarr_str(), "first");
        assert_eq!(LidarrMonitorMode::None.as_lidarr_str(), "none");
    }

    #[test]
    fn command_names_match_lidarr_commands() {
        assert_eq!(
            LidarrCommandKind::ArtistSearch.as_lidarr_str(),
            "ArtistSearch"
        );
        assert_eq!(
            LidarrCommandKind::AlbumSearch.as_lidarr_str(),
            "AlbumSearch"
        );
        assert_eq!(
            LidarrCommandKind::MissingAlbumSearch.as_lidarr_str(),
            "MissingAlbumSearch"
        );
    }

    #[test]
    fn state_prefers_unmonitored_then_completeness() {
        assert_eq!(
            state_for(false, Some((10, 10))).as_deref(),
            Some("unmonitored")
        );
        assert_eq!(state_for(true, Some((0, 10))).as_deref(), Some("missing"));
        assert_eq!(state_for(true, Some((5, 10))).as_deref(), Some("partial"));
        assert_eq!(state_for(true, Some((10, 10))).as_deref(), Some("complete"));
        assert_eq!(state_for(true, None), None);
    }

    #[test]
    fn picks_remote_cover_art_first() {
        let covers = [MediaCover {
            cover_type: Some("poster".to_string()),
            url: Some("/MediaCover/1/poster.jpg".to_string()),
            remote_url: Some("https://images.example/poster.jpg".to_string()),
        }];
        assert_eq!(
            covers[0].best_url(),
            Some("https://images.example/poster.jpg")
        );
    }

    #[test]
    fn finds_lidarr_year_from_release_date() {
        let album = AlbumResource {
            release_date: Some("1997-05-21T00:00:00Z".to_string()),
            ..Default::default()
        };
        assert_eq!(album.year(), Some(1997));
    }
}
