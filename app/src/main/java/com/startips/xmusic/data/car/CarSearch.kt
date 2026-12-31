package com.startips.xmusic.data.car

import com.startips.xmusic.core.AppGraph
import com.startips.xmusic.data.musicsdk.common.LeaderboardItem
import com.startips.xmusic.data.musicsdk.common.MusicTrack
import com.startips.xmusic.data.musicsdk.common.SongListItem
import com.startips.xmusic.data.storage.fetchOnlinePlaylistFull
import com.startips.xmusic.playback.PlaybackUiState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.runningFold
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.abs
import kotlin.random.Random
import kotlin.math.roundToLong

// Shared across query changes. Cancelling a coroutine cannot stop a synchronous SDK call.
private val searchPermits = Semaphore(3)

internal suspend fun <T> withCarSearchPermit(block: suspend () -> T): T =
  searchPermits.withPermit { block() }

internal data class CarResults(
  val tracks: List<MusicTrack> = emptyList(),
  val pending: Int,
  val failures: Int = 0,
)

internal data class CarPlaylistResults(
  val playlists: List<SongListItem> = emptyList(),
  val pending: Int,
  val failures: Int = 0,
)

internal data class CarArtistGroup(
  val name: String,
  val coverUrl: String?,
  val tracks: List<MusicTrack>,
)

internal data class CarAlbumGroup(
  val name: String,
  val artist: String,
  val coverUrl: String?,
  val tracks: List<MusicTrack>,
)

internal fun searchCarMusic(
  sources: List<String>,
  fetch: suspend (String) -> List<MusicTrack>,
): Flow<CarResults> = channelFlow<List<MusicTrack>?> {
  for (source in sources.distinct()) launch {
    val batch = try {
      searchPermits.withPermit { fetch(source) }
    } catch (cancelled: CancellationException) {
      throw cancelled
    } catch (_: Exception) {
      null
    }
    send(batch)
  }
}.runningFold(CarResults(pending = sources.distinct().size)) { current, batch ->
  // Append only. Late platforms must not reorder an item underneath a finger.
  val tracks = current.tracks.toMutableList()
  for (next in batch.orEmpty()) {
    if (tracks.none { sameRecording(it, next) }) tracks.add(next)
  }
  CarResults(tracks, current.pending - 1, current.failures + if (batch == null) 1 else 0)
}

internal fun searchCarPlaylists(
  sources: List<String>,
  fetch: suspend (String) -> List<SongListItem>,
): Flow<CarPlaylistResults> = channelFlow<List<SongListItem>?> {
  for (source in sources.distinct()) launch {
    val batch = try {
      searchPermits.withPermit { fetch(source) }
    } catch (cancelled: CancellationException) {
      throw cancelled
    } catch (_: Exception) {
      null
    }
    send(batch)
  }
}.runningFold(CarPlaylistResults(pending = sources.distinct().size)) { current, batch ->
  val items = current.playlists.toMutableList()
  val seen = items.mapTo(HashSet(items.size)) { "${it.source}|${it.id}" }
  for (next in batch.orEmpty()) {
    if (seen.add("${next.source}|${next.id}")) items.add(next)
  }
  CarPlaylistResults(items, current.pending - 1, current.failures + if (batch == null) 1 else 0)
}

// Strict presentation-only matching. Never rewrite IDs in storage.
internal fun sameRecording(a: MusicTrack, b: MusicTrack): Boolean {
  if (a.source == b.source) return a.id == b.id
  return a.name.isNotBlank() && a.singer.isNotBlank() &&
    a.name.trim().equals(b.name.trim(), true) && a.singer.trim().equals(b.singer.trim(), true) &&
    a.albumName.isNotBlank() && a.albumName.trim().equals(b.albumName.trim(), true) &&
    a.durationSec > 0 && b.durationSec > 0 && abs(a.durationSec - b.durationSec) <= 3
}

private val ARTIST_SPLIT_REGEX = Regex("""[、/,，]""")

internal fun groupTracksByArtist(tracks: List<MusicTrack>, keyword: String = ""): List<CarArtistGroup> {
  val buckets = LinkedHashMap<String, MutableList<MusicTrack>>()
  val displayNames = HashMap<String, String>()
  for (track in tracks) {
    val raw = track.singer.trim()
    if (raw.isEmpty()) continue
    val parts = raw.split(ARTIST_SPLIT_REGEX).map { it.trim() }.filter { it.isNotEmpty() }.ifEmpty { listOf(raw) }
    for (artist in parts) {
      val key = artist.lowercase(Locale.ROOT)
      displayNames.putIfAbsent(key, artist)
      val list = buckets.getOrPut(key) { ArrayList() }
      if (list.none { it.id == track.id }) list.add(track)
    }
  }
  val needle = keyword.trim().lowercase(Locale.ROOT)
  return buckets.entries
    .map { (key, list) ->
      CarArtistGroup(
        name = displayNames[key] ?: key,
        coverUrl = list.firstNotNullOfOrNull { it.img?.takeIf(String::isNotBlank) },
        tracks = list,
      )
    }
    .sortedWith(
      compareByDescending<CarArtistGroup> { needle.isNotEmpty() && it.name.lowercase(Locale.ROOT) == needle }
        .thenByDescending { needle.isNotEmpty() && it.name.lowercase(Locale.ROOT).contains(needle) }
        .thenByDescending { it.tracks.size },
    )
}

internal fun groupTracksByAlbum(tracks: List<MusicTrack>, keyword: String = ""): List<CarAlbumGroup> {
  val buckets = LinkedHashMap<String, MutableList<MusicTrack>>()
  val meta = HashMap<String, Pair<String, String>>()
  for (track in tracks) {
    val album = track.albumName.trim()
    if (album.isEmpty()) continue
    val primaryArtist = track.singer.split(ARTIST_SPLIT_REGEX).firstOrNull()?.trim().orEmpty()
    val key = "${album.lowercase(Locale.ROOT)}|${primaryArtist.lowercase(Locale.ROOT)}"
    meta.putIfAbsent(key, album to primaryArtist)
    val list = buckets.getOrPut(key) { ArrayList() }
    if (list.none { it.id == track.id }) list.add(track)
  }
  val needle = keyword.trim().lowercase(Locale.ROOT)
  return buckets.entries
    .map { (key, list) ->
      val (albumName, artistName) = meta[key] ?: (key to "")
      CarAlbumGroup(
        name = albumName,
        artist = artistName,
        coverUrl = list.firstNotNullOfOrNull { it.img?.takeIf(String::isNotBlank) },
        tracks = list,
      )
    }
    .sortedWith(
      compareByDescending<CarAlbumGroup> { needle.isNotEmpty() && it.name.lowercase(Locale.ROOT) == needle }
        .thenByDescending { needle.isNotEmpty() && it.name.lowercase(Locale.ROOT).contains(needle) }
        .thenByDescending { it.tracks.size },
    )
}

// Round-robin interleave across multiple platforms while deduplicating by (source, id) and exact title.
internal fun interleaveUniquePlaylists(batches: List<List<SongListItem>>): List<SongListItem> {
  val result = ArrayList<SongListItem>()
  val seenKeys = HashSet<String>()
  val seenNames = HashSet<String>()
  val maxLen = batches.maxOfOrNull { it.size } ?: 0
  for (i in 0 until maxLen) {
    for (batch in batches) {
      val item = batch.getOrNull(i) ?: continue
      val key = "${item.source}|${item.id}"
      val nameKey = item.name.trim().lowercase(Locale.ROOT)
      if (seenKeys.add(key) && (nameKey.isEmpty() || seenNames.add(nameKey))) {
        result.add(item)
      }
    }
  }
  return result
}

// Round-robin interleave hot tracks across platforms while merging cross-source duplicates.
internal fun interleaveUniqueTracks(batches: List<List<MusicTrack>>, limit: Int = 20): List<MusicTrack> {
  val result = ArrayList<MusicTrack>()
  val maxLen = batches.maxOfOrNull { it.size } ?: 0
  for (i in 0 until maxLen) {
    for (batch in batches) {
      val track = batch.getOrNull(i) ?: continue
      if (result.none { sameRecording(it, track) }) {
        result.add(track)
        if (result.size >= limit) return result
      }
    }
  }
  return result
}

// Select diverse representative charts across all platforms, removing duplicate titles.
internal fun pickDiverseBoards(batches: List<List<LeaderboardItem>>, maxCount: Int = 12): List<LeaderboardItem> {
  val result = ArrayList<LeaderboardItem>()
  val seenKeys = HashSet<String>()
  val seenNames = HashSet<String>()
  val maxLen = batches.maxOfOrNull { it.size } ?: 0
  for (i in 0 until maxLen) {
    for (batch in batches) {
      val board = batch.getOrNull(i) ?: continue
      val key = "${board.source}|${board.bangId}"
      val normName = board.name.trim().lowercase(Locale.ROOT)
      if (seenKeys.add(key) && seenNames.add(normName)) {
        result.add(board)
        if (result.size >= maxCount) return result
      }
    }
  }
  return result
}

private val HEAT_NUM_REGEX = Regex("""([0-9]+(?:\.[0-9]+)?)""")

// Parses Chinese/international playlist play count strings ("128.5万", "1.2亿", "54,321", "3.4k", "1.2M")
// into a sortable numeric heat score.
internal fun parsePlayCountHeat(raw: String?): Long {
  val clean = raw?.trim()?.replace(",", "")?.replace("+", "")?.lowercase(Locale.ROOT).orEmpty()
  if (clean.isEmpty()) return 0L
  val match = HEAT_NUM_REGEX.find(clean) ?: return 0L
  val base = match.groupValues[1].toDoubleOrNull() ?: return 0L
  val multiplier = when {
    "亿" in clean -> 100_000_000.0
    "万" in clean || "w" in clean -> 10_000.0
    "m" in clean -> 1_000_000.0
    "k" in clean -> 1_000.0
    else -> 1.0
  }
  return (base * multiplier).roundToLong().coerceAtLeast(0L)
}

// Formats a clean compact cockpit badge label for playlist heat (e.g. "128.5万", "1.2亿", "8560").
internal fun formatPlayCountBadge(raw: String?): String? {
  val heat = parsePlayCountHeat(raw)
  if (heat <= 0L) return null
  return when {
    heat >= 100_000_000L -> String.format(Locale.US, "%.1f亿", heat / 100_000_000.0).removeSuffix(".0亿").let {
      if (it.endsWith("亿")) it else "${it}亿"
    }
    heat >= 10_000L -> {
      val wan = heat / 10_000.0
      if (wan >= 100.0) "${wan.roundToLong()}万"
      else String.format(Locale.US, "%.1f万", wan).replace(".0万", "万")
    }
    else -> heat.toString()
  }
}

// Filters playlists by optional platform source and optionally sorts descending by heat.
internal fun filterAndSortPlaylists(
  playlists: List<SongListItem>,
  sourceFilter: String?,
  sortByHeat: Boolean,
): List<SongListItem> {
  val filtered = if (sourceFilter.isNullOrBlank()) {
    playlists
  } else {
    playlists.filter { it.source.equals(sourceFilter, ignoreCase = true) }
  }
  return if (sortByHeat) {
    filtered.sortedByDescending { parsePlayCountHeat(it.playCount) }
  } else {
    filtered
  }
}

internal fun pickRandomFeaturedPlaylists(
  playlists: List<SongListItem>,
  seed: Long,
  limit: Int = 20,
): List<SongListItem> {
  if (playlists.size <= 1) return playlists.take(limit)
  return playlists.shuffled(Random(seed)).take(limit)
}

// Returns true when `lastUpdatedMs` is null or falls on an earlier local calendar day than `nowMs`.
internal fun isDifferentCalendarDay(
  lastUpdatedMs: Long?,
  nowMs: Long,
  zoneId: ZoneId = ZoneId.systemDefault(),
): Boolean {
  if (lastUpdatedMs == null || lastUpdatedMs <= 0L) return true
  if (lastUpdatedMs > nowMs) return false
  val lastDay = Instant.ofEpochMilli(lastUpdatedMs).atZone(zoneId).toLocalDate()
  val today = Instant.ofEpochMilli(nowMs).atZone(zoneId).toLocalDate()
  return lastDay.isBefore(today)
}

// Peeks the upcoming or previous track relative to the current playback position for smooth cover transitions.
internal fun peekQueueTrack(state: PlaybackUiState, delta: Int): MusicTrack? {
  if (delta == 0) return state.currentTrack
  if (delta > 0 && state.playLaterQueue.isNotEmpty()) {
    val laterIdx = delta - 1
    if (laterIdx < state.playLaterQueue.size) return state.playLaterQueue[laterIdx]
  }
  val queue = state.queue
  if (queue.isEmpty()) return state.currentTrack
  val base = if (state.currentIndex in queue.indices) state.currentIndex else 0
  val adjustedDelta = if (delta > 0 && state.playLaterQueue.isNotEmpty()) delta - state.playLaterQueue.size else delta
  val target = ((base + adjustedDelta) % queue.size + queue.size) % queue.size
  return queue[target]
}

private val WY_PARAM_REGEX = Regex("""([?&]param=)(\d+)y(\d+)""", RegexOption.IGNORE_CASE)
private val TX_SIZE_REGEX = Regex("""(T00[12]R)(\d+)x(\d+)(M000)""", RegexOption.IGNORE_CASE)
private val KG_SIZE_REGEX = Regex("""/(?:\{size\}|100|120|150|200|240)/""", RegexOption.IGNORE_CASE)
private val KW_SIZE_REGEX = Regex("""(/star/albumcover/)(?:120|240|300)(/)""", RegexOption.IGNORE_CASE)

// Upgrades known music-platform thumbnail URLs to high-resolution album covers when available.
internal fun resolveHdAlbumArtUrl(url: String?, targetPx: Int = 800): String? {
  val raw = url?.trim()
  if (raw.isNullOrEmpty()) return raw
  val lower = raw.lowercase(Locale.ROOT)
  return when {
    "music.126.net" in lower -> {
      WY_PARAM_REGEX.replace(raw) { m ->
        val cur = m.groupValues[2].toIntOrNull() ?: 0
        if (cur < targetPx) "${m.groupValues[1]}${targetPx}y${targetPx}" else m.value
      }
    }
    "y.gtimg.cn" in lower || "y.qq.com" in lower -> {
      TX_SIZE_REGEX.replace(raw) { m ->
        val cur = m.groupValues[2].toIntOrNull() ?: 0
        if (cur < targetPx) "${m.groupValues[1]}800x800${m.groupValues[4]}" else m.value
      }
    }
    "kugou.com" in lower || "kugoucdn.com" in lower -> {
      KG_SIZE_REGEX.replace(raw, "/480/")
    }
    "kuwo.cn" in lower -> {
      KW_SIZE_REGEX.replace(raw, "$1500$2")
    }
    else -> raw
  }
}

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

/**
 * Persistent Car Mode Daily Mix store:
 * - Supports binding a user's personal daily-updating online playlist URL/ID
 * - Caches today's tracks locally by YYYY-MM-DD so same-day opens are instant
 * - Automatically syncs once per new calendar day on cold start or first open
 */
internal object CarDailyMixStore {
  private const val KEY_BOUND_PLAYLIST = "@car_daily_bound_playlist_v1"
  private const val KEY_DAILY_CACHE = "@car_daily_tracks_cache_v1"

  @Volatile private var hydrated = false
  @Volatile private var cachedTracks: CarDailyCachedTracks? = null
  private val stateLock = Any()
  private val bindingVersion = AtomicLong(0L)
  private val _boundPlaylist = MutableStateFlow<CarDailyBoundPlaylist?>(null)
  val boundPlaylist: StateFlow<CarDailyBoundPlaylist?> = _boundPlaylist.asStateFlow()

  fun currentBindingVersion(): Long = bindingVersion.get()

  suspend fun ensureHydrated() {
    if (hydrated) return
    withContext(Dispatchers.IO) {
      if (hydrated) return@withContext
      val engine = AppGraph.storageEngine
      val loadedBound = CarDailyBoundPlaylist.fromJsonString(
        runCatching { engine.getItem(KEY_BOUND_PLAYLIST) }.getOrNull(),
      )
      val loadedCache = CarDailyCachedTracks.fromJsonString(
        runCatching { engine.getItem(KEY_DAILY_CACHE) }.getOrNull(),
      )
      synchronized(stateLock) {
        if (!hydrated) {
          _boundPlaylist.value = loadedBound
          cachedTracks = loadedCache
          hydrated = true
        }
      }
    }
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
  ): Boolean {
    if (tracks.isEmpty()) return false
    val updatedBinding: CarDailyBoundPlaylist?
    val entry: CarDailyCachedTracks
    synchronized(stateLock) {
      if (bindingVersion.get() != expectedVersion || currentBindingKey() != expectedBindingKey) {
        return false
      }
      val curBound = _boundPlaylist.value
      updatedBinding = if (curBound != null && !updatedName.isNullOrBlank() && updatedName != curBound.name) {
        curBound.copy(name = updatedName).also { _boundPlaylist.value = it }
      } else {
        null
      }
      entry = CarDailyCachedTracks(dateKey = dateKey, bindingKey = expectedBindingKey, tracks = tracks)
      cachedTracks = entry
    }
    val pairs = buildList {
      if (updatedBinding != null) add(KEY_BOUND_PLAYLIST to updatedBinding.toJsonString())
      add(KEY_DAILY_CACHE to entry.toJsonString())
    }
    return withContext(Dispatchers.IO) {
      runCatching { AppGraph.storageEngine.multiSet(pairs) }.isSuccess
    }
  }

  suspend fun saveBindingAndTracks(
    binding: CarDailyBoundPlaylist,
    tracks: List<MusicTrack>,
    dateKey: String = LocalDate.now().toString(),
  ): Boolean {
    val entry = CarDailyCachedTracks(dateKey = dateKey, bindingKey = binding.bindingKey, tracks = tracks)
    synchronized(stateLock) {
      hydrated = true
      bindingVersion.incrementAndGet()
      _boundPlaylist.value = binding
      cachedTracks = if (tracks.isNotEmpty()) entry else null
    }
    val pairs = buildList {
      add(KEY_BOUND_PLAYLIST to binding.toJsonString())
      if (tracks.isNotEmpty()) add(KEY_DAILY_CACHE to entry.toJsonString())
    }
    return withContext(Dispatchers.IO) {
      runCatching { AppGraph.storageEngine.multiSet(pairs) }.isSuccess
    }
  }

  suspend fun clearBinding(): Boolean {
    synchronized(stateLock) {
      hydrated = true
      bindingVersion.incrementAndGet()
      _boundPlaylist.value = null
      cachedTracks = null
    }
    return withContext(Dispatchers.IO) {
      val r1 = runCatching { AppGraph.storageEngine.removeItem(KEY_BOUND_PLAYLIST) }.isSuccess
      val r2 = runCatching { AppGraph.storageEngine.removeItem(KEY_DAILY_CACHE) }.isSuccess
      r1 && r2
    }
  }

  suspend fun fetchBoundPlaylistTracks(binding: CarDailyBoundPlaylist): Pair<String, List<MusicTrack>> {
    val sdk = AppGraph.musicSdkRegistry.get(binding.source) ?: AppGraph.wySdk
    val queryId = binding.rawInput.ifBlank { binding.sourceListId }
    val fetched = fetchOnlinePlaylistFull(
      fetchPage = { page -> sdk.getSongListDetail(queryId, page) },
    )
    val resolvedName = fetched.info?.name?.trim()?.takeIf { it.isNotEmpty() } ?: binding.name
    return resolvedName to fetched.tracks
  }

  suspend fun syncBoundDailyPlaylistIfDueToday() {
    ensureHydrated()
    val version = currentBindingVersion()
    val bound = _boundPlaylist.value ?: return
    val todayKey = LocalDate.now().toString()
    if (peekFreshTracksForToday(todayKey) != null) return
    runCatching {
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
    }
  }
}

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
      if (raw.isNullOrBlank()) return emptyList()
      return runCatching {
        val arr = JSONArray(raw)
        buildList(arr.length()) {
          for (i in 0 until arr.length()) {
            arr.optJSONObject(i)?.let(::fromJsonObject)?.let(::add)
          }
        }
      }.getOrDefault(emptyList())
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
      if (raw.isNullOrBlank()) return emptyList()
      return runCatching {
        val arr = JSONArray(raw)
        buildList(arr.length()) {
          for (i in 0 until arr.length()) {
            arr.optJSONObject(i)?.let(::fromJsonObject)?.let(::add)
          }
        }
      }.getOrDefault(emptyList())
    }
  }
}

/**
 * Persistent Car Mode favorites for online playlists and artists (complements song favorites
 * stored in PlaylistRepository).
 */
internal object CarFavoritesStore {
  private const val KEY_FAV_PLAYLISTS = "@car_favorite_playlists_v1"
  private const val KEY_FAV_ARTISTS = "@car_favorite_artists_v1"

  @Volatile private var hydrated = false
  private val lock = Any()
  private val _playlists = MutableStateFlow<List<CarFavoritePlaylist>>(emptyList())
  val playlists: StateFlow<List<CarFavoritePlaylist>> = _playlists.asStateFlow()

  private val _artists = MutableStateFlow<List<CarFavoriteArtist>>(emptyList())
  val artists: StateFlow<List<CarFavoriteArtist>> = _artists.asStateFlow()

  suspend fun ensureHydrated() {
    if (hydrated) return
    withContext(Dispatchers.IO) {
      if (hydrated) return@withContext
      val engine = AppGraph.storageEngine
      val loadedPlaylists = CarFavoritePlaylist.listFromJson(
        runCatching { engine.getItem(KEY_FAV_PLAYLISTS) }.getOrNull(),
      )
      val loadedArtists = CarFavoriteArtist.listFromJson(
        runCatching { engine.getItem(KEY_FAV_ARTISTS) }.getOrNull(),
      )
      synchronized(lock) {
        if (!hydrated) {
          _playlists.value = loadedPlaylists
          _artists.value = loadedArtists
          hydrated = true
        }
      }
    }
  }

  suspend fun togglePlaylist(item: CarFavoritePlaylist): Boolean {
    ensureHydrated()
    val added: Boolean
    val updated: List<CarFavoritePlaylist>
    synchronized(lock) {
      val cur = _playlists.value
      val exists = cur.any { it.key == item.key }
      if (exists) {
        updated = cur.filterNot { it.key == item.key }
        added = false
      } else {
        updated = listOf(item) + cur
        added = true
      }
      _playlists.value = updated
    }
    withContext(Dispatchers.IO) {
      runCatching { AppGraph.storageEngine.setItem(KEY_FAV_PLAYLISTS, CarFavoritePlaylist.listToJson(updated)) }
    }
    return added
  }

  suspend fun toggleArtist(item: CarFavoriteArtist): Boolean {
    ensureHydrated()
    val cleanName = item.name.trim()
    if (cleanName.isEmpty()) return false
    val target = item.copy(name = cleanName)
    val added: Boolean
    val updated: List<CarFavoriteArtist>
    synchronized(lock) {
      val cur = _artists.value
      val exists = cur.any { it.normalizedKey == target.normalizedKey }
      if (exists) {
        updated = cur.filterNot { it.normalizedKey == target.normalizedKey }
        added = false
      } else {
        updated = listOf(target) + cur
        added = true
      }
      _artists.value = updated
    }
    withContext(Dispatchers.IO) {
      runCatching { AppGraph.storageEngine.setItem(KEY_FAV_ARTISTS, CarFavoriteArtist.listToJson(updated)) }
    }
    return added
  }
}
