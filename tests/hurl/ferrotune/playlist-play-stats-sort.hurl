# Playlist Play Statistics Sort Tests
# Regular playlists sort by the viewer's play count, play starts and last
# played, like the library and smart playlists.
#
# Test Configuration:
# @requires_fixtures
# @requires_scan

GET {{base_url}}/api/search?query=Second%20Song&songCount=1
Authorization: Basic {{auth_basic}}
HTTP 200
[Captures]
song_low: jsonpath "$.searchResult.song[0].id"

GET {{base_url}}/api/search?query=Third%20Song&songCount=1
Authorization: Basic {{auth_basic}}
HTTP 200
[Captures]
song_high: jsonpath "$.searchResult.song[0].id"

# A large imported count keeps the order independent of other test files' plays
POST {{base_url}}/api/scrobbles/import
Authorization: Basic {{auth_basic}}
Content-Type: application/json
{
    "entries": [{ "songId": "{{song_high}}", "playCount": 1000 }]
}
HTTP 200

POST {{base_url}}/api/playlists
Authorization: Basic {{auth_basic}}
Content-Type: application/json
{
  "name": "Play Stats Sort",
  "entries": [{ "songId": "{{song_low}}" }, { "songId": "{{song_high}}" }]
}
HTTP 200
[Captures]
playlist_id: jsonpath "$.playlistId"

# Test: play count, most played first
GET {{base_url}}/api/playlists/{{playlist_id}}/songs?sort=playCount&sortDir=desc&offset=0&count=10
Authorization: Basic {{auth_basic}}
HTTP 200
[Asserts]
jsonpath "$.filteredCount" == 2
jsonpath "$.entries[0].song.id" == "{{song_high}}"
jsonpath "$.entries[1].song.id" == "{{song_low}}"

# Test: play count ascending reverses it
GET {{base_url}}/api/playlists/{{playlist_id}}/songs?sort=playCount&sortDir=asc&offset=0&count=10
Authorization: Basic {{auth_basic}}
HTTP 200
[Asserts]
jsonpath "$.entries[0].song.id" == "{{song_low}}"
jsonpath "$.entries[1].song.id" == "{{song_high}}"

# Test: play count sort combines with the text filter
GET {{base_url}}/api/playlists/{{playlist_id}}/songs?sort=playCount&sortDir=desc&filter=second&offset=0&count=10
Authorization: Basic {{auth_basic}}
HTTP 200
[Asserts]
jsonpath "$.filteredCount" == 1
jsonpath "$.entries[0].song.id" == "{{song_low}}"

# Test: play starts and last played are accepted
GET {{base_url}}/api/playlists/{{playlist_id}}/songs?sort=playStarts&sortDir=desc&offset=0&count=10
Authorization: Basic {{auth_basic}}
HTTP 200
[Asserts]
jsonpath "$.filteredCount" == 2

GET {{base_url}}/api/playlists/{{playlist_id}}/songs?sort=lastPlayed&sortDir=desc&offset=0&count=10
Authorization: Basic {{auth_basic}}
HTTP 200
[Asserts]
jsonpath "$.filteredCount" == 2
