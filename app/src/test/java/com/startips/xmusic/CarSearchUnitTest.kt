package com.startips.xmusic

import com.startips.xmusic.data.car.sameRecording
import com.startips.xmusic.data.car.searchCarMusic
import com.startips.xmusic.data.musicsdk.common.MusicTrack
import com.startips.xmusic.playback.PlaybackManager
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Test

class CarSearchUnitTest {
  private fun song(source: String) = MusicTrack(
    id = "$source-42", source = source, songId = "42", name = "Song",
    singer = "Artist", albumName = "Album", durationSec = 200.0,
  )

  @Test fun keepAmbiguousOrDifferentVersionsSeparate() {
    val first = song("a")
    val other = song("b")
    assertTrue(sameRecording(first, other.copy(durationSec = 203.0)))
    assertFalse(sameRecording(first, other.copy(durationSec = 204.0)))
    assertFalse(sameRecording(first, other.copy(durationSec = 0.0)))
    assertFalse(sameRecording(first, other.copy(name = "Song (Live)")))
    assertFalse(sameRecording(first, other.copy(singer = "Cover")))
    assertFalse(sameRecording(first, other.copy(albumName = "")))
    assertFalse(sameRecording(first, first.copy(id = "another")))
  }

  @Test fun fastResultUnblocksSlowOneAndIsNeverReplaced() = runBlocking {
    val release = CompletableDeferred<Unit>()
    val fast = song("fast")
    val next = song("slow").copy(name = "Next")
    withTimeout(5_000) {
      searchCarMusic(listOf("slow", "error", "empty", "fast", "fast")) {
        when (it) {
          "slow" -> { release.await(); listOf(song(it), next) }
          "error" -> error("offline")
          "empty" -> emptyList()
          else -> listOf(fast)
        }
      }.collect { batch ->
        if (batch.tracks.isNotEmpty()) {
          assertEquals(fast, batch.tracks.first())
          release.complete(Unit)
        }
        if (batch.pending == 0) {
          assertEquals(1, batch.failures)
          assertEquals(listOf(fast, next), batch.tracks)
        }
      }
    }
    assertTrue(release.isCompleted)
  }

  @Test fun insertPlayNextPrependsAndDeduplicates() {
    val a = song("a")
    val b = song("b")
    val c = song("c")
    val first = PlaybackManager.prependPlayLaterTrack(listOf(a, b), c)
    assertEquals(listOf(c, a, b), first)
    val promoted = PlaybackManager.prependPlayLaterTrack(first, b)
    assertEquals(listOf(b, c, a), promoted)
  }
}
