//! Custom integration tests that don't fit the hurl pattern.
//!
//! These tests have special requirements like multi-folder setup
//! that can't be easily expressed in hurl scripts.

mod common;

use common::{fixtures_dir, TestMusicFolderConfig, TestServer, TestServerConfig};
use flate2::{write::GzEncoder, Compression};
use serde_json::{json, Value};
use std::io::{BufRead, BufReader, Write};
use std::path::Path;

/// Check if test fixtures exist.
fn fixtures_exist() -> bool {
    let music_dir = fixtures_dir().join("music");
    music_dir.exists()
        && music_dir
            .read_dir()
            .map(|mut d| d.next().is_some())
            .unwrap_or(false)
}

/// Recursively copy a directory.
fn copy_dir_recursive(src: &Path, dst: &Path) -> Result<(), std::io::Error> {
    std::fs::create_dir_all(dst)?;

    for entry in std::fs::read_dir(src)? {
        let entry = entry?;
        let src_path = entry.path();
        let dst_path = dst.join(entry.file_name());

        if src_path.is_dir() {
            copy_dir_recursive(&src_path, &dst_path)?;
        } else {
            std::fs::copy(&src_path, &dst_path)?;
        }
    }

    Ok(())
}

fn random_song_count(server: &TestServer) -> usize {
    let client = reqwest::blocking::Client::new();
    let response = client
        .get(server.api_url("songs/random?size=1000"))
        .basic_auth(&server.admin_user, Some(&server.admin_password))
        .send()
        .expect("Failed to get random songs");

    assert!(
        response.status().is_success(),
        "random songs request failed with {}",
        response.status()
    );

    let body: Value = response
        .json()
        .expect("random songs response should be JSON");
    body.get("song")
        .and_then(Value::as_array)
        .map(Vec::len)
        .unwrap_or(0)
}

/// Test that a full rescan of one folder doesn't delete songs from other folders.
/// This is a regression test for a bug where clean_missing_files would query ALL
/// songs but check them against only the current folder's base path.
#[test]
fn test_multi_folder_rescan_preserves_other_folders() {
    if !fixtures_exist() {
        eprintln!("Skipping test: fixtures not generated. Run `moon run generate-fixtures` first.");
        return;
    }

    // Create two separate music directories with different files
    // Use process ID and timestamp to ensure unique directory even in parallel runs
    let unique_id = format!(
        "{}_{:?}",
        std::process::id(),
        std::time::SystemTime::now()
            .duration_since(std::time::UNIX_EPOCH)
            .unwrap()
            .as_nanos()
    );
    let temp_dir = std::env::temp_dir().join(format!("ferrotune_multi_folder_test_{}", unique_id));
    if temp_dir.exists() {
        std::fs::remove_dir_all(&temp_dir).unwrap();
    }

    let folder_a = temp_dir.join("folder_a");
    let folder_b = temp_dir.join("folder_b");
    std::fs::create_dir_all(&folder_a).unwrap();
    std::fs::create_dir_all(&folder_b).unwrap();

    // Copy fixtures to both folders (copy entire directory structure)
    let fixtures_music = fixtures_dir().join("music");
    if fixtures_music.exists() {
        // Copy to folder_a
        copy_dir_recursive(&fixtures_music, &folder_a).expect("Failed to copy to folder_a");
        // Copy to folder_b
        copy_dir_recursive(&fixtures_music, &folder_b).expect("Failed to copy to folder_b");
    }

    let config = TestServerConfig {
        music_path: Some(folder_a.clone()),
        copy_fixtures: false,
        additional_music_folders: vec![TestMusicFolderConfig {
            name: "Folder B".to_string(),
            path: folder_b.clone(),
        }],
        ..Default::default()
    };

    let server = TestServer::with_config(config).expect("Failed to start test server");

    // Initial scan
    server.scan_library().expect("Initial scan failed");

    // Count songs via API
    let initial_count = random_song_count(&server);

    eprintln!("Initial song count: {}", initial_count);
    assert!(initial_count > 0, "Should have songs after initial scan");

    // Do a full rescan (this should NOT delete songs from folder_b)
    server.scan_library().expect("Full rescan failed");

    // Count songs again
    let final_count = random_song_count(&server);

    eprintln!("Final song count after rescan: {}", final_count);

    // Clean up
    std::fs::remove_dir_all(&temp_dir).ok();

    // The counts should be equal - no songs should have been deleted
    assert_eq!(
        initial_count, final_count,
        "Full rescan should not delete songs from other folders! Had {} songs, now have {}",
        initial_count, final_count
    );
}

/// A diagnostics pull reaches an Android app over its open session stream,
/// and the app's gzipped upload completes the pull and stays retrievable.
#[test]
fn test_diagnostics_pull_reaches_the_app_over_its_session_stream() {
    if !fixtures_exist() {
        eprintln!("Skipping test: fixtures not found");
        return;
    }
    let server = TestServer::new().expect("Failed to start test server");
    let client = reqwest::blocking::Client::new();
    let user = server.admin_user.clone();
    let password = server.admin_password.clone();

    let session: Value = client
        .post(server.api_url("sessions"))
        .basic_auth(&user, Some(&password))
        .json(&json!({ "clientName": "ferrotune-mobile", "clientId": "diag-phone" }))
        .send()
        .and_then(|response| response.json())
        .expect("session should connect");
    let session_id = session["id"].as_str().expect("session id").to_string();

    let stream = client
        .get(server.api_url(&format!(
            "sessions/{session_id}/events?clientId=diag-phone&clientName=ferrotune-mobile"
        )))
        .basic_auth(&user, Some(&password))
        .send()
        .expect("session stream should open");
    assert!(stream.status().is_success());

    // The phone: wait for the request on the stream, then upload gzipped.
    let upload_url = server.api_url(&format!("sessions/{session_id}/diagnostics"));
    let phone = {
        let (client, user, password) = (client.clone(), user.clone(), password.clone());
        std::thread::spawn(move || {
            let request = BufReader::new(stream)
                .lines()
                .map(|line| line.expect("stream should stay readable"))
                .filter_map(|line| {
                    serde_json::from_str::<Value>(line.strip_prefix("data:")?.trim()).ok()
                })
                .find(|event| event["type"] == "diagnosticsRequest")
                .expect("diagnostics request should arrive on the stream");
            let request_id = request["requestId"]
                .as_str()
                .expect("request id")
                .to_string();
            let bundle = json!({
                "requestId": request_id,
                "clientId": "diag-phone",
                "collectedAt": "2026-10-14T12:00:00.000Z",
                "storageKind": "external",
                "files": [{ "name": "native-audio-current.jsonl", "bytes": 3, "content": "{}\n" }],
            });
            let mut gzip = GzEncoder::new(Vec::new(), Compression::default());
            gzip.write_all(bundle.to_string().as_bytes())
                .expect("gzip should encode");
            let uploaded = client
                .post(format!("{upload_url}/{request_id}"))
                .basic_auth(&user, Some(&password))
                .header("Content-Type", "application/json")
                .header("Content-Encoding", "gzip")
                .body(gzip.finish().expect("gzip should finish"))
                .send()
                .expect("upload should be sent");
            assert!(
                uploaded.status().is_success(),
                "upload: {}",
                uploaded.status()
            );
            request
        })
    };

    let pulled = client
        .post(server.api_url(&format!("sessions/{session_id}/diagnostics")))
        .basic_auth(&user, Some(&password))
        .json(&json!({ "waitSecs": 20, "maxBytes": 4096 }))
        .send()
        .expect("pull should answer");
    assert_eq!(pulled.status().as_u16(), 200);
    let pulled: Value = pulled.json().expect("pull response should be JSON");
    let request = phone.join().expect("phone thread should finish");

    assert_eq!(request["clientId"], "diag-phone");
    assert_eq!(request["maxBytes"], 4096);
    assert_eq!(pulled["status"], "complete");
    assert_eq!(pulled["clientId"], "diag-phone");
    assert_eq!(pulled["deliveredVia"], json!(["stream"]));
    assert_eq!(pulled["bundle"]["files"][0]["content"], "{}\n");

    let request_id = pulled["requestId"].as_str().expect("request id");
    let later: Value = client
        .get(server.api_url(&format!("sessions/{session_id}/diagnostics/{request_id}")))
        .basic_auth(&user, Some(&password))
        .send()
        .and_then(|response| response.json())
        .expect("retained upload should be readable");
    assert_eq!(later["status"], "complete");
    assert_eq!(later["bundle"]["requestId"], request_id);
}

/// A lazy library queue (pages computed on demand, no stored rows) accepts
/// up-next songs as is. Editing its source list stores the list first, so
/// moves far down the queue and playing up-next songs work like on any queue.
#[test]
fn test_lazy_library_queue_supports_up_next_and_edits() {
    if !fixtures_exist() {
        eprintln!("Skipping test: fixtures not found");
        return;
    }

    let server = TestServer::new().expect("Failed to start test server");
    server.scan_library().expect("Initial scan failed");

    let client = reqwest::blocking::Client::new();
    let session: Value = client
        .post(server.api_url("sessions"))
        .basic_auth(&server.admin_user, Some(&server.admin_password))
        .json(&json!({ "clientName": "lazy-queue-test", "clientId": "lazy-owner" }))
        .send()
        .expect("session request")
        .json()
        .expect("session json");
    let session_id = session["id"].as_str().expect("session id").to_string();

    let start: Value = client
        .post(server.api_url("queue/start"))
        .basic_auth(&server.admin_user, Some(&server.admin_password))
        .json(&json!({
            "sessionId": session_id,
            "sourceType": "library",
            "startIndex": 0,
        }))
        .send()
        .expect("start queue request")
        .json()
        .expect("start queue json");
    let total = start["totalCount"].as_u64().expect("library size");
    let current_song_id = start["window"]["songs"][0]["song"]["id"]
        .as_str()
        .expect("current song id")
        .to_string();

    // Turn the eager queue into a lazy one directly, the way a large library
    // queue is stored (no play_queue_entries rows).
    let runtime = tokio::runtime::Builder::new_current_thread()
        .enable_all()
        .build()
        .expect("test runtime");
    runtime.block_on(async {
        let pool = sqlx::SqlitePool::connect(&format!("sqlite://{}", server.db_path.display()))
            .await
            .expect("test database connection");
        sqlx::query("UPDATE play_queues SET is_lazy = 1, total_count = ? WHERE session_id = ?")
            .bind(total as i64)
            .bind(&session_id)
            .execute(&pool)
            .await
            .expect("mark queue lazy");
        sqlx::query("DELETE FROM play_queue_entries WHERE session_id = ?")
            .bind(&session_id)
            .execute(&pool)
            .await
            .expect("clear context entries");
        pool.close().await;
    });

    let up_next_song_id = client
        .get(server.api_url("songs/random?size=1"))
        .basic_auth(&server.admin_user, Some(&server.admin_password))
        .send()
        .expect("random song request")
        .json::<Value>()
        .expect("random song json")["song"][0]["id"]
        .as_str()
        .expect("random song id")
        .to_string();

    let added: Value = client
        .post(server.api_url("queue/add"))
        .basic_auth(&server.admin_user, Some(&server.admin_password))
        .json(&json!({
            "sessionId": session_id,
            "songIds": [up_next_song_id],
            "position": "next",
        }))
        .send()
        .expect("add request")
        .json()
        .expect("add json");
    assert_eq!(added["upNextCount"], 1, "up-next row should be added");
    assert_eq!(added["totalCount"], total + 1);

    let window: Value = client
        .get(server.api_url(&format!(
            "queue/current-window?sessionId={session_id}&radius=5"
        )))
        .basic_auth(&server.admin_user, Some(&server.admin_password))
        .send()
        .expect("window request")
        .json()
        .expect("window json");
    let songs = window["window"]["songs"]
        .as_array()
        .expect("window songs array");
    assert_eq!(window["currentIndex"], 0);
    assert_eq!(songs[0]["song"]["id"], current_song_id);
    assert_eq!(songs[0]["origin"], "source");
    assert_eq!(songs[1]["song"]["id"], up_next_song_id);
    assert_eq!(songs[1]["origin"], "upNext");
    let song_at = |index: usize| songs[index]["song"]["id"].as_str().unwrap().to_string();
    let (s1, s2, s4) = (song_at(2), song_at(3), song_at(5));

    // Display: S0 | U | S1 S2 S3 S4 … Move S4 up to display position 3.
    let moved = client
        .post(server.api_url("queue/move"))
        .basic_auth(&server.admin_user, Some(&server.admin_password))
        .json(&json!({
            "sessionId": session_id,
            "fromPosition": 5,
            "toPosition": 3,
        }))
        .send()
        .expect("move request");
    assert_eq!(
        moved.status(),
        reqwest::StatusCode::OK,
        "lazy queues accept moves"
    );

    let window_after_move = |client: &reqwest::blocking::Client| -> Value {
        client
            .get(server.api_url(&format!(
                "queue/current-window?sessionId={session_id}&radius=5"
            )))
            .basic_auth(&server.admin_user, Some(&server.admin_password))
            .send()
            .expect("window request")
            .json()
            .expect("window json")
    };
    let window = window_after_move(&client);
    let songs = window["window"]["songs"].as_array().expect("songs");
    assert_eq!(window["totalCount"], total + 1);
    assert_eq!(songs[1]["song"]["id"], up_next_song_id);
    assert_eq!(songs[2]["song"]["id"], s1);
    assert_eq!(songs[3]["song"]["id"], s4);
    assert_eq!(songs[3]["origin"], "source");
    assert_eq!(songs[4]["song"]["id"], s2);

    // Playing the up-next song makes it ordinary history.
    let played: Value = client
        .post(server.api_url("queue/position"))
        .basic_auth(&server.admin_user, Some(&server.admin_password))
        .json(&json!({
            "sessionId": session_id,
            "clientId": "lazy-owner",
            "currentIndex": 1,
            "positionMs": 0,
        }))
        .send()
        .expect("position request")
        .json()
        .expect("position json");
    assert_eq!(played["newIndex"], 1);
    assert_eq!(played["upNextCount"], 0);
    assert_eq!(played["totalCount"], total + 1);

    let window = window_after_move(&client);
    let songs = window["window"]["songs"].as_array().expect("songs");
    assert_eq!(songs[1]["song"]["id"], up_next_song_id);
    assert_eq!(songs[1]["origin"], "source");
    assert_eq!(songs[3]["song"]["id"], s4);
}

/// List sources (forgotten favorites, history, most played, album lists)
/// queue every song their views list, not the first page the Home endpoints
/// show, so shuffling covers the whole set.
#[test]
fn test_large_list_sources_fill_whole_queues() {
    if !fixtures_exist() {
        eprintln!("Skipping test: fixtures not found");
        return;
    }

    let server = TestServer::new().expect("Failed to start test server");
    server.scan_library().expect("Initial scan failed");

    // 1200 songs on 600 two-track albums (past the old 500-album and
    // 1000-song caps), each played 20 times 200 days ago: history, most
    // played and, past the default 90-day/10-play thresholds, forgotten
    // favorites.
    const SONGS: i64 = 1200;
    let runtime = tokio::runtime::Builder::new_current_thread()
        .enable_all()
        .build()
        .expect("test runtime");
    runtime.block_on(async {
        let pool = sqlx::SqlitePool::connect(&format!("sqlite://{}", server.db_path.display()))
            .await
            .expect("test database connection");
        let (user_id,): (i64,) = sqlx::query_as("SELECT id FROM users WHERE username = ?")
            .bind(&server.admin_user)
            .fetch_one(&pool)
            .await
            .expect("admin user");
        let (template,): (String,) = sqlx::query_as("SELECT id FROM songs LIMIT 1")
            .fetch_one(&pool)
            .await
            .expect("fixture song");
        for album in 0..SONGS / 2 {
            let album_id = format!("bulk-album-{album}");
            sqlx::query(
                "INSERT INTO albums (id, name, artist_id, song_count) \
                 SELECT ?, ?, artist_id, 2 FROM songs WHERE id = ?",
            )
            .bind(&album_id)
            .bind(format!("Bulk Album {album:04}"))
            .bind(&template)
            .execute(&pool)
            .await
            .expect("bulk album");
            for track in 0..2 {
                let id = format!("bulk-{album}-{track}");
                sqlx::query(
                    "INSERT INTO songs (id, title, album_id, artist_id, music_folder_id, \
                     track_number, duration, file_path, file_size, file_format) \
                     SELECT ?, ?, ?, artist_id, music_folder_id, ?, duration, ?, file_size, \
                     file_format FROM songs WHERE id = ?",
                )
                .bind(&id)
                .bind(format!("Bulk {album} {track}"))
                .bind(&album_id)
                .bind(track + 1)
                .bind(format!("bulk/{album}/{track}.mp3"))
                .bind(&template)
                .execute(&pool)
                .await
                .expect("bulk song");
                sqlx::query(
                    "INSERT INTO scrobbles (user_id, song_id, played_at, submission, play_count) \
                     VALUES (?, ?, datetime('now', '-200 days'), 1, 20)",
                )
                .bind(user_id)
                .bind(&id)
                .execute(&pool)
                .await
                .expect("plays");
            }
        }
        pool.close().await;
    });

    let client = reqwest::blocking::Client::new();
    let session: Value = client
        .post(server.api_url("sessions"))
        .basic_auth(&server.admin_user, Some(&server.admin_password))
        .json(&json!({ "clientName": "large-queue-test", "clientId": "large-owner" }))
        .send()
        .expect("session request")
        .json()
        .expect("session json");
    let session_id = session["id"].as_str().expect("session id").to_string();

    let start = |source: Value, shuffle: bool| -> Value {
        let mut request = source;
        request["sessionId"] = json!(session_id);
        request["startIndex"] = json!(0);
        request["shuffle"] = json!(shuffle);
        let response = client
            .post(server.api_url("queue/start"))
            .basic_auth(&server.admin_user, Some(&server.admin_password))
            .json(&request)
            .send()
            .expect("start queue request");
        assert!(
            response.status().is_success(),
            "{request}: {:?}",
            response.text()
        );
        response.json().expect("start queue json")
    };
    let queue_page = |offset: i64, limit: i64| -> Value {
        client
            .get(server.api_url(&format!(
                "queue?sessionId={session_id}&offset={offset}&limit={limit}"
            )))
            .basic_auth(&server.admin_user, Some(&server.admin_password))
            .send()
            .expect("queue request")
            .json()
            .expect("queue json")
    };
    // Every song id in the queue, read in the endpoint's 200-row pages.
    let distinct_song_ids = |total: i64| -> std::collections::HashSet<String> {
        (0..total)
            .step_by(200)
            .flat_map(|offset| {
                queue_page(offset, 200)["window"]["songs"]
                    .as_array()
                    .expect("queue songs")
                    .iter()
                    .map(|entry| entry["song"]["id"].as_str().unwrap().to_string())
                    .collect::<Vec<_>>()
            })
            .collect()
    };

    for source in [
        json!({ "sourceType": "history" }),
        json!({ "sourceType": "mostPlayedRecently" }),
    ] {
        let queue = start(source.clone(), true);
        assert_eq!(queue["totalCount"], SONGS, "{source}");
        assert_eq!(distinct_song_ids(SONGS).len(), SONGS as usize, "{source}");
    }

    let albums = start(
        json!({ "sourceType": "albumList", "sourceId": "alphabeticalByName" }),
        false,
    );
    let album_total = albums["totalCount"].as_i64().expect("album list total");
    assert!(album_total >= SONGS, "every album's songs: {album_total}");
    let first_bulk = queue_page(0, 200)["window"]["songs"]
        .as_array()
        .expect("songs")
        .iter()
        .map(|entry| entry["song"]["id"].as_str().unwrap().to_string())
        .find(|id| id.starts_with("bulk-"))
        .expect("bulk songs in the first page");
    assert_eq!(
        first_bulk, "bulk-0-0",
        "albums in list order, tracks in order"
    );

    let shuffled = start(
        json!({ "sourceType": "forgottenFavorites", "filters": { "seed": 42 } }),
        true,
    );
    assert_eq!(shuffled["totalCount"], SONGS);
    assert_eq!(distinct_song_ids(SONGS).len(), SONGS as usize);

    // Unshuffled, a queue this size pages through the source lazily.
    let ordered = start(
        json!({ "sourceType": "forgottenFavorites", "filters": { "seed": 42 } }),
        false,
    );
    assert_eq!(ordered["totalCount"], SONGS);
    let tail = queue_page(1150, 100);
    assert_eq!(tail["window"]["songs"].as_array().expect("tail").len(), 50);

    let toggled: Value = client
        .post(server.api_url("queue/shuffle"))
        .basic_auth(&server.admin_user, Some(&server.admin_password))
        .json(&json!({ "sessionId": session_id, "enabled": true }))
        .send()
        .expect("shuffle request")
        .json()
        .expect("shuffle json");
    assert_eq!(toggled["totalCount"], SONGS);
    assert_eq!(
        distinct_song_ids(SONGS).len(),
        SONGS as usize,
        "toggling shuffle on reshuffles every song"
    );
}
