//! Minimal typed client for the Lidarr v1 API.
//!
//! Requests are made only on demand. GET responses are cached in-process for a
//! short time (search lookups, artist/album lists, track files) so typing in
//! the search box does not hammer Lidarr or MusicBrainz. Mutations clear the
//! cache. There is no background polling.

use std::collections::HashMap;
use std::sync::{Mutex, OnceLock};
use std::time::{Duration, Instant};

use reqwest::{Method, StatusCode};
use serde::de::DeserializeOwned;
use serde_json::{json, Value};

use crate::lidarr::types::{
    AlbumResource, ArtistResource, CommandResource, ProfileResource, RootFolderResource,
    SystemStatusResource, TrackFileResource,
};

pub const LOOKUP_TTL: Duration = Duration::from_secs(300);
pub const LIST_TTL: Duration = Duration::from_secs(30);
pub const STATUS_TTL: Duration = Duration::from_secs(30);
const MAX_CACHE_ENTRIES: usize = 512;

#[derive(Debug, thiserror::Error)]
pub enum LidarrError {
    #[error("Lidarr integration is disabled")]
    Disabled,
    #[error("Lidarr integration is not configured")]
    NotConfigured,
    #[error("Lidarr request failed: {0}")]
    Request(String),
    #[error("Lidarr rejected the API key")]
    Unauthorized,
    #[error("Lidarr returned an error ({status}): {message}")]
    Api { status: u16, message: String },
    #[error("Could not parse Lidarr response: {0}")]
    Decode(String),
}

#[derive(Debug, Clone)]
struct CachedValue {
    value: Value,
    expires_at: Instant,
}

#[derive(Debug, Default)]
pub struct LidarrCache {
    entries: Mutex<HashMap<String, CachedValue>>,
}

impl LidarrCache {
    fn get(&self, key: &str) -> Option<Value> {
        let mut entries = self
            .entries
            .lock()
            .unwrap_or_else(|poisoned| poisoned.into_inner());
        match entries.get(key) {
            Some(entry) if entry.expires_at > Instant::now() => Some(entry.value.clone()),
            Some(_) => {
                entries.remove(key);
                None
            }
            None => None,
        }
    }

    fn set(&self, key: String, value: Value, ttl: Duration) {
        if ttl.is_zero() {
            return;
        }
        let mut entries = self
            .entries
            .lock()
            .unwrap_or_else(|poisoned| poisoned.into_inner());
        if entries.len() >= MAX_CACHE_ENTRIES {
            let now = Instant::now();
            entries.retain(|_, entry| entry.expires_at > now);
            if entries.len() >= MAX_CACHE_ENTRIES {
                entries.clear();
            }
        }
        entries.insert(
            key,
            CachedValue {
                value,
                expires_at: Instant::now() + ttl,
            },
        );
    }

    pub fn invalidate_all(&self) {
        self.entries
            .lock()
            .unwrap_or_else(|poisoned| poisoned.into_inner())
            .clear();
    }
}

pub fn cache() -> &'static LidarrCache {
    static CACHE: OnceLock<LidarrCache> = OnceLock::new();
    CACHE.get_or_init(LidarrCache::default)
}

#[derive(Debug, Clone)]
pub struct LidarrClient {
    base_url: String,
    api_key: String,
    api_key_fingerprint: String,
    http: reqwest::Client,
}

impl LidarrClient {
    pub fn new(url: &str, api_key: &str) -> Result<Self, LidarrError> {
        let base_url = normalize_url(url).ok_or_else(|| {
            LidarrError::Request("Lidarr URL must start with http:// or https://".to_string())
        })?;
        let http = reqwest::Client::builder()
            .timeout(Duration::from_secs(20))
            .user_agent(format!("ferrotune/{}", env!("CARGO_PKG_VERSION")))
            .build()
            .map_err(|error| LidarrError::Request(error.to_string()))?;

        Ok(Self {
            base_url,
            api_key: api_key.trim().to_string(),
            api_key_fingerprint: blake3::hash(api_key.trim().as_bytes()).to_hex().to_string(),
            http,
        })
    }

    fn api_url(&self, path: &str) -> String {
        format!("{}/api/v1{}", self.base_url, path)
    }

    fn cache_key(&self, path: &str, query: &[(String, String)]) -> String {
        let mut pairs = query.to_vec();
        pairs.sort();
        let query = pairs
            .into_iter()
            .map(|(key, value)| format!("{key}={value}"))
            .collect::<Vec<_>>()
            .join("&");
        format!(
            "{}|{}|{}?{}",
            self.base_url, self.api_key_fingerprint, path, query
        )
    }

    async fn get_value(
        &self,
        path: &str,
        query: Vec<(String, String)>,
        ttl: Duration,
    ) -> Result<Value, LidarrError> {
        self.get_value_with_timeout(path, query, ttl, None).await
    }

    async fn get_value_with_timeout(
        &self,
        path: &str,
        query: Vec<(String, String)>,
        ttl: Duration,
        timeout: Option<Duration>,
    ) -> Result<Value, LidarrError> {
        let key = self.cache_key(path, &query);
        if let Some(cached) = cache().get(&key) {
            return Ok(cached);
        }

        let mut request = self
            .http
            .get(self.api_url(path))
            .header("X-Api-Key", &self.api_key)
            .query(&query);
        if let Some(timeout) = timeout {
            request = request.timeout(timeout);
        }
        let response = request
            .send()
            .await
            .map_err(|error| LidarrError::Request(error.to_string()))?;

        let value = self
            .parse_response(response)
            .await?
            .ok_or_else(|| LidarrError::Decode("Lidarr returned an empty response".to_string()))?;
        cache().set(key, value.clone(), ttl);
        Ok(value)
    }

    async fn send(
        &self,
        method: Method,
        path: &str,
        body: Option<&Value>,
    ) -> Result<Option<Value>, LidarrError> {
        let mut request = self
            .http
            .request(method, self.api_url(path))
            .header("X-Api-Key", &self.api_key);
        if let Some(body) = body {
            request = request.json(body);
        }

        let response = request
            .send()
            .await
            .map_err(|error| LidarrError::Request(error.to_string()))?;
        let value = self.parse_response(response).await?;
        cache().invalidate_all();
        Ok(value)
    }

    async fn send_with_query(
        &self,
        method: Method,
        path: &str,
        query: Vec<(String, String)>,
    ) -> Result<(), LidarrError> {
        let response = self
            .http
            .request(method, self.api_url(path))
            .header("X-Api-Key", &self.api_key)
            .query(&query)
            .send()
            .await
            .map_err(|error| LidarrError::Request(error.to_string()))?;
        self.parse_response(response).await?;
        cache().invalidate_all();
        Ok(())
    }

    async fn parse_response(
        &self,
        response: reqwest::Response,
    ) -> Result<Option<Value>, LidarrError> {
        let status = response.status();
        let text = response
            .text()
            .await
            .map_err(|error| LidarrError::Request(error.to_string()))?;

        if status == StatusCode::UNAUTHORIZED || status == StatusCode::FORBIDDEN {
            return Err(LidarrError::Unauthorized);
        }
        if !status.is_success() {
            return Err(LidarrError::Api {
                status: status.as_u16(),
                message: error_message(&text),
            });
        }
        if text.trim().is_empty() {
            return Ok(None);
        }

        serde_json::from_str::<Value>(&text)
            .map(Some)
            .map_err(|error| LidarrError::Decode(error.to_string()))
    }

    async fn get<T: DeserializeOwned>(
        &self,
        path: &str,
        query: Vec<(String, String)>,
        ttl: Duration,
    ) -> Result<T, LidarrError> {
        let value = self.get_value(path, query, ttl).await?;
        serde_json::from_value(value).map_err(|error| LidarrError::Decode(error.to_string()))
    }

    async fn send_json<T: DeserializeOwned>(
        &self,
        method: Method,
        path: &str,
        body: Option<&Value>,
    ) -> Result<T, LidarrError> {
        let value = self
            .send(method, path, body)
            .await?
            .ok_or_else(|| LidarrError::Decode("Lidarr returned an empty response".to_string()))?;
        serde_json::from_value(value).map_err(|error| LidarrError::Decode(error.to_string()))
    }

    // ------------------------------------------------------------------
    // Connection / profiles
    // ------------------------------------------------------------------

    pub async fn system_status(&self, ttl: Duration) -> Result<SystemStatusResource, LidarrError> {
        self.get("/system/status", Vec::new(), ttl).await
    }

    /// Faster status probe used by the UI feature gate. A down or unreachable
    /// Lidarr must not make admin pages hang for the full command timeout.
    pub async fn system_status_fast(&self) -> Result<SystemStatusResource, LidarrError> {
        let value = self
            .get_value_with_timeout(
                "/system/status",
                Vec::new(),
                STATUS_TTL,
                Some(Duration::from_secs(5)),
            )
            .await?;
        serde_json::from_value(value).map_err(|error| LidarrError::Decode(error.to_string()))
    }

    pub async fn quality_profiles(&self) -> Result<Vec<ProfileResource>, LidarrError> {
        self.get("/qualityprofile", Vec::new(), LOOKUP_TTL).await
    }

    pub async fn metadata_profiles(&self) -> Result<Vec<ProfileResource>, LidarrError> {
        self.get("/metadataprofile", Vec::new(), LOOKUP_TTL).await
    }

    pub async fn root_folders(&self) -> Result<Vec<RootFolderResource>, LidarrError> {
        self.get("/rootfolder", Vec::new(), LOOKUP_TTL).await
    }

    // ------------------------------------------------------------------
    // Lookup / library reads
    // ------------------------------------------------------------------

    pub async fn lookup_artists(&self, term: &str) -> Result<Vec<ArtistResource>, LidarrError> {
        self.get(
            "/artist/lookup",
            vec![("term".to_string(), term.to_string())],
            LOOKUP_TTL,
        )
        .await
    }

    pub async fn lookup_artists_value(&self, term: &str) -> Result<Vec<Value>, LidarrError> {
        self.get(
            "/artist/lookup",
            vec![("term".to_string(), term.to_string())],
            LOOKUP_TTL,
        )
        .await
    }

    pub async fn lookup_albums(&self, term: &str) -> Result<Vec<AlbumResource>, LidarrError> {
        self.get(
            "/album/lookup",
            vec![("term".to_string(), term.to_string())],
            LOOKUP_TTL,
        )
        .await
    }

    pub async fn list_artists(&self) -> Result<Vec<ArtistResource>, LidarrError> {
        self.get("/artist", Vec::new(), LIST_TTL).await
    }

    pub async fn list_albums_for_artist(
        &self,
        artist_id: i64,
    ) -> Result<Vec<AlbumResource>, LidarrError> {
        self.get(
            "/album",
            vec![("artistId".to_string(), artist_id.to_string())],
            LIST_TTL,
        )
        .await
    }

    pub async fn trackfiles_for_artist(
        &self,
        artist_id: i64,
    ) -> Result<Vec<TrackFileResource>, LidarrError> {
        self.get(
            "/trackfile",
            vec![("artistId".to_string(), artist_id.to_string())],
            LIST_TTL,
        )
        .await
    }

    pub async fn lookup_artist_by_foreign_id(
        &self,
        foreign_artist_id: &str,
        fallback_name: Option<&str>,
    ) -> Result<Option<ArtistResource>, LidarrError> {
        let mut results = self
            .lookup_artists(&format!("lidarr:{foreign_artist_id}"))
            .await?;
        if results.is_empty() {
            results = self.lookup_artists(foreign_artist_id).await?;
        }
        if results.is_empty() {
            if let Some(name) = fallback_name.filter(|name| !name.trim().is_empty()) {
                results = self.lookup_artists(name).await?;
            }
        }

        Ok(results.into_iter().find(|artist| {
            artist
                .foreign_artist_id
                .as_deref()
                .is_some_and(|id| id.eq_ignore_ascii_case(foreign_artist_id))
        }))
    }

    /// Raw lookup result used when adding an artist. Lidarr expects the
    /// resource returned by lookup (with its metadata links) plus our
    /// defaults, so keeping the object intact is safer than rebuilding it.
    pub async fn lookup_artist_value_by_foreign_id(
        &self,
        foreign_artist_id: &str,
        fallback_name: Option<&str>,
    ) -> Result<Option<Value>, LidarrError> {
        let mut results = self
            .lookup_artists_value(&format!("lidarr:{foreign_artist_id}"))
            .await?;
        if results.is_empty() {
            results = self.lookup_artists_value(foreign_artist_id).await?;
        }
        if results.is_empty() {
            if let Some(name) = fallback_name.filter(|name| !name.trim().is_empty()) {
                results = self.lookup_artists_value(name).await?;
            }
        }

        Ok(results.into_iter().find(|value| {
            value
                .get("foreignArtistId")
                .and_then(Value::as_str)
                .is_some_and(|id| id.eq_ignore_ascii_case(foreign_artist_id))
        }))
    }

    pub async fn find_added_artist(
        &self,
        foreign_artist_id: &str,
    ) -> Result<Option<ArtistResource>, LidarrError> {
        Ok(self.list_artists().await?.into_iter().find(|artist| {
            artist
                .foreign_artist_id
                .as_deref()
                .is_some_and(|id| id.eq_ignore_ascii_case(foreign_artist_id))
        }))
    }

    // ------------------------------------------------------------------
    // Mutations
    // ------------------------------------------------------------------

    pub async fn add_artist(&self, resource: &Value) -> Result<ArtistResource, LidarrError> {
        self.send_json(Method::POST, "/artist", Some(resource))
            .await
    }

    pub async fn set_artists_monitored(
        &self,
        artist_ids: &[i64],
        monitored: bool,
    ) -> Result<(), LidarrError> {
        let body = json!({ "artistIds": artist_ids, "monitored": monitored });
        self.send(Method::PUT, "/artist/editor", Some(&body))
            .await?;
        Ok(())
    }

    pub async fn set_albums_monitored(
        &self,
        album_ids: &[i64],
        monitored: bool,
    ) -> Result<(), LidarrError> {
        let body = json!({ "albumIds": album_ids, "monitored": monitored });
        self.send(Method::PUT, "/album/monitor", Some(&body))
            .await?;
        Ok(())
    }

    /// Delete an artist record. Files are always left alone here so Ferrotune
    /// can route them through the recycle bin instead of Lidarr bypassing it.
    pub async fn delete_artist(
        &self,
        artist_id: i64,
        add_import_list_exclusion: bool,
    ) -> Result<(), LidarrError> {
        self.send_with_query(
            Method::DELETE,
            &format!("/artist/{artist_id}"),
            vec![
                ("deleteFiles".to_string(), "false".to_string()),
                (
                    "addImportListExclusion".to_string(),
                    add_import_list_exclusion.to_string(),
                ),
            ],
        )
        .await
    }

    /// Delete an album record. Lidarr may re-create it on the next artist
    /// refresh; the UI warns about that. Files stay under Ferrotune's control.
    pub async fn delete_album(
        &self,
        album_id: i64,
        add_import_list_exclusion: bool,
    ) -> Result<(), LidarrError> {
        self.send_with_query(
            Method::DELETE,
            &format!("/album/{album_id}"),
            vec![
                ("deleteFiles".to_string(), "false".to_string()),
                (
                    "addImportListExclusion".to_string(),
                    add_import_list_exclusion.to_string(),
                ),
            ],
        )
        .await
    }

    pub async fn send_command(
        &self,
        name: &str,
        artist_id: Option<i64>,
        album_ids: &[i64],
    ) -> Result<CommandResource, LidarrError> {
        let mut body = json!({ "name": name });
        if let Some(artist_id) = artist_id {
            body["artistId"] = json!(artist_id);
        }
        if !album_ids.is_empty() {
            body["albumIds"] = json!(album_ids);
        }
        self.send_json(Method::POST, "/command", Some(&body)).await
    }
}

pub fn normalize_url(url: &str) -> Option<String> {
    let trimmed = url.trim().trim_end_matches('/');
    let parsed = reqwest::Url::parse(trimmed).ok()?;
    if !matches!(parsed.scheme(), "http" | "https") || parsed.host_str().is_none() {
        return None;
    }
    Some(trimmed.to_string())
}

fn error_message(text: &str) -> String {
    if let Ok(value) = serde_json::from_str::<Value>(text) {
        if let Some(message) = value
            .as_array()
            .and_then(|items| items.first())
            .and_then(|item| item.get("errorMessage"))
            .and_then(Value::as_str)
        {
            return message.to_string();
        }
        if let Some(message) = value.get("message").and_then(Value::as_str) {
            return message.to_string();
        }
        if let Some(message) = value.as_str() {
            return message.to_string();
        }
    }

    let trimmed = text.trim();
    if trimmed.is_empty() {
        "unknown error".to_string()
    } else {
        trimmed.chars().take(500).collect()
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn normalizes_base_urls() {
        assert_eq!(
            normalize_url("http://lidarr:8686/").as_deref(),
            Some("http://lidarr:8686")
        );
        assert_eq!(
            normalize_url(" https://lidarr.example.com/base/ ").as_deref(),
            Some("https://lidarr.example.com/base")
        );
        assert_eq!(normalize_url("lidarr:8686"), None);
        assert_eq!(normalize_url("ftp://lidarr"), None);
    }

    #[test]
    fn builds_api_urls_below_the_configured_base() {
        let client = LidarrClient::new("http://lidarr:8686/", "key").unwrap();
        assert_eq!(
            client.api_url("/artist"),
            "http://lidarr:8686/api/v1/artist"
        );
    }

    #[test]
    fn extracts_lidarr_error_messages() {
        assert_eq!(
            error_message(r#"[{"errorMessage":"API key is invalid"}]"#),
            "API key is invalid"
        );
        assert_eq!(error_message(r#"{"message":"Nope"}"#), "Nope");
        assert_eq!(error_message("Service Unavailable"), "Service Unavailable");
    }

    #[test]
    fn cache_keys_include_base_url_and_key() {
        let first = LidarrClient::new("http://lidarr-a:8686", "one").unwrap();
        let second = LidarrClient::new("http://lidarr-b:8686", "one").unwrap();
        assert_ne!(
            first.cache_key("/artist/lookup", &[("term".into(), "x".into())]),
            second.cache_key("/artist/lookup", &[("term".into(), "x".into())])
        );
    }
}
