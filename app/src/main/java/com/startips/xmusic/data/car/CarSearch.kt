package com.startips.xmusic.data.car

import com.startips.xmusic.data.musicsdk.common.LeaderboardItem
import com.startips.xmusic.data.musicsdk.common.MusicTrack
import com.startips.xmusic.data.musicsdk.common.SongListItem
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.runningFold
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import java.util.Locale
import kotlin.math.abs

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
