//! Integration tests for the optional Lidarr integration.
//!
//! A tiny in-process HTTP server stands in for Lidarr so the tests never need
//! a real Lidarr instance.

mod common;

use common::{TestServer, TestServerConfig};
use serde_json::{json, Value};
use std::io::{Read, Write};
use std::net::{TcpListener, TcpStream};
use std::sync::atomic::{AtomicBool, Ordering};
use std::sync::{Arc, Mutex};
use std::thread::JoinHandle;
use std::time::Duration;

#[derive(Default)]
struct MockState {
    added: Mutex<bool>,
    requests: Mutex<Vec<String>>,
}

struct MockLidarr {
    url: String,
    shutdown: Arc<AtomicBool>,
    state: Arc<MockState>,
    handle: Option<JoinHandle<()>>,
}

impl MockLidarr {
    fn start() -> Self {
        let listener = TcpListener::bind("127.0.0.1:0").expect("bind mock Lidarr");
        listener
            .set_nonblocking(true)
            .expect("set mock Lidarr nonblocking");
        let port = listener.local_addr().unwrap().port();
        let shutdown = Arc::new(AtomicBool::new(false));
        let shutdown_for_thread = shutdown.clone();
        let state = Arc::new(MockState::default());
        let state_for_thread = state.clone();

        let handle = std::thread::spawn(move || {
            while !shutdown_for_thread.load(Ordering::Relaxed) {
                match listener.accept() {
                    Ok((stream, _)) => handle_connection(stream, &state_for_thread),
                    Err(error) if error.kind() == std::io::ErrorKind::WouldBlock => {
                        std::thread::sleep(Duration::from_millis(5));
                    }
                    Err(_) => break,
                }
            }
        });

        Self {
            url: format!("http://127.0.0.1:{port}"),
            shutdown,
            state,
            handle: Some(handle),
        }
    }

    fn requests(&self) -> Vec<String> {
        self.state.requests.lock().unwrap().clone()
    }
}

impl Drop for MockLidarr {
    fn drop(&mut self) {
        self.shutdown.store(true, Ordering::Relaxed);
        if let Some(handle) = self.handle.take() {
            let _ = handle.join();
        }
    }
}

fn handle_connection(mut stream: TcpStream, state: &MockState) {
    let _ = stream.set_read_timeout(Some(Duration::from_secs(2)));
    let mut buffer = Vec::new();
    let mut chunk = [0u8; 4096];

    loop {
        match stream.read(&mut chunk) {
            Ok(0) => return,
            Ok(read) => {
                buffer.extend_from_slice(&chunk[..read]);
                if buffer.windows(4).any(|window| window == b"\r\n\r\n") {
                    break;
                }
            }
            Err(_) => return,
        }
    }

    let header_end = buffer
        .windows(4)
        .position(|window| window == b"\r\n\r\n")
        .map(|index| index + 4)
        .unwrap_or(buffer.len());
    let headers = String::from_utf8_lossy(&buffer[..header_end]).to_string();
    let mut request_line = headers.lines().next().unwrap_or("").split_whitespace();
    let method = request_line.next().unwrap_or("GET").to_string();
    let path = request_line.next().unwrap_or("/").to_string();

    let content_length = headers
        .lines()
        .find_map(|line| {
            let (name, value) = line.split_once(':')?;
            if name.eq_ignore_ascii_case("content-length") {
                value.trim().parse::<usize>().ok()
            } else {
                None
            }
        })
        .unwrap_or(0);

    let mut body = buffer[header_end..].to_vec();
    while body.len() < content_length {
        match stream.read(&mut chunk) {
            Ok(0) | Err(_) => break,
            Ok(read) => body.extend_from_slice(&chunk[..read]),
        }
    }
    let body = String::from_utf8_lossy(&body[..body.len().min(content_length)]).to_string();
    state
        .requests
        .lock()
        .unwrap()
        .push(format!("{method} {path} {body}"));

    let (status, response) = route(&method, &path, &body, state);
    let response = if response.is_empty() {
        String::new()
    } else {
        response
    };
    let payload = format!(
        "HTTP/1.1 {status} OK\r\nContent-Type: application/json\r\nContent-Length: {}\r\nConnection: close\r\n\r\n{}",
        response.len(),
        response
    );
    let _ = stream.write_all(payload.as_bytes());
    let _ = stream.flush();
}

fn route(method: &str, path: &str, body: &str, state: &MockState) -> (u16, String) {
    if method == "GET" && path.starts_with("/api/v1/system/status") {
        return (
            200,
            json!({ "version": "3.1.0", "appName": "Lidarr" }).to_string(),
        );
    }
    if method == "GET" && path.starts_with("/api/v1/qualityprofile") {
        return (200, json!([{ "id": 1, "name": "Standard" }]).to_string());
    }
    if method == "GET" && path.starts_with("/api/v1/metadataprofile") {
        return (200, json!([{ "id": 2, "name": "Standard" }]).to_string());
    }
    if method == "GET" && path.starts_with("/api/v1/rootfolder") {
        return (
            200,
            json!([{ "id": 1, "path": "/data/media/music", "accessible": true, "freeSpace": 1000 }])
                .to_string(),
        );
    }
    if method == "GET" && path.starts_with("/api/v1/artist/lookup") {
        return (200, json!([artist_json(0)]).to_string());
    }
    if method == "GET" && path.starts_with("/api/v1/album/lookup") {
        return (200, json!([album_json(0, 0, "album-mbid-1")]).to_string());
    }
    if method == "GET" && path.starts_with("/api/v1/artist") {
        let added = *state.added.lock().unwrap();
        return (
            200,
            if added {
                json!([artist_json(42)]).to_string()
            } else {
                "[]".to_string()
            },
        );
    }
    if method == "GET" && path.starts_with("/api/v1/album") {
        return (
            200,
            json!([
                album_json(100, 42, "album-mbid-1"),
                album_json(101, 42, "album-mbid-2")
            ])
            .to_string(),
        );
    }
    if method == "GET" && path.starts_with("/api/v1/trackfile") {
        return (
            200,
            json!([{
                "id": 1,
                "artistId": 42,
                "albumId": 100,
                "path": "/lidarr-root/Test Artist/Test Album/01 - First Song.mp3",
                "size": 1234
            }])
            .to_string(),
        );
    }
    if method == "POST" && path.starts_with("/api/v1/artist") {
        *state.added.lock().unwrap() = true;
        let _ = body;
        return (201, artist_json(42).to_string());
    }
    if method == "PUT"
        && (path.starts_with("/api/v1/artist/editor") || path.starts_with("/api/v1/album/monitor"))
    {
        return (200, String::new());
    }
    if method == "DELETE"
        && (path.starts_with("/api/v1/artist/") || path.starts_with("/api/v1/album/"))
    {
        return (200, String::new());
    }
    if method == "POST" && path.starts_with("/api/v1/command") {
        return (
            201,
            json!({ "id": 9, "name": "AlbumSearch", "status": "queued" }).to_string(),
        );
    }

    (404, json!([{ "errorMessage": "not found" }]).to_string())
}

fn artist_json(id: i64) -> Value {
    json!({
        "id": id,
        "artistName": "Test Artist",
        "sortName": "Test Artist",
        "foreignArtistId": "artist-mbid-1",
        "overview": "A test artist",
        "artistType": "Group",
        "monitored": id > 0,
        "monitorNewItems": "none",
        "qualityProfileId": 1,
        "metadataProfileId": 2,
        "rootFolderPath": "/data/media/music",
        "ended": false,
        "images": [{
            "coverType": "poster",
            "url": "/MediaCover/1/poster.jpg",
            "remoteUrl": "https://images.example/artist.jpg"
        }],
        "statistics": {
            "albumCount": 1,
            "trackFileCount": 1,
            "trackCount": 3,
            "totalTrackCount": 3,
            "sizeOnDisk": 1234,
            "percentOfTracks": 33.3
        },
        "tags": []
    })
}

fn album_json(id: i64, artist_id: i64, foreign_album_id: &str) -> Value {
    json!({
        "id": id,
        "title": "Test Album",
        "artistId": artist_id,
        "foreignAlbumId": foreign_album_id,
        "monitored": id > 0,
        "albumType": "Album",
        "secondaryTypes": [],
        "releaseDate": "2020-01-01T00:00:00Z",
        "duration": 600000,
        "images": [{
            "coverType": "cover",
            "url": "/MediaCover/2/cover.jpg",
            "remoteUrl": "https://images.example/album.jpg"
        }],
        "artist": artist_json(artist_id),
        "statistics": {
            "trackFileCount": if id > 0 { 3 } else { 0 },
            "trackCount": 3,
            "totalTrackCount": 3,
            "sizeOnDisk": 1234,
            "percentOfTracks": if id > 0 { 100.0 } else { 0.0 }
        },
        "tags": []
    })
}

fn client() -> reqwest::blocking::Client {
    reqwest::blocking::Client::new()
}

fn configure_lidarr(server: &TestServer, mock: &MockLidarr) {
    configure_lidarr_with_prefixes(
        server,
        mock,
        "/lidarr-root",
        &server.music_dir.to_string_lossy(),
    );
}

fn configure_lidarr_with_prefixes(
    server: &TestServer,
    mock: &MockLidarr,
    lidarr_prefix: &str,
    ferrotune_prefix: &str,
) {
    let response = client()
        .put(server.api_url("lidarr/config"))
        .basic_auth(&server.admin_user, Some(&server.admin_password))
        .json(&json!({
            "enabled": true,
            "url": mock.url,
            "apiKey": "test-key",
            "pathLidarrPrefix": lidarr_prefix,
            "pathFerrotunePrefix": ferrotune_prefix,
            "rootFolder": "/data/media/music",
            "qualityProfileId": 1,
            "metadataProfileId": 2,
            "monitorNewItems": "none"
        }))
        .send()
        .expect("configure Lidarr request");

    assert!(
        response.status().is_success(),
        "config failed: {} {}",
        response.status(),
        response.text().unwrap_or_default()
    );
}

#[test]
fn lidarr_status_search_add_monitor_and_match() {
    let mock = MockLidarr::start();
    let server = TestServer::with_config(TestServerConfig {
        copy_fixtures: true,
        ..Default::default()
    })
    .expect("start Ferrotune");
    server.scan_library().expect("scan fixtures");

    let http = client();

    // Disabled by default.
    let status: Value = http
        .get(server.api_url("lidarr/status"))
        .basic_auth(&server.admin_user, Some(&server.admin_password))
        .send()
        .unwrap()
        .json()
        .unwrap();
    assert_eq!(status["enabled"], false);
    assert_eq!(status["available"], false);

    configure_lidarr(&server, &mock);

    let status: Value = http
        .get(server.api_url("lidarr/status"))
        .basic_auth(&server.admin_user, Some(&server.admin_password))
        .send()
        .unwrap()
        .json()
        .unwrap();
    assert_eq!(status["enabled"], true);
    assert_eq!(status["available"], true);
    assert_eq!(status["connected"], true);
    assert_eq!(status["version"], "3.1.0");
    assert_eq!(status["hasApiKey"], true);

    let profiles: Value = http
        .get(server.api_url("lidarr/profiles"))
        .basic_auth(&server.admin_user, Some(&server.admin_password))
        .send()
        .unwrap()
        .json()
        .unwrap();
    assert_eq!(profiles["qualityProfiles"][0]["name"], "Standard");
    assert_eq!(profiles["rootFolders"][0]["path"], "/data/media/music");

    let search: Value = http
        .get(server.api_url("lidarr/search?query=Test&kind=all"))
        .basic_auth(&server.admin_user, Some(&server.admin_password))
        .send()
        .unwrap()
        .json()
        .unwrap();
    assert_eq!(search["artists"][0]["artistName"], "Test Artist");
    assert_eq!(search["artists"][0]["inLibrary"], true);
    assert_eq!(search["artists"][0]["inLidarr"], false);
    assert_eq!(search["albums"][0]["title"], "Test Album");
    assert_eq!(search["albums"][0]["inLibrary"], true);
    assert_eq!(search["albums"][0]["inLidarr"], false);

    let artist_detail: Value = http
        .get(server.api_url("lidarr/artists/artist-mbid-1"))
        .basic_auth(&server.admin_user, Some(&server.admin_password))
        .send()
        .unwrap()
        .json()
        .unwrap();
    assert_eq!(artist_detail["artist"]["artistName"], "Test Artist");
    assert_eq!(artist_detail["albums"][0]["title"], "Test Album");

    // Add the artist but monitor only the requested release, then search it.
    let add: Value = http
        .post(server.api_url("lidarr/artists"))
        .basic_auth(&server.admin_user, Some(&server.admin_password))
        .json(&json!({
            "foreignArtistId": "artist-mbid-1",
            "artistName": "Test Artist",
            "monitor": "none",
            "albumsToMonitor": ["album-mbid-1"],
            "searchForMissingAlbums": true
        }))
        .send()
        .unwrap()
        .json()
        .unwrap();
    assert_eq!(add["added"], true);
    assert_eq!(add["artistId"], 42);
    assert_eq!(add["monitoredAlbums"], 1);
    assert_eq!(add["commandId"], 9);

    // The path-mapping probe samples Lidarr track files and resolves them to
    // song rows through the configured prefixes.
    let mapping: Value = http
        .post(server.api_url("lidarr/test-mapping"))
        .basic_auth(&server.admin_user, Some(&server.admin_password))
        .json(&json!({
            "pathLidarrPrefix": "/lidarr-root",
            "pathFerrotunePrefix": server.music_dir.to_string_lossy()
        }))
        .send()
        .unwrap()
        .json()
        .unwrap();
    assert!(mapping["sampled"].as_i64().unwrap() >= 1);
    assert!(mapping["matched"].as_i64().unwrap() >= 1);

    // Monitor/unmonitor endpoints accept the Lidarr ids returned by search.
    for endpoint in ["lidarr/artists/monitor", "lidarr/albums/monitor"] {
        let payload = if endpoint.contains("artists") {
            json!({ "artistIds": [42], "monitored": false })
        } else {
            json!({ "albumIds": [100], "monitored": false })
        };
        let response = http
            .put(server.api_url(endpoint))
            .basic_auth(&server.admin_user, Some(&server.admin_password))
            .json(&payload)
            .send()
            .unwrap();
        assert!(response.status().is_success(), "{endpoint} failed");
    }

    // Find a local album and confirm path-based matching.
    let local: Value = http
        .get(server.api_url("search?query=Test%20Album&albumCount=5&artistCount=0&songCount=0"))
        .basic_auth(&server.admin_user, Some(&server.admin_password))
        .send()
        .unwrap()
        .json()
        .unwrap();
    let album_id = local["searchResult"]["album"][0]["id"]
        .as_str()
        .expect("local album id")
        .to_string();

    let matched: Value = http
        .get(server.api_url(&format!("lidarr/match?entityType=album&id={album_id}")))
        .basic_auth(&server.admin_user, Some(&server.admin_password))
        .send()
        .unwrap()
        .json()
        .unwrap();
    assert_eq!(matched["matched"], true);
    assert_eq!(matched["matchType"], "path");
    assert_eq!(matched["state"], "complete");
    assert_eq!(matched["lidarrAlbumId"], 100);
    assert!(matched["localSongCount"].as_i64().unwrap() >= 1);

    let artist_id = local["searchResult"]["album"][0]["artistId"]
        .as_str()
        .expect("local artist id")
        .to_string();
    let matched_artist: Value = http
        .get(server.api_url(&format!("lidarr/match?entityType=artist&id={artist_id}")))
        .basic_auth(&server.admin_user, Some(&server.admin_password))
        .send()
        .unwrap()
        .json()
        .unwrap();
    assert_eq!(matched_artist["matched"], true);
    assert_eq!(matched_artist["matchType"], "path");
    assert_eq!(matched_artist["lidarrArtistId"], 42);

    // Removal preview reports counts, size, and the path-confirmed safety gate.
    let preview: Value = http
        .get(server.api_url(&format!(
            "lidarr/removal-preview?entityType=album&id={album_id}"
        )))
        .basic_auth(&server.admin_user, Some(&server.admin_password))
        .send()
        .unwrap()
        .json()
        .unwrap();
    assert_eq!(preview["matched"], true);
    assert_eq!(preview["matchType"], "path");
    assert_eq!(preview["canRemoveFromLidarr"], true);
    assert_eq!(preview["canDeleteFiles"], true);
    assert_eq!(preview["localSongCount"], 3);
    assert!(preview["localSizeBytes"].as_i64().unwrap() > 0);
    assert_eq!(preview["permanentDeleteAllowed"], false);
    assert_eq!(preview["albumMayBeReadded"], true);

    // Deleting files without removing the record is rejected to avoid Lidarr
    // downloading the album again.
    let coupled = http
        .post(server.api_url("lidarr/remove"))
        .basic_auth(&server.admin_user, Some(&server.admin_password))
        .json(&json!({
            "entityType": "album",
            "id": album_id,
            "removeFromLidarr": false,
            "fileAction": "recycle",
            "addImportListExclusion": false,
            "unmonitorAlbum": false
        }))
        .send()
        .unwrap();
    assert_eq!(coupled.status(), reqwest::StatusCode::BAD_REQUEST);

    // Remove the album from Lidarr and move its files to the recycle bin.
    let removal: Value = http
        .post(server.api_url("lidarr/remove"))
        .basic_auth(&server.admin_user, Some(&server.admin_password))
        .json(&json!({
            "entityType": "album",
            "id": album_id,
            "removeFromLidarr": true,
            "fileAction": "recycle",
            "addImportListExclusion": false,
            "unmonitorAlbum": false
        }))
        .send()
        .unwrap()
        .json()
        .unwrap();
    assert_eq!(removal["success"], true);
    assert_eq!(removal["lidarrRemoved"], true);
    assert_eq!(removal["recycledSongs"], 3);

    let recycle_bin: Value = http
        .get(server.api_url("recycle-bin"))
        .basic_auth(&server.admin_user, Some(&server.admin_password))
        .send()
        .unwrap()
        .json()
        .unwrap();
    assert!(recycle_bin["totalCount"].as_i64().unwrap() >= 3);

    let requests = mock.requests();
    assert!(
        requests.iter().any(|request| {
            request.starts_with("DELETE /api/v1/album/100?")
                && request.contains("deleteFiles=false")
        }),
        "expected Lidarr album deletion with deleteFiles=false, got: {requests:?}"
    );
}

#[test]
fn lidarr_track_removal_blocks_name_only_and_honors_permanent_setting() {
    let mock = MockLidarr::start();
    let server = TestServer::with_config(TestServerConfig {
        copy_fixtures: true,
        ..Default::default()
    })
    .expect("start Ferrotune");
    server.scan_library().expect("scan fixtures");
    let http = client();

    // Wrong Lidarr prefix: matching falls back to names, which must not allow
    // file deletion.
    configure_lidarr_with_prefixes(
        &server,
        &mock,
        "/wrong-lidarr-root",
        &server.music_dir.to_string_lossy(),
    );

    let add: Value = http
        .post(server.api_url("lidarr/artists"))
        .basic_auth(&server.admin_user, Some(&server.admin_password))
        .json(&json!({
            "foreignArtistId": "artist-mbid-1",
            "artistName": "Test Artist",
            "monitor": "none",
            "albumsToMonitor": [],
            "searchForMissingAlbums": false
        }))
        .send()
        .unwrap()
        .json()
        .unwrap();
    assert_eq!(add["added"], true);

    let local: Value = http
        .get(server.api_url("search?query=First%20Song&artistCount=0&albumCount=0&songCount=5"))
        .basic_auth(&server.admin_user, Some(&server.admin_password))
        .send()
        .unwrap()
        .json()
        .unwrap();
    let song_id = local["searchResult"]["song"][0]["id"]
        .as_str()
        .expect("local song id")
        .to_string();

    let preview: Value = http
        .get(server.api_url(&format!(
            "lidarr/removal-preview?entityType=song&id={song_id}"
        )))
        .basic_auth(&server.admin_user, Some(&server.admin_password))
        .send()
        .unwrap()
        .json()
        .unwrap();
    assert_eq!(preview["matched"], true);
    assert_eq!(preview["matchType"], "name");
    assert_eq!(preview["canDeleteFiles"], false);

    let blocked = http
        .post(server.api_url("lidarr/remove"))
        .basic_auth(&server.admin_user, Some(&server.admin_password))
        .json(&json!({
            "entityType": "song",
            "id": song_id,
            "removeFromLidarr": false,
            "fileAction": "recycle",
            "addImportListExclusion": false,
            "unmonitorAlbum": true
        }))
        .send()
        .unwrap();
    assert_eq!(blocked.status(), reqwest::StatusCode::BAD_REQUEST);

    // Correct mapping unlocks file deletion.
    configure_lidarr(&server, &mock);

    let removal: Value = http
        .post(server.api_url("lidarr/remove"))
        .basic_auth(&server.admin_user, Some(&server.admin_password))
        .json(&json!({
            "entityType": "song",
            "id": song_id,
            "removeFromLidarr": false,
            "fileAction": "recycle",
            "addImportListExclusion": false,
            "unmonitorAlbum": true
        }))
        .send()
        .unwrap()
        .json()
        .unwrap();
    assert_eq!(removal["success"], true);
    assert_eq!(removal["recycledSongs"], 1);
    assert_eq!(removal["lidarrRemoved"], false);

    let requests = mock.requests();
    assert!(
        requests.iter().any(|request| {
            request.starts_with("PUT /api/v1/album/monitor")
                && request.contains("\"monitored\":false")
        }),
        "expected the album to be unmonitored, got: {requests:?}"
    );

    // Permanent deletion is gated by the server setting.
    let second: Value = http
        .get(server.api_url("search?query=Second%20Song&artistCount=0&albumCount=0&songCount=5"))
        .basic_auth(&server.admin_user, Some(&server.admin_password))
        .send()
        .unwrap()
        .json()
        .unwrap();
    let second_id = second["searchResult"]["song"][0]["id"]
        .as_str()
        .expect("second song id")
        .to_string();

    let blocked = http
        .post(server.api_url("lidarr/remove"))
        .basic_auth(&server.admin_user, Some(&server.admin_password))
        .json(&json!({
            "entityType": "song",
            "id": second_id,
            "removeFromLidarr": false,
            "fileAction": "permanent",
            "addImportListExclusion": false,
            "unmonitorAlbum": true
        }))
        .send()
        .unwrap();
    assert_eq!(blocked.status(), reqwest::StatusCode::FORBIDDEN);

    let config = http
        .put(server.api_url("config"))
        .basic_auth(&server.admin_user, Some(&server.admin_password))
        .json(&json!({ "allowFileDeletion": true }))
        .send()
        .unwrap();
    assert!(config.status().is_success());

    let permanent: Value = http
        .post(server.api_url("lidarr/remove"))
        .basic_auth(&server.admin_user, Some(&server.admin_password))
        .json(&json!({
            "entityType": "song",
            "id": second_id,
            "removeFromLidarr": false,
            "fileAction": "permanent",
            "addImportListExclusion": false,
            "unmonitorAlbum": true
        }))
        .send()
        .unwrap()
        .json()
        .unwrap();
    assert_eq!(permanent["success"], true);
    assert_eq!(permanent["permanentlyDeletedSongs"], 1);

    let deleted = http
        .get(server.api_url(&format!("songs/{second_id}")))
        .basic_auth(&server.admin_user, Some(&server.admin_password))
        .send()
        .unwrap();
    assert_eq!(deleted.status(), reqwest::StatusCode::NOT_FOUND);
    assert!(!server
        .music_dir
        .join("Test Artist/Test Album/02 - Second Song.mp3")
        .exists());
}

#[test]
fn lidarr_is_admin_only_and_disabled_by_default() {
    let server = TestServer::with_config(TestServerConfig {
        copy_fixtures: true,
        ..Default::default()
    })
    .expect("start Ferrotune");

    let http = client();
    let create: Value = http
        .post(server.api_url("users"))
        .basic_auth(&server.admin_user, Some(&server.admin_password))
        .json(&json!({
            "username": "lidarr-listener",
            "password": "listener-pass",
            "isAdmin": false
        }))
        .send()
        .unwrap()
        .json()
        .unwrap();
    let username = create["username"]
        .as_str()
        .expect("created username")
        .to_string();

    let response = http
        .get(server.api_url("lidarr/status"))
        .basic_auth(&username, Some("listener-pass"))
        .send()
        .unwrap();
    assert_eq!(response.status(), reqwest::StatusCode::UNAUTHORIZED);

    let response = http
        .post(server.api_url("lidarr/remove"))
        .basic_auth(&username, Some("listener-pass"))
        .json(&json!({
            "entityType": "album",
            "id": "al-does-not-matter",
            "removeFromLidarr": true,
            "fileAction": "keep",
            "addImportListExclusion": false,
            "unmonitorAlbum": false
        }))
        .send()
        .unwrap();
    assert_eq!(response.status(), reqwest::StatusCode::UNAUTHORIZED);

    let response = http.get(server.api_url("lidarr/status")).send().unwrap();
    assert_eq!(response.status(), reqwest::StatusCode::UNAUTHORIZED);

    // Admin sees the feature gate, but it stays off without configuration.
    let response = http
        .get(server.api_url("lidarr/status"))
        .basic_auth(&server.admin_user, Some(&server.admin_password))
        .send()
        .unwrap();
    assert!(response.status().is_success());
    let status: Value = response.json().unwrap();
    assert_eq!(status["enabled"], false);
    assert_eq!(status["available"], false);
}
