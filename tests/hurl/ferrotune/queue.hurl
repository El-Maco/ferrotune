# Server-Side Queue API Tests
# Tests the new server-authoritative queue management endpoints
#
# Test Configuration:
# @requires_fixtures
# @requires_scan

# ============================================================================
# SETUP - Get test data
# ============================================================================

# Get some songs for the queue
GET {{base_url}}/api/songs/random?size=7
Authorization: Basic {{auth_basic}}
HTTP 200
[Captures]
song_1: jsonpath "$.song[0].id"
song_2: jsonpath "$.song[1].id"
song_3: jsonpath "$.song[2].id"
song_4: jsonpath "$.song[3].id"
song_5: jsonpath "$.song[4].id"
song_6: jsonpath "$.song[5].id"
song_7: jsonpath "$.song[6].id"

# Get an album for source testing
GET {{base_url}}/api/albums?type=newest&size=1
Authorization: Basic {{auth_basic}}
HTTP 200
[Captures]
test_album_id: jsonpath "$.album[0].id"
test_album_name: jsonpath "$.album[0].name"

# Create a playback session (required for all queue operations)
POST {{base_url}}/api/sessions
Authorization: Basic {{auth_basic}}
Content-Type: application/json
{
  "clientName": "hurl-test",
  "clientId": "hurl-owner"
}
HTTP 200
[Captures]
test_session_id: jsonpath "$.id"

# Test: Passive connect from another tab must not steal or clear ownership
POST {{base_url}}/api/sessions
Authorization: Basic {{auth_basic}}
Content-Type: application/json
{
  "clientName": "hurl-follower",
  "clientId": "hurl-follower"
}
HTTP 200
[Asserts]
jsonpath "$.id" == "{{test_session_id}}"
jsonpath "$.ownerClientId" == "hurl-owner"

# Test: takeOver requires a clientId so it cannot clear ownership accidentally
POST {{base_url}}/api/sessions/{{test_session_id}}/command
Authorization: Basic {{auth_basic}}
Content-Type: application/json
{
  "action": "takeOver",
  "clientName": "hurl-test"
}
HTTP 400

# Test: takeOver accepts explicit nulls for every optional field (the native
# Android client encodes unset fields as null, wakeTarget included)
POST {{base_url}}/api/sessions/{{test_session_id}}/command
Authorization: Basic {{auth_basic}}
Content-Type: application/json
{
  "action": "takeOver",
  "positionMs": null,
  "currentIndex": null,
  "clientName": "hurl-test",
  "clientId": "hurl-owner",
  "resumePlayback": null,
  "wakeTarget": null
}
HTTP 200

GET {{base_url}}/api/sessions
Authorization: Basic {{auth_basic}}
HTTP 200
[Asserts]
jsonpath "$.ownerClientId" == "hurl-owner"

# ============================================================================
# START QUEUE - Create queue from album source
# ============================================================================

# Test: Start queue from album
POST {{base_url}}/api/queue/start
Authorization: Basic {{auth_basic}}
Content-Type: application/json
{
  "sessionId": "{{test_session_id}}",
  "sourceType": "album",
  "sourceId": "{{test_album_id}}",
  "sourceName": "{{test_album_name}}",
  "startIndex": 0,
  "shuffle": false
}
HTTP 200
[Asserts]
header "Content-Type" contains "application/json"
jsonpath "$.totalCount" >= 1
jsonpath "$.currentIndex" == 0
jsonpath "$.isShuffled" == false
jsonpath "$.repeatMode" == "off"
jsonpath "$.window.offset" == 0
jsonpath "$.window.songs" count >= 1
jsonpath "$.window.songs[0].position" == 0
jsonpath "$.window.songs[0].song.id" exists
jsonpath "$.window.songs[0].song.title" exists

# ============================================================================
# GET QUEUE - Retrieve queue state
# ============================================================================

# Test: Get queue with default pagination
GET {{base_url}}/api/queue?sessionId={{test_session_id}}
Authorization: Basic {{auth_basic}}
HTTP 200
[Asserts]
jsonpath "$.totalCount" >= 1
jsonpath "$.currentIndex" == 0
jsonpath "$.isShuffled" == false
jsonpath "$.repeatMode" == "off"
jsonpath "$.source.type" == "album"
jsonpath "$.source.id" == "{{test_album_id}}"
jsonpath "$.window.songs" count >= 1

# Test: Get queue with explicit pagination
GET {{base_url}}/api/queue?offset=0&limit=10&sessionId={{test_session_id}}
Authorization: Basic {{auth_basic}}
HTTP 200
[Asserts]
jsonpath "$.window.offset" == 0

# ============================================================================
# CURRENT WINDOW - Get window around current position
# ============================================================================

# Test: Get current window
GET {{base_url}}/api/queue/current-window?radius=5&sessionId={{test_session_id}}
Authorization: Basic {{auth_basic}}
HTTP 200
[Asserts]
jsonpath "$.totalCount" >= 1
jsonpath "$.currentIndex" == 0
jsonpath "$.window.songs" count >= 1

# ============================================================================
# UPDATE POSITION - Change current track
# ============================================================================

# Test: Update position to index 1 (if queue has more than 1 song)
POST {{base_url}}/api/queue/position
Authorization: Basic {{auth_basic}}
Content-Type: application/json
{
  "sessionId": "{{test_session_id}}",
  "clientId": "hurl-owner",
  "currentIndex": 0,
  "positionMs": 5000
}
HTTP 200
[Asserts]
jsonpath "$.success" == true

# Test: Stale/non-owner clients cannot overwrite queue position
POST {{base_url}}/api/queue/position
Authorization: Basic {{auth_basic}}
Content-Type: application/json
{
  "sessionId": "{{test_session_id}}",
  "clientId": "hurl-stale-owner",
  "currentIndex": 0,
  "positionMs": 2500
}
HTTP 403

# Test: Starting a queue with a real clientId reclaims a disconnected owner
POST {{base_url}}/api/sessions/{{test_session_id}}/command
Authorization: Basic {{auth_basic}}
Content-Type: application/json
{
  "action": "takeOver",
  "clientName": "stale-hurl-owner",
  "clientId": "hurl-stale-owner"
}
HTTP 200

POST {{base_url}}/api/queue/position
Authorization: Basic {{auth_basic}}
Content-Type: application/json
{
  "sessionId": "{{test_session_id}}",
  "clientId": "hurl-owner",
  "currentIndex": 0,
  "positionMs": 3000
}
HTTP 403

POST {{base_url}}/api/queue/start
Authorization: Basic {{auth_basic}}
Content-Type: application/json
{
  "sessionId": "{{test_session_id}}",
  "sourceType": "album",
  "sourceId": "{{test_album_id}}",
  "sourceName": "{{test_album_name}}",
  "startIndex": 0,
  "shuffle": false,
  "clientId": "hurl-owner",
  "clientName": "hurl-test"
}
HTTP 200

POST {{base_url}}/api/queue/position
Authorization: Basic {{auth_basic}}
Content-Type: application/json
{
  "sessionId": "{{test_session_id}}",
  "clientId": "hurl-owner",
  "currentIndex": 0,
  "positionMs": 3500
}
HTTP 200
[Asserts]
jsonpath "$.success" == true

# ============================================================================
# ADD TO QUEUE - Add songs at different positions
# ============================================================================

# Start fresh queue with single song
POST {{base_url}}/api/queue/start
Authorization: Basic {{auth_basic}}
Content-Type: application/json
{
  "sessionId": "{{test_session_id}}",
  "sourceType": "library",
  "startIndex": 0,
  "shuffle": false
}
HTTP 200
[Captures]
initial_count: jsonpath "$.totalCount"

# Test: Add song to end
POST {{base_url}}/api/queue/add
Authorization: Basic {{auth_basic}}
Content-Type: application/json
{
  "sessionId": "{{test_session_id}}",
  "songIds": ["{{song_1}}"],
  "position": "end"
}
HTTP 200
[Asserts]
jsonpath "$.success" == true

# Test: Sources carry filters, like a queue start (only the Rock genre's
# "First Song" matches)
POST {{base_url}}/api/queue/add
Authorization: Basic {{auth_basic}}
Content-Type: application/json
{
  "sessionId": "{{test_session_id}}",
  "sources": [
    { "sourceType": "genre", "sourceId": "Rock", "filters": { "filter": "First" } }
  ],
  "position": "end"
}
HTTP 200
[Asserts]
jsonpath "$.success" == true
jsonpath "$.addedCount" == 1

# Test: Add song as "next"
POST {{base_url}}/api/queue/add
Authorization: Basic {{auth_basic}}
Content-Type: application/json
{
  "sessionId": "{{test_session_id}}",
  "songIds": ["{{song_2}}"],
  "position": "next"
}
HTTP 200
[Asserts]
jsonpath "$.success" == true

# Test: Add multiple songs at end
POST {{base_url}}/api/queue/add
Authorization: Basic {{auth_basic}}
Content-Type: application/json
{
  "sessionId": "{{test_session_id}}",
  "songIds": ["{{song_3}}", "{{song_4}}"],
  "position": "end"
}
HTTP 200
[Asserts]
jsonpath "$.success" == true

# ============================================================================
# REMOVE FROM QUEUE - Remove songs
# ============================================================================

# First, start a small test queue
POST {{base_url}}/api/queue/start
Authorization: Basic {{auth_basic}}
Content-Type: application/json
{
  "sessionId": "{{test_session_id}}",
  "sourceType": "album",
  "sourceId": "{{test_album_id}}",
  "startIndex": 0,
  "shuffle": false
}
HTTP 200

# Get current count
GET {{base_url}}/api/queue?sessionId={{test_session_id}}
Authorization: Basic {{auth_basic}}
HTTP 200
[Captures]
queue_count_before: jsonpath "$.totalCount"

# Test: Remove song at position 0 (current track can't be removed, will shift to next)
DELETE {{base_url}}/api/queue/0?sessionId={{test_session_id}}
Authorization: Basic {{auth_basic}}
HTTP 200
[Asserts]
jsonpath "$.success" == true

# ============================================================================
# MOVE IN QUEUE - Reorder songs
# ============================================================================

# Start a queue with multiple songs (explicit list to ensure size)
POST {{base_url}}/api/queue/start
Authorization: Basic {{auth_basic}}
Content-Type: application/json
{
  "sessionId": "{{test_session_id}}",
  "sourceType": "library",
  "songIds": ["{{song_1}}", "{{song_2}}", "{{song_3}}"],
  "startIndex": 0,
  "shuffle": false
}
HTTP 200
[Asserts]
jsonpath "$.totalCount" == 3

# Test: Move song from position 1 to position 2 (if queue has 3+ songs)
POST {{base_url}}/api/queue/move
Authorization: Basic {{auth_basic}}
Content-Type: application/json
{
  "sessionId": "{{test_session_id}}",
  "fromPosition": 1,
  "toPosition": 2
}
HTTP 200
[Asserts]
jsonpath "$.success" == true

# Test: Moving the current track keeps it current at its new position
POST {{base_url}}/api/queue/move
Authorization: Basic {{auth_basic}}
Content-Type: application/json
{
  "sessionId": "{{test_session_id}}",
  "fromPosition": 0,
  "toPosition": 2
}
HTTP 200
[Asserts]
jsonpath "$.success" == true
jsonpath "$.newIndex" == 2

GET {{base_url}}/api/queue?sessionId={{test_session_id}}
Authorization: Basic {{auth_basic}}
HTTP 200
[Asserts]
jsonpath "$.currentIndex" == 2
jsonpath "$.window.songs[2].song.id" == "{{song_1}}"

# Test: Removing after moves (rows now stored out of position order)
# shifts the remaining rows without a position conflict
DELETE {{base_url}}/api/queue/0?sessionId={{test_session_id}}
Authorization: Basic {{auth_basic}}
HTTP 200

GET {{base_url}}/api/queue?sessionId={{test_session_id}}
Authorization: Basic {{auth_basic}}
HTTP 200
[Asserts]
jsonpath "$.totalCount" == 2
jsonpath "$.currentIndex" == 1
jsonpath "$.window.songs[1].song.id" == "{{song_1}}"

# ============================================================================
# SHUFFLE - Toggle shuffle mode
# ============================================================================

# Start a fresh queue
POST {{base_url}}/api/queue/start
Authorization: Basic {{auth_basic}}
Content-Type: application/json
{
  "sessionId": "{{test_session_id}}",
  "sourceType": "album",
  "sourceId": "{{test_album_id}}",
  "startIndex": 0,
  "shuffle": false
}
HTTP 200
[Asserts]
jsonpath "$.isShuffled" == false

# Test: Enable shuffle
POST {{base_url}}/api/queue/shuffle
Authorization: Basic {{auth_basic}}
Content-Type: application/json
{
  "sessionId": "{{test_session_id}}",
  "enabled": true
}
HTTP 200
[Asserts]
jsonpath "$.success" == true
jsonpath "$.newIndex" exists

# Verify shuffle is enabled
GET {{base_url}}/api/queue?sessionId={{test_session_id}}
Authorization: Basic {{auth_basic}}
HTTP 200
[Asserts]
jsonpath "$.isShuffled" == true

# Test: Disable shuffle
POST {{base_url}}/api/queue/shuffle
Authorization: Basic {{auth_basic}}
Content-Type: application/json
{
  "sessionId": "{{test_session_id}}",
  "enabled": false
}
HTTP 200
[Asserts]
jsonpath "$.success" == true

# Verify shuffle is disabled
GET {{base_url}}/api/queue?sessionId={{test_session_id}}
Authorization: Basic {{auth_basic}}
HTTP 200
[Asserts]
jsonpath "$.isShuffled" == false

# ============================================================================
# REPEAT MODE - Set repeat mode
# ============================================================================

# Test: Set repeat mode to "all"
POST {{base_url}}/api/queue/repeat
Authorization: Basic {{auth_basic}}
Content-Type: application/json
{
  "sessionId": "{{test_session_id}}",
  "mode": "all"
}
HTTP 200
[Asserts]
jsonpath "$.success" == true

# Verify repeat mode
GET {{base_url}}/api/queue?sessionId={{test_session_id}}
Authorization: Basic {{auth_basic}}
HTTP 200
[Asserts]
jsonpath "$.repeatMode" == "all"

# Test: Set repeat mode to "one"
POST {{base_url}}/api/queue/repeat
Authorization: Basic {{auth_basic}}
Content-Type: application/json
{
  "sessionId": "{{test_session_id}}",
  "mode": "one"
}
HTTP 200
[Asserts]
jsonpath "$.success" == true

# Test: Set repeat mode back to "off"
POST {{base_url}}/api/queue/repeat
Authorization: Basic {{auth_basic}}
Content-Type: application/json
{
  "sessionId": "{{test_session_id}}",
  "mode": "off"
}
HTTP 200
[Asserts]
jsonpath "$.success" == true

# ============================================================================
# START WITH SHUFFLE - Create shuffled queue
# ============================================================================

# Test: Start queue with shuffle enabled
POST {{base_url}}/api/queue/start
Authorization: Basic {{auth_basic}}
Content-Type: application/json
{
  "sessionId": "{{test_session_id}}",
  "sourceType": "album",
  "sourceId": "{{test_album_id}}",
  "sourceName": "{{test_album_name}}",
  "startIndex": 0,
  "shuffle": true
}
HTTP 200
[Asserts]
jsonpath "$.isShuffled" == true
jsonpath "$.currentIndex" >= 0

# ============================================================================
# SHUFFLE WITH REORDER - Test that manual reorders are preserved
# ============================================================================

# Start shuffled queue (explicit list to ensure size)
POST {{base_url}}/api/queue/start
Authorization: Basic {{auth_basic}}
Content-Type: application/json
{
  "sessionId": "{{test_session_id}}",
  "sourceType": "library",
  "songIds": ["{{song_1}}", "{{song_2}}", "{{song_3}}"],
  "startIndex": 0,
  "startSongId": "{{song_1}}",
  "shuffle": true
}
HTTP 200
[Asserts]
jsonpath "$.totalCount" == 3
jsonpath "$.isShuffled" == true

# Move a song in the shuffled queue
POST {{base_url}}/api/queue/move
Authorization: Basic {{auth_basic}}
Content-Type: application/json
{
  "sessionId": "{{test_session_id}}",
  "fromPosition": 1,
  "toPosition": 2
}
HTTP 200
[Asserts]
jsonpath "$.success" == true

# Verify queue still shuffled after reorder
GET {{base_url}}/api/queue?sessionId={{test_session_id}}
Authorization: Basic {{auth_basic}}
HTTP 200
[Asserts]
jsonpath "$.isShuffled" == true

# ============================================================================
# SHUFFLED PLAY NEXT - Insert immediately after current in display order
# ============================================================================

# Start shuffled queue with a fixed current song at display position 0
POST {{base_url}}/api/queue/start
Authorization: Basic {{auth_basic}}
Content-Type: application/json
{
  "sessionId": "{{test_session_id}}",
  "sourceType": "library",
  "songIds": ["{{song_1}}", "{{song_2}}", "{{song_3}}"],
  "startIndex": 0,
  "startSongId": "{{song_1}}",
  "shuffle": true
}
HTTP 200
[Asserts]
jsonpath "$.totalCount" == 3
jsonpath "$.currentIndex" == 0
jsonpath "$.isShuffled" == true
jsonpath "$.window.songs[0].song.id" == "{{song_1}}"

# First play-next insert should land at display position 1
POST {{base_url}}/api/queue/add
Authorization: Basic {{auth_basic}}
Content-Type: application/json
{
  "sessionId": "{{test_session_id}}",
  "songIds": ["{{song_4}}"],
  "position": "next",
  "currentIndex": 0
}
HTTP 200
[Asserts]
jsonpath "$.success" == true
jsonpath "$.newIndex" == 0
jsonpath "$.totalCount" == 4
jsonpath "$.addedCount" == 1

GET {{base_url}}/api/queue/current-window?sessionId={{test_session_id}}&radius=10
Authorization: Basic {{auth_basic}}
HTTP 200
[Asserts]
jsonpath "$.totalCount" == 4
jsonpath "$.currentIndex" == 0
jsonpath "$.window.songs[0].song.id" == "{{song_1}}"
jsonpath "$.window.songs[1].song.id" == "{{song_4}}"

# Second play-next insert should stack ahead of the previous insert
POST {{base_url}}/api/queue/add
Authorization: Basic {{auth_basic}}
Content-Type: application/json
{
  "sessionId": "{{test_session_id}}",
  "songIds": ["{{song_5}}"],
  "position": "next",
  "currentIndex": 0
}
HTTP 200
[Asserts]
jsonpath "$.success" == true
jsonpath "$.newIndex" == 0
jsonpath "$.totalCount" == 5
jsonpath "$.addedCount" == 1

GET {{base_url}}/api/queue/current-window?sessionId={{test_session_id}}&radius=10
Authorization: Basic {{auth_basic}}
HTTP 200
[Asserts]
jsonpath "$.totalCount" == 5
jsonpath "$.currentIndex" == 0
jsonpath "$.window.songs[0].song.id" == "{{song_1}}"
jsonpath "$.window.songs[1].song.id" == "{{song_5}}"
jsonpath "$.window.songs[2].song.id" == "{{song_4}}"

# ============================================================================
# UP NEXT - Separate explicit queue, playlist continues after it
# ============================================================================

# Start a fresh context with four songs
POST {{base_url}}/api/queue/start
Authorization: Basic {{auth_basic}}
Content-Type: application/json
{
  "sessionId": "{{test_session_id}}",
  "sourceType": "library",
  "songIds": ["{{song_1}}", "{{song_2}}", "{{song_3}}", "{{song_4}}"],
  "startIndex": 0,
  "shuffle": false
}
HTTP 200
[Asserts]
jsonpath "$.totalCount" == 4
jsonpath "$.currentIndex" == 0
jsonpath "$.upNextCount" == 0
jsonpath "$.window.songs[0].song.id" == "{{song_1}}"
jsonpath "$.window.songs[0].origin" == "source"

# Play next prepends to the up-next queue
POST {{base_url}}/api/queue/add
Authorization: Basic {{auth_basic}}
Content-Type: application/json
{
  "sessionId": "{{test_session_id}}",
  "songIds": ["{{song_5}}"],
  "position": "next"
}
HTTP 200
[Asserts]
jsonpath "$.success" == true
jsonpath "$.totalCount" == 5
jsonpath "$.newIndex" == 0
jsonpath "$.upNextCount" == 1

POST {{base_url}}/api/queue/add
Authorization: Basic {{auth_basic}}
Content-Type: application/json
{
  "sessionId": "{{test_session_id}}",
  "songIds": ["{{song_6}}"],
  "position": "next"
}
HTTP 200
[Asserts]
jsonpath "$.totalCount" == 6
jsonpath "$.upNextCount" == 2

# Add to queue appends after the existing up-next rows
POST {{base_url}}/api/queue/add
Authorization: Basic {{auth_basic}}
Content-Type: application/json
{
  "sessionId": "{{test_session_id}}",
  "songIds": ["{{song_7}}"],
  "position": "end"
}
HTTP 200
[Asserts]
jsonpath "$.totalCount" == 7
jsonpath "$.upNextCount" == 3

GET {{base_url}}/api/queue/current-window?sessionId={{test_session_id}}&radius=10
Authorization: Basic {{auth_basic}}
HTTP 200
[Asserts]
jsonpath "$.currentIndex" == 0
jsonpath "$.upNextCount" == 3
jsonpath "$.window.songs[0].song.id" == "{{song_1}}"
jsonpath "$.window.songs[1].song.id" == "{{song_6}}"
jsonpath "$.window.songs[1].origin" == "upNext"
jsonpath "$.window.songs[2].song.id" == "{{song_5}}"
jsonpath "$.window.songs[2].origin" == "upNext"
jsonpath "$.window.songs[3].song.id" == "{{song_7}}"
jsonpath "$.window.songs[3].origin" == "upNext"
jsonpath "$.window.songs[4].song.id" == "{{song_2}}"
jsonpath "$.window.songs[4].origin" == "source"

# Playing an up-next song moves it into the source list: it is ordinary
# history from then on, and display positions don't change
POST {{base_url}}/api/queue/position
Authorization: Basic {{auth_basic}}
Content-Type: application/json
{
  "sessionId": "{{test_session_id}}",
  "clientId": "hurl-owner",
  "currentIndex": 1,
  "positionMs": 0
}
HTTP 200
[Asserts]
jsonpath "$.newIndex" == 1
jsonpath "$.upNextCount" == 2
jsonpath "$.totalCount" == 7

GET {{base_url}}/api/queue/current-window?sessionId={{test_session_id}}&radius=10
Authorization: Basic {{auth_basic}}
HTTP 200
[Asserts]
jsonpath "$.currentIndex" == 1
jsonpath "$.window.songs[1].song.id" == "{{song_6}}"
jsonpath "$.window.songs[1].origin" == "source"
jsonpath "$.window.songs[2].song.id" == "{{song_5}}"
jsonpath "$.window.songs[2].origin" == "upNext"

POST {{base_url}}/api/queue/position
Authorization: Basic {{auth_basic}}
Content-Type: application/json
{
  "sessionId": "{{test_session_id}}",
  "clientId": "hurl-owner",
  "currentIndex": 2,
  "positionMs": 0
}
HTTP 200
[Asserts]
jsonpath "$.upNextCount" == 1

POST {{base_url}}/api/queue/position
Authorization: Basic {{auth_basic}}
Content-Type: application/json
{
  "sessionId": "{{test_session_id}}",
  "clientId": "hurl-owner",
  "currentIndex": 3,
  "positionMs": 0
}
HTTP 200
[Asserts]
jsonpath "$.upNextCount" == 0

# The playlist resumes after the up-next rows are exhausted
POST {{base_url}}/api/queue/position
Authorization: Basic {{auth_basic}}
Content-Type: application/json
{
  "sessionId": "{{test_session_id}}",
  "clientId": "hurl-owner",
  "currentIndex": 4,
  "positionMs": 0
}
HTTP 200
[Asserts]
jsonpath "$.newIndex" == 4
jsonpath "$.upNextCount" == 0

GET {{base_url}}/api/queue/current-window?sessionId={{test_session_id}}&radius=10
Authorization: Basic {{auth_basic}}
HTTP 200
[Asserts]
jsonpath "$.currentIndex" == 4
jsonpath "$.window.songs[4].song.id" == "{{song_2}}"
jsonpath "$.window.songs[4].origin" == "source"

# Clear up next keeps the playlist playing and leaves played history alone
POST {{base_url}}/api/queue/add
Authorization: Basic {{auth_basic}}
Content-Type: application/json
{
  "sessionId": "{{test_session_id}}",
  "songIds": ["{{song_5}}"],
  "position": "next"
}
HTTP 200

DELETE {{base_url}}/api/queue/up-next?sessionId={{test_session_id}}
Authorization: Basic {{auth_basic}}
HTTP 200
[Asserts]
jsonpath "$.success" == true
jsonpath "$.upNextCount" == 0

GET {{base_url}}/api/queue/current-window?sessionId={{test_session_id}}&radius=10
Authorization: Basic {{auth_basic}}
HTTP 200
[Asserts]
jsonpath "$.upNextCount" == 0
jsonpath "$.totalCount" == 7
jsonpath "$.currentIndex" == 4
jsonpath "$.window.songs[4].song.id" == "{{song_2}}"

# Removing an upcoming row shrinks the display and shifts the rest up
POST {{base_url}}/api/queue/start
Authorization: Basic {{auth_basic}}
Content-Type: application/json
{
  "sessionId": "{{test_session_id}}",
  "sourceType": "library",
  "songIds": ["{{song_1}}", "{{song_2}}", "{{song_3}}", "{{song_4}}"],
  "startIndex": 0,
  "shuffle": false
}
HTTP 200

POST {{base_url}}/api/queue/add
Authorization: Basic {{auth_basic}}
Content-Type: application/json
{
  "sessionId": "{{test_session_id}}",
  "songIds": ["{{song_5}}"],
  "position": "next"
}
HTTP 200

POST {{base_url}}/api/queue/add
Authorization: Basic {{auth_basic}}
Content-Type: application/json
{
  "sessionId": "{{test_session_id}}",
  "songIds": ["{{song_6}}"],
  "position": "end"
}
HTTP 200
[Asserts]
jsonpath "$.totalCount" == 6
jsonpath "$.upNextCount" == 2

DELETE {{base_url}}/api/queue/1?sessionId={{test_session_id}}
Authorization: Basic {{auth_basic}}
HTTP 200
[Asserts]
jsonpath "$.totalCount" == 5
jsonpath "$.upNextCount" == 1

GET {{base_url}}/api/queue/current-window?sessionId={{test_session_id}}&radius=10
Authorization: Basic {{auth_basic}}
HTTP 200
[Asserts]
jsonpath "$.window.songs[1].song.id" == "{{song_6}}"

# Moving a playlist row above the current track keeps the same song playing,
# even when an up-next row sits between the current track and the playlist.
POST {{base_url}}/api/queue/start
Authorization: Basic {{auth_basic}}
Content-Type: application/json
{
  "sessionId": "{{test_session_id}}",
  "sourceType": "library",
  "songIds": ["{{song_1}}", "{{song_2}}", "{{song_3}}", "{{song_4}}", "{{song_5}}"],
  "startIndex": 0,
  "shuffle": false
}
HTTP 200

POST {{base_url}}/api/queue/add
Authorization: Basic {{auth_basic}}
Content-Type: application/json
{
  "sessionId": "{{test_session_id}}",
  "songIds": ["{{song_6}}"],
  "position": "next"
}
HTTP 200
[Asserts]
jsonpath "$.upNextCount" == 1

GET {{base_url}}/api/queue/current-window?sessionId={{test_session_id}}&radius=10
Authorization: Basic {{auth_basic}}
HTTP 200
[Asserts]
jsonpath "$.currentIndex" == 0
jsonpath "$.window.songs[0].song.id" == "{{song_1}}"
jsonpath "$.window.songs[1].song.id" == "{{song_6}}"
jsonpath "$.window.songs[4].song.id" == "{{song_4}}"

POST {{base_url}}/api/queue/move
Authorization: Basic {{auth_basic}}
Content-Type: application/json
{
  "sessionId": "{{test_session_id}}",
  "fromPosition": 4,
  "toPosition": 0
}
HTTP 200
[Asserts]
jsonpath "$.success" == true
jsonpath "$.newIndex" == 1

GET {{base_url}}/api/queue/current-window?sessionId={{test_session_id}}&radius=10
Authorization: Basic {{auth_basic}}
HTTP 200
[Asserts]
jsonpath "$.currentIndex" == 1
jsonpath "$.upNextCount" == 1
jsonpath "$.window.songs[0].song.id" == "{{song_4}}"
jsonpath "$.window.songs[1].song.id" == "{{song_1}}"
jsonpath "$.window.songs[2].song.id" == "{{song_6}}"
jsonpath "$.window.songs[3].song.id" == "{{song_2}}"

# Moving a playlist row into the up-next block turns it into an upcoming row,
# and moving an upcoming row into the playlist inserts it at that context spot.
POST {{base_url}}/api/queue/start
Authorization: Basic {{auth_basic}}
Content-Type: application/json
{
  "sessionId": "{{test_session_id}}",
  "sourceType": "library",
  "songIds": ["{{song_1}}", "{{song_2}}", "{{song_3}}", "{{song_4}}", "{{song_5}}"],
  "startIndex": 0,
  "shuffle": false
}
HTTP 200

POST {{base_url}}/api/queue/add
Authorization: Basic {{auth_basic}}
Content-Type: application/json
{
  "sessionId": "{{test_session_id}}",
  "songIds": ["{{song_6}}"],
  "position": "next"
}
HTTP 200

# Display: s1 | s6 | s2 | s3 | s4 | s5. Move s3 (3) onto the up-next row (1).
POST {{base_url}}/api/queue/move
Authorization: Basic {{auth_basic}}
Content-Type: application/json
{
  "sessionId": "{{test_session_id}}",
  "fromPosition": 3,
  "toPosition": 1
}
HTTP 200
[Asserts]
jsonpath "$.success" == true

GET {{base_url}}/api/queue/current-window?sessionId={{test_session_id}}&radius=10
Authorization: Basic {{auth_basic}}
HTTP 200
[Asserts]
jsonpath "$.currentIndex" == 0
jsonpath "$.upNextCount" == 2
jsonpath "$.totalCount" == 6
jsonpath "$.window.songs[0].song.id" == "{{song_1}}"
jsonpath "$.window.songs[1].song.id" == "{{song_3}}"
jsonpath "$.window.songs[1].origin" == "upNext"
jsonpath "$.window.songs[2].song.id" == "{{song_6}}"
jsonpath "$.window.songs[2].origin" == "upNext"
jsonpath "$.window.songs[3].song.id" == "{{song_2}}"
jsonpath "$.window.songs[3].origin" == "source"

# Move the upcoming s6 (2) into the playlist before s4 (4).
POST {{base_url}}/api/queue/move
Authorization: Basic {{auth_basic}}
Content-Type: application/json
{
  "sessionId": "{{test_session_id}}",
  "fromPosition": 2,
  "toPosition": 4
}
HTTP 200
[Asserts]
jsonpath "$.success" == true

GET {{base_url}}/api/queue/current-window?sessionId={{test_session_id}}&radius=10
Authorization: Basic {{auth_basic}}
HTTP 200
[Asserts]
jsonpath "$.currentIndex" == 0
jsonpath "$.upNextCount" == 1
jsonpath "$.totalCount" == 6
jsonpath "$.window.songs[0].song.id" == "{{song_1}}"
jsonpath "$.window.songs[1].song.id" == "{{song_3}}"
jsonpath "$.window.songs[1].origin" == "upNext"
jsonpath "$.window.songs[2].song.id" == "{{song_2}}"
jsonpath "$.window.songs[2].origin" == "source"
jsonpath "$.window.songs[3].song.id" == "{{song_4}}"
jsonpath "$.window.songs[3].origin" == "source"
jsonpath "$.window.songs[4].song.id" == "{{song_6}}"
jsonpath "$.window.songs[4].origin" == "source"

# Cross-section moves also work in a shuffled context.
POST {{base_url}}/api/queue/start
Authorization: Basic {{auth_basic}}
Content-Type: application/json
{
  "sessionId": "{{test_session_id}}",
  "sourceType": "library",
  "songIds": ["{{song_1}}", "{{song_2}}", "{{song_3}}", "{{song_4}}", "{{song_5}}"],
  "startIndex": 0,
  "startSongId": "{{song_1}}",
  "shuffle": true
}
HTTP 200
[Asserts]
jsonpath "$.isShuffled" == true
jsonpath "$.currentIndex" == 0

POST {{base_url}}/api/queue/add
Authorization: Basic {{auth_basic}}
Content-Type: application/json
{
  "sessionId": "{{test_session_id}}",
  "songIds": ["{{song_6}}"],
  "position": "next"
}
HTTP 200

GET {{base_url}}/api/queue/current-window?sessionId={{test_session_id}}&radius=10
Authorization: Basic {{auth_basic}}
HTTP 200
[Captures]
shuffled_future_song: jsonpath "$.window.songs[3].song.id"

POST {{base_url}}/api/queue/move
Authorization: Basic {{auth_basic}}
Content-Type: application/json
{
  "sessionId": "{{test_session_id}}",
  "fromPosition": 3,
  "toPosition": 1
}
HTTP 200
[Asserts]
jsonpath "$.success" == true

GET {{base_url}}/api/queue/current-window?sessionId={{test_session_id}}&radius=10
Authorization: Basic {{auth_basic}}
HTTP 200
[Asserts]
jsonpath "$.currentIndex" == 0
jsonpath "$.upNextCount" == 2
jsonpath "$.window.songs[0].song.id" == "{{song_1}}"
jsonpath "$.window.songs[1].song.id" == "{{shuffled_future_song}}"
jsonpath "$.window.songs[1].origin" == "upNext"

# Put it back into the shuffled playlist at display position 3.
POST {{base_url}}/api/queue/move
Authorization: Basic {{auth_basic}}
Content-Type: application/json
{
  "sessionId": "{{test_session_id}}",
  "fromPosition": 1,
  "toPosition": 3
}
HTTP 200
[Asserts]
jsonpath "$.success" == true

GET {{base_url}}/api/queue/current-window?sessionId={{test_session_id}}&radius=10
Authorization: Basic {{auth_basic}}
HTTP 200
[Asserts]
jsonpath "$.currentIndex" == 0
jsonpath "$.upNextCount" == 1
jsonpath "$.window.songs[0].song.id" == "{{song_1}}"
jsonpath "$.window.songs[3].song.id" == "{{shuffled_future_song}}"
jsonpath "$.window.songs[3].origin" == "source"

# Where a moved row lands decides whether it's in up next: dropping right
# below the current track (or right below the last up-next song) queues it;
# anywhere else it's a source row.
POST {{base_url}}/api/queue/start
Authorization: Basic {{auth_basic}}
Content-Type: application/json
{
  "sessionId": "{{test_session_id}}",
  "sourceType": "library",
  "songIds": ["{{song_1}}", "{{song_2}}", "{{song_3}}", "{{song_4}}", "{{song_5}}"],
  "startIndex": 0,
  "shuffle": false
}
HTTP 200

# s1 | s2 s3 s4 s5: drop s4 right below the current track.
POST {{base_url}}/api/queue/move
Authorization: Basic {{auth_basic}}
Content-Type: application/json
{
  "sessionId": "{{test_session_id}}",
  "fromPosition": 3,
  "toPosition": 1
}
HTTP 200
[Asserts]
jsonpath "$.upNextCount" == 1
jsonpath "$.newIndex" == 0

GET {{base_url}}/api/queue/current-window?sessionId={{test_session_id}}&radius=10
Authorization: Basic {{auth_basic}}
HTTP 200
[Asserts]
jsonpath "$.window.songs[1].song.id" == "{{song_4}}"
jsonpath "$.window.songs[1].origin" == "upNext"
jsonpath "$.window.songs[2].song.id" == "{{song_2}}"
jsonpath "$.window.songs[2].origin" == "source"

# s1 | s4 | s2 s3 s5: drop s3 right below the last up-next song.
POST {{base_url}}/api/queue/move
Authorization: Basic {{auth_basic}}
Content-Type: application/json
{
  "sessionId": "{{test_session_id}}",
  "fromPosition": 3,
  "toPosition": 2
}
HTTP 200
[Asserts]
jsonpath "$.upNextCount" == 2

GET {{base_url}}/api/queue/current-window?sessionId={{test_session_id}}&radius=10
Authorization: Basic {{auth_basic}}
HTTP 200
[Asserts]
jsonpath "$.window.songs[2].song.id" == "{{song_3}}"
jsonpath "$.window.songs[2].origin" == "upNext"
jsonpath "$.window.songs[3].song.id" == "{{song_2}}"
jsonpath "$.window.songs[3].origin" == "source"

# s1 | s4 s3 | s2 s5: move s4 below s2; it leaves up next.
POST {{base_url}}/api/queue/move
Authorization: Basic {{auth_basic}}
Content-Type: application/json
{
  "sessionId": "{{test_session_id}}",
  "fromPosition": 1,
  "toPosition": 3
}
HTTP 200
[Asserts]
jsonpath "$.upNextCount" == 1

GET {{base_url}}/api/queue/current-window?sessionId={{test_session_id}}&radius=10
Authorization: Basic {{auth_basic}}
HTTP 200
[Asserts]
jsonpath "$.window.songs[1].song.id" == "{{song_3}}"
jsonpath "$.window.songs[1].origin" == "upNext"
jsonpath "$.window.songs[2].song.id" == "{{song_2}}"
jsonpath "$.window.songs[3].song.id" == "{{song_4}}"
jsonpath "$.window.songs[3].origin" == "source"

# s1 | s3 | s2 s4 s5: jumping to s4 keeps up next right after the new
# current track (s1 s2 s4 | s3 | s5).
POST {{base_url}}/api/queue/position
Authorization: Basic {{auth_basic}}
Content-Type: application/json
{
  "sessionId": "{{test_session_id}}",
  "clientId": "hurl-owner",
  "currentIndex": 3,
  "positionMs": 0
}
HTTP 200
[Asserts]
jsonpath "$.newIndex" == 2
jsonpath "$.upNextCount" == 1

# Played rows move freely too: drop s1 right below the last up-next song.
POST {{base_url}}/api/queue/move
Authorization: Basic {{auth_basic}}
Content-Type: application/json
{
  "sessionId": "{{test_session_id}}",
  "fromPosition": 0,
  "toPosition": 3
}
HTTP 200
[Asserts]
jsonpath "$.newIndex" == 1
jsonpath "$.upNextCount" == 2

GET {{base_url}}/api/queue/current-window?sessionId={{test_session_id}}&radius=10
Authorization: Basic {{auth_basic}}
HTTP 200
[Asserts]
jsonpath "$.currentIndex" == 1
jsonpath "$.window.songs[0].song.id" == "{{song_2}}"
jsonpath "$.window.songs[1].song.id" == "{{song_4}}"
jsonpath "$.window.songs[2].song.id" == "{{song_3}}"
jsonpath "$.window.songs[3].song.id" == "{{song_1}}"
jsonpath "$.window.songs[3].origin" == "upNext"
jsonpath "$.window.songs[4].song.id" == "{{song_5}}"

# Played up-next songs stay in the queue when shuffle is toggled.
POST {{base_url}}/api/queue/position
Authorization: Basic {{auth_basic}}
Content-Type: application/json
{
  "sessionId": "{{test_session_id}}",
  "clientId": "hurl-owner",
  "currentIndex": 2,
  "positionMs": 0
}
HTTP 200
[Asserts]
jsonpath "$.newIndex" == 2
jsonpath "$.upNextCount" == 1

POST {{base_url}}/api/queue/shuffle
Authorization: Basic {{auth_basic}}
Content-Type: application/json
{
  "sessionId": "{{test_session_id}}",
  "enabled": true
}
HTTP 200
[Asserts]
jsonpath "$.newIndex" == 0
jsonpath "$.totalCount" == 5
jsonpath "$.upNextCount" == 1

POST {{base_url}}/api/queue/shuffle
Authorization: Basic {{auth_basic}}
Content-Type: application/json
{
  "sessionId": "{{test_session_id}}",
  "enabled": false
}
HTTP 200
[Asserts]
jsonpath "$.newIndex" == 2
jsonpath "$.totalCount" == 5

GET {{base_url}}/api/queue/current-window?sessionId={{test_session_id}}&radius=10
Authorization: Basic {{auth_basic}}
HTTP 200
[Asserts]
jsonpath "$.window.songs[2].song.id" == "{{song_3}}"
jsonpath "$.window.songs[2].origin" == "source"
jsonpath "$.window.songs[3].song.id" == "{{song_1}}"
jsonpath "$.window.songs[3].origin" == "upNext"

# Moving the playing track takes up next along: it stays right after it.
POST {{base_url}}/api/queue/start
Authorization: Basic {{auth_basic}}
Content-Type: application/json
{
  "sessionId": "{{test_session_id}}",
  "sourceType": "library",
  "songIds": ["{{song_1}}", "{{song_2}}", "{{song_3}}", "{{song_4}}"],
  "startIndex": 0,
  "shuffle": false
}
HTTP 200

POST {{base_url}}/api/queue/add
Authorization: Basic {{auth_basic}}
Content-Type: application/json
{
  "sessionId": "{{test_session_id}}",
  "songIds": ["{{song_5}}"],
  "position": "end"
}
HTTP 200

# s1 | s5 | s2 s3 s4: drag s1 to the bottom.
POST {{base_url}}/api/queue/move
Authorization: Basic {{auth_basic}}
Content-Type: application/json
{
  "sessionId": "{{test_session_id}}",
  "fromPosition": 0,
  "toPosition": 4
}
HTTP 200
[Asserts]
jsonpath "$.newIndex" == 3
jsonpath "$.upNextCount" == 1

GET {{base_url}}/api/queue/current-window?sessionId={{test_session_id}}&radius=10
Authorization: Basic {{auth_basic}}
HTTP 200
[Asserts]
jsonpath "$.currentIndex" == 3
jsonpath "$.window.songs[2].song.id" == "{{song_4}}"
jsonpath "$.window.songs[3].song.id" == "{{song_1}}"
jsonpath "$.window.songs[4].song.id" == "{{song_5}}"
jsonpath "$.window.songs[4].origin" == "upNext"

# ============================================================================
# CLEAR QUEUE - Delete entire queue
# ============================================================================

# Test: Clear the queue
DELETE {{base_url}}/api/queue?sessionId={{test_session_id}}
Authorization: Basic {{auth_basic}}
HTTP 200
[Asserts]
jsonpath "$.success" == true
jsonpath "$.totalCount" == 0

# Verify queue is cleared
GET {{base_url}}/api/queue?sessionId={{test_session_id}}
Authorization: Basic {{auth_basic}}
HTTP 200
[Asserts]
jsonpath "$.totalCount" == 0

# ============================================================================
# EDGE CASES
# ============================================================================

# Test: Start queue from non-existent album
POST {{base_url}}/api/queue/start
Authorization: Basic {{auth_basic}}
Content-Type: application/json
{
  "sessionId": "{{test_session_id}}",
  "sourceType": "album",
  "sourceId": "nonexistent-album-id",
  "startIndex": 0
}
HTTP 404

# Test: Get queue when none exists
GET {{base_url}}/api/queue?sessionId={{test_session_id}}
Authorization: Basic {{auth_basic}}
HTTP 200
[Asserts]
jsonpath "$.totalCount" == 0

# Create a queue for further edge case tests
POST {{base_url}}/api/queue/start
Authorization: Basic {{auth_basic}}
Content-Type: application/json
{
  "sessionId": "{{test_session_id}}",
  "sourceType": "album",
  "sourceId": "{{test_album_id}}",
  "startIndex": 0,
  "shuffle": false
}
HTTP 200

# Test: Position out of range
POST {{base_url}}/api/queue/position
Authorization: Basic {{auth_basic}}
Content-Type: application/json
{
  "sessionId": "{{test_session_id}}",
  "clientId": "hurl-owner",
  "currentIndex": 99999,
  "positionMs": 0
}
HTTP 400

# Test: Invalid repeat mode returns error
POST {{base_url}}/api/queue/repeat
Authorization: Basic {{auth_basic}}
Content-Type: application/json
{
  "sessionId": "{{test_session_id}}",
  "mode": "invalid"
}
HTTP 400
[Asserts]
jsonpath "$.error" exists

# Clean up - clear queue
DELETE {{base_url}}/api/queue?sessionId={{test_session_id}}
Authorization: Basic {{auth_basic}}
HTTP 200

# Test: The tab-close beacon (sendBeacon always POSTs) authenticates with the
# URL token alone and removes the client
POST {{base_url}}/api/auth/login
Content-Type: application/json
{
  "username": "{{username}}",
  "password": "{{password}}",
  "clientName": "hurl-beacon"
}
HTTP 200
[Captures]
beacon_url_token: jsonpath "$.urlToken"

POST {{base_url}}/api/sessions/{{test_session_id}}/clients/hurl-beacon-tab?urlToken={{beacon_url_token}}&clientId=hurl-beacon-tab
HTTP 200
[Asserts]
jsonpath "$.success" == true

# Other POST endpoints still reject URL tokens
POST {{base_url}}/api/sessions/{{test_session_id}}/command?urlToken={{beacon_url_token}}
Content-Type: application/json
{
  "action": "pause"
}
HTTP 401
