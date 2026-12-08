package com.ferrotune.core.network

import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject

/** One view's stored sort field and direction (web `{ field, direction }` shape). */
data class ViewSortConfig(
    val field: String,
    val direction: String,
)

/**
 * Sortable native views that remember their sort order server-side.
 *
 * Keys carry the native-only `-native` suffix so the web/Tauri client's
 * preferences of the same purpose are never clobbered.
 */
enum class ViewSortKey(val preferenceKey: String) {
    FAVORITE_SONGS("favorite-songs-sort-native"),
    FAVORITE_ALBUMS("favorites-album-sort-native"),
    FAVORITE_ARTISTS("favorites-artist-sort-native"),
    ALBUM_DETAIL("album-detail-sort-native"),
    ARTIST_DETAIL("artist-detail-sort-native"),
    GENRE_DETAIL("genre-detail-sort-native"),
    HISTORY("history-sort-native"),
    FILES("files-sort-native"),
    PLAYLISTS("playlists-sort-native"),
}

/**
 * Views that remember a sort per item (each playlist, smart playlist or Home
 * section its own), stored as one `{id: {field, direction}}` object per key.
 * An item on its default sort has no entry.
 */
enum class KeyedViewSortKey(val preferenceKey: String) {
    PLAYLIST("playlist-sorts-native"),
    SMART_PLAYLIST("smart-playlist-sorts-native"),
    HOME_SECTION("home-section-sorts-native"),
}

/**
 * Per-view sort preferences shared by the library, history, playlist and
 * Home section screens, read from [ServerPreferences].
 */
@Singleton
class ViewSortPreferencesRepository @Inject constructor(
    private val preferences: ServerPreferences,
) {
    val configs: StateFlow<Map<ViewSortKey, ViewSortConfig>> = preferences.snapshot.mapState { snapshot ->
        ViewSortKey.entries.mapNotNull { key ->
            (snapshot.preferences[key.preferenceKey] as? JsonPrimitive)?.contentOrNull
                ?.let { raw -> parse(raw)?.let { key to it } }
        }.toMap()
    }

    private val keyedConfigs: StateFlow<Map<KeyedViewSortKey, Map<String, ViewSortConfig>>> =
        preferences.snapshot.mapState { snapshot ->
            KeyedViewSortKey.entries.associateWith { key ->
                (snapshot.preferences[key.preferenceKey] as? JsonPrimitive)?.contentOrNull
                    ?.let(::parseMap)
                    .orEmpty()
            }
        }

    /** Best-effort load for view models; never throws. */
    suspend fun ensureLoaded(): Map<ViewSortKey, ViewSortConfig> {
        runCatching { preferences.ensureLoaded() }
        return configs.value
    }

    /** Stored config for [key], or [default] when nothing valid is stored. */
    fun config(key: ViewSortKey, default: ViewSortConfig): ViewSortConfig =
        configs.value[key] ?: default

    /** Stores [field]/[direction] for [key]; best-effort server write. */
    suspend fun setSort(key: ViewSortKey, field: String, direction: String) {
        val encoded = JsonPrimitive(encode(ViewSortConfig(field, direction)))
        runCatching { preferences.set(key.preferenceKey, encoded) }
    }

    /** Stored config for item [id] under [key], or [default]. */
    fun config(key: KeyedViewSortKey, id: String, default: ViewSortConfig): ViewSortConfig =
        keyedConfigs.value[key]?.get(id) ?: default

    /**
     * Stores [config] for item [id] under [key]; choosing [default] drops the
     * entry so the map only holds items with a sort of their own.
     */
    suspend fun setSort(key: KeyedViewSortKey, id: String, config: ViewSortConfig, default: ViewSortConfig) {
        val current = keyedConfigs.value[key].orEmpty()
        val next = if (config == default) current - id else current + (id to config)
        val encoded = JsonObject(next.mapValues { (_, value) -> encodeObject(value) }).toString()
        runCatching { preferences.set(key.preferenceKey, JsonPrimitive(encoded)) }
    }

    private fun encode(config: ViewSortConfig): String = encodeObject(config).toString()

    private fun encodeObject(config: ViewSortConfig): JsonObject = JsonObject(
        mapOf(
            "field" to JsonPrimitive(config.field),
            "direction" to JsonPrimitive(config.direction),
        ),
    )

    private fun parseMap(raw: String): Map<String, ViewSortConfig>? = runCatching {
        FerrotuneJson.parseToJsonElement(raw).jsonObject.mapNotNull { (id, value) ->
            parseObject(value as? JsonObject ?: return@mapNotNull null)?.let { id to it }
        }.toMap()
    }.getOrNull()

    private fun parse(raw: String): ViewSortConfig? = runCatching {
        parseObject(FerrotuneJson.parseToJsonElement(raw).jsonObject)
    }.getOrNull()

    private fun parseObject(root: JsonObject): ViewSortConfig? {
        val field = (root["field"] as? JsonPrimitive)?.contentOrNull ?: return null
        val direction = (root["direction"] as? JsonPrimitive)?.contentOrNull ?: return null
        return ViewSortConfig(field, direction)
    }
}
