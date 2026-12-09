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
fn test_live_library_queue_supports_up_next_and_edits() {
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

    // Library queues are live: nothing about the list is stored.
    assert_eq!(stored_queue_rows(&server, &session_id), 0);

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

/// Rows `play_queue_entries` holds for a session (a live queue has none).
fn stored_queue_rows(server: &TestServer, session_id: &str) -> i64 {
    let runtime = tokio::runtime::Builder::new_current_thread()
        .enable_all()
        .build()
        .expect("test runtime");
    runtime.block_on(async {
        let pool = sqlx::SqlitePool::connect(&format!("sqlite://{}", server.db_path.display()))
            .await
            .expect("test database connection");
        let (rows,): (i64,) =
            sqlx::query_as("SELECT COUNT(*) FROM play_queue_entries WHERE session_id = ?")
                .bind(session_id)
                .fetch_one(&pool)
                .await
                .expect("count queue rows");
        pool.close().await;
        rows
    })
}

/// A JSON client for one test server's admin user.
struct Api<'a> {
    server: &'a TestServer,
    client: reqwest::blocking::Client,
}

impl<'a> Api<'a> {
    fn new(server: &'a TestServer) -> Self {
        Self {
            server,
            client: reqwest::blocking::Client::new(),
        }
    }

    fn send(&self, request: reqwest::blocking::RequestBuilder, what: &str) -> Value {
        let response = request
            .basic_auth(&self.server.admin_user, Some(&self.server.admin_password))
            .send()
            .unwrap_or_else(|e| panic!("{what}: {e}"));
        let status = response.status();
        let body = response.text().unwrap_or_default();
        assert!(status.is_success(), "{what}: {status} {body}");
        serde_json::from_str(&body).unwrap_or(Value::Null)
    }

    fn get(&self, path: &str) -> Value {
        self.send(self.client.get(self.server.api_url(path)), path)
    }

    fn post(&self, path: &str, body: Value) -> Value {
        self.send(
            self.client.post(self.server.api_url(path)).json(&body),
            path,
        )
    }

    fn put(&self, path: &str, body: Value) -> Value {
        self.send(self.client.put(self.server.api_url(path)).json(&body), path)
    }

    fn delete(&self, path: &str, body: Value) -> Value {
        self.send(
            self.client.delete(self.server.api_url(path)).json(&body),
            path,
        )
    }

    fn session(&self, client_id: &str) -> String {
        let session = self.post(
            "sessions",
            json!({ "clientName": "live-queue-test", "clientId": client_id }),
        );
        session["id"].as_str().expect("session id").to_string()
    }

    /// Every song id in the library, by title.
    fn library_song_ids(&self) -> Vec<String> {
        let result =
            self.get("search?query=*&songCount=500&albumCount=0&artistCount=0&songSort=name");
        result["searchResult"]["song"]
            .as_array()
            .expect("library songs")
            .iter()
            .map(|song| song["id"].as_str().unwrap().to_string())
            .collect()
    }

    fn create_playlist(&self, name: &str, song_ids: &[String]) -> String {
        let entries: Vec<Value> = song_ids.iter().map(|id| json!({ "songId": id })).collect();
        let created = self.post("playlists", json!({ "name": name, "entries": entries }));
        created["playlistId"]
            .as_str()
            .expect("playlist id")
            .to_string()
    }

    fn playlist_entry_ids(&self, playlist_id: &str) -> Vec<String> {
        self.get(&format!("playlists/{playlist_id}/songs?offset=0&count=500"))["entries"]
            .as_array()
            .expect("playlist entries")
            .iter()
            .map(|entry| entry["entryId"].as_str().unwrap().to_string())
            .collect()
    }

    /// The whole queue as song ids, and the current index.
    fn queue(&self, session_id: &str) -> (Vec<String>, usize, Value) {
        let queue = self.get(&format!("queue?sessionId={session_id}&offset=0&limit=200"));
        let ids = queue["window"]["songs"]
            .as_array()
            .expect("queue songs")
            .iter()
            .map(|entry| entry["song"]["id"].as_str().unwrap().to_string())
            .collect();
        let current = queue["currentIndex"].as_u64().expect("current index") as usize;
        (ids, current, queue)
    }
}

/// A playlist queue reads the playlist live: edits to the playlist show up
/// in the queue and the cursor stays on the playing entry.
#[test]
fn test_live_playlist_queue_follows_playlist_edits() {
    if !fixtures_exist() {
        eprintln!("Skipping test: fixtures not found");
        return;
    }
    let server = TestServer::new().expect("Failed to start test server");
    server.scan_library().expect("Initial scan failed");
    let api = Api::new(&server);
    let songs = api.library_song_ids();
    assert!(songs.len() >= 7, "fixtures have enough songs");
    let playlist_id = api.create_playlist("Live", &songs[..6]);
    let session_id = api.session("live-playlist-owner");

    let start = api.post(
        "queue/start",
        json!({
            "sessionId": session_id,
            "sourceType": "playlist",
            "sourceId": playlist_id,
            "startIndex": 2,
            "startSongId": songs[2],
        }),
    );
    assert_eq!(start["totalCount"], 6);
    assert_eq!(start["currentIndex"], 2);
    assert_eq!(stored_queue_rows(&server, &session_id), 0, "nothing stored");
    let current_entry_id = start["window"]["songs"][2]["entryId"].clone();
    assert!(current_entry_id.as_str().unwrap().starts_with("live-"));

    // Move the last song to the top: the playing song moves down one.
    let entries = api.playlist_entry_ids(&playlist_id);
    api.post(
        &format!("playlists/{playlist_id}/move-entry"),
        json!({ "entryId": entries[5], "toPosition": 0 }),
    );
    let (queue, current, response) = api.queue(&session_id);
    assert_eq!(
        queue,
        vec![
            songs[5].clone(),
            songs[0].clone(),
            songs[1].clone(),
            songs[2].clone(),
            songs[3].clone(),
            songs[4].clone()
        ]
    );
    assert_eq!(current, 3, "the cursor follows the playing entry");
    assert_eq!(response["window"]["songs"][3]["entryId"], current_entry_id);

    // Remove the first two and add one at the end.
    api.delete(
        &format!("playlists/{playlist_id}/songs"),
        json!({ "indexes": [0, 1] }),
    );
    api.post(
        &format!("playlists/{playlist_id}/songs"),
        json!({ "songIds": [songs[6]] }),
    );
    let (queue, current, _) = api.queue(&session_id);
    assert_eq!(
        queue,
        vec![
            songs[1].clone(),
            songs[2].clone(),
            songs[3].clone(),
            songs[4].clone(),
            songs[6].clone()
        ]
    );
    assert_eq!(current, 1);

    // Playback moves on by index, and the cursor keeps the new entry.
    api.post(
        "queue/position",
        json!({
            "sessionId": session_id,
            "clientId": "live-playlist-owner",
            "currentIndex": 2,
            "positionMs": 0,
        }),
    );
    let (_, current, response) = api.queue(&session_id);
    assert_eq!(current, 2);
    assert_eq!(response["window"]["songs"][2]["song"]["id"], songs[3]);
}

/// Disabled songs are left out of a live list, so counts, pages and the
/// start song agree.
#[test]
fn test_live_queue_leaves_out_disabled_songs() {
    if !fixtures_exist() {
        eprintln!("Skipping test: fixtures not found");
        return;
    }
    let server = TestServer::new().expect("Failed to start test server");
    server.scan_library().expect("Initial scan failed");
    let api = Api::new(&server);
    let songs = api.library_song_ids();
    api.put(
        &format!("songs/{}/disabled", songs[1]),
        json!({ "disabled": true }),
    );
    let session_id = api.session("live-disabled-owner");

    // The client counted the disabled row, so index 3 is songs[3].
    let start = api.post(
        "queue/start",
        json!({
            "sessionId": session_id,
            "sourceType": "library",
            "startIndex": 3,
            "startSongId": songs[3],
            "sort": { "field": "name", "direction": "asc" },
        }),
    );
    assert_eq!(start["totalCount"], songs.len() - 1);
    assert_eq!(start["currentIndex"], 2);
    let (queue, current, _) = api.queue(&session_id);
    assert_eq!(queue[current], songs[3]);
    assert!(!queue.contains(&songs[1]));
}

/// A live shuffle plays every song once, starting from the chosen one, and
/// turning it off returns to the list order at the same song.
#[test]
fn test_live_shuffle_covers_every_song_once() {
    if !fixtures_exist() {
        eprintln!("Skipping test: fixtures not found");
        return;
    }
    let server = TestServer::new().expect("Failed to start test server");
    server.scan_library().expect("Initial scan failed");
    let api = Api::new(&server);
    let songs = api.library_song_ids();
    let playlist_id = api.create_playlist("Shuffled", &songs);
    let session_id = api.session("live-shuffle-owner");

    let start = api.post(
        "queue/start",
        json!({
            "sessionId": session_id,
            "sourceType": "playlist",
            "sourceId": playlist_id,
            "startIndex": 4,
            "startSongId": songs[4],
            "shuffle": true,
        }),
    );
    assert_eq!(start["isShuffled"], true);
    assert_eq!(start["currentIndex"], 0);
    let (queue, _, _) = api.queue(&session_id);
    assert_eq!(
        queue[0], songs[4],
        "the shuffle starts from the chosen song"
    );
    let mut sorted = queue.clone();
    sorted.sort();
    let mut expected = songs.clone();
    expected.sort();
    assert_eq!(sorted, expected, "every song once");
    assert_eq!(stored_queue_rows(&server, &session_id), 0);

    // Move on two songs, then turn shuffle off: same song, list order.
    api.post(
        "queue/position",
        json!({
            "sessionId": session_id,
            "clientId": "live-shuffle-owner",
            "currentIndex": 2,
            "positionMs": 0,
        }),
    );
    let playing = queue[2].clone();
    let off = api.post(
        "queue/shuffle",
        json!({ "sessionId": session_id, "enabled": false }),
    );
    let (queue_off, current, _) = api.queue(&session_id);
    assert_eq!(queue_off, songs);
    assert_eq!(off["newIndex"], current);
    assert_eq!(queue_off[current], playing);

    // And back on: the playing song starts the new shuffle.
    api.post(
        "queue/shuffle",
        json!({ "sessionId": session_id, "enabled": true }),
    );
    let (queue_on, current, _) = api.queue(&session_id);
    assert_eq!(current, 0);
    assert_eq!(queue_on[0], playing);
}

/// Editing the list part of a live queue stores it first; adding a whole
/// playlist to up next stores a snapshot of its songs.
#[test]
fn test_live_queue_edits_store_the_list() {
    if !fixtures_exist() {
        eprintln!("Skipping test: fixtures not found");
        return;
    }
    let server = TestServer::new().expect("Failed to start test server");
    server.scan_library().expect("Initial scan failed");
    let api = Api::new(&server);
    let songs = api.library_song_ids();
    let playlist_id = api.create_playlist("Edited", &songs[..5]);
    let other_playlist = api.create_playlist("Up next", &songs[5..7]);
    let session_id = api.session("live-edit-owner");
    api.post(
        "queue/start",
        json!({
            "sessionId": session_id,
            "sourceType": "playlist",
            "sourceId": playlist_id,
            "startIndex": 0,
        }),
    );

    let added = api.post(
        "queue/add",
        json!({
            "sessionId": session_id,
            "sources": [{ "sourceType": "playlist", "sourceId": other_playlist }],
            "position": "end",
        }),
    );
    assert_eq!(added["upNextCount"], 2);
    assert_eq!(
        stored_queue_rows(&server, &session_id),
        0,
        "up next isn't the list"
    );

    // Display: S0 | U5 U6 | S1 S2 S3 S4. Move S4 up below S1.
    api.post(
        "queue/move",
        json!({ "sessionId": session_id, "fromPosition": 6, "toPosition": 4 }),
    );
    assert_eq!(stored_queue_rows(&server, &session_id), 5);
    let (queue, _, _) = api.queue(&session_id);
    assert_eq!(
        queue,
        vec![
            songs[0].clone(),
            songs[5].clone(),
            songs[6].clone(),
            songs[1].clone(),
            songs[4].clone(),
            songs[2].clone(),
            songs[3].clone()
        ]
    );
}

/// Times starting queues from a large playlist. Run with
/// `FERROTUNE_TEST_BINARY=target/release/ferrotune cargo test --test custom_tests bench_large_playlist_queue_start -- --ignored --nocapture`.
#[test]
#[ignore]
fn bench_large_playlist_queue_start() {
    if !fixtures_exist() {
        return;
    }
    let server = TestServer::new().expect("Failed to start test server");
    server.scan_library().expect("Initial scan failed");
    const SONGS: i64 = 20_000;
    let runtime = tokio::runtime::Builder::new_current_thread()
        .enable_all()
        .build()
        .unwrap();
    runtime.block_on(async {
        let pool = sqlx::SqlitePool::connect(&format!("sqlite://{}", server.db_path.display()))
            .await
            .unwrap();
        let (user_id,): (i64,) = sqlx::query_as("SELECT id FROM users WHERE username = ?")
            .bind(&server.admin_user)
            .fetch_one(&pool)
            .await
            .unwrap();
        let (template,): (String,) = sqlx::query_as("SELECT id FROM songs LIMIT 1")
            .fetch_one(&pool)
            .await
            .unwrap();
        sqlx::query(
            "WITH RECURSIVE n(i) AS (SELECT 0 UNION ALL SELECT i + 1 FROM n WHERE i < ? / 10 - 1) \
             INSERT INTO albums (id, name, artist_id, song_count) \
             SELECT 'bench-album-' || i, 'Bench Album ' || i, artist_id, 10 FROM n, songs WHERE songs.id = ?",
        )
        .bind(SONGS)
        .bind(&template)
        .execute(&pool)
        .await
        .unwrap();
        sqlx::query(
            "WITH RECURSIVE n(i) AS (SELECT 0 UNION ALL SELECT i + 1 FROM n WHERE i < ? - 1) \
             INSERT INTO songs (id, title, album_id, artist_id, music_folder_id, track_number, duration, file_path, file_size, file_format) \
             SELECT 'bench-' || i, 'Bench ' || i, 'bench-album-' || (i / 10), artist_id, music_folder_id, i % 10 + 1, duration, 'bench/' || i || '.mp3', file_size, file_format \
             FROM n, songs WHERE songs.id = ?",
        )
        .bind(SONGS)
        .bind(&template)
        .execute(&pool)
        .await
        .unwrap();
        sqlx::query(
            "INSERT INTO playlists (id, name, owner_id, song_count) VALUES ('bench-pl', 'Bench', ?, ?)",
        )
        .bind(user_id)
        .bind(SONGS)
        .execute(&pool)
        .await
        .unwrap();
        sqlx::query(
            "INSERT INTO playlist_songs (playlist_id, song_id, position, entry_id) \
             SELECT 'bench-pl', id, CAST(substr(id, 7) AS INTEGER), 'e-' || id FROM songs WHERE id LIKE 'bench-%'",
        )
        .execute(&pool)
        .await
        .unwrap();
        sqlx::query(
            "INSERT INTO scrobbles (user_id, song_id, played_at, submission, play_count) \
             SELECT ?, id, datetime('now', '-200 days'), 1, 3 FROM songs WHERE id LIKE 'bench-%'",
        )
        .bind(user_id)
        .execute(&pool)
        .await
        .unwrap();
        sqlx::query(
            "INSERT INTO playlists (id, name, owner_id, song_count) VALUES ('bench-pl-5k', 'Bench 5k', ?, 5000)",
        )
        .bind(user_id)
        .execute(&pool)
        .await
        .unwrap();
        sqlx::query(
            "INSERT INTO playlist_songs (playlist_id, song_id, position, entry_id) \
             SELECT 'bench-pl-5k', song_id, position, 'e5k-' || position FROM playlist_songs \
             WHERE playlist_id = 'bench-pl' AND position < 5000",
        )
        .execute(&pool)
        .await
        .unwrap();
        sqlx::query("ANALYZE").execute(&pool).await.unwrap();
        pool.close().await;
    });

    // Restart so every connection reads the fresh planner statistics, like a
    // real server does at startup.
    let mut server = server;
    server.stop();
    let port = std::net::TcpListener::bind("127.0.0.1:0")
        .unwrap()
        .local_addr()
        .unwrap()
        .port();
    let mut command = std::process::Command::new(std::env::var("FERROTUNE_TEST_BINARY").unwrap());
    server.prepare_command(&mut command);
    let mut child = command
        .args(["serve", "--host", "127.0.0.1", "--port", &port.to_string()])
        .stdout(std::process::Stdio::null())
        .stderr(std::process::Stdio::null())
        .spawn()
        .unwrap();
    let base = format!("http://127.0.0.1:{port}/api/");
    let url = |path: &str| format!("{base}{path}");
    for _ in 0..100 {
        if reqwest::blocking::get(url("ping")).is_ok() {
            break;
        }
        std::thread::sleep(std::time::Duration::from_millis(100));
    }

    let client = reqwest::blocking::Client::new();
    let session: Value = client
        .post(url("sessions"))
        .basic_auth(&server.admin_user, Some(&server.admin_password))
        .json(&json!({ "clientName": "bench", "clientId": "bench" }))
        .send()
        .unwrap()
        .json()
        .unwrap();
    let session_id = session["id"].as_str().unwrap().to_string();
    let time = |label: &str, body: Value| {
        for _ in 0..3 {
            let started = std::time::Instant::now();
            let response = client
                .post(url("queue/start"))
                .basic_auth(&server.admin_user, Some(&server.admin_password))
                .json(&body)
                .send()
                .unwrap();
            assert!(
                response.status().is_success(),
                "{label}: {}",
                response.status()
            );
            let _: Value = response.json().unwrap();
            eprintln!("{label}: {:?}", started.elapsed());
        }
    };
    let get = |label: &str, path: &str| {
        let started = std::time::Instant::now();
        let response = client
            .get(url(path))
            .basic_auth(&server.admin_user, Some(&server.admin_password))
            .send()
            .unwrap();
        assert!(response.status().is_success());
        let _: Value = response.json().unwrap();
        eprintln!("{label}: {:?}", started.elapsed());
    };
    get(
        "playlist first page",
        "playlists/bench-pl/songs?size=100&offset=0",
    );
    get(
        "library first page",
        "search?query=*&songCount=100&songOffset=0&albumCount=0&artistCount=0",
    );

    time(
        "playlist",
        json!({"sessionId": session_id, "sourceType": "playlist", "sourceId": "bench-pl", "startIndex": 0}),
    );
    time(
        "playlist shuffle",
        json!({"sessionId": session_id, "sourceType": "playlist", "sourceId": "bench-pl", "startIndex": 0, "shuffle": true}),
    );
    time(
        "playlist sorted by title",
        json!({"sessionId": session_id, "sourceType": "playlist", "sourceId": "bench-pl", "startIndex": 0, "sort": {"field": "title", "direction": "asc"}}),
    );
    time(
        "library",
        json!({"sessionId": session_id, "sourceType": "library", "startIndex": 0}),
    );
    get(
        "queue page 10000",
        &format!("queue?sessionId={session_id}&offset=10000&limit=100"),
    );
    time(
        "playlist shuffle (for the windows below)",
        json!({"sessionId": session_id, "sourceType": "playlist", "sourceId": "bench-pl", "startIndex": 0, "shuffle": true}),
    );
    get(
        "shuffled queue page 10000",
        &format!("queue?sessionId={session_id}&offset=10000&limit=100"),
    );
    time(
        "playlist (for up next below)",
        json!({"sessionId": session_id, "sourceType": "playlist", "sourceId": "bench-pl", "startIndex": 0}),
    );
    let started = std::time::Instant::now();
    let response = client
        .post(url("queue/add"))
        .basic_auth(&server.admin_user, Some(&server.admin_password))
        .json(&json!({"sessionId": session_id, "sources": [{"sourceType": "playlist", "sourceId": "bench-pl-5k"}], "position": "end"}))
        .send()
        .unwrap();
    assert!(
        response.status().is_success(),
        "{}",
        response.text().unwrap()
    );
    eprintln!(
        "add a 5000-song playlist to up next: {:?}",
        started.elapsed()
    );
    get(
        "window with up next",
        &format!("queue/current-window?sessionId={session_id}&radius=50"),
    );
    let _ = child.kill();
    let _ = child.wait();
}
