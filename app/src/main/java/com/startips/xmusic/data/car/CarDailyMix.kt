package com.startips.xmusic.data.car

import com.startips.xmusic.core.AppGraph
import com.startips.xmusic.data.musicsdk.common.MusicTrack
import com.startips.xmusic.data.storage.fetchOnlinePlaylistFull
import java.time.LocalDate
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject

internal const val BOUND_PLAYLIST = "@car_daily_bound_playlist_v1"
internal const val DAILY_CACHE = "@car_daily_tracks_cache_v1"

internal data class CarDailyBoundPlaylist(
  val source: String,
  val sourceListId: String,
  val rawInput: String,
  val name: String,
) {
  val bindingKey: String get() = "$source|$sourceListId"

  fun toJsonString(): String = JSONObject().apply {
    put("source", source)
    put("sourceListId", sourceListId)
    put("rawInput", rawInput)
    put("name", name)
  }.toString()

  companion object {
    fun fromJsonString(raw: String?): CarDailyBoundPlaylist? {
      if (raw.isNullOrBlank()) return null
      return runCatching {
        val obj = JSONObject(raw)
        val source = obj.optString("source", "").trim()
        val sourceListId = obj.optString("sourceListId", "").trim()
        if (source.isEmpty() || sourceListId.isEmpty()) return null
        CarDailyBoundPlaylist(
          source = source,
          sourceListId = sourceListId,
          rawInput = obj.optString("rawInput", sourceListId).trim().ifEmpty { sourceListId },
          name = obj.optString("name", sourceListId).trim().ifEmpty { sourceListId },
        )
      }.getOrNull()
    }
  }
}

internal data class CarDailyCachedTracks(
  val dateKey: String,
  val bindingKey: String,
  val tracks: List<MusicTrack>,
) {
  fun toJsonString(): String = JSONObject().apply {
    put("dateKey", dateKey)
    put("bindingKey", bindingKey)
    val arr = JSONArray()
    for (t in tracks) arr.put(t.toStorageJson())
    put("tracks", arr)
  }.toString()

  companion object {
    const val SMART_BINDING_KEY = "smart_daily"

    fun fromJsonString(raw: String?): CarDailyCachedTracks? {
      if (raw.isNullOrBlank()) return null
      return runCatching {
        val obj = JSONObject(raw)
        val dateKey = obj.optString("dateKey", "").trim()
        val bindingKey = obj.optString("bindingKey", SMART_BINDING_KEY).trim().ifEmpty { SMART_BINDING_KEY }
        val arr = obj.optJSONArray("tracks") ?: return null
        val list = ArrayList<MusicTrack>(arr.length())
        for (i in 0 until arr.length()) {
          val item = arr.optJSONObject(i) ?: continue
          MusicTrack.fromStorageJson(item)?.let(list::add)
        }
        if (dateKey.isEmpty() || list.isEmpty()) return null
        CarDailyCachedTracks(dateKey = dateKey, bindingKey = bindingKey, tracks = list)
      }.getOrNull()
    }
  }
}

internal class DailyMixStore(private val storage: CarStorage) {
  private var hydrated = false
  @Volatile private var cachedTracks: CarDailyCachedTracks? = null
  private val bindingVersion = AtomicLong(0L)
  private val _boundPlaylist = MutableStateFlow<CarDailyBoundPlaylist?>(null)
  val boundPlaylist = _boundPlaylist.asStateFlow()

  fun currentBindingVersion(): Long = bindingVersion.get()

  fun publishBinding(binding: CarDailyBoundPlaylist?, entry: CarDailyCachedTracks?) {
    bindingVersion.incrementAndGet()
    cachedTracks = entry
    hydrated = true
    _boundPlaylist.value = binding
  }

  suspend fun ensureHydrated() = storage.transaction(false) {
    if (!hydrated) {
      val binding = storage.read(BOUND_PLAYLIST)?.let { requireNotNull(CarDailyBoundPlaylist.fromJsonString(it)) }
      val cache = CarDailyCachedTracks.fromJsonString(storage.read(DAILY_CACHE))
      publishBinding(binding, cache)
    }
    true
  }

  fun currentBindingKey(): String = _boundPlaylist.value?.bindingKey ?: CarDailyCachedTracks.SMART_BINDING_KEY

  fun peekFreshTracksForToday(todayKey: String = LocalDate.now().toString()): List<MusicTrack>? {
    val cur = cachedTracks ?: return null
    return if (cur.dateKey == todayKey && cur.bindingKey == currentBindingKey() && cur.tracks.isNotEmpty()) {
      cur.tracks
    } else {
      null
    }
  }

  /**
   * Commits fetched/synced tracks ONLY if the binding version and binding key still match
   * what was active when the request started (prevents stale in-flight syncs from restoring
   * an unbound or replaced playlist).
   */
  suspend fun commitSyncedTracks(
    expectedVersion: Long,
    expectedBindingKey: String,
    tracks: List<MusicTrack>,
    dateKey: String = LocalDate.now().toString(),
    updatedName: String? = null,
  ): Boolean = storage.transaction(false) {
    if (!hydrated || tracks.isEmpty() || bindingVersion.get() != expectedVersion ||
      currentBindingKey() != expectedBindingKey
    ) return@transaction false
    val current = _boundPlaylist.value
    val binding = if (updatedName.isNullOrBlank()) current else current?.copy(name = updatedName)
    val entry = CarDailyCachedTracks(dateKey, expectedBindingKey, tracks)
    storage.write(buildList {
      if (binding != null && binding != current) add(BOUND_PLAYLIST to binding.toJsonString())
      add(DAILY_CACHE to entry.toJsonString())
    })
    cachedTracks = entry
    _boundPlaylist.value = binding
    true
  }

  suspend fun saveBindingAndTracks(
    binding: CarDailyBoundPlaylist,
    tracks: List<MusicTrack>,
    dateKey: String = LocalDate.now().toString(),
  ): Boolean = storage.transaction(false) {
    if (tracks.isEmpty()) return@transaction false
    val entry = CarDailyCachedTracks(dateKey, binding.bindingKey, tracks)
    storage.write(listOf(BOUND_PLAYLIST to binding.toJsonString(), DAILY_CACHE to entry.toJsonString()))
    publishBinding(binding, entry)
    true
  }

  suspend fun clearBinding(): Boolean = storage.transaction(false) {
    storage.write(emptyList(), listOf(BOUND_PLAYLIST, DAILY_CACHE))
    publishBinding(null, null)
    true
  }

  suspend fun fetchBoundPlaylistTracks(binding: CarDailyBoundPlaylist): Pair<String, List<MusicTrack>> {
    val sdk = AppGraph.musicSdkRegistry.get(binding.source) ?: AppGraph.wySdk
    val queryId = binding.rawInput.ifBlank { binding.sourceListId }
    val fetched = fetchOnlinePlaylistFull(
      fetchPage = { page -> sdk.getSongListDetail(queryId, page) },
    )
    check(fetched.isComplete) { "Incomplete playlist" }
    val resolvedName = fetched.info?.name?.trim()?.takeIf { it.isNotEmpty() } ?: binding.name
    return resolvedName to fetched.tracks
  }

  suspend fun syncBoundDailyPlaylistIfDueToday() {
    if (!ensureHydrated()) return
    val version = currentBindingVersion()
    val bound = _boundPlaylist.value ?: return
    val todayKey = LocalDate.now().toString()
    if (peekFreshTracksForToday(todayKey) != null) return
    try {
      val (resolvedName, tracks) = fetchBoundPlaylistTracks(bound)
      if (tracks.isNotEmpty()) {
        commitSyncedTracks(
          expectedVersion = version,
          expectedBindingKey = bound.bindingKey,
          tracks = tracks,
          dateKey = todayKey,
          updatedName = resolvedName,
        )
      }
    } catch (cancelled: CancellationException) {
      throw cancelled
    } catch (_: Exception) {
      // Keep the last complete cache and retry on the next open.
    }
  }
}
