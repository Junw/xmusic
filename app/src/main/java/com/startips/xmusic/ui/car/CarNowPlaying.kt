package com.startips.xmusic.ui.car

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Fullscreen
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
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
import kotlinx.coroutines.launch
import kotlin.math.abs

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
      val side = minOf(maxWidth * .79f, maxHeight - if (wide) 168.dp else 132.dp).coerceIn(60.dp, 350.dp)
      Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
          CarSwipeableArtwork(
            trackId = track?.id,
            imgUrl = track?.img,
            side = side,
            enabled = track != null,
            onNext = { AppGraph.playbackManager.playNext() },
            onPrev = { AppGraph.playbackManager.playPrevious() },
          )
        }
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

// Swipe UP on album artwork -> next track; swipe DOWN -> previous track,
// with rubber-band drag follow and directional vertical slide + scale animation.
@Composable
private fun CarSwipeableArtwork(
  trackId: String?,
  imgUrl: String?,
  side: Dp,
  enabled: Boolean,
  onNext: () -> Unit,
  onPrev: () -> Unit,
) {
  val scope = rememberCoroutineScope()
  val density = LocalDensity.current
  val thresholdPx = with(density) { 52.dp.toPx() }
  val maxDragPx = with(density) { (side * 0.42f).toPx().coerceAtLeast(80f) }
  val dragOffset = remember { Animatable(0f) }
  // +1 = next (slide up), -1 = previous (slide down)
  var slideDir by remember { mutableIntStateOf(1) }
  val latestNext by rememberUpdatedState(onNext)
  val latestPrev by rememberUpdatedState(onPrev)

  Box(
    modifier = Modifier
      .size(side)
      .pointerInput(enabled, thresholdPx, maxDragPx) {
        if (!enabled) return@pointerInput
        detectVerticalDragGestures(
          onDragCancel = {
            scope.launch {
              dragOffset.animateTo(0f, spring(dampingRatio = 0.72f, stiffness = 420f))
            }
          },
          onDragEnd = {
            val offset = dragOffset.value
            when {
              offset <= -thresholdPx -> {
                slideDir = 1
                scope.launch { dragOffset.snapTo(0f) }
                latestNext()
              }
              offset >= thresholdPx -> {
                slideDir = -1
                scope.launch { dragOffset.snapTo(0f) }
                latestPrev()
              }
              else -> {
                scope.launch {
                  dragOffset.animateTo(0f, spring(dampingRatio = 0.72f, stiffness = 420f))
                }
              }
            }
          },
        ) { change, dragAmount ->
          change.consume()
          val raw = dragOffset.value + dragAmount * 0.78f
          val clamped = raw.coerceIn(-maxDragPx, maxDragPx)
          scope.launch { dragOffset.snapTo(clamped) }
        }
      },
    contentAlignment = Alignment.Center,
  ) {
    AnimatedContent(
      targetState = trackId to imgUrl,
      transitionSpec = {
        val dir = if (slideDir >= 0) 1 else -1
        (slideInVertically(tween(320, easing = FastOutSlowInEasing)) { fullHeight -> dir * (fullHeight * 0.55f).toInt() } +
          fadeIn(tween(260)) +
          scaleIn(tween(320, easing = FastOutSlowInEasing), initialScale = 0.90f)) togetherWith
          (slideOutVertically(tween(280, easing = FastOutSlowInEasing)) { fullHeight -> -dir * (fullHeight * 0.55f).toInt() } +
            fadeOut(tween(220)) +
            scaleOut(tween(280, easing = FastOutSlowInEasing), targetScale = 0.90f))
      },
      label = "car_artwork_swipe",
    ) { (_, url) ->
      Box(
        modifier = Modifier.graphicsLayer {
          val off = dragOffset.value
          val frac = (abs(off) / maxDragPx).coerceIn(0f, 1f)
          translationY = off
          val s = 1f - 0.07f * frac
          scaleX = s
          scaleY = s
          alpha = 1f - 0.22f * frac
        },
      ) {
        CarArt(url, side)
      }
    }
  }
}

// Seamless continuous draggable progress bar (zero gap between played and unplayed,
// generous 44dp touch zone for car scrubbing, live timestamp preview).
@Composable
private fun CarProgress(fallbackDuration: Double) {
  val progress by AppGraph.playbackManager.progress.collectAsStateWithLifecycle()
  val duration = progress.durationSec.takeIf { it > 0 } ?: fallbackDuration
  var dragging by remember { mutableStateOf(false) }
  var dragFraction by remember { mutableFloatStateOf(0f) }
  var trackWidthPx by remember { mutableFloatStateOf(1f) }

  val liveFraction = if (duration > 0) (progress.positionSec / duration).toFloat().coerceIn(0f, 1f) else 0f
  val shownFraction = if (dragging) dragFraction else liveFraction
  val shownSec = if (dragging && duration > 0) (dragFraction * duration) else progress.positionSec
  val barHeight by animateDpAsState(if (dragging) 10.dp else 6.dp, label = "car_seek_height")
  val thumbRadius by animateDpAsState(if (dragging) 10.dp else 7.dp, label = "car_seek_thumb")
  val ink = carInk()
  val latestDuration by rememberUpdatedState(duration)

  Spacer(Modifier.height(6.dp))
  Box(
    modifier = Modifier
      .fillMaxWidth()
      .height(40.dp)
      .onSizeChanged { trackWidthPx = it.width.coerceAtLeast(1).toFloat() }
      .pointerInput(Unit) {
        detectTapGestures { offset ->
          val dur = latestDuration
          if (dur <= 0) return@detectTapGestures
          val frac = (offset.x / trackWidthPx).coerceIn(0f, 1f)
          AppGraph.playbackManager.seekTo(frac * dur)
        }
      }
      .pointerInput(Unit) {
        detectHorizontalDragGestures(
          onDragStart = { offset ->
            dragging = true
            dragFraction = (offset.x / trackWidthPx).coerceIn(0f, 1f)
          },
          onDragCancel = { dragging = false },
          onDragEnd = {
            val dur = latestDuration
            val target = dragFraction
            dragging = false
            if (dur > 0) AppGraph.playbackManager.seekTo(target * dur)
          },
        ) { change, _ ->
          change.consume()
          dragFraction = (change.position.x / trackWidthPx).coerceIn(0f, 1f)
        }
      },
    contentAlignment = Alignment.Center,
  ) {
    Canvas(Modifier.fillMaxSize()) {
      val h = barHeight.toPx()
      val r = thumbRadius.toPx()
      val pad = r
      val usableW = (size.width - pad * 2f).coerceAtLeast(1f)
      val cy = size.height * 0.5f
      val top = cy - h * 0.5f
      val corner = CornerRadius(h * 0.5f, h * 0.5f)

      // Continuous full-width unplayed track (zero gap, zero stop dot).
      drawRoundRect(
        color = ink.copy(alpha = 0.18f),
        topLeft = Offset(pad, top),
        size = Size(usableW, h),
        cornerRadius = corner,
      )
      // Seamless played track drawn directly over unplayed track.
      val fillW = (usableW * shownFraction).coerceIn(0f, usableW)
      if (fillW > 0f) {
        drawRoundRect(
          color = ink,
          topLeft = Offset(pad, top),
          size = Size(fillW.coerceAtLeast(h.coerceAtMost(usableW)), h),
          cornerRadius = corner,
        )
      }
      // Crisp circular thumb handle.
      drawCircle(
        color = ink,
        radius = r,
        center = Offset(pad + fillW, cy),
      )
    }
  }
  Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
    CarText(formatPlayTime(shownSec), 15, muted = !dragging)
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
