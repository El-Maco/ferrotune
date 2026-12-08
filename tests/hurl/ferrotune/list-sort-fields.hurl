# Album, artist and genre list sort fields
# Every field in AlbumSortField / ArtistSortField / GenreSortField orders the
# list (the web and Android menus are typed against those enums).
#
# Fixtures: Test Album (Rock, 12 s, 3 songs), Another Album (Electronic, 7 s,
# 2 songs), Compilation Album (Pop; its two 3 s tracks are two albums),
# Unique Album (Test, 1 s).
#
# Test Configuration:
# @requires_fixtures
# @requires_scan

# ============================================================================
# Genres
# ============================================================================

GET {{base_url}}/api/genres
Authorization: Basic {{auth_basic}}
HTTP 200
[Asserts]
jsonpath "$.genres.genre" count == 4
jsonpath "$.genres.genre[0].value" == "Electronic"
jsonpath "$.genres.genre[1].value" == "Pop"
jsonpath "$.genres.genre[2].value" == "Rock"
jsonpath "$.genres.genre[3].value" == "Test"

GET {{base_url}}/api/genres?sort=name&sortDir=desc
Authorization: Basic {{auth_basic}}
HTTP 200
[Asserts]
jsonpath "$.genres.genre" count == 4
jsonpath "$.genres.genre[0].value" == "Test"
jsonpath "$.genres.genre[1].value" == "Rock"
jsonpath "$.genres.genre[2].value" == "Pop"
jsonpath "$.genres.genre[3].value" == "Electronic"

# Ties break by name, ascending in both directions
GET {{base_url}}/api/genres?sort=songCount&sortDir=desc
Authorization: Basic {{auth_basic}}
HTTP 200
[Asserts]
jsonpath "$.genres.genre" count == 4
jsonpath "$.genres.genre[0].value" == "Rock"
jsonpath "$.genres.genre[1].value" == "Electronic"
jsonpath "$.genres.genre[2].value" == "Pop"
jsonpath "$.genres.genre[3].value" == "Test"

GET {{base_url}}/api/genres?sort=songCount&sortDir=asc
Authorization: Basic {{auth_basic}}
HTTP 200
[Asserts]
jsonpath "$.genres.genre" count == 4
jsonpath "$.genres.genre[0].value" == "Test"
jsonpath "$.genres.genre[1].value" == "Electronic"
jsonpath "$.genres.genre[2].value" == "Pop"
jsonpath "$.genres.genre[3].value" == "Rock"

GET {{base_url}}/api/genres?sort=albumCount&sortDir=desc&filter=o
Authorization: Basic {{auth_basic}}
HTTP 200
[Asserts]
jsonpath "$.genres.genre" count == 3
jsonpath "$.genres.genre[0].value" == "Pop"
jsonpath "$.genres.genre[0].albumCount" == 2
jsonpath "$.genres.genre[1].value" == "Electronic"
jsonpath "$.genres.genre[2].value" == "Rock"

# ============================================================================
# Albums
# ============================================================================

GET {{base_url}}/api/search?query=*&songCount=0&artistCount=0&albumCount=10&albumSort=duration&albumSortDir=desc
Authorization: Basic {{auth_basic}}
HTTP 200
[Asserts]
jsonpath "$.searchResult.album" count == 5
jsonpath "$.searchResult.album[0].name" == "Test Album"
jsonpath "$.searchResult.album[1].name" == "Another Album"
jsonpath "$.searchResult.album[2].name" == "Compilation Album"
jsonpath "$.searchResult.album[3].name" == "Compilation Album"
jsonpath "$.searchResult.album[4].name" == "Unique Album"

GET {{base_url}}/api/search?query=*&songCount=0&artistCount=0&albumCount=10&albumSort=genre&albumSortDir=asc
Authorization: Basic {{auth_basic}}
HTTP 200
[Asserts]
jsonpath "$.searchResult.album" count == 5
jsonpath "$.searchResult.album[0].name" == "Another Album"
jsonpath "$.searchResult.album[1].name" == "Compilation Album"
jsonpath "$.searchResult.album[2].name" == "Compilation Album"
jsonpath "$.searchResult.album[3].name" == "Test Album"
jsonpath "$.searchResult.album[4].name" == "Unique Album"

GET {{base_url}}/api/search?query=*&songCount=0&artistCount=0&albumCount=10&albumSort=songCount&albumSortDir=desc
Authorization: Basic {{auth_basic}}
HTTP 200
[Asserts]
jsonpath "$.searchResult.album[0].name" == "Test Album"
jsonpath "$.searchResult.album[1].name" == "Another Album"

# ============================================================================
# Artists
# ============================================================================

GET {{base_url}}/api/search?query=*&songCount=0&albumCount=0&artistCount=10&artistSort=songCount&artistSortDir=desc
Authorization: Basic {{auth_basic}}
HTTP 200
[Asserts]
jsonpath "$.searchResult.artist[0].name" == "Test Artist"
