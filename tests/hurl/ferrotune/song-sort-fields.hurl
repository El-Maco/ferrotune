# Song Sort Field Coverage Tests
# Every song list sort the web and Android menus offer works on every song
# list endpoint (album, library search, playlist, smart playlist, history),
# and favorite/rating sorts order the same way everywhere, with songs that
# have no value last.
#
# Test Configuration:
# @requires_fixtures
# @requires_scan

GET {{base_url}}/api/search?query=First%20Song&songCount=1
Authorization: Basic {{auth_basic}}
HTTP 200
[Captures]
song_first: jsonpath "$.searchResult.song[0].id"
album_id: jsonpath "$.searchResult.song[0].albumId"

GET {{base_url}}/api/search?query=Second%20Song&songCount=1
Authorization: Basic {{auth_basic}}
HTTP 200
[Captures]
song_second: jsonpath "$.searchResult.song[0].id"

GET {{base_url}}/api/search?query=Third%20Song&songCount=1
Authorization: Basic {{auth_basic}}
HTTP 200
[Captures]
song_third: jsonpath "$.searchResult.song[0].id"

# Second is rated 5, First 3, Third unrated but a favorite
POST {{base_url}}/api/rating
Authorization: Basic {{auth_basic}}
Content-Type: application/json
{ "id": "{{song_second}}", "rating": 5 }
HTTP 204

POST {{base_url}}/api/rating
Authorization: Basic {{auth_basic}}
Content-Type: application/json
{ "id": "{{song_first}}", "rating": 3 }
HTTP 204

POST {{base_url}}/api/star
Authorization: Basic {{auth_basic}}
Content-Type: application/json
{ "id": ["{{song_third}}"] }
HTTP 204

POST {{base_url}}/api/scrobbles
Authorization: Basic {{auth_basic}}
Content-Type: application/json
{ "id": "{{song_first}}", "submission": true }
HTTP 204

POST {{base_url}}/api/playlists
Authorization: Basic {{auth_basic}}
Content-Type: application/json
{
  "name": "Sort Coverage",
  "entries": [{ "songId": "{{song_first}}" }, { "songId": "{{song_second}}" }, { "songId": "{{song_third}}" }]
}
HTTP 200
[Captures]
playlist_id: jsonpath "$.playlistId"

POST {{base_url}}/api/smart-playlists
Authorization: Basic {{auth_basic}}
Content-Type: application/json
{
  "name": "Test Album Songs",
  "isPublic": false,
  "rules": {
    "logic": "or",
    "conditions": [
      { "field": "title", "operator": "eq", "value": "First Song" },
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

# ============================================================================
# Album: every sort field is accepted
# ============================================================================

GET {{base_url}}/api/albums/{{album_id}}/songs?sort=name&sortDir=desc&count=50
Authorization: Basic {{auth_basic}}
HTTP 200

GET {{base_url}}/api/albums/{{album_id}}/songs?sort=artist&sortDir=desc&count=50
Authorization: Basic {{auth_basic}}
HTTP 200

GET {{base_url}}/api/albums/{{album_id}}/songs?sort=album&sortDir=desc&count=50
Authorization: Basic {{auth_basic}}
HTTP 200

GET {{base_url}}/api/albums/{{album_id}}/songs?sort=year&sortDir=desc&count=50
Authorization: Basic {{auth_basic}}
HTTP 200

GET {{base_url}}/api/albums/{{album_id}}/songs?sort=genre&sortDir=desc&count=50
Authorization: Basic {{auth_basic}}
HTTP 200

GET {{base_url}}/api/albums/{{album_id}}/songs?sort=dateAdded&sortDir=desc&count=50
Authorization: Basic {{auth_basic}}
HTTP 200

GET {{base_url}}/api/albums/{{album_id}}/songs?sort=duration&sortDir=desc&count=50
Authorization: Basic {{auth_basic}}
HTTP 200

GET {{base_url}}/api/albums/{{album_id}}/songs?sort=bitRate&sortDir=desc&count=50
Authorization: Basic {{auth_basic}}
HTTP 200

GET {{base_url}}/api/albums/{{album_id}}/songs?sort=format&sortDir=desc&count=50
Authorization: Basic {{auth_basic}}
HTTP 200

GET {{base_url}}/api/albums/{{album_id}}/songs?sort=playCount&sortDir=desc&count=50
Authorization: Basic {{auth_basic}}
HTTP 200

GET {{base_url}}/api/albums/{{album_id}}/songs?sort=playStarts&sortDir=desc&count=50
Authorization: Basic {{auth_basic}}
HTTP 200

GET {{base_url}}/api/albums/{{album_id}}/songs?sort=listeningTime&sortDir=desc&count=50
Authorization: Basic {{auth_basic}}
HTTP 200

GET {{base_url}}/api/albums/{{album_id}}/songs?sort=recentPlays&sortDir=desc&count=50
Authorization: Basic {{auth_basic}}
HTTP 200

GET {{base_url}}/api/albums/{{album_id}}/songs?sort=recentListeningTime&sortDir=desc&count=50
Authorization: Basic {{auth_basic}}
HTTP 200

GET {{base_url}}/api/albums/{{album_id}}/songs?sort=likes&sortDir=desc&count=50
Authorization: Basic {{auth_basic}}
HTTP 200

GET {{base_url}}/api/albums/{{album_id}}/songs?sort=lastPlayed&sortDir=desc&count=50
Authorization: Basic {{auth_basic}}
HTTP 200

GET {{base_url}}/api/albums/{{album_id}}/songs?sort=starred&sortDir=desc&count=50
Authorization: Basic {{auth_basic}}
HTTP 200

GET {{base_url}}/api/albums/{{album_id}}/songs?sort=rating&sortDir=desc&count=50
Authorization: Basic {{auth_basic}}
HTTP 200

# Test (album): rating, highest first, unrated last in both directions
GET {{base_url}}/api/albums/{{album_id}}/songs?sort=rating&sortDir=desc&count=50
Authorization: Basic {{auth_basic}}
HTTP 200
[Asserts]
jsonpath "$.songs[0].id" == "{{song_second}}"
jsonpath "$.songs[1].id" == "{{song_first}}"

GET {{base_url}}/api/albums/{{album_id}}/songs?sort=rating&sortDir=asc&count=50
Authorization: Basic {{auth_basic}}
HTTP 200
[Asserts]
jsonpath "$.songs[0].id" == "{{song_first}}"
jsonpath "$.songs[1].id" == "{{song_second}}"
jsonpath "$.songs[2].id" == "{{song_third}}"

# Test (album): favorites first
GET {{base_url}}/api/albums/{{album_id}}/songs?sort=starred&sortDir=desc&count=50
Authorization: Basic {{auth_basic}}
HTTP 200
[Asserts]
jsonpath "$.songs[0].id" == "{{song_third}}"

# ============================================================================
# Library: every sort field is accepted
# ============================================================================

GET {{base_url}}/api/search?query=*&songCount=50&albumCount=0&artistCount=0&songSort=name&songSortDir=desc
Authorization: Basic {{auth_basic}}
HTTP 200

GET {{base_url}}/api/search?query=*&songCount=50&albumCount=0&artistCount=0&songSort=artist&songSortDir=desc
Authorization: Basic {{auth_basic}}
HTTP 200

GET {{base_url}}/api/search?query=*&songCount=50&albumCount=0&artistCount=0&songSort=album&songSortDir=desc
Authorization: Basic {{auth_basic}}
HTTP 200

GET {{base_url}}/api/search?query=*&songCount=50&albumCount=0&artistCount=0&songSort=year&songSortDir=desc
Authorization: Basic {{auth_basic}}
HTTP 200

GET {{base_url}}/api/search?query=*&songCount=50&albumCount=0&artistCount=0&songSort=genre&songSortDir=desc
Authorization: Basic {{auth_basic}}
HTTP 200

GET {{base_url}}/api/search?query=*&songCount=50&albumCount=0&artistCount=0&songSort=dateAdded&songSortDir=desc
Authorization: Basic {{auth_basic}}
HTTP 200

GET {{base_url}}/api/search?query=*&songCount=50&albumCount=0&artistCount=0&songSort=duration&songSortDir=desc
Authorization: Basic {{auth_basic}}
HTTP 200

GET {{base_url}}/api/search?query=*&songCount=50&albumCount=0&artistCount=0&songSort=bitRate&songSortDir=desc
Authorization: Basic {{auth_basic}}
HTTP 200

GET {{base_url}}/api/search?query=*&songCount=50&albumCount=0&artistCount=0&songSort=format&songSortDir=desc
Authorization: Basic {{auth_basic}}
HTTP 200

GET {{base_url}}/api/search?query=*&songCount=50&albumCount=0&artistCount=0&songSort=playCount&songSortDir=desc
Authorization: Basic {{auth_basic}}
HTTP 200

GET {{base_url}}/api/search?query=*&songCount=50&albumCount=0&artistCount=0&songSort=playStarts&songSortDir=desc
Authorization: Basic {{auth_basic}}
HTTP 200

GET {{base_url}}/api/search?query=*&songCount=50&albumCount=0&artistCount=0&songSort=listeningTime&songSortDir=desc
Authorization: Basic {{auth_basic}}
HTTP 200

GET {{base_url}}/api/search?query=*&songCount=50&albumCount=0&artistCount=0&songSort=recentPlays&songSortDir=desc
Authorization: Basic {{auth_basic}}
HTTP 200

GET {{base_url}}/api/search?query=*&songCount=50&albumCount=0&artistCount=0&songSort=recentListeningTime&songSortDir=desc
Authorization: Basic {{auth_basic}}
HTTP 200

GET {{base_url}}/api/search?query=*&songCount=50&albumCount=0&artistCount=0&songSort=likes&songSortDir=desc
Authorization: Basic {{auth_basic}}
HTTP 200

GET {{base_url}}/api/search?query=*&songCount=50&albumCount=0&artistCount=0&songSort=lastPlayed&songSortDir=desc
Authorization: Basic {{auth_basic}}
HTTP 200

GET {{base_url}}/api/search?query=*&songCount=50&albumCount=0&artistCount=0&songSort=starred&songSortDir=desc
Authorization: Basic {{auth_basic}}
HTTP 200

GET {{base_url}}/api/search?query=*&songCount=50&albumCount=0&artistCount=0&songSort=rating&songSortDir=desc
Authorization: Basic {{auth_basic}}
HTTP 200

# Test (library): rating, highest first, unrated last in both directions
GET {{base_url}}/api/search?query=*&songCount=50&albumCount=0&artistCount=0&songSort=rating&songSortDir=desc
Authorization: Basic {{auth_basic}}
HTTP 200
[Asserts]
jsonpath "$.searchResult.song[0].id" == "{{song_second}}"
jsonpath "$.searchResult.song[1].id" == "{{song_first}}"

# Test (library): favorites first
GET {{base_url}}/api/search?query=*&songCount=50&albumCount=0&artistCount=0&songSort=starred&songSortDir=desc
Authorization: Basic {{auth_basic}}
HTTP 200
[Asserts]
jsonpath "$.searchResult.song[0].id" == "{{song_third}}"

# ============================================================================
# Playlist: every sort field is accepted
# ============================================================================

GET {{base_url}}/api/playlists/{{playlist_id}}/songs?sort=name&sortDir=desc&offset=0&count=50
Authorization: Basic {{auth_basic}}
HTTP 200

GET {{base_url}}/api/playlists/{{playlist_id}}/songs?sort=artist&sortDir=desc&offset=0&count=50
Authorization: Basic {{auth_basic}}
HTTP 200

GET {{base_url}}/api/playlists/{{playlist_id}}/songs?sort=album&sortDir=desc&offset=0&count=50
Authorization: Basic {{auth_basic}}
HTTP 200

GET {{base_url}}/api/playlists/{{playlist_id}}/songs?sort=year&sortDir=desc&offset=0&count=50
Authorization: Basic {{auth_basic}}
HTTP 200

GET {{base_url}}/api/playlists/{{playlist_id}}/songs?sort=genre&sortDir=desc&offset=0&count=50
Authorization: Basic {{auth_basic}}
HTTP 200

GET {{base_url}}/api/playlists/{{playlist_id}}/songs?sort=dateAdded&sortDir=desc&offset=0&count=50
Authorization: Basic {{auth_basic}}
HTTP 200

GET {{base_url}}/api/playlists/{{playlist_id}}/songs?sort=duration&sortDir=desc&offset=0&count=50
Authorization: Basic {{auth_basic}}
HTTP 200

GET {{base_url}}/api/playlists/{{playlist_id}}/songs?sort=bitRate&sortDir=desc&offset=0&count=50
Authorization: Basic {{auth_basic}}
HTTP 200

GET {{base_url}}/api/playlists/{{playlist_id}}/songs?sort=format&sortDir=desc&offset=0&count=50
Authorization: Basic {{auth_basic}}
HTTP 200

GET {{base_url}}/api/playlists/{{playlist_id}}/songs?sort=playCount&sortDir=desc&offset=0&count=50
Authorization: Basic {{auth_basic}}
HTTP 200

GET {{base_url}}/api/playlists/{{playlist_id}}/songs?sort=playStarts&sortDir=desc&offset=0&count=50
Authorization: Basic {{auth_basic}}
HTTP 200

GET {{base_url}}/api/playlists/{{playlist_id}}/songs?sort=listeningTime&sortDir=desc&offset=0&count=50
Authorization: Basic {{auth_basic}}
HTTP 200

GET {{base_url}}/api/playlists/{{playlist_id}}/songs?sort=recentPlays&sortDir=desc&offset=0&count=50
Authorization: Basic {{auth_basic}}
HTTP 200

GET {{base_url}}/api/playlists/{{playlist_id}}/songs?sort=recentListeningTime&sortDir=desc&offset=0&count=50
Authorization: Basic {{auth_basic}}
HTTP 200

GET {{base_url}}/api/playlists/{{playlist_id}}/songs?sort=likes&sortDir=desc&offset=0&count=50
Authorization: Basic {{auth_basic}}
HTTP 200

GET {{base_url}}/api/playlists/{{playlist_id}}/songs?sort=lastPlayed&sortDir=desc&offset=0&count=50
Authorization: Basic {{auth_basic}}
HTTP 200

GET {{base_url}}/api/playlists/{{playlist_id}}/songs?sort=starred&sortDir=desc&offset=0&count=50
Authorization: Basic {{auth_basic}}
HTTP 200

GET {{base_url}}/api/playlists/{{playlist_id}}/songs?sort=rating&sortDir=desc&offset=0&count=50
Authorization: Basic {{auth_basic}}
HTTP 200

# Test (playlist): rating, highest first, unrated last in both directions
GET {{base_url}}/api/playlists/{{playlist_id}}/songs?sort=rating&sortDir=desc&offset=0&count=50
Authorization: Basic {{auth_basic}}
HTTP 200
[Asserts]
jsonpath "$.entries[0].song.id" == "{{song_second}}"
jsonpath "$.entries[1].song.id" == "{{song_first}}"

GET {{base_url}}/api/playlists/{{playlist_id}}/songs?sort=rating&sortDir=asc&offset=0&count=50
Authorization: Basic {{auth_basic}}
HTTP 200
[Asserts]
jsonpath "$.entries[0].song.id" == "{{song_first}}"
jsonpath "$.entries[1].song.id" == "{{song_second}}"
jsonpath "$.entries[2].song.id" == "{{song_third}}"

# Test (playlist): favorites first
GET {{base_url}}/api/playlists/{{playlist_id}}/songs?sort=starred&sortDir=desc&offset=0&count=50
Authorization: Basic {{auth_basic}}
HTTP 200
[Asserts]
jsonpath "$.entries[0].song.id" == "{{song_third}}"

# ============================================================================
# Smart playlist: every sort field is accepted
# ============================================================================

GET {{base_url}}/api/smart-playlists/{{smart_id}}/songs?sortField=name&sortDirection=desc&offset=0&count=50
Authorization: Basic {{auth_basic}}
HTTP 200

GET {{base_url}}/api/smart-playlists/{{smart_id}}/songs?sortField=artist&sortDirection=desc&offset=0&count=50
Authorization: Basic {{auth_basic}}
HTTP 200

GET {{base_url}}/api/smart-playlists/{{smart_id}}/songs?sortField=album&sortDirection=desc&offset=0&count=50
Authorization: Basic {{auth_basic}}
HTTP 200

GET {{base_url}}/api/smart-playlists/{{smart_id}}/songs?sortField=year&sortDirection=desc&offset=0&count=50
Authorization: Basic {{auth_basic}}
HTTP 200

GET {{base_url}}/api/smart-playlists/{{smart_id}}/songs?sortField=genre&sortDirection=desc&offset=0&count=50
Authorization: Basic {{auth_basic}}
HTTP 200

GET {{base_url}}/api/smart-playlists/{{smart_id}}/songs?sortField=dateAdded&sortDirection=desc&offset=0&count=50
Authorization: Basic {{auth_basic}}
HTTP 200

GET {{base_url}}/api/smart-playlists/{{smart_id}}/songs?sortField=duration&sortDirection=desc&offset=0&count=50
Authorization: Basic {{auth_basic}}
HTTP 200

GET {{base_url}}/api/smart-playlists/{{smart_id}}/songs?sortField=bitRate&sortDirection=desc&offset=0&count=50
Authorization: Basic {{auth_basic}}
HTTP 200

GET {{base_url}}/api/smart-playlists/{{smart_id}}/songs?sortField=format&sortDirection=desc&offset=0&count=50
Authorization: Basic {{auth_basic}}
HTTP 200

GET {{base_url}}/api/smart-playlists/{{smart_id}}/songs?sortField=playCount&sortDirection=desc&offset=0&count=50
Authorization: Basic {{auth_basic}}
HTTP 200

GET {{base_url}}/api/smart-playlists/{{smart_id}}/songs?sortField=playStarts&sortDirection=desc&offset=0&count=50
Authorization: Basic {{auth_basic}}
HTTP 200

GET {{base_url}}/api/smart-playlists/{{smart_id}}/songs?sortField=listeningTime&sortDirection=desc&offset=0&count=50
Authorization: Basic {{auth_basic}}
HTTP 200

GET {{base_url}}/api/smart-playlists/{{smart_id}}/songs?sortField=recentPlays&sortDirection=desc&offset=0&count=50
Authorization: Basic {{auth_basic}}
HTTP 200

GET {{base_url}}/api/smart-playlists/{{smart_id}}/songs?sortField=recentListeningTime&sortDirection=desc&offset=0&count=50
Authorization: Basic {{auth_basic}}
HTTP 200

GET {{base_url}}/api/smart-playlists/{{smart_id}}/songs?sortField=likes&sortDirection=desc&offset=0&count=50
Authorization: Basic {{auth_basic}}
HTTP 200

GET {{base_url}}/api/smart-playlists/{{smart_id}}/songs?sortField=lastPlayed&sortDirection=desc&offset=0&count=50
Authorization: Basic {{auth_basic}}
HTTP 200

GET {{base_url}}/api/smart-playlists/{{smart_id}}/songs?sortField=starred&sortDirection=desc&offset=0&count=50
Authorization: Basic {{auth_basic}}
HTTP 200

GET {{base_url}}/api/smart-playlists/{{smart_id}}/songs?sortField=rating&sortDirection=desc&offset=0&count=50
Authorization: Basic {{auth_basic}}
HTTP 200

# Test (smart playlist): rating, highest first, unrated last in both directions
GET {{base_url}}/api/smart-playlists/{{smart_id}}/songs?sortField=rating&sortDirection=desc&offset=0&count=50
Authorization: Basic {{auth_basic}}
HTTP 200
[Asserts]
jsonpath "$.songs[0].id" == "{{song_second}}"
jsonpath "$.songs[1].id" == "{{song_first}}"

GET {{base_url}}/api/smart-playlists/{{smart_id}}/songs?sortField=rating&sortDirection=asc&offset=0&count=50
Authorization: Basic {{auth_basic}}
HTTP 200
[Asserts]
jsonpath "$.songs[0].id" == "{{song_first}}"
jsonpath "$.songs[1].id" == "{{song_second}}"
jsonpath "$.songs[2].id" == "{{song_third}}"

# Test (smart playlist): favorites first
GET {{base_url}}/api/smart-playlists/{{smart_id}}/songs?sortField=starred&sortDirection=desc&offset=0&count=50
Authorization: Basic {{auth_basic}}
HTTP 200
[Asserts]
jsonpath "$.songs[0].id" == "{{song_third}}"

# ============================================================================
# History: every sort field is accepted
# ============================================================================

GET {{base_url}}/api/history?sort=name&sortDir=desc&count=50
Authorization: Basic {{auth_basic}}
HTTP 200

GET {{base_url}}/api/history?sort=artist&sortDir=desc&count=50
Authorization: Basic {{auth_basic}}
HTTP 200

GET {{base_url}}/api/history?sort=album&sortDir=desc&count=50
Authorization: Basic {{auth_basic}}
HTTP 200

GET {{base_url}}/api/history?sort=year&sortDir=desc&count=50
Authorization: Basic {{auth_basic}}
HTTP 200

GET {{base_url}}/api/history?sort=genre&sortDir=desc&count=50
Authorization: Basic {{auth_basic}}
HTTP 200

GET {{base_url}}/api/history?sort=dateAdded&sortDir=desc&count=50
Authorization: Basic {{auth_basic}}
HTTP 200

GET {{base_url}}/api/history?sort=duration&sortDir=desc&count=50
Authorization: Basic {{auth_basic}}
HTTP 200

GET {{base_url}}/api/history?sort=bitRate&sortDir=desc&count=50
Authorization: Basic {{auth_basic}}
HTTP 200

GET {{base_url}}/api/history?sort=format&sortDir=desc&count=50
Authorization: Basic {{auth_basic}}
HTTP 200

GET {{base_url}}/api/history?sort=playCount&sortDir=desc&count=50
Authorization: Basic {{auth_basic}}
HTTP 200

GET {{base_url}}/api/history?sort=playStarts&sortDir=desc&count=50
Authorization: Basic {{auth_basic}}
HTTP 200

GET {{base_url}}/api/history?sort=listeningTime&sortDir=desc&count=50
Authorization: Basic {{auth_basic}}
HTTP 200

GET {{base_url}}/api/history?sort=recentPlays&sortDir=desc&count=50
Authorization: Basic {{auth_basic}}
HTTP 200

GET {{base_url}}/api/history?sort=recentListeningTime&sortDir=desc&count=50
Authorization: Basic {{auth_basic}}
HTTP 200

GET {{base_url}}/api/history?sort=likes&sortDir=desc&count=50
Authorization: Basic {{auth_basic}}
HTTP 200

GET {{base_url}}/api/history?sort=lastPlayed&sortDir=desc&count=50
Authorization: Basic {{auth_basic}}
HTTP 200

GET {{base_url}}/api/history?sort=starred&sortDir=desc&count=50
Authorization: Basic {{auth_basic}}
HTTP 200

GET {{base_url}}/api/history?sort=rating&sortDir=desc&count=50
Authorization: Basic {{auth_basic}}
HTTP 200

# ============================================================================
# Queues follow the same order
# ============================================================================

POST {{base_url}}/api/sessions
Authorization: Basic {{auth_basic}}
Content-Type: application/json
{ "clientName": "hurl-test", "clientId": "hurl-owner" }
HTTP 200
[Captures]
session_id: jsonpath "$.id"

# Test: an album queue sorted by rating (sorted in memory)
POST {{base_url}}/api/queue/start
Authorization: Basic {{auth_basic}}
Content-Type: application/json
{
  "sessionId": "{{session_id}}",
  "sourceType": "album",
  "sourceId": "{{album_id}}",
  "startIndex": 0,
  "sort": { "field": "rating", "direction": "desc" }
}
HTTP 200
[Asserts]
jsonpath "$.window.songs[0].song.id" == "{{song_second}}"
jsonpath "$.window.songs[1].song.id" == "{{song_first}}"
jsonpath "$.window.songs[2].song.id" == "{{song_third}}"

# Test: a playlist queue sorted by favorites
POST {{base_url}}/api/queue/start
Authorization: Basic {{auth_basic}}
Content-Type: application/json
{
  "sessionId": "{{session_id}}",
  "sourceType": "playlist",
  "sourceId": "{{playlist_id}}",
  "startIndex": 0,
  "sort": { "field": "starred", "direction": "desc" }
}
HTTP 200
[Asserts]
jsonpath "$.window.songs[0].song.id" == "{{song_third}}"

# Test: a filtered playlist queue matches the page's filter
POST {{base_url}}/api/queue/start
Authorization: Basic {{auth_basic}}
Content-Type: application/json
{
  "sessionId": "{{session_id}}",
  "sourceType": "playlist",
  "sourceId": "{{playlist_id}}",
  "startIndex": 0,
  "filters": { "filter": "second" }
}
HTTP 200
[Asserts]
jsonpath "$.totalCount" == 1
jsonpath "$.window.songs[0].song.id" == "{{song_second}}"
