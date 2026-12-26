package com.startips.xmusic.data.car

import com.startips.xmusic.data.musicsdk.common.MusicTrack
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.runningFold
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlin.math.abs

// Shared across query changes. Cancelling a coroutine cannot stop a synchronous SDK call.
private val searchPermits = Semaphore(3)

internal data class CarResults(
  val tracks: List<MusicTrack> = emptyList(),
  val pending: Int,
  val failures: Int = 0,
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

// Strict presentation-only matching on the bounded first page. Never rewrite IDs in storage.
internal fun sameRecording(a: MusicTrack, b: MusicTrack): Boolean {
  if (a.source == b.source) return a.id == b.id
  return a.name.isNotBlank() && a.singer.isNotBlank() &&
    a.name.trim().equals(b.name.trim(), true) && a.singer.trim().equals(b.singer.trim(), true) &&
    a.albumName.isNotBlank() && a.albumName.trim().equals(b.albumName.trim(), true) &&
    a.durationSec > 0 && b.durationSec > 0 && abs(a.durationSec - b.durationSec) <= 3
}
