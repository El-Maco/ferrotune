// Many model structs are defined for completeness and future use
#![allow(dead_code)]

use chrono::{DateTime, Utc};
use serde::{Deserialize, Serialize};

#[derive(Debug, Clone, Serialize, Deserialize, sea_orm::FromQueryResult)]
pub struct User {
    pub id: i64,
    pub username: String,
    /// Argon2 hash of the password for direct password authentication
    pub password_hash: String,
    pub email: Option<String>,
    pub is_admin: bool,
    pub created_at: DateTime<Utc>,
}

#[derive(Debug, Clone, Serialize, Deserialize, sea_orm::FromQueryResult)]
pub struct Artist {
    pub id: String,
    pub name: String,
    pub sort_name: Option<String>,
    pub album_count: i64,
    pub song_count: i64,
    pub cover_art_hash: Option<String>,
}

#[derive(Debug, Clone, Serialize, Deserialize, sea_orm::FromQueryResult)]
pub struct Album {
    pub id: String,
    pub name: String,
    pub artist_id: String,
    pub artist_name: String,
    pub year: Option<i32>,
    pub genre: Option<String>,
    pub song_count: i64,
    pub duration: i64,
    pub created_at: DateTime<Utc>,
    pub cover_art_hash: Option<String>,
}

#[derive(Debug, Clone, Serialize, Deserialize, sea_orm::FromQueryResult)]
pub struct Song {
    pub id: String,
    pub title: String,
    pub album_id: Option<String>,
    pub album_name: Option<String>,
    pub artist_id: String,
    pub artist_name: String,
    pub track_number: Option<i32>,
    pub disc_number: i32,
    pub year: Option<i32>,
    pub genre: Option<String>,
    pub duration: i64,
    pub bitrate: Option<i32>,
    pub file_path: String,
    pub file_size: i64,
    pub file_format: String,
    pub created_at: DateTime<Utc>,
    pub updated_at: DateTime<Utc>,
    pub cover_art_hash: Option<String>,
    pub cover_art_width: Option<i32>,
    pub cover_art_height: Option<i32>,
    // ReplayGain values - original from file tags
    pub original_replaygain_track_gain: Option<f64>,
    pub original_replaygain_track_peak: Option<f64>,
    // ReplayGain values - computed by scanner via EBU R128 analysis
    pub computed_replaygain_track_gain: Option<f64>,
    pub computed_replaygain_track_peak: Option<f64>,
    // Optional fields populated via JOINs when needed
    /// Play count from scrobbles table (populated via JOIN)
    pub play_count: Option<i64>,
    /// Last played timestamp from scrobbles table (populated via JOIN)
    pub last_played: Option<DateTime<Utc>>,
    /// Starred timestamp from starred table (populated via JOIN)
    pub starred_at: Option<DateTime<Utc>>,
    /// Play starts count from listening_sessions table (populated via JOIN)
    pub play_starts: Option<i64>,
    /// Seconds the user spent listening (`repo::listening::listening_seconds_sql`
    /// or `attach_song_listening_time`)
    pub listening_seconds: Option<i64>,
    /// The user's like count (an `lk` JOIN or `song_likes::attach_song_likes`)
    pub like_count: Option<i64>,
    /// The user's newest like (same sources as `like_count`)
    pub last_liked: Option<DateTime<Utc>>,
}

/// Song with its music library enabled status
/// Used for playlist display where we want to show metadata even for songs from disabled libraries
#[derive(Debug, Clone, Serialize, Deserialize, sea_orm::FromQueryResult)]
pub struct SongWithLibraryStatus {
    pub id: String,
    pub title: String,
    pub album_id: Option<String>,
    pub album_name: Option<String>,
    pub artist_id: String,
    pub artist_name: String,
    pub track_number: Option<i32>,
    pub disc_number: i32,
    pub year: Option<i32>,
    pub genre: Option<String>,
    pub duration: i64,
    pub bitrate: Option<i32>,
    pub file_path: String,
    pub file_size: i64,
    pub file_format: String,
    pub created_at: DateTime<Utc>,
    pub updated_at: DateTime<Utc>,
    pub cover_art_hash: Option<String>,
    pub cover_art_width: Option<i32>,
    pub cover_art_height: Option<i32>,
    // ReplayGain values - original from file tags
    pub original_replaygain_track_gain: Option<f64>,
    pub original_replaygain_track_peak: Option<f64>,
    // ReplayGain values - computed by scanner via EBU R128 analysis
    pub computed_replaygain_track_gain: Option<f64>,
    pub computed_replaygain_track_peak: Option<f64>,
    /// Whether the music library this song belongs to is enabled
    pub library_enabled: bool,
    pub play_count: Option<i64>,
    pub last_played: Option<DateTime<Utc>>,
    pub starred_at: Option<DateTime<Utc>>,
    pub play_starts: Option<i64>,
    pub listening_seconds: Option<i64>,
    pub like_count: Option<i64>,
    pub last_liked: Option<DateTime<Utc>>,
}

impl SongWithLibraryStatus {
    /// Converts to a Song, discarding the library_enabled flag
    pub fn into_song(self) -> Song {
        Song {
            id: self.id,
            title: self.title,
            album_id: self.album_id,
            album_name: self.album_name,
            artist_id: self.artist_id,
            artist_name: self.artist_name,
            track_number: self.track_number,
            disc_number: self.disc_number,
            year: self.year,
            genre: self.genre,
            duration: self.duration,
            bitrate: self.bitrate,
            file_path: self.file_path,
            file_size: self.file_size,
            file_format: self.file_format,
            created_at: self.created_at,
            updated_at: self.updated_at,
            cover_art_hash: self.cover_art_hash,
            cover_art_width: self.cover_art_width,
            cover_art_height: self.cover_art_height,
            original_replaygain_track_gain: self.original_replaygain_track_gain,
            original_replaygain_track_peak: self.original_replaygain_track_peak,
            computed_replaygain_track_gain: self.computed_replaygain_track_gain,
            computed_replaygain_track_peak: self.computed_replaygain_track_peak,
            play_count: self.play_count,
            last_played: self.last_played,
            starred_at: self.starred_at,
            play_starts: self.play_starts,
            listening_seconds: self.listening_seconds,
            like_count: self.like_count,
            last_liked: self.last_liked,
        }
    }
}

/// Song with its music folder path for full filesystem path construction
#[derive(Debug, Clone, Serialize, Deserialize, sea_orm::FromQueryResult)]
pub struct SongWithFolder {
    pub id: String,
    pub title: String,
    pub album_id: Option<String>,
    pub album_name: Option<String>,
    pub artist_id: String,
    pub artist_name: String,
    pub track_number: Option<i32>,
    pub disc_number: i32,
    pub year: Option<i32>,
    pub genre: Option<String>,
    pub duration: i64,
    pub bitrate: Option<i32>,
    pub file_path: String,
    pub file_size: i64,
    pub file_format: String,
    pub created_at: DateTime<Utc>,
    pub updated_at: DateTime<Utc>,
    pub cover_art_hash: Option<String>,
    pub cover_art_width: Option<i32>,
    pub cover_art_height: Option<i32>,
    // ReplayGain values - original from file tags
    pub original_replaygain_track_gain: Option<f64>,
    pub original_replaygain_track_peak: Option<f64>,
    // ReplayGain values - computed by scanner via EBU R128 analysis
    pub computed_replaygain_track_gain: Option<f64>,
    pub computed_replaygain_track_peak: Option<f64>,
    /// The base path of the music folder this song belongs to
    pub folder_path: Option<String>,
    // Optional fields populated via JOINs when needed
    pub play_count: Option<i64>,
    pub last_played: Option<DateTime<Utc>>,
    pub starred_at: Option<DateTime<Utc>>,
    pub play_starts: Option<i64>,
    pub listening_seconds: Option<i64>,
    pub like_count: Option<i64>,
    pub last_liked: Option<DateTime<Utc>>,
}

impl SongWithFolder {
    /// Converts to a Song, discarding the folder_path
    pub fn into_song(self) -> Song {
        Song {
            id: self.id,
            title: self.title,
            album_id: self.album_id,
            album_name: self.album_name,
            artist_id: self.artist_id,
            artist_name: self.artist_name,
            track_number: self.track_number,
            disc_number: self.disc_number,
            year: self.year,
            genre: self.genre,
            duration: self.duration,
            bitrate: self.bitrate,
            file_path: self.file_path,
            file_size: self.file_size,
            file_format: self.file_format,
            created_at: self.created_at,
            updated_at: self.updated_at,
            cover_art_hash: self.cover_art_hash,
            cover_art_width: self.cover_art_width,
            cover_art_height: self.cover_art_height,
            original_replaygain_track_gain: self.original_replaygain_track_gain,
            original_replaygain_track_peak: self.original_replaygain_track_peak,
            computed_replaygain_track_gain: self.computed_replaygain_track_gain,
            computed_replaygain_track_peak: self.computed_replaygain_track_peak,
            play_count: self.play_count,
            last_played: self.last_played,
            starred_at: self.starred_at,
            play_starts: self.play_starts,
            listening_seconds: self.listening_seconds,
            like_count: self.like_count,
            last_liked: self.last_liked,
        }
    }

    /// Gets the full filesystem path if folder_path is available
    pub fn full_path(&self) -> Option<String> {
        self.folder_path
            .as_ref()
            .map(|fp| format!("{}/{}", fp, self.file_path))
    }
}

#[derive(Debug, Clone, Serialize, Deserialize, sea_orm::FromQueryResult)]
pub struct MusicFolder {
    pub id: i64,
    pub name: String,
    pub path: String,
    pub enabled: bool,
    pub watch_enabled: bool,
    pub last_scanned_at: Option<DateTime<Utc>>,
    pub scan_error: Option<String>,
}

#[derive(Debug, Clone, Serialize, Deserialize, sea_orm::FromQueryResult)]
pub struct Starred {
    pub user_id: i64,
    pub item_type: String,
    pub item_id: String,
    pub starred_at: DateTime<Utc>,
}

/// Item type for starred/ratings - provides type safety instead of string literals
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "lowercase")]
pub enum ItemType {
    Song,
    Album,
    Artist,
}

impl ItemType {
    pub fn as_str(&self) -> &'static str {
        match self {
            ItemType::Song => "song",
            ItemType::Album => "album",
            ItemType::Artist => "artist",
        }
    }
}

impl std::str::FromStr for ItemType {
    type Err = ();

    fn from_str(s: &str) -> Result<Self, Self::Err> {
        match s {
            "song" => Ok(ItemType::Song),
            "album" => Ok(ItemType::Album),
            "artist" => Ok(ItemType::Artist),
            _ => Err(()),
        }
    }
}

#[derive(Debug, Clone, Serialize, Deserialize, sea_orm::FromQueryResult)]
pub struct Playlist {
    pub id: String,
    pub name: String,
    pub comment: Option<String>,
    pub owner_id: i64,
    pub is_public: bool,
    pub song_count: i64,
    pub duration: i64,
    pub folder_id: Option<String>,
    pub position: i64,
    pub created_at: DateTime<Utc>,
    pub updated_at: DateTime<Utc>,
}

#[derive(Debug, Clone, Serialize, Deserialize, sea_orm::FromQueryResult)]
pub struct PlaylistFolder {
    pub id: String,
    pub name: String,
    pub parent_id: Option<String>,
    pub owner_id: i64,
    pub position: i64,
    pub created_at: DateTime<Utc>,
}

#[derive(Debug, Clone, Serialize, Deserialize, sea_orm::FromQueryResult)]
pub struct PlaylistSong {
    pub playlist_id: String,
    pub song_id: Option<String>,
    pub position: i64,
    pub missing_entry_data: Option<String>,
    /// Unique identifier for this playlist entry (stable across reordering)
    pub entry_id: Option<String>,
}

/// Data for a playlist entry that couldn't be matched to a library song
#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct MissingEntryData {
    /// Track title
    pub title: Option<String>,
    /// Artist name
    pub artist: Option<String>,
    /// Album name
    pub album: Option<String>,
    /// Duration in milliseconds (if known)
    pub duration: Option<i32>,
    /// Original raw line from the playlist file
    pub raw: String,
}

// ============================================================================
// Smart Playlists
// ============================================================================

/// Smart playlist - a dynamic playlist based on filter rules
#[derive(Debug, Clone, Serialize, Deserialize, sea_orm::FromQueryResult)]
pub struct SmartPlaylist {
    pub id: String,
    pub name: String,
    pub comment: Option<String>,
    pub owner_id: i64,
    pub is_public: bool,
    /// JSON-encoded filter rules
    pub rules_json: String,
    /// Sort field: 'playCount', 'lastPlayed', 'dateAdded', 'title', 'year', 'random', etc.
    pub sort_field: Option<String>,
    /// Sort direction: 'asc' or 'desc'
    pub sort_direction: Option<String>,
    /// Optional limit on number of songs
    pub max_songs: Option<i64>,
    /// Optional folder ID for organizing smart playlists
    pub folder_id: Option<String>,
    pub created_at: DateTime<Utc>,
    pub updated_at: DateTime<Utc>,
}

/// Filter rules for a smart playlist
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct SmartPlaylistRules {
    /// List of conditions to filter by
    pub conditions: Vec<SmartPlaylistCondition>,
    /// Logic for combining conditions: "and" or "or"
    #[serde(default = "default_logic")]
    pub logic: String,
}

fn default_logic() -> String {
    "and".to_string()
}

/// A single filter condition
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct SmartPlaylistCondition {
    /// Field to filter on: 'year', 'genre', 'playCount', 'lastPlayed', 'dateAdded', 'starred', 'artist', 'album', etc.
    pub field: String,
    /// Comparison operator: 'eq', 'neq', 'gt', 'gte', 'lt', 'lte', 'contains', 'within'
    pub operator: String,
    /// Value to compare against (type depends on field/operator)
    pub value: serde_json::Value,
}

#[derive(Debug, Clone, Serialize, Deserialize, sea_orm::FromQueryResult)]
pub struct Scrobble {
    pub id: i64,
    pub user_id: i64,
    pub song_id: String,
    pub played_at: DateTime<Utc>,
    pub submission: bool,
}

#[derive(Debug, Clone, Serialize, Deserialize, sea_orm::FromQueryResult)]
pub struct UserPreferences {
    pub user_id: i64,
    pub accent_color: String,
    pub custom_accent_hue: Option<f64>,
    pub custom_accent_lightness: Option<f64>,
    pub custom_accent_chroma: Option<f64>,
    pub preferences_json: String,
    pub updated_at: DateTime<Utc>,
}

/// Queue source type - determines where the queue came from
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize, Default)]
#[serde(rename_all = "lowercase")]
pub enum QueueSourceType {
    Library,
    Album,
    Artist,
    Playlist,
    SmartPlaylist,
    Genre,
    Search,
    Favorites,
    History,
    Directory,
    /// Non-recursive directory - only files in the current folder, not subfolders
    DirectoryFlat,
    /// Song radio - similar songs based on bliss audio analysis
    SongRadio,
    /// Album list - songs from albums matching a list type (newest, frequent, recent, random, etc.)
    AlbumList,
    /// Continue listening - recently played albums and playlists merged by last played time
    ContinueListening,
    /// Forgotten favorites - songs with high play counts not played recently
    ForgottenFavorites,
    /// Most played recently - songs with the most recent-window scrobbles
    MostPlayedRecently,
    /// Most liked - the user's liked songs, most likes first
    MostLiked,
    /// Similar tracks - songs acoustically similar to the user's listening history
    SimilarTracks,
    #[default]
    Other,
}

impl QueueSourceType {
    pub fn as_str(&self) -> &'static str {
        match self {
            QueueSourceType::Library => "library",
            QueueSourceType::Album => "album",
            QueueSourceType::Artist => "artist",
            QueueSourceType::Playlist => "playlist",
            QueueSourceType::Genre => "genre",
            QueueSourceType::Search => "search",
            QueueSourceType::Favorites => "favorites",
            QueueSourceType::History => "history",
            QueueSourceType::Directory => "directory",
            QueueSourceType::DirectoryFlat => "directoryFlat",
            QueueSourceType::SmartPlaylist => "smartPlaylist",
            QueueSourceType::SongRadio => "songRadio",
            QueueSourceType::AlbumList => "albumList",
            QueueSourceType::ContinueListening => "continueListening",
            QueueSourceType::ForgottenFavorites => "forgottenFavorites",
            QueueSourceType::MostPlayedRecently => "mostPlayedRecently",
            QueueSourceType::MostLiked => "mostLiked",
            QueueSourceType::SimilarTracks => "similarTracks",
            QueueSourceType::Other => "other",
        }
    }
}

impl std::str::FromStr for QueueSourceType {
    type Err = String;

    fn from_str(s: &str) -> Result<Self, Self::Err> {
        match s {
            "library" => Ok(QueueSourceType::Library),
            "album" => Ok(QueueSourceType::Album),
            "artist" => Ok(QueueSourceType::Artist),
            "playlist" => Ok(QueueSourceType::Playlist),
            "smartPlaylist" => Ok(QueueSourceType::SmartPlaylist),
            "genre" => Ok(QueueSourceType::Genre),
            "search" => Ok(QueueSourceType::Search),
            "favorites" => Ok(QueueSourceType::Favorites),
            "history" => Ok(QueueSourceType::History),
            "directory" => Ok(QueueSourceType::Directory),
            "directoryFlat" => Ok(QueueSourceType::DirectoryFlat),
            "songRadio" => Ok(QueueSourceType::SongRadio),
            "albumList" => Ok(QueueSourceType::AlbumList),
            "continueListening" => Ok(QueueSourceType::ContinueListening),
            "forgottenFavorites" => Ok(QueueSourceType::ForgottenFavorites),
            "mostPlayedRecently" => Ok(QueueSourceType::MostPlayedRecently),
            "mostLiked" => Ok(QueueSourceType::MostLiked),
            "similarTracks" => Ok(QueueSourceType::SimilarTracks),
            "other" => Ok(QueueSourceType::Other),
            _ => Err(format!("Unknown queue source type: {s}")),
        }
    }
}

/// Repeat mode for queue playback
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize, Default)]
#[serde(rename_all = "lowercase")]
pub enum RepeatMode {
    #[default]
    Off,
    All,
    One,
}

impl RepeatMode {
    pub fn as_str(&self) -> &'static str {
        match self {
            RepeatMode::Off => "off",
            RepeatMode::All => "all",
            RepeatMode::One => "one",
        }
    }
}

impl std::str::FromStr for RepeatMode {
    type Err = String;

    fn from_str(s: &str) -> Result<Self, Self::Err> {
        match s {
            "off" => Ok(RepeatMode::Off),
            "all" => Ok(RepeatMode::All),
            "one" => Ok(RepeatMode::One),
            _ => Err(format!("Unknown repeat mode: {s}")),
        }
    }
}

/// A playback session — one per user, acts as a persistent queue container.
/// Multiple clients connect to the same session; ownership tracked via owner_client_id.
#[derive(Debug, Clone, Serialize, Deserialize, sea_orm::FromQueryResult)]
pub struct PlaybackSession {
    pub id: String,
    pub user_id: i64,
    pub name: String,
    pub client_name: String,
    pub is_playing: bool,
    pub current_song_id: Option<String>,
    pub current_song_title: Option<String>,
    pub current_song_artist: Option<String>,
    pub last_heartbeat: DateTime<Utc>,
    pub created_at: DateTime<Utc>,
    pub owner_client_id: Option<String>,
    pub owner_client_name: String,
    pub last_playing_at: Option<DateTime<Utc>>,
}

/// Server-side play queue state
/// Server-side play queue state.
///
/// **Canonical position source:** `current_index` + `position_ms` are the single
/// source of truth for playback position. The `playback_sessions` table stores
/// display metadata (song title/artist) and heartbeat timestamps, but position
/// data there is derived/ephemeral. SSE events broadcast position changes but
/// are not authoritative. Clients should always reconcile against the queue.
#[derive(Debug, Clone, Serialize, Deserialize, sea_orm::FromQueryResult)]
pub struct PlayQueue {
    pub user_id: i64,
    pub source_type: String,
    pub source_id: Option<String>,
    pub source_name: Option<String>,
    /// Canonical: current track index (in shuffled space if is_shuffled)
    pub current_index: i64,
    pub position_ms: i64,
    pub is_shuffled: bool,
    pub shuffle_seed: Option<i64>,
    pub shuffle_indices_json: Option<String>,
    pub repeat_mode: String,
    pub filters_json: Option<String>,
    pub sort_json: Option<String>,
    pub created_at: DateTime<Utc>,
    pub updated_at: DateTime<Utc>,
    pub changed_by: String,
    /// Total count of songs in the queue (for lazy queues)
    pub total_count: Option<i64>,
    /// Whether this queue uses lazy materialization
    pub is_lazy: bool,
    /// Explicit song IDs for non-reconstructable queues (history, custom)
    pub song_ids_json: Option<String>,
    /// Unique identifier for this queue instance (UUID, generated on each queue start)
    pub instance_id: Option<String>,
    /// Playback session this queue belongs to
    pub session_id: Option<String>,
    /// Optimistic concurrency version counter, incremented on each mutation
    pub version: i64,
    /// Which runtime surface created this queue.
    pub source_api: String,
}

impl PlayQueue {
    /// Get the source type as an enum
    pub fn source_type_enum(&self) -> QueueSourceType {
        self.source_type.parse().unwrap_or_default()
    }

    /// Get the repeat mode as an enum
    pub fn repeat_mode_enum(&self) -> RepeatMode {
        self.repeat_mode.parse().unwrap_or_default()
    }

    /// Parse shuffle indices from JSON
    pub fn shuffle_indices(&self) -> Option<Vec<usize>> {
        self.shuffle_indices_json
            .as_ref()
            .and_then(|json| serde_json::from_str(json).ok())
    }

    /// Parse song IDs from JSON (for explicit ID queues)
    pub fn parse_song_ids(&self) -> Option<Vec<String>> {
        self.song_ids_json
            .as_ref()
            .and_then(|json| serde_json::from_str(json).ok())
    }
}

/// Queue entry - a song in the queue at a specific position
#[derive(Debug, Clone, Serialize, Deserialize, sea_orm::FromQueryResult)]
pub struct PlayQueueEntry {
    pub user_id: i64,
    pub song_id: String,
    pub queue_position: i64,
    /// Unique identifier for this queue entry (allows same song multiple times)
    pub entry_id: String,
    /// Original playlist entry_id when queue was materialized from a playlist
    pub source_entry_id: Option<String>,
}

/// A song in the user's "up next" queue that hasn't played yet.
#[derive(Debug, Clone, Serialize, Deserialize, sea_orm::FromQueryResult)]
pub struct PlayQueueUpNext {
    pub entry_id: String,
    pub song_id: String,
    pub sequence: i64,
}

/// Queue entry with full song data - for API responses
#[derive(Debug, Clone, Serialize, Deserialize, sea_orm::FromQueryResult)]
pub struct QueueEntryWithSong {
    /// Unique identifier for this queue entry
    pub entry_id: String,
    /// Original playlist entry_id when queue was materialized from a playlist
    pub source_entry_id: Option<String>,
    /// Position in the queue
    pub queue_position: i64,
    /// Song ID
    pub id: String,
    pub title: String,
    pub album_id: Option<String>,
    pub album_name: Option<String>,
    pub artist_id: String,
    pub artist_name: String,
    pub track_number: Option<i32>,
    pub disc_number: i32,
    pub year: Option<i32>,
    pub genre: Option<String>,
    pub duration: i64,
    pub bitrate: Option<i32>,
    pub file_path: String,
    pub file_size: i64,
    pub file_format: String,
    pub created_at: DateTime<Utc>,
    pub updated_at: DateTime<Utc>,
    pub play_count: Option<i64>,
    pub last_played: Option<DateTime<Utc>>,
    pub starred_at: Option<DateTime<Utc>>,
    pub cover_art_hash: Option<String>,
    pub cover_art_width: Option<i32>,
    pub cover_art_height: Option<i32>,
    // ReplayGain values - original from file tags
    pub original_replaygain_track_gain: Option<f64>,
    pub original_replaygain_track_peak: Option<f64>,
    // ReplayGain values - computed by scanner via EBU R128 analysis
    pub computed_replaygain_track_gain: Option<f64>,
    pub computed_replaygain_track_peak: Option<f64>,
}

// ============================================================================
// User Management Models
// ============================================================================

/// User with library access information
#[derive(Debug, Clone, Serialize, Deserialize, sea_orm::FromQueryResult)]
pub struct UserLibraryAccess {
    pub user_id: i64,
    pub music_folder_id: i64,
    pub created_at: DateTime<Utc>,
}

/// Playlist share record
#[derive(Debug, Clone, Serialize, Deserialize, sea_orm::FromQueryResult)]
pub struct PlaylistShare {
    pub playlist_id: String,
    pub shared_with_user_id: i64,
    pub can_edit: bool,
    pub created_at: DateTime<Utc>,
}

// ============================================================================
// Tagger Models
// ============================================================================

/// Tagger session - stores per-user tagger state
#[derive(Debug, Clone, Serialize, Deserialize, sea_orm::FromQueryResult)]
pub struct TaggerSession {
    pub id: i64,
    pub user_id: i64,
    pub active_rename_script_id: Option<String>,
    pub active_tag_script_id: Option<String>,
    pub target_library_id: Option<String>,
    /// JSON array of visible column names
    pub visible_columns: String,
    /// JSON object of column widths
    pub column_widths: String,
    pub file_column_width: i64,
    pub show_library_prefix: bool,
    pub show_computed_path: bool,
    pub details_panel_open: bool,
    /// How to handle dangerous characters: 'ignore', 'strip', or 'replace'
    pub dangerous_char_mode: String,
    /// Character to replace dangerous characters with
    pub dangerous_char_replacement: String,
    pub created_at: DateTime<Utc>,
    pub updated_at: DateTime<Utc>,
}

/// Track in a tagger session
#[derive(Debug, Clone, Serialize, Deserialize, sea_orm::FromQueryResult)]
pub struct TaggerSessionTrack {
    pub id: i64,
    pub session_id: i64,
    pub track_id: String,
    /// 'library' or 'staged'
    pub track_type: String,
    pub position: i64,
}

/// Pending edit for a track in a tagger session
#[derive(Debug, Clone, Serialize, Deserialize, sea_orm::FromQueryResult)]
pub struct TaggerPendingEdit {
    pub id: i64,
    pub session_id: i64,
    pub track_id: String,
    /// 'library' or 'staged'
    pub track_type: String,
    /// JSON object of edited tags
    pub edited_tags: String,
    pub computed_path: Option<String>,
    pub cover_art_removed: bool,
    /// Cover art as raw binary data
    #[serde(skip)]
    pub cover_art_data: Option<Vec<u8>>,
    /// MIME type for cover art (e.g., 'image/jpeg')
    pub cover_art_mime_type: Option<String>,
    pub created_at: DateTime<Utc>,
    pub updated_at: DateTime<Utc>,
}

/// User script for tagger
#[derive(Debug, Clone, Serialize, Deserialize, sea_orm::FromQueryResult)]
pub struct TaggerScript {
    pub id: String,
    pub user_id: i64,
    pub name: String,
    /// 'rename' or 'tags'
    pub script_type: String,
    pub script: String,
    pub position: i64,
    pub created_at: DateTime<Utc>,
    pub updated_at: DateTime<Utc>,
}
