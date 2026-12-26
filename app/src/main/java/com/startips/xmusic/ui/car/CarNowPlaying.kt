package com.startips.xmusic.ui.car

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Fullscreen
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.startips.xmusic.R
import com.startips.xmusic.core.AppGraph
import com.startips.xmusic.data.musicsdk.common.formatPlayTime
import com.startips.xmusic.data.storage.AppSettings
import com.startips.xmusic.playback.PlaybackUiState
import com.startips.xmusic.ui.components.list.sourceDisplayNameRes
import com.startips.xmusic.ui.dialog.QualitySwitchSheet
import com.startips.xmusic.ui.dialog.resolveDetailedFormatSummary
import com.startips.xmusic.ui.dialog.resolveSimpleQualityBadge

@Composable
internal fun CarNowPlaying(
  state: PlaybackUiState, favorites: Set<String>, settings: AppSettings,
  modifier: Modifier, fraction: Float, wide: Boolean, compact: Boolean, preview: Boolean,
  queue: Boolean, onQueue: (Boolean) -> Unit, onFocus: () -> Unit,
  onLibrary: () -> Unit, onDiscover: () -> Unit,
) {
  val track = state.currentTrack
  var quality by remember(track?.id) { mutableStateOf(false) }
  val ink = carInk()
  if (track != null && quality && preview) {
    val status by AppGraph.userApiRepository.status.collectAsStateWithLifecycle()
    QualitySwitchSheet(
      state = state, preferredQuality = settings.playQuality, userApiStatus = status,
      formatSummary = resolveDetailedFormatSummary(state, preferredQuality = settings.playQuality),
      onSelectQuality = {
        AppGraph.playbackManager.switchPlayQuality(it)
        quality = false
      },
      onDismiss = { quality = false },
    )
  }
  if (compact && queue) {
    Column(modifier) {
      BrowseHeader(stringResource(R.string.car_shell_queue), back = { onQueue(false) })
      Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
        CarQueue(state, favorites, preview)
      }
    }
    return
  }
  Row(modifier) {
    BoxWithConstraints(Modifier.fillMaxWidth(if (compact) 1f else fraction).fillMaxHeight().padding(horizontal = 14.dp)) {
      val side = minOf(maxWidth * .79f, maxHeight - if (wide) 155.dp else 120.dp).coerceIn(60.dp, 350.dp)
      Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.weight(1f), contentAlignment = Alignment.Center) { CarArt(track?.img, side) }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
          Column(Modifier.weight(1f)) {
            CarText(track?.name ?: stringResource(R.string.car_shell_idle), if (wide) 30 else 22, bold = true)
            val subtitle = when {
              state.errorMessage != null -> state.errorMessage
              state.isLoadingUrl || state.isBuffering -> stringResource(R.string.car_shell_loading)
              track != null -> track.singer
              else -> stringResource(R.string.car_shell_start)
            }
            CarText(subtitle, if (wide) 19 else 16, muted = true)
          }
          if (track != null) {
            val source = if (track.isLocal) "local" else state.resolvedSource ?: track.source
            val name = stringResource(sourceDisplayNameRes(source))
            val badge = resolveSimpleQualityBadge(state, settings.playQuality)
            CarPill("$name · $badge", false, enabled = preview && !track.isLocal) { quality = true }
          }
        }
        if (track != null) {
          CarProgress(track.durationSec)
        } else if (compact) {
          Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            CarPill(stringResource(R.string.car_shell_discover), true, onClick = onDiscover)
            CarPill(stringResource(R.string.car_shell_library), false, onClick = onLibrary)
          }
        }
      }
    }
    if (compact) return@Row
    Column(Modifier.weight(1f).fillMaxHeight().padding(start = 24.dp)) {
      Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
        Row(Modifier.clip(CircleShape).background(ink.copy(.08f)).padding(4.dp)) {
          CarPill(stringResource(R.string.car_shell_lyrics), !queue) { onQueue(false) }
          CarPill(stringResource(R.string.car_shell_queue), queue) { onQueue(true) }
        }
        CarAction(Icons.Rounded.Fullscreen, R.string.car_shell_focus, 62.dp, onClick = onFocus)
      }
      Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
        when {
          queue -> CarQueue(state, favorites, preview)
          track == null -> Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp),
          ) {
            CarText(stringResource(R.string.car_shell_start), if (wide) 23 else 17, bold = true)
            Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
              CarPill(stringResource(R.string.car_shell_discover), true, onClick = onDiscover)
              CarPill(stringResource(R.string.car_shell_library), false, onClick = onLibrary)
            }
          }
          else -> CarLyrics(state, wide, preview)
        }
      }
    }
  }
}

@Composable
private fun CarProgress(fallbackDuration: Double) {
  val progress = AppGraph.playbackManager.progress.collectAsStateWithLifecycle()
  val position by remember(progress) { derivedStateOf { progress.value.positionSec.toInt().toDouble() } }
  val total by remember(progress) { derivedStateOf { progress.value.durationSec } }
  val duration = total.takeIf { it > 0 } ?: fallbackDuration
  val ink = carInk()
  Spacer(Modifier.height(12.dp))
  LinearProgressIndicator(
    progress = { if (duration > 0) (position / duration).toFloat().coerceIn(0f, 1f) else 0f },
    modifier = Modifier.fillMaxWidth().height(6.dp), color = ink, trackColor = ink.copy(.18f),
  )
  Row(Modifier.fillMaxWidth().padding(top = 6.dp), horizontalArrangement = Arrangement.SpaceBetween) {
    CarText(formatPlayTime(position), 15, muted = true)
    CarText(formatPlayTime(duration), 15, muted = true)
  }
}

@Composable
private fun CarLyrics(state: PlaybackUiState, wide: Boolean, preview: Boolean) {
  val index by AppGraph.playbackManager.activeLyricIndex.collectAsStateWithLifecycle()
  val lines = state.lyrics
  if (lines.isEmpty()) {
    CarText(stringResource(R.string.car_shell_no_lyrics), 22, muted = true)
    return
  }
  val current = index.coerceIn(lines.indices)
  Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(if (wide) 24.dp else 12.dp)) {
    val range = if (preview) -2..2 else 0..1
    for (offset in range) {
      val active = offset == 0
      val font = if (active) (if (wide) 32 else 23) else (if (wide) 23 else 17)
      CarText(lines.getOrNull(current + offset)?.text.orEmpty(), font, bold = active, muted = !active)
    }
  }
}

@Composable
private fun CarQueue(state: PlaybackUiState, favorites: Set<String>, preview: Boolean) {
  val player = AppGraph.playbackManager
  val later = state.playLaterQueue
  val tracks = state.queue
  if (tracks.isEmpty() && later.isEmpty()) {
    CarText(stringResource(R.string.car_shell_no_queue), 20, muted = true)
    return
  }
  val from = if (preview) 0 else state.currentIndex.coerceAtLeast(0)
  val list = rememberLazyListState(initialFirstVisibleItemIndex = if (later.isEmpty()) (state.currentIndex - from).coerceAtLeast(0) else 0)
  LazyColumn(Modifier.fillMaxSize(), state = list) {
    if (later.isNotEmpty()) {
      item { CarText(stringResource(R.string.car_shell_up_next), 17, muted = true) }
      itemsIndexed(if (preview) later else later.take(3)) { i, song ->
        CarTrackRow(song, false, song.id in favorites) { player.playFromPlayLaterIndex(i) }
      }
      item { CarText(stringResource(R.string.car_shell_queue), 17, muted = true) }
    }
    itemsIndexed(if (preview) tracks else tracks.drop(from).take(6)) { i, song ->
      CarTrackRow(song, !state.isPlayingPlayLater && i + from == state.currentIndex, song.id in favorites) {
        player.playFromQueueIndex(i + from)
      }
    }
  }
}
