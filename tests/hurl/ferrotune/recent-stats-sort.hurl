# Recent Statistics Sort Tests
# Playlists and smart playlists sort by the viewer's plays and listening time
# within the last 30 days ("recentPlays", "recentListeningTime"), and smart
# playlists with "any" rules apply the text filter to every match.
#
# Test Configuration:
# @requires_fixtures
# @requires_scan

GET {{base_url}}/api/search?query=Second%20Song&songCount=1
Authorization: Basic {{auth_basic}}
HTTP 200
[Captures]
song_old: jsonpath "$.searchResult.song[0].id"

GET {{base_url}}/api/search?query=Third%20Song&songCount=1
Authorization: Basic {{auth_basic}}
HTTP 200
[Captures]
song_recent: jsonpath "$.searchResult.song[0].id"

# The old song has more plays and listening time overall, all years ago; the
# recent song has one play now.
POST {{base_url}}/api/scrobbles/import-with-timestamps
Authorization: Basic {{auth_basic}}
Content-Type: application/json
{
  "songs": [
    {
      "songId": "{{song_old}}",
      "plays": [
        { "playedAt": "2020-01-01T12:00:00Z", "durationSeconds": 3, "isScrobble": true },
        { "playedAt": "2020-01-02T12:00:00Z", "durationSeconds": 3, "isScrobble": true },
        { "playedAt": "2020-01-03T12:00:00Z", "durationSeconds": 3, "isScrobble": true }
      ]
    },
    {
      "songId": "{{song_recent}}",
      "plays": [
        { "playedAt": "{{newDate}}", "durationSeconds": 2, "isScrobble": true }
      ]
    }
  ]
}
HTTP 200

POST {{base_url}}/api/playlists
Authorization: Basic {{auth_basic}}
Content-Type: application/json
{
  "name": "Recent Stats Sort",
  "entries": [{ "songId": "{{song_old}}" }, { "songId": "{{song_recent}}" }]
}
HTTP 200
[Captures]
playlist_id: jsonpath "$.playlistId"

# Test: all-time play count puts the old song first
GET {{base_url}}/api/playlists/{{playlist_id}}/songs?sort=playCount&sortDir=desc&offset=0&count=10
Authorization: Basic {{auth_basic}}
HTTP 200
[Asserts]
jsonpath "$.entries[0].song.id" == "{{song_old}}"

# Test: recent plays put the recently played song first
GET {{base_url}}/api/playlists/{{playlist_id}}/songs?sort=recentPlays&sortDir=desc&offset=0&count=10
Authorization: Basic {{auth_basic}}
HTTP 200
[Asserts]
jsonpath "$.filteredCount" == 2
jsonpath "$.entries[0].song.id" == "{{song_recent}}"
jsonpath "$.entries[1].song.id" == "{{song_old}}"

# Test: recent listening time does too, and ascending reverses it
GET {{base_url}}/api/playlists/{{playlist_id}}/songs?sort=recentListeningTime&sortDir=desc&offset=0&count=10
Authorization: Basic {{auth_basic}}
HTTP 200
[Asserts]
jsonpath "$.entries[0].song.id" == "{{song_recent}}"

GET {{base_url}}/api/playlists/{{playlist_id}}/songs?sort=recentListeningTime&sortDir=asc&offset=0&count=10
Authorization: Basic {{auth_basic}}
HTTP 200
[Asserts]
jsonpath "$.entries[0].song.id" == "{{song_old}}"

# Test: playing the sorted playlist queues it in the same order
POST {{base_url}}/api/sessions
Authorization: Basic {{auth_basic}}
Content-Type: application/json
{
  "clientName": "hurl-test",
  "clientId": "hurl-owner"
}
HTTP 200
[Captures]
session_id: jsonpath "$.id"

POST {{base_url}}/api/queue/start
Authorization: Basic {{auth_basic}}
Content-Type: application/json
{
  "sessionId": "{{session_id}}",
  "sourceType": "playlist",
  "sourceId": "{{playlist_id}}",
  "startIndex": 0,
  "sort": { "field": "recentPlays", "direction": "desc" }
}
HTTP 200
[Asserts]
jsonpath "$.window.songs[0].song.id" == "{{song_recent}}"
jsonpath "$.window.songs[1].song.id" == "{{song_old}}"

# A smart playlist matching either song ("any" rules)
POST {{base_url}}/api/smart-playlists
Authorization: Basic {{auth_basic}}
Content-Type: application/json
{
  "name": "Either Song",
  "isPublic": false,
  "rules": {
    "logic": "or",
    "conditions": [
      { "field": "title", "operator": "eq", "value": "Second Song" },
      { "field": "title", "operator": "eq", "value": "Third Song" }
    ]
  },
  "sortField": "title",
  "sortDirection": "asc"
}
HTTP 201
[Captures]
smart_id: jsonpath "$.id"

# Test: the text filter applies to every "any" match, not just the last rule
GET {{base_url}}/api/smart-playlists/{{smart_id}}/songs?filter=third&offset=0&count=10
Authorization: Basic {{auth_basic}}
HTTP 200
[Asserts]
jsonpath "$.totalCount" == 1
jsonpath "$.songs" count == 1
jsonpath "$.songs[0].id" == "{{song_recent}}"

GET {{base_url}}/api/smart-playlists/{{smart_id}}/songs?filter=nothing-matches&offset=0&count=10
Authorization: Basic {{auth_basic}}
HTTP 200
[Asserts]
jsonpath "$.totalCount" == 0

# Test: smart playlist recent sorts
GET {{base_url}}/api/smart-playlists/{{smart_id}}/songs?sortField=recentPlays&sortDirection=desc&offset=0&count=10
Authorization: Basic {{auth_basic}}
HTTP 200
[Asserts]
jsonpath "$.totalCount" == 2
jsonpath "$.songs[0].id" == "{{song_recent}}"

GET {{base_url}}/api/smart-playlists/{{smart_id}}/songs?sortField=recentListeningTime&sortDirection=asc&offset=0&count=10
Authorization: Basic {{auth_basic}}
HTTP 200
[Asserts]
jsonpath "$.songs[0].id" == "{{song_old}}"

GET {{base_url}}/api/smart-playlists/{{smart_id}}/songs?sortField=playCount&sortDirection=desc&offset=0&count=10
Authorization: Basic {{auth_basic}}
HTTP 200
[Asserts]
jsonpath "$.songs[0].id" == "{{song_old}}"
