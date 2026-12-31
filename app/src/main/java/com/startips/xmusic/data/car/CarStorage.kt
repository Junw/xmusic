package com.startips.xmusic.data.car

import com.startips.xmusic.core.AppGraph
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

internal interface CarStorage {
  val dispatcher: CoroutineDispatcher
  fun read(key: String): String?
  fun write(entries: List<Pair<String, String>>, remove: List<String> = emptyList())
}

private object LocalCarStorage : CarStorage {
  override val dispatcher get() = AppGraph.storageEngine.ioWriteDispatcher
  override fun read(key: String) = AppGraph.storageEngine.getItemStrict(key)
  override fun write(entries: List<Pair<String, String>>, remove: List<String>) {
    AppGraph.storageEngine.multiSet(entries, remove)
  }
}

// Share the same lock with synchronous backup reads and restores. Never suspend inside the lock.
internal suspend fun <T> CarStorage.transaction(failure: T, block: () -> T): T = withContext(dispatcher) {
  try {
    synchronized(this@transaction) { block() }
  } catch (cancelled: CancellationException) {
    throw cancelled
  } catch (_: Exception) {
    failure
  }
}

internal val CarFavoritesStore = CarFavorites(LocalCarStorage)
internal val CarDailyMixStore = DailyMixStore(LocalCarStorage)

internal data class CarBackup(
  val playlists: List<CarFavoritePlaylist>,
  val artists: List<CarFavoriteArtist>,
  val daily: CarDailyBoundPlaylist?,
) {
  fun toJson(): JSONObject = JSONObject().apply {
    put("playlists", JSONArray(CarFavoritePlaylist.listToJson(playlists)))
    put("artists", JSONArray(CarFavoriteArtist.listToJson(artists)))
    put("daily", daily?.let { JSONObject(it.toJsonString()) } ?: JSONObject.NULL)
  }

  fun restore() = restore(LocalCarStorage, CarFavoritesStore, CarDailyMixStore)

  fun restore(storage: CarStorage, favorites: CarFavorites, mix: DailyMixStore) = synchronized(storage) {
    val entries = mutableListOf(
      FAVORITE_PLAYLISTS to CarFavoritePlaylist.listToJson(playlists),
      FAVORITE_ARTISTS to CarFavoriteArtist.listToJson(artists),
    )
    val remove = mutableListOf(DAILY_CACHE)
    if (daily == null) remove.add(BOUND_PLAYLIST) else entries.add(BOUND_PLAYLIST to daily.toJsonString())
    storage.write(entries, remove)
    favorites.publish(playlists, artists)
    mix.publishBinding(daily, null)
  }

  companion object {
    fun read(storage: CarStorage = LocalCarStorage) = synchronized(storage) {
      CarBackup(
        CarFavoritePlaylist.listFromJson(storage.read(FAVORITE_PLAYLISTS)),
        CarFavoriteArtist.listFromJson(storage.read(FAVORITE_ARTISTS)),
        storage.read(BOUND_PLAYLIST)?.let { requireNotNull(CarDailyBoundPlaylist.fromJsonString(it)) },
      )
    }

    fun parse(root: JSONObject): CarBackup? {
      if (!root.has("carLibrary")) return null
      val obj = root.getJSONObject("carLibrary")
      require(obj.has("daily"))
      return CarBackup(
        CarFavoritePlaylist.listFromJson(obj.getJSONArray("playlists").toString()),
        CarFavoriteArtist.listFromJson(obj.getJSONArray("artists").toString()),
        if (obj.isNull("daily")) null else requireNotNull(
          CarDailyBoundPlaylist.fromJsonString(obj.getJSONObject("daily").toString()),
        ),
      )
    }
  }
}
