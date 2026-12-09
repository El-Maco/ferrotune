//! Database lookups used when correlating Ferrotune entities with Lidarr.
//!
//! Lidarr matching happens on demand; these helpers keep the API handlers out
//! of the query builder.

use sea_orm::sea_query::{Expr, ExprTrait, Func};
use sea_orm::{
    ColumnTrait, EntityTrait, FromQueryResult, JoinType, PaginatorTrait, QueryFilter, QuerySelect,
    RelationTrait,
};

use crate::db::entity;
use crate::db::Database;
use crate::error::Result;

/// Find a local artist by case-insensitive exact name.
pub async fn find_artist_by_name(
    database: &Database,
    name: &str,
) -> Result<Option<entity::artists::Model>> {
    if name.trim().is_empty() {
        return Ok(None);
    }

    entity::artists::Entity::find()
        .filter(
            Expr::expr(Func::lower(Expr::col(entity::artists::Column::Name)))
                .eq(name.trim().to_lowercase()),
        )
        .one(database.conn())
        .await
        .map_err(Into::into)
}

/// Find a local album by case-insensitive exact name inside a matched artist.
pub async fn find_album_by_name_and_artist(
    database: &Database,
    album_name: &str,
    artist_id: &str,
) -> Result<Option<entity::albums::Model>> {
    if album_name.trim().is_empty() {
        return Ok(None);
    }

    entity::albums::Entity::find()
        .filter(
            Expr::expr(Func::lower(Expr::col(entity::albums::Column::Name)))
                .eq(album_name.trim().to_lowercase()),
        )
        .filter(entity::albums::Column::ArtistId.eq(artist_id.to_string()))
        .one(database.conn())
        .await
        .map_err(Into::into)
}

#[derive(Debug, FromQueryResult)]
struct SongPathRow {
    file_path: String,
    folder_path: String,
}

fn compose_full_path(folder_path: &str, file_path: &str) -> String {
    let file_path = file_path.trim();
    if file_path.starts_with('/') || file_path.contains(":\\") {
        return file_path.to_string();
    }
    format!(
        "{}/{}",
        folder_path.trim_end_matches('/'),
        file_path.trim_start_matches('/')
    )
}

async fn full_paths(
    database: &Database,
    filter: sea_orm::sea_query::SimpleExpr,
) -> Result<Vec<String>> {
    let rows = entity::songs::Entity::find()
        .select_only()
        .column(entity::songs::Column::FilePath)
        .column_as(entity::music_folders::Column::Path, "folder_path")
        .join(
            JoinType::InnerJoin,
            entity::songs::Relation::MusicFolders.def(),
        )
        .filter(filter)
        .into_model::<SongPathRow>()
        .all(database.conn())
        .await?;

    Ok(rows
        .into_iter()
        .map(|row| compose_full_path(&row.folder_path, &row.file_path))
        .collect())
}

/// Full filesystem paths for every song by an artist, used to confirm a path
/// match. The database stores paths relative to the music folder, so the join
/// composes the path Ferrotune actually sees on disk.
pub async fn song_paths_for_artist(database: &Database, artist_id: &str) -> Result<Vec<String>> {
    full_paths(
        database,
        entity::songs::Column::ArtistId.eq(artist_id.to_string()),
    )
    .await
}

/// Full filesystem paths for every song on an album.
pub async fn song_paths_for_album(database: &Database, album_id: &str) -> Result<Vec<String>> {
    full_paths(
        database,
        entity::songs::Column::AlbumId.eq(album_id.to_string()),
    )
    .await
}

/// Full filesystem path for a single song.
pub async fn song_full_path(database: &Database, song_id: &str) -> Result<Option<String>> {
    let row = entity::songs::Entity::find()
        .select_only()
        .column(entity::songs::Column::FilePath)
        .column_as(entity::music_folders::Column::Path, "folder_path")
        .join(
            JoinType::InnerJoin,
            entity::songs::Relation::MusicFolders.def(),
        )
        .filter(entity::songs::Column::Id.eq(song_id.to_string()))
        .into_model::<SongPathRow>()
        .one(database.conn())
        .await?;

    Ok(row.map(|row| compose_full_path(&row.folder_path, &row.file_path)))
}

pub async fn song_count_for_artist(database: &Database, artist_id: &str) -> Result<i64> {
    entity::songs::Entity::find()
        .filter(entity::songs::Column::ArtistId.eq(artist_id.to_string()))
        .count(database.conn())
        .await
        .map(|count| count as i64)
        .map_err(Into::into)
}

pub async fn song_count_for_album(database: &Database, album_id: &str) -> Result<i64> {
    entity::songs::Entity::find()
        .filter(entity::songs::Column::AlbumId.eq(album_id.to_string()))
        .count(database.conn())
        .await
        .map(|count| count as i64)
        .map_err(Into::into)
}

/// Local songs that a Lidarr removal applies to, with their size on disk.
#[derive(Debug, Clone, Default)]
pub struct RemovalSongTargets {
    pub song_ids: Vec<String>,
    pub total_size: i64,
}

#[derive(Debug, FromQueryResult)]
struct SongTargetRow {
    id: String,
    file_size: i64,
}

async fn removal_targets(
    database: &Database,
    filter: sea_orm::sea_query::SimpleExpr,
) -> Result<RemovalSongTargets> {
    let rows = entity::songs::Entity::find()
        .select_only()
        .column(entity::songs::Column::Id)
        .column(entity::songs::Column::FileSize)
        .filter(filter)
        .into_model::<SongTargetRow>()
        .all(database.conn())
        .await?;

    Ok(RemovalSongTargets {
        total_size: rows.iter().map(|row| row.file_size).sum(),
        song_ids: rows.into_iter().map(|row| row.id).collect(),
    })
}

pub async fn removal_targets_for_artist(
    database: &Database,
    artist_id: &str,
) -> Result<RemovalSongTargets> {
    removal_targets(
        database,
        entity::songs::Column::ArtistId.eq(artist_id.to_string()),
    )
    .await
}

pub async fn removal_targets_for_album(
    database: &Database,
    album_id: &str,
) -> Result<RemovalSongTargets> {
    removal_targets(
        database,
        entity::songs::Column::AlbumId.eq(album_id.to_string()),
    )
    .await
}

pub async fn removal_targets_for_song(
    database: &Database,
    song_id: &str,
) -> Result<RemovalSongTargets> {
    removal_targets(database, entity::songs::Column::Id.eq(song_id.to_string())).await
}

/// Whether a full Ferrotune path resolves to a song row. Used by the Settings
/// path-mapping test so an incorrect container prefix is caught immediately.
pub async fn song_exists_at_full_path(database: &Database, full_path: &str) -> Result<bool> {
    let normalized = crate::lidarr::matching::normalize_path(full_path);
    let folders = entity::music_folders::Entity::find()
        .all(database.conn())
        .await?;

    for folder in folders {
        let folder_path = crate::lidarr::matching::normalize_path(&folder.path);
        let relative = if normalized == folder_path {
            String::new()
        } else if let Some(rest) = normalized.strip_prefix(&format!("{folder_path}/")) {
            rest.to_string()
        } else {
            continue;
        };

        let exists = entity::songs::Entity::find()
            .filter(entity::songs::Column::MusicFolderId.eq(folder.id))
            .filter(entity::songs::Column::FilePath.eq(relative))
            .count(database.conn())
            .await?;
        if exists > 0 {
            return Ok(true);
        }
    }

    // Older rows may store absolute paths directly.
    let absolute = entity::songs::Entity::find()
        .filter(entity::songs::Column::FilePath.eq(normalized))
        .count(database.conn())
        .await?;
    Ok(absolute > 0)
}
