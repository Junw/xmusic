package com.startips.xmusic.data.car

import java.util.Locale
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject

internal const val FAVORITE_PLAYLISTS = "@car_favorite_playlists_v1"
internal const val FAVORITE_ARTISTS = "@car_favorite_artists_v1"

internal data class CarFavoritePlaylist(
  val source: String,
  val id: String,
  val name: String,
  val img: String? = null,
  val author: String = "",
  val playCount: String? = null,
) {
  val key: String get() = "$source|$id"

  fun toJsonObject(): JSONObject = JSONObject().apply {
    put("source", source)
    put("id", id)
    put("name", name)
    if (!img.isNullOrBlank()) put("img", img)
    if (author.isNotBlank()) put("author", author)
    if (!playCount.isNullOrBlank()) put("playCount", playCount)
  }

  companion object {
    fun fromJsonObject(obj: JSONObject): CarFavoritePlaylist? {
      val source = obj.optString("source", "").trim()
      val id = obj.optString("id", "").trim()
      val name = obj.optString("name", "").trim()
      if (source.isEmpty() || id.isEmpty() || name.isEmpty()) return null
      return CarFavoritePlaylist(
        source = source,
        id = id,
        name = name,
        img = obj.optString("img", "").trim().takeIf { it.isNotEmpty() },
        author = obj.optString("author", "").trim(),
        playCount = obj.optString("playCount", "").trim().takeIf { it.isNotEmpty() },
      )
    }

    fun listToJson(list: List<CarFavoritePlaylist>): String = JSONArray().apply {
      list.forEach { put(it.toJsonObject()) }
    }.toString()

    fun listFromJson(raw: String?): List<CarFavoritePlaylist> {
      if (raw == null) return emptyList()
      val arr = JSONArray(raw)
      return List(arr.length()) { i -> requireNotNull(fromJsonObject(arr.getJSONObject(i))) }
    }
  }
}

internal data class CarFavoriteArtist(
  val name: String,
  val coverUrl: String? = null,
) {
  val normalizedKey: String get() = name.trim().lowercase(Locale.ROOT)

  fun toJsonObject(): JSONObject = JSONObject().apply {
    put("name", name)
    if (!coverUrl.isNullOrBlank()) put("coverUrl", coverUrl)
  }

  companion object {
    fun fromJsonObject(obj: JSONObject): CarFavoriteArtist? {
      val name = obj.optString("name", "").trim()
      if (name.isEmpty()) return null
      return CarFavoriteArtist(
        name = name,
        coverUrl = obj.optString("coverUrl", "").trim().takeIf { it.isNotEmpty() },
      )
    }

    fun listToJson(list: List<CarFavoriteArtist>): String = JSONArray().apply {
      list.forEach { put(it.toJsonObject()) }
    }.toString()

    fun listFromJson(raw: String?): List<CarFavoriteArtist> {
      if (raw == null) return emptyList()
      val arr = JSONArray(raw)
      return List(arr.length()) { i -> requireNotNull(fromJsonObject(arr.getJSONObject(i))) }
    }
  }
}

internal enum class FavoriteChange { ADDED, REMOVED, FAILED }

private class FavoriteCollection<T>(
  private val storage: CarStorage,
  private val key: String,
  private val decode: (String?) -> List<T>,
  private val encode: (List<T>) -> String,
  private val identity: (T) -> String,
) {
  private val state = MutableStateFlow<List<T>>(emptyList())
  val items = state.asStateFlow()
  private var loaded = false

  fun publish(items: List<T>) {
    state.value = items
    loaded = true
  }

  private fun load() {
    if (!loaded) publish(decode(storage.read(key)))
  }

  suspend fun hydrate() = storage.transaction(false) {
    load()
    true
  }

  suspend fun change(item: T, removeOnly: Boolean) = storage.transaction(FavoriteChange.FAILED) {
    load()
    val current = state.value
    val id = identity(item)
    val removing = removeOnly || current.any { identity(it) == id }
    val updated = if (removing) current.filterNot { identity(it) == id } else listOf(item) + current
    if (updated != current) {
      storage.write(listOf(key to encode(updated)))
      publish(updated)
    }
    if (removing) FavoriteChange.REMOVED else FavoriteChange.ADDED
  }
}

internal class CarFavorites(storage: CarStorage) {
  private val playlistStore = FavoriteCollection(
    storage, FAVORITE_PLAYLISTS, CarFavoritePlaylist.Companion::listFromJson,
    CarFavoritePlaylist.Companion::listToJson, CarFavoritePlaylist::key,
  )
  private val artistStore = FavoriteCollection(
    storage, FAVORITE_ARTISTS, CarFavoriteArtist.Companion::listFromJson,
    CarFavoriteArtist.Companion::listToJson, CarFavoriteArtist::normalizedKey,
  )
  val playlists = playlistStore.items
  val artists = artistStore.items

  suspend fun ensureHydrated(): Boolean {
    val playlistsReady = playlistStore.hydrate()
    return artistStore.hydrate() && playlistsReady
  }

  fun publish(playlists: List<CarFavoritePlaylist>, artists: List<CarFavoriteArtist>) {
    playlistStore.publish(playlists)
    artistStore.publish(artists)
  }

  suspend fun togglePlaylist(item: CarFavoritePlaylist, removeOnly: Boolean = false): FavoriteChange {
    if (item.source.isBlank() || item.id.isBlank() || item.name.isBlank()) return FavoriteChange.FAILED
    return playlistStore.change(item, removeOnly)
  }

  suspend fun toggleArtist(item: CarFavoriteArtist, removeOnly: Boolean = false): FavoriteChange {
    if (item.name.isBlank()) return FavoriteChange.FAILED
    return artistStore.change(item.copy(name = item.name.trim()), removeOnly)
  }
}
