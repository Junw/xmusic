package com.startips.xmusic.ui.car

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PageSize
import androidx.compose.foundation.pager.VerticalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.FullscreenExit
import androidx.compose.material.icons.rounded.ViewCarousel
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.startips.xmusic.R
import com.startips.xmusic.core.AppGraph
import com.startips.xmusic.data.car.peekQueueTrack
import com.startips.xmusic.data.musicsdk.common.formatPlayTime
import com.startips.xmusic.data.storage.AppSettings
import com.startips.xmusic.playback.PlaybackProgressState
import com.startips.xmusic.playback.PlaybackUiState
import com.startips.xmusic.ui.components.list.sourceDisplayNameRes
import com.startips.xmusic.ui.dialog.QualitySwitchSheet
import com.startips.xmusic.ui.dialog.resolveDetailedFormatSummary
import com.startips.xmusic.ui.dialog.resolveSimpleQualityBadge
import kotlinx.coroutines.launch
import kotlin.math.abs

private const val VERTICAL_PAGER_ORIGIN = Int.MAX_VALUE / 2

@Composable
internal fun CarNowPlaying(
  state: PlaybackUiState,
  favorites: Set<String>,
  settings: AppSettings,
  modifier: Modifier,
  fraction: Float,
  wide: Boolean,
  compact: Boolean,
  focus: Boolean,
  queue: Boolean,
  onQueue: (Boolean) -> Unit,
  onFocus: () -> Unit,
  onLibrary: () -> Unit,
  onDiscover: () -> Unit,
) {
  val track = state.currentTrack
  var quality by remember(track?.id) { mutableStateOf(false) }
  val ink = carInk()
  if (track != null && quality) {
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
        CarQueue(state, favorites)
      }
    }
    return
  }
  if (focus && !compact) {
    CarCoverFlowStage(
      state = state,
      settings = settings,
      wide = wide,
      modifier = modifier,
      onOpenQuality = { quality = true },
      onExitCoverFlow = onFocus,
      onLibrary = onLibrary,
      onDiscover = onDiscover,
    )
    return
  }
  Row(modifier) {
    BoxWithConstraints(Modifier.fillMaxWidth(if (compact) 1f else fraction).fillMaxHeight().padding(horizontal = 14.dp)) {
      val side = minOf(maxWidth * .79f, maxHeight - if (wide) 168.dp else 132.dp).coerceIn(60.dp, 350.dp)
      Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
          CarSwipeableArtwork(
            state = state,
            side = side,
            enabled = track != null,
            onNext = { AppGraph.playbackManager.playNext() },
            onPrev = { AppGraph.playbackManager.playPrevious() },
          )
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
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
            CarPill("$name · $badge", false, enabled = !track.isLocal) { quality = true }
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
      Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.End),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Row(Modifier.clip(CircleShape).background(ink.copy(.08f)).padding(4.dp)) {
          CarPill(stringResource(R.string.car_shell_lyrics), !queue) { onQueue(false) }
          CarPill(stringResource(R.string.car_shell_queue), queue) { onQueue(true) }
        }
        Row(
          Modifier
            .clip(CircleShape)
            .background(ink.copy(.10f))
            .border(BorderStroke(1.dp, ink.copy(.14f)), CircleShape)
            .clickable(onClick = onFocus)
            .heightIn(min = 52.dp)
            .padding(horizontal = 18.dp),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          Icon(Icons.Rounded.ViewCarousel, null, Modifier.size(24.dp), tint = ink)
          CarText(stringResource(R.string.car_shell_coverflow), 16, bold = true)
        }
      }
      Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
        when {
          queue -> CarQueue(state, favorites)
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
          else -> CarLyrics(state, wide, showTranslation = settings.showLyricTranslation)
        }
      }
    }
  }
}

// Li Auto i6 inspired horizontal CoverFlow album carousel:
// Center cover magnified + flanking albums smoothly peeking with 3D perspective & inertia swipe.
@Composable
private fun CarCoverFlowStage(
  state: PlaybackUiState,
  settings: AppSettings,
  wide: Boolean,
  modifier: Modifier,
  onOpenQuality: () -> Unit,
  onExitCoverFlow: () -> Unit,
  onLibrary: () -> Unit,
  onDiscover: () -> Unit,
) {
  val track = state.currentTrack
  val ink = carInk()
  val scope = rememberCoroutineScope()
  val queue = state.queue
  val hasQueue = queue.isNotEmpty()
  val activeIndex = if (hasQueue) state.currentIndex.coerceIn(queue.indices) else 0

  Column(modifier.padding(horizontal = 10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
    // Top bar: track info + quality badge on left, exit CoverFlow button on right
    Row(
      Modifier.fillMaxWidth().height(58.dp),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
      Column(Modifier.weight(1f)) {
        CarText(track?.name ?: stringResource(R.string.car_shell_idle), if (wide) 28 else 22, bold = true)
        val sub = when {
          state.errorMessage != null -> state.errorMessage
          state.isLoadingUrl || state.isBuffering -> stringResource(R.string.car_shell_loading)
          track != null -> track.singer
          else -> stringResource(R.string.car_shell_start)
        }
        CarText(sub, if (wide) 18 else 15, muted = true)
      }
      if (track != null) {
        val source = if (track.isLocal) "local" else state.resolvedSource ?: track.source
        val name = stringResource(sourceDisplayNameRes(source))
        val badge = resolveSimpleQualityBadge(state, settings.playQuality)
        CarPill("$name · $badge", false, enabled = !track.isLocal, onClick = onOpenQuality)
      }
      Row(
        Modifier
          .clip(CircleShape)
          .background(ink.copy(.14f))
          .border(BorderStroke(1.dp, ink.copy(.20f)), CircleShape)
          .clickable(onClick = onExitCoverFlow)
          .heightIn(min = 52.dp)
          .padding(horizontal = 18.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        Icon(Icons.Rounded.FullscreenExit, null, Modifier.size(24.dp), tint = ink)
        CarText(stringResource(R.string.car_shell_exit_coverflow), 16, bold = true)
      }
    }

    if (track == null) {
      Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(16.dp)) {
          CarText(stringResource(R.string.car_shell_start), 22, bold = true)
          Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            CarPill(stringResource(R.string.car_shell_discover), true, onClick = onDiscover)
            CarPill(stringResource(R.string.car_shell_library), false, onClick = onLibrary)
          }
        }
      }
      return@Column
    }

    // Center stage: smooth horizontal album CoverFlow carousel
    BoxWithConstraints(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
      val cardSide = minOf(maxHeight * 0.78f, maxWidth * 0.34f).coerceIn(170.dp, 340.dp)
      val sidePadding = ((maxWidth - cardSide) / 2f).coerceAtLeast(16.dp)
      val pageCount = if (hasQueue) queue.size else 1
      val pagerState = rememberPagerState(initialPage = activeIndex, pageCount = { pageCount })
      var lastSyncedIdx by remember { mutableIntStateOf(activeIndex) }

      // External playback change (e.g. track finished or Prev/Next button) -> smoothly scroll carousel
      LaunchedEffect(activeIndex, pageCount) {
        if (activeIndex != lastSyncedIdx && activeIndex in 0 until pageCount) {
          lastSyncedIdx = activeIndex
          if (pagerState.currentPage != activeIndex) {
            pagerState.animateScrollToPage(activeIndex)
          }
        }
      }

      // User horizontal swipe settled -> switch playback to the centered album
      LaunchedEffect(pagerState) {
        snapshotFlow { pagerState.settledPage }.collect { settled ->
          if (hasQueue && settled != lastSyncedIdx && settled in queue.indices) {
            lastSyncedIdx = settled
            AppGraph.playbackManager.playFromQueueIndex(settled)
          }
        }
      }

      HorizontalPager(
        state = pagerState,
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = sidePadding),
        pageSize = PageSize.Fixed(cardSide),
        pageSpacing = if (wide) 22.dp else 14.dp,
        beyondViewportPageCount = 2,
      ) { page ->
        val item = if (hasQueue) queue[page] else track
        val isCentered = page == pagerState.currentPage
        Column(
          modifier = Modifier
            .fillMaxSize()
            .graphicsLayer {
              val pageOffset = (pagerState.currentPage - page) + pagerState.currentPageOffsetFraction
              val absOff = abs(pageOffset).coerceIn(0f, 2f)
              val scale = (1f - 0.22f * absOff.coerceAtMost(1.2f)).coerceAtLeast(0.72f)
              scaleX = scale
              scaleY = scale
              alpha = (1f - 0.42f * absOff.coerceAtMost(1.2f)).coerceAtLeast(0.42f)
              rotationY = (-pageOffset.coerceIn(-1.5f, 1.5f) * 18f)
              cameraDistance = 14f * density
            }
            .clickable {
              if (page != pagerState.currentPage) {
                scope.launch { pagerState.animateScrollToPage(page) }
              }
            },
          horizontalAlignment = Alignment.CenterHorizontally,
          verticalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterVertically),
        ) {
          CarArt(item.img, cardSide, elevated = isCentered)
          Text(
            text = item.name,
            color = ink.copy(alpha = if (isCentered) 1f else 0.72f),
            fontSize = (if (wide) 19 else 16).sp,
            fontWeight = if (isCentered) FontWeight.Bold else FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth(),
          )
        }
      }
    }

    // Synchronized 2-line cockpit lyric ribbon + full-width draggable progress bar
    CarCoverFlowLyricRibbon(state = state, wide = wide, onClick = onExitCoverFlow)
    Box(Modifier.fillMaxWidth().padding(horizontal = if (wide) 48.dp else 16.dp)) {
      Column(Modifier.fillMaxWidth()) {
        CarProgress(track.durationSec)
      }
    }
  }
}

@Composable
private fun CarCoverFlowLyricRibbon(
  state: PlaybackUiState,
  wide: Boolean,
  onClick: () -> Unit,
) {
  val index by AppGraph.playbackManager.activeLyricIndex.collectAsStateWithLifecycle()
  val lines = state.lyrics
  val ink = carInk()
  val activeLine = if (lines.isNotEmpty()) lines[index.coerceIn(lines.indices)].text else ""
  val nextLine = if (lines.isNotEmpty()) lines.getOrNull(index.coerceIn(lines.indices) + 1)?.text.orEmpty() else ""
  if (activeLine.isBlank()) return
  Column(
    modifier = Modifier
      .fillMaxWidth()
      .clip(RoundedCornerShape(14.dp))
      .clickable(onClick = onClick)
      .padding(horizontal = 24.dp, vertical = 4.dp),
    horizontalAlignment = Alignment.CenterHorizontally,
    verticalArrangement = Arrangement.spacedBy(4.dp),
  ) {
    Text(
      text = activeLine,
      color = ink,
      fontSize = (if (wide) 28 else 22).sp,
      lineHeight = (if (wide) 36 else 28).sp,
      fontWeight = FontWeight.Bold,
      textAlign = TextAlign.Center,
      maxLines = 1,
      overflow = TextOverflow.Ellipsis,
    )
    if (nextLine.isNotBlank()) {
      Text(
        text = nextLine,
        color = ink.copy(alpha = 0.54f),
        fontSize = (if (wide) 19 else 16).sp,
        lineHeight = (if (wide) 24 else 21).sp,
        fontWeight = FontWeight.Medium,
        textAlign = TextAlign.Center,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
      )
    }
  }
}

// Infinite smooth vertical album swipe using native Compose VerticalPager:
// Zero top/bottom clamping wall, 1:1 finger tracking, live next/prev album cover peek.
@Composable
private fun CarSwipeableArtwork(
  state: PlaybackUiState,
  side: Dp,
  enabled: Boolean,
  onNext: () -> Unit,
  onPrev: () -> Unit,
) {
  val pagerState = rememberPagerState(initialPage = VERTICAL_PAGER_ORIGIN, pageCount = { Int.MAX_VALUE })
  var syncedPage by remember { mutableIntStateOf(VERTICAL_PAGER_ORIGIN) }
  val latestNext by rememberUpdatedState(onNext)
  val latestPrev by rememberUpdatedState(onPrev)

  LaunchedEffect(pagerState, enabled) {
    if (!enabled) return@LaunchedEffect
    snapshotFlow { pagerState.settledPage }.collect { settled ->
      val delta = settled - syncedPage
      if (delta != 0) {
        syncedPage = settled
        if (delta > 0) latestNext() else latestPrev()
      }
    }
  }

  VerticalPager(
    state = pagerState,
    modifier = Modifier.size(side),
    userScrollEnabled = enabled,
    beyondViewportPageCount = 1,
  ) { page ->
    val relative = page - syncedPage
    val previewTrack = peekQueueTrack(state, relative)
    Box(
      modifier = Modifier
        .fillMaxSize()
        .graphicsLayer {
          val pageOffset = (pagerState.currentPage - page) + pagerState.currentPageOffsetFraction
          val absOff = abs(pageOffset).coerceIn(0f, 1f)
          if (absOff > 0.001f) {
            val s = 1f - 0.10f * absOff
            scaleX = s
            scaleY = s
            alpha = 1f - 0.32f * absOff
          }
        },
      contentAlignment = Alignment.Center,
    ) {
      CarArt(previewTrack?.img, side, elevated = relative == 0)
    }
  }
}

// Zero-recomposition continuous draggable progress bar: reads playback progress only inside
// the Canvas draw phase and updates time text only once per integer second.
@Composable
private fun CarProgress(fallbackDuration: Double) {
  val progressState = AppGraph.playbackManager.progress.collectAsStateWithLifecycle()
  var dragging by remember { mutableStateOf(false) }
  var dragFraction by remember { mutableFloatStateOf(0f) }
  var trackWidthPx by remember { mutableFloatStateOf(1f) }
  val barHeight by animateDpAsState(if (dragging) 10.dp else 6.dp, label = "car_seek_height")
  val thumbRadius by animateDpAsState(if (dragging) 10.dp else 7.dp, label = "car_seek_thumb")
  val ink = carInk()

  Spacer(Modifier.height(6.dp))
  Box(
    modifier = Modifier
      .fillMaxWidth()
      .height(40.dp)
      .onSizeChanged { trackWidthPx = it.width.coerceAtLeast(1).toFloat() }
      .pointerInput(fallbackDuration) {
        detectTapGestures { offset ->
          val dur = progressState.value.durationSec.takeIf { it > 0 } ?: fallbackDuration
          if (dur <= 0) return@detectTapGestures
          val frac = (offset.x / trackWidthPx).coerceIn(0f, 1f)
          AppGraph.playbackManager.seekTo(frac * dur)
        }
      }
      .pointerInput(fallbackDuration) {
        detectHorizontalDragGestures(
          onDragStart = { offset ->
            dragging = true
            dragFraction = (offset.x / trackWidthPx).coerceIn(0f, 1f)
          },
          onDragCancel = { dragging = false },
          onDragEnd = {
            val dur = progressState.value.durationSec.takeIf { it > 0 } ?: fallbackDuration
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
      val prog = progressState.value
      val duration = prog.durationSec.takeIf { it > 0 } ?: fallbackDuration
      val liveFraction = if (duration > 0) (prog.positionSec / duration).toFloat().coerceIn(0f, 1f) else 0f
      val shownFraction = if (dragging) dragFraction else liveFraction

      val h = barHeight.toPx()
      val r = thumbRadius.toPx()
      val pad = r
      val usableW = (size.width - pad * 2f).coerceAtLeast(1f)
      val cy = size.height * 0.5f
      val top = cy - h * 0.5f
      val corner = CornerRadius(h * 0.5f, h * 0.5f)

      drawRoundRect(
        color = ink.copy(alpha = 0.18f),
        topLeft = Offset(pad, top),
        size = Size(usableW, h),
        cornerRadius = corner,
      )
      val fillW = (usableW * shownFraction).coerceIn(0f, usableW)
      if (fillW > 0f) {
        drawRoundRect(
          color = ink,
          topLeft = Offset(pad, top),
          size = Size(fillW.coerceAtLeast(h.coerceAtMost(usableW)), h),
          cornerRadius = corner,
        )
      }
      drawCircle(
        color = ink,
        radius = r,
        center = Offset(pad + fillW, cy),
      )
    }
  }
  CarProgressTimestamps(progressState, fallbackDuration, dragging, dragFraction)
}

@Composable
private fun CarProgressTimestamps(
  progressState: State<PlaybackProgressState>,
  fallbackDuration: Double,
  dragging: Boolean,
  dragFraction: Float,
) {
  val times by remember(progressState, fallbackDuration, dragging, dragFraction) {
    derivedStateOf {
      val prog = progressState.value
      val dur = prog.durationSec.takeIf { it > 0 } ?: fallbackDuration
      val sec = if (dragging && dur > 0) (dragFraction * dur) else prog.positionSec
      formatPlayTime(sec.toInt().toDouble()) to formatPlayTime(dur.toInt().toDouble())
    }
  }
  Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
    CarText(times.first, 15, muted = !dragging)
    CarText(times.second, 15, muted = true)
  }
}

// High-FPS 8295 cockpit lyrics: zero Offscreen FBO allocations, zero per-row animation
// objects, natural distance-based opacity feathering, tap-to-seek, optional translation.
@Composable
private fun CarLyrics(state: PlaybackUiState, wide: Boolean, showTranslation: Boolean) {
  val index by AppGraph.playbackManager.activeLyricIndex.collectAsStateWithLifecycle()
  val lines = state.lyrics
  if (lines.isEmpty()) {
    CarText(stringResource(R.string.car_shell_no_lyrics), 22, muted = true)
    return
  }
  val current = index.coerceIn(lines.indices)
  val listState = rememberLazyListState(initialFirstVisibleItemIndex = current)
  val ink = carInk()

  BoxWithConstraints(Modifier.fillMaxSize()) {
    val edgePad = (maxHeight * 0.36f).coerceIn(48.dp, 220.dp)
    val density = LocalDensity.current
    val centerOffsetPx = with(density) { -(maxHeight * 0.32f).roundToPx() }

    LaunchedEffect(state.currentTrack?.id) {
      listState.scrollToItem(current, centerOffsetPx)
    }
    LaunchedEffect(current) {
      if (!listState.isScrollInProgress) {
        listState.animateScrollToItem(current, centerOffsetPx)
      }
    }

    LazyColumn(
      state = listState,
      modifier = Modifier.fillMaxSize(),
      contentPadding = PaddingValues(vertical = edgePad),
      horizontalAlignment = Alignment.CenterHorizontally,
      verticalArrangement = Arrangement.spacedBy(if (wide) 22.dp else 14.dp),
    ) {
      itemsIndexed(lines, key = { idx, line -> "${line.time}_$idx" }) { idx, line ->
        val dist = abs(idx - current)
        val active = dist == 0
        val lineAlpha = when (dist) {
          0 -> 1f
          1 -> 0.58f
          2 -> 0.36f
          else -> 0.18f
        }
        val translation = if (showTranslation) {
          line.extendedLyrics.firstOrNull()?.takeIf { it.isNotBlank() }
        } else {
          null
        }
        Column(
          modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .clickable { AppGraph.playbackManager.seekTo(line.time / 1000.0) }
            .padding(horizontal = 12.dp, vertical = 6.dp),
          horizontalAlignment = Alignment.CenterHorizontally,
          verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
          Text(
            text = line.text,
            color = ink.copy(alpha = lineAlpha),
            fontSize = (if (active) (if (wide) 38 else 30) else (if (wide) 28 else 22)).sp,
            lineHeight = (if (active) (if (wide) 48 else 38) else (if (wide) 36 else 30)).sp,
            fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
            textAlign = TextAlign.Center,
            maxLines = 3,
            overflow = TextOverflow.Ellipsis,
          )
          if (translation != null) {
            Text(
              text = translation,
              color = ink.copy(alpha = lineAlpha * 0.82f),
              fontSize = (if (wide) 22 else 17).sp,
              lineHeight = (if (wide) 28 else 22).sp,
              fontWeight = FontWeight.Normal,
              textAlign = TextAlign.Center,
              maxLines = 2,
              overflow = TextOverflow.Ellipsis,
            )
          }
        }
      }
    }
  }
}

@Composable
private fun CarQueue(state: PlaybackUiState, favorites: Set<String>) {
  val player = AppGraph.playbackManager
  val later = state.playLaterQueue
  val tracks = state.queue
  if (tracks.isEmpty() && later.isEmpty()) {
    CarText(stringResource(R.string.car_shell_no_queue), 20, muted = true)
    return
  }
  val initialIndex = if (later.isEmpty()) state.currentIndex.coerceAtLeast(0) else 0
  val list = rememberLazyListState(initialFirstVisibleItemIndex = initialIndex)
  LazyColumn(Modifier.fillMaxSize(), state = list) {
    if (later.isNotEmpty()) {
      item(key = "header_later") {
        CarText("${stringResource(R.string.car_shell_up_next)} (${later.size})", 17, muted = true, modifier = Modifier.padding(vertical = 4.dp))
      }
      itemsIndexed(later, key = { i, song -> "later_${i}_${song.id}" }) { i, song ->
        CarTrackRow(song, false, song.id in favorites) { player.playFromPlayLaterIndex(i) }
      }
      item(key = "header_queue") {
        CarText("${stringResource(R.string.car_shell_queue)} (${tracks.size})", 17, muted = true, modifier = Modifier.padding(top = 10.dp, bottom = 4.dp))
      }
    }
    itemsIndexed(tracks, key = { i, song -> "q_${i}_${song.id}" }) { i, song ->
      CarTrackRow(song, !state.isPlayingPlayLater && i == state.currentIndex, song.id in favorites) {
        player.playFromQueueIndex(i)
      }
    }
  }
}
