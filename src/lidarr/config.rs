//! Lidarr configuration stored in the server config table.

use std::collections::HashMap;

use crate::db::{repo::config as config_repo, Database};
use crate::error::Result;
use crate::lidarr::client::LidarrClient;
use crate::lidarr::LidarrError;

pub const KEY_ENABLED: &str = "integrations.lidarr.enabled";
pub const KEY_URL: &str = "integrations.lidarr.url";
pub const KEY_API_KEY: &str = "integrations.lidarr.api_key";
pub const KEY_PATH_LIDARR_PREFIX: &str = "integrations.lidarr.path_lidarr_prefix";
pub const KEY_PATH_FERROTUNE_PREFIX: &str = "integrations.lidarr.path_ferrotune_prefix";
pub const KEY_ROOT_FOLDER: &str = "integrations.lidarr.root_folder";
pub const KEY_QUALITY_PROFILE_ID: &str = "integrations.lidarr.quality_profile_id";
pub const KEY_METADATA_PROFILE_ID: &str = "integrations.lidarr.metadata_profile_id";
pub const KEY_MONITOR_NEW_ITEMS: &str = "integrations.lidarr.monitor_new_items";
pub const KEY_ADD_IMPORT_LIST_EXCLUSION: &str = "integrations.lidarr.add_import_list_exclusion";

pub const DEFAULT_MONITOR_NEW_ITEMS: &str = "none";
pub const VALID_MONITOR_NEW_ITEMS: [&str; 3] = ["all", "none", "new"];

/// Server-wide Lidarr settings. An API key is stored like other credentials in
/// this project: plain text in the config table, never returned to clients.
#[derive(Debug, Clone, Default, PartialEq, Eq)]
pub struct LidarrConfig {
    pub enabled: bool,
    pub url: String,
    pub api_key: String,
    pub path_lidarr_prefix: String,
    pub path_ferrotune_prefix: String,
    pub root_folder: String,
    pub quality_profile_id: i64,
    pub metadata_profile_id: i64,
    pub monitor_new_items: String,
    pub add_import_list_exclusion: bool,
}

impl LidarrConfig {
    pub async fn load(database: &Database) -> Result<Self> {
        let values = config_repo::get_all_config_values(database).await?;
        Ok(Self::from_values(&values))
    }

    pub fn from_values(values: &HashMap<String, String>) -> Self {
        Self {
            enabled: bool_value(values, KEY_ENABLED, false),
            url: string_value(values, KEY_URL),
            api_key: string_value(values, KEY_API_KEY),
            path_lidarr_prefix: string_value(values, KEY_PATH_LIDARR_PREFIX),
            path_ferrotune_prefix: string_value(values, KEY_PATH_FERROTUNE_PREFIX),
            root_folder: string_value(values, KEY_ROOT_FOLDER),
            quality_profile_id: number_value(values, KEY_QUALITY_PROFILE_ID, 0),
            metadata_profile_id: number_value(values, KEY_METADATA_PROFILE_ID, 0),
            monitor_new_items: {
                let value = string_value(values, KEY_MONITOR_NEW_ITEMS);
                if VALID_MONITOR_NEW_ITEMS.contains(&value.as_str()) {
                    value
                } else {
                    DEFAULT_MONITOR_NEW_ITEMS.to_string()
                }
            },
            add_import_list_exclusion: bool_value(values, KEY_ADD_IMPORT_LIST_EXCLUSION, false),
        }
    }

    /// Toggle plus the minimum credentials needed to talk to Lidarr.
    pub fn available(&self) -> bool {
        self.enabled && !self.url.trim().is_empty() && !self.api_key.trim().is_empty()
    }

    /// Credentials are present even if the feature toggle is off.
    pub fn configured(&self) -> bool {
        !self.url.trim().is_empty() && !self.api_key.trim().is_empty()
    }

    pub fn client(&self) -> std::result::Result<LidarrClient, LidarrError> {
        if !self.enabled {
            return Err(LidarrError::Disabled);
        }
        self.client_for_setup()
    }

    /// Build a client from the stored credentials even while the feature
    /// toggle is off, so Settings can test and load profiles before enabling.
    pub fn client_for_setup(&self) -> std::result::Result<LidarrClient, LidarrError> {
        if self.url.trim().is_empty() || self.api_key.trim().is_empty() {
            return Err(LidarrError::NotConfigured);
        }
        LidarrClient::new(&self.url, &self.api_key)
    }
}

fn string_value(values: &HashMap<String, String>, key: &str) -> String {
    match values.get(key) {
        Some(value) => serde_json::from_str::<String>(value)
            .unwrap_or_else(|_| value.trim().trim_matches('"').to_string()),
        None => String::new(),
    }
}

fn bool_value(values: &HashMap<String, String>, key: &str, default: bool) -> bool {
    values
        .get(key)
        .and_then(|value| {
            serde_json::from_str::<bool>(value)
                .ok()
                .or_else(|| value.trim().parse::<bool>().ok())
        })
        .unwrap_or(default)
}

fn number_value(values: &HashMap<String, String>, key: &str, default: i64) -> i64 {
    values
        .get(key)
        .and_then(|value| {
            serde_json::from_str::<i64>(value)
                .ok()
                .or_else(|| serde_json::from_str::<String>(value).ok()?.parse().ok())
                .or_else(|| value.trim().parse::<i64>().ok())
        })
        .unwrap_or(default)
}

#[cfg(test)]
mod tests {
    use super::*;

    fn values(pairs: &[(&str, &str)]) -> HashMap<String, String> {
        pairs
            .iter()
            .map(|(key, value)| (key.to_string(), value.to_string()))
            .collect()
    }

    #[test]
    fn defaults_to_disabled_without_values() {
        let config = LidarrConfig::from_values(&HashMap::new());
        assert!(!config.enabled);
        assert!(!config.available());
        assert!(!config.configured());
        assert_eq!(config.monitor_new_items, DEFAULT_MONITOR_NEW_ITEMS);
    }

    #[test]
    fn parses_json_and_plain_values() {
        let config = LidarrConfig::from_values(&values(&[
            (KEY_ENABLED, "true"),
            (KEY_URL, "\"http://lidarr:8686\""),
            (KEY_API_KEY, "plain-key"),
            (KEY_QUALITY_PROFILE_ID, "3"),
            (KEY_METADATA_PROFILE_ID, "\"4\""),
            (KEY_MONITOR_NEW_ITEMS, "\"all\""),
            (KEY_ADD_IMPORT_LIST_EXCLUSION, "true"),
        ]));

        assert!(config.enabled);
        assert_eq!(config.url, "http://lidarr:8686");
        assert_eq!(config.api_key, "plain-key");
        assert_eq!(config.quality_profile_id, 3);
        assert_eq!(config.metadata_profile_id, 4);
        assert_eq!(config.monitor_new_items, "all");
        assert!(config.add_import_list_exclusion);
        assert!(config.available());
    }

    #[test]
    fn invalid_monitor_new_items_falls_back_to_none() {
        let config = LidarrConfig::from_values(&values(&[(KEY_MONITOR_NEW_ITEMS, "future")]));
        assert_eq!(config.monitor_new_items, DEFAULT_MONITOR_NEW_ITEMS);
    }

    #[test]
    fn enabled_without_credentials_is_not_available() {
        let config = LidarrConfig::from_values(&values(&[(KEY_ENABLED, "true")]));
        assert!(config.enabled);
        assert!(!config.configured());
        assert!(!config.available());
        assert!(matches!(config.client(), Err(LidarrError::NotConfigured)));
    }
}
