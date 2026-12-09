//! Name and path matching helpers for the Lidarr integration.
//!
//! Path matching is the authoritative link: Lidarr exposes the track file
//! paths in its own container while Ferrotune stores its own view of the same
//! files. A configured prefix pair translates between the two.

/// Normalize a name for fuzzy comparison: lowercase, punctuation collapsed to
/// single spaces, and a leading article removed ("The Beatles" -> "beatles").
pub fn normalize_name(value: &str) -> String {
    let mut out = String::with_capacity(value.len());
    let mut pending_space = false;

    for character in value.chars() {
        for lower in character.to_lowercase() {
            if lower.is_alphanumeric() {
                if pending_space && !out.is_empty() {
                    out.push(' ');
                }
                out.push(lower);
                pending_space = false;
            } else {
                pending_space = true;
            }
        }
    }

    let trimmed = out.trim();
    let without_article = trimmed.strip_prefix("the ").unwrap_or(trimmed);
    without_article
        .split_whitespace()
        .collect::<Vec<_>>()
        .join(" ")
}

/// Normalize a path to forward slashes and collapse duplicate separators while
/// keeping a leading slash.
pub fn normalize_path(value: &str) -> String {
    let replaced = value.trim().replace('\\', "/");
    let has_leading_slash = replaced.starts_with('/');
    let parts: Vec<&str> = replaced
        .split('/')
        .filter(|part| !part.is_empty() && *part != ".")
        .collect();
    let joined = parts.join("/");
    if has_leading_slash {
        format!("/{joined}")
    } else {
        joined
    }
}

/// Translate a path from one prefix to another.
///
/// An empty pair means the two services see identical paths (identity).
/// A half-configured pair never matches, so a typo cannot turn into a
/// destructive false positive.
pub fn map_path(path: &str, from_prefix: &str, to_prefix: &str) -> Option<String> {
    let path = normalize_path(path);
    let from_prefix = normalize_path(from_prefix);
    let to_prefix = normalize_path(to_prefix);

    if from_prefix.is_empty() || to_prefix.is_empty() {
        return if from_prefix.is_empty() && to_prefix.is_empty() {
            Some(path)
        } else {
            None
        };
    }

    if path == from_prefix {
        return Some(to_prefix);
    }

    let prefix_with_separator = format!("{from_prefix}/");
    path.strip_prefix(&prefix_with_separator).map(|rest| {
        let joined = format!("{to_prefix}/{rest}");
        normalize_path(&joined)
    })
}

/// Translate a Ferrotune path into Lidarr's view of the same file.
pub fn map_to_lidarr_path(
    ferrotune_path: &str,
    lidarr_prefix: &str,
    ferrotune_prefix: &str,
) -> Option<String> {
    map_path(ferrotune_path, ferrotune_prefix, lidarr_prefix)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn normalizes_case_punctuation_and_articles() {
        assert_eq!(normalize_name("The Beatles"), "beatles");
        assert_eq!(normalize_name("AC/DC"), "ac dc");
        assert_eq!(normalize_name("  Sigur Rós  "), "sigur rós");
        assert_eq!(
            normalize_name("Godspeed You! Black Emperor"),
            "godspeed you black emperor"
        );
        assert_eq!(normalize_name("!!!"), "");
    }

    #[test]
    fn maps_the_documented_docker_layout() {
        // Lidarr: host /data mounted at /data.
        // Ferrotune: host /data/media/music mounted at /data.
        assert_eq!(
            map_path(
                "/data/media/music/Artist/Album/01 - Track.flac",
                "/data/media/music",
                "/data"
            ),
            Some("/data/Artist/Album/01 - Track.flac".to_string())
        );
    }

    #[test]
    fn maps_prefix_root_exactly() {
        assert_eq!(
            map_path("/data/media/music", "/data/media/music", "/data"),
            Some("/data".to_string())
        );
    }

    #[test]
    fn identity_mapping_when_both_prefixes_are_empty() {
        assert_eq!(
            map_path("/music/Artist/01.flac", "", ""),
            Some("/music/Artist/01.flac".to_string())
        );
    }

    #[test]
    fn half_configured_mapping_never_matches() {
        assert_eq!(map_path("/data/music/01.flac", "/data/music", ""), None);
        assert_eq!(map_path("/data/music/01.flac", "", "/data"), None);
    }

    #[test]
    fn rejects_paths_outside_the_prefix() {
        assert_eq!(
            map_path("/other/music/01.flac", "/data/music", "/music"),
            None
        );
    }

    #[test]
    fn reverse_mapping_round_trips() {
        let local = "/data/Artist/Album/01.flac";
        let mapped = map_to_lidarr_path(local, "/data/media/music", "/data").unwrap();
        assert_eq!(mapped, "/data/media/music/Artist/Album/01.flac");
        assert_eq!(
            map_path(&mapped, "/data/media/music", "/data"),
            Some(local.to_string())
        );
    }

    #[test]
    fn normalizes_trailing_slashes_and_windows_separators() {
        assert_eq!(normalize_path("/data/music/"), "/data/music");
        assert_eq!(normalize_path("C:\\Music\\Artist"), "C:/Music/Artist");
        assert_eq!(normalize_path("//data///music"), "/data/music");
    }
}
