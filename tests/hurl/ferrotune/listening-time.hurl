# Listening Time Tests
# Plays identified by their start, and songs sorted by the time spent listening.
#
# Test Configuration:
# @requires_fixtures
# @requires_scan

# Third Song (5 s) and First Song (3 s) share an album
GET {{base_url}}/api/search?query=Third%20Song&songCount=1
Authorization: Basic {{auth_basic}}
HTTP 200
[Captures]
song_top: jsonpath "$.searchResult.song[0].id"
album_id: jsonpath "$.searchResult.song[0].albumId"
[Asserts]
jsonpath "$.searchResult.song[0].title" == "Third Song"
jsonpath "$.searchResult.song[0].duration" == 5

GET {{base_url}}/api/search?query=First%20Song&songCount=1
Authorization: Basic {{auth_basic}}
HTTP 200
[Captures]
song_capped: jsonpath "$.searchResult.song[0].id"
[Asserts]
jsonpath "$.searchResult.song[0].title" == "First Song"
jsonpath "$.searchResult.song[0].duration" == 3

# Test: the first report of a play creates its session
POST {{base_url}}/api/listening
Authorization: Basic {{auth_basic}}
Content-Type: application/json
{
  "songId": "{{song_top}}",
  "durationSeconds": 1,
  "startedAt": 1750000000000
}
HTTP 200
[Captures]
play_session: jsonpath "$.sessionId"

# Test: reporting the same play again updates that session
POST {{base_url}}/api/listening
Authorization: Basic {{auth_basic}}
Content-Type: application/json
{
  "songId": "{{song_top}}",
  "durationSeconds": 5,
  "startedAt": 1750000000000,
  "skipped": true
}
HTTP 200
[Asserts]
jsonpath "$.sessionId" == {{play_session}}

# Test: another start is another play
POST {{base_url}}/api/listening
Authorization: Basic {{auth_basic}}
Content-Type: application/json
{
  "songId": "{{song_top}}",
  "durationSeconds": 2,
  "startedAt": 1750000100000
}
HTTP 200
[Asserts]
jsonpath "$.sessionId" != {{play_session}}

# Test: the song's listening time adds up its plays, each counted once
GET {{base_url}}/api/songs/{{song_top}}
Authorization: Basic {{auth_basic}}
HTTP 200
[Asserts]
jsonpath "$.song.listeningSeconds" == 7

# Test: a start outside the supported range is rejected
POST {{base_url}}/api/listening
Authorization: Basic {{auth_basic}}
Content-Type: application/json
{
  "songId": "{{song_top}}",
  "durationSeconds": 3,
  "startedAt": 9223372036854775807
}
HTTP 400

# A session that kept counting for hours is worth two plays (6 s) at most
POST {{base_url}}/api/listening
Authorization: Basic {{auth_basic}}
Content-Type: application/json
{
  "songId": "{{song_capped}}",
  "durationSeconds": 50000,
  "startedAt": 1750000200000
}
HTTP 200

# Test: library songs sort by listening time
GET {{base_url}}/api/search?query=*&songCount=3&songSort=listeningTime&songSortDir=desc
Authorization: Basic {{auth_basic}}
HTTP 200
[Asserts]
jsonpath "$.searchResult.song[0].id" == "{{song_top}}"
jsonpath "$.searchResult.song[0].listeningSeconds" == 7
jsonpath "$.searchResult.song[1].id" == "{{song_capped}}"
jsonpath "$.searchResult.song[1].listeningSeconds" == 6
jsonpath "$.searchResult.song[2].listeningSeconds" == 0

# Test: album songs sort by listening time
GET {{base_url}}/api/albums/{{album_id}}/songs?sort=listeningTime&sortDir=desc&offset=0&count=10
Authorization: Basic {{auth_basic}}
HTTP 200
[Asserts]
jsonpath "$.songs[0].id" == "{{song_top}}"
jsonpath "$.songs[0].listeningSeconds" == 7
jsonpath "$.songs[1].id" == "{{song_capped}}"
jsonpath "$.songs[2].listeningSeconds" not exists

# Test: playlists sort by listening time
POST {{base_url}}/api/playlists
Authorization: Basic {{auth_basic}}
Content-Type: application/json
{
  "name": "Listening Time",
  "entries": [{ "songId": "{{song_capped}}" }, { "songId": "{{song_top}}" }]
}
HTTP 200
[Captures]
playlist_id: jsonpath "$.playlistId"

GET {{base_url}}/api/playlists/{{playlist_id}}/songs?sort=listeningTime&sortDir=desc&offset=0&count=10
Authorization: Basic {{auth_basic}}
HTTP 200
[Asserts]
jsonpath "$.entries[0].song.id" == "{{song_top}}"
jsonpath "$.entries[0].song.listeningSeconds" == 7
jsonpath "$.entries[1].song.id" == "{{song_capped}}"

# Test: smart playlists sort by listening time, and keep the most listened
POST {{base_url}}/api/smart-playlists
Authorization: Basic {{auth_basic}}
Content-Type: application/json
{
  "name": "Most Listened",
  "isPublic": false,
  "rules": {
    "logic": "and",
    "conditions": [
      {
        "field": "duration",
        "operator": "gte",
        "value": 1
      }
    ]
  },
  "sortField": "listeningTime",
  "sortDirection": "desc",
  "maxSongs": 2
}
HTTP 201
[Captures]
smart_playlist_id: jsonpath "$.id"

GET {{base_url}}/api/smart-playlists/{{smart_playlist_id}}/songs?offset=0&count=10
Authorization: Basic {{auth_basic}}
HTTP 200
[Asserts]
jsonpath "$.totalCount" == 2
jsonpath "$.totalDuration" == 8
jsonpath "$.songs[0].id" == "{{song_top}}"
jsonpath "$.songs[0].listeningSeconds" == 7
jsonpath "$.songs[1].id" == "{{song_capped}}"
