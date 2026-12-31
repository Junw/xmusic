package com.startips.xmusic.ui.car

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.exponentialDecay
import androidx.compose.animation.core.spring
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.snapping.SnapLayoutInfoProvider
import androidx.compose.foundation.gestures.snapping.SnapPosition
import androidx.compose.foundation.gestures.snapping.snapFlingBehavior
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.VerticalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.FullscreenExit
import androidx.compose.material.icons.rounded.GraphicEq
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import coil3.request.allowHardware
import coil3.request.allowRgb565
import coil3.request.crossfade
import com.startips.xmusic.R
import com.startips.xmusic.core.AppGraph
import com.startips.xmusic.data.car.peekQueueTrack
import com.startips.xmusic.data.car.resolveHdAlbumArtUrl
import com.startips.xmusic.data.musicsdk.common.formatPlayTime
import com.startips.xmusic.data.storage.AppSettings
import com.startips.xmusic.playback.PlayMode
import com.startips.xmusic.playback.PlaybackProgressState
import com.startips.xmusic.playback.PlaybackUiState
import kotlinx.coroutines.flow.drop
import com.startips.xmusic.ui.components.list.sourceDisplayNameRes
import com.startips.xmusic.ui.dialog.resolveSimpleQualityBadge
import kotlin.math.abs
import kotlin.math.sign

private const val VERTICAL_PAGER_ORIGIN = Int.MAX_VALUE / 2
private const val COVERFLOW_DECODE_PX = 512
private val COVERFLOW_CARD_SHAPE = RoundedCornerShape(12)
private val COVERFLOW_FALLBACK_BRUSH = Brush.linearGradient(
  listOf(Color(0xFF3E788A), Color(0xFF2B4566), Color(0xFF3C3054)),
)

@Composable
internal fun CarNowPlaying(
  state: PlaybackUiState,
  favorites: Set<String>,
  settings: AppSettings,
  modifier: Modifier,
  bodyWidth: Dp,
  bodyHeight: Dp,
  fraction: Float,
  wide: Boolean,
  compact: Boolean,
  isActive: Boolean,
  queue: Boolean,
  onQueue: (Boolean) -> Unit,
  onOpenCoverFlow: () -> Unit,
  onOpenQuality: () -> Unit,
  onLibrary: () -> Unit,
  onDiscover: () -> Unit,
) {
  val track = state.currentTrack
  val ink = carInk()
  if (compact && queue) {
    Column(modifier) {
      BrowseHeader(stringResource(R.string.car_shell_queue), back = { onQueue(false) })
      Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
        CarQueue(state, favorites)
      }
    }
    return
  }

  val leftColWidth = if (compact) bodyWidth else (bodyWidth * fraction)
  val side = if (compact) {
    minOf((leftColWidth - 20.dp) * .84f, bodyHeight - 132.dp).coerceIn(80.dp, 320.dp)
  } else {
    minOf(
      (leftColWidth - 20.dp) * 0.66f,
      bodyHeight - if (wide) 244.dp else 208.dp,
    ).coerceIn(140.dp, 356.dp)
  }
  val controlWidth = if (compact) (leftColWidth - 16.dp).coerceAtLeast(220.dp) else {
    (side * 1.18f).coerceAtMost((leftColWidth - 24.dp).coerceAtLeast(240.dp))
  }
  val rightColHeight = (bodyHeight - 56.dp).coerceAtLeast(180.dp)

  Row(modifier) {
    Column(
      Modifier
        .fillMaxWidth(if (compact) 1f else fraction)
        .fillMaxHeight()
        .padding(horizontal = 8.dp),
      horizontalAlignment = Alignment.CenterHorizontally,
      verticalArrangement = Arrangement.spacedBy(if (wide) 14.dp else 10.dp, Alignment.CenterVertically),
    ) {
      CarSwipeableArtwork(
        state = state,
        side = side,
        enabled = track != null,
        onNext = { AppGraph.playbackManager.playNext() },
        onPrev = { AppGraph.playbackManager.playPrevious() },
      )
      Row(
        Modifier.width(controlWidth),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
      ) {
        Column(Modifier.weight(1f)) {
          CarText(track?.name ?: stringResource(R.string.car_shell_idle), if (wide) 24 else 20, bold = true)
          val subtitle = when {
            state.errorMessage != null -> state.errorMessage
            state.isLoadingUrl || state.isBuffering -> stringResource(R.string.car_shell_loading)
            track != null -> track.singer
            else -> stringResource(R.string.car_shell_start)
          }
          CarText(subtitle, if (wide) 16 else 14, muted = true)
        }
        if (track != null) {
          val source = if (track.isLocal) "local" else state.resolvedSource ?: track.source
          val name = stringResource(sourceDisplayNameRes(source))
          val badge = resolveSimpleQualityBadge(state, settings.playQuality)
          CarPill("$name · $badge", false, enabled = !track.isLocal, onClick = onOpenQuality)
        }
      }
      if (!compact) {
        Column(Modifier.width(controlWidth)) {
          CarProgress(track?.durationSec ?: 0.0, enabled = track != null)
        }
      } else if (track != null) {
        Column(Modifier.width(controlWidth)) {
          CarProgress(track.durationSec, enabled = true)
        }
      } else {
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
          CarPill(stringResource(R.string.car_shell_discover), true, onClick = onDiscover)
          CarPill(stringResource(R.string.car_shell_library), false, onClick = onLibrary)
        }
      }
      if (!compact) {
        CarTransport(
          state = state,
          favorite = state.currentTrack?.id in favorites,
          wide = wide,
          compact = false,
          inMiniBar = false,
          modifier = Modifier.width(controlWidth),
          onStart = onLibrary,
        )
      }
    }
    if (compact) return@Row
    Column(Modifier.weight(1f).fillMaxHeight().padding(start = 24.dp)) {
      Row(
        Modifier.fillMaxWidth().height(52.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.End),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Row(Modifier.clip(CircleShape).background(ink.copy(.08f)).padding(4.dp)) {
          CarPill(stringResource(R.string.car_shell_lyrics), !queue) { onQueue(false) }
          CarPill(stringResource(R.string.car_shell_queue), queue) { onQueue(true) }
        }
        Row(
          Modifier
            .widthIn(min = 132.dp)
            .height(52.dp)
            .clip(CircleShape)
            .background(ink.copy(.10f))
            .border(BorderStroke(1.dp, ink.copy(.14f)), CircleShape)
            .clickable(onClick = onOpenCoverFlow)
            .padding(horizontal = 18.dp),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
        ) {
          Icon(Icons.Rounded.ViewCarousel, null, Modifier.size(22.dp), tint = ink)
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
          else -> CarLyrics(
            state = state,
            wide = wide,
            viewportHeight = rightColHeight,
            isActive = isActive,
            showTranslation = settings.showLyricTranslation,
          )
        }
      }
    }
  }
}

private fun computeCoverFlowNorm(
  listState: LazyListState,
  index: Int,
  fallbackCenter: Int,
  stepPx: Float,
): Float {
  val info = listState.layoutInfo
  val visible = info.visibleItemsInfo
  val vpCenter = (info.viewportStartOffset + info.viewportEndOffset) * 0.5f
  for (i in visible.indices) {
    val v = visible[i]
    if (v.index == index) {
      return ((v.offset + v.size * 0.5f) - vpCenter) / stepPx
    }
  }
  return (index - fallbackCenter).toFloat()
}

// Li Auto i6 full-screen 3D CoverFlow album stage — Pure RenderNode-Matrix Pipeline:
// - ZERO drawWithContent scroll reads (AsyncImage DisplayLists are recorded ONCE, never re-recorded!)
// - ZERO saveLayerAlpha offscreen FBOs (opaque physical sleeves + 1-rect hardware alpha dimmer)
// - ZERO mid-fling layout/text-shaping thrashing (fixed widths & font metrics, pure GPU scale/alpha)
// - ZERO background 27-image enqueue upload storm
// - Tap exits CoverFlow on Frame 1, firing ExoPlayer switch on Frame 2 via CarShell scope
@Composable
internal fun CarCoverFlowStage(
  state: PlaybackUiState,
  settings: AppSettings,
  wide: Boolean,
  stageWidth: Dp,
  stageHeight: Dp,
  modifier: Modifier,
  onOpenQuality: () -> Unit,
  onSelectAlbum: (index: Int, shouldSwitch: Boolean) -> Unit,
  onExitCoverFlow: () -> Unit,
  onLibrary: () -> Unit,
  onDiscover: () -> Unit,
) {
  val track = state.currentTrack
  val ink = carInk()
  val accent = LocalCarAccent.current
  val items = remember(state.queue, track) {
    if (state.queue.isNotEmpty()) state.queue else listOfNotNull(track)
  }
  val activeIndex = remember(items, track?.id, state.currentIndex) {
    val byId = track?.id?.let { id -> items.indexOfFirst { it.id == id } } ?: -1
    when {
      byId in items.indices -> byId
      state.currentIndex in items.indices -> state.currentIndex
      else -> 0
    }
  }

  Column(modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
    Row(
      Modifier.fillMaxWidth().height(52.dp),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
      Column(Modifier.weight(1f).padding(start = 10.dp)) {
        CarText(track?.name ?: stringResource(R.string.car_shell_idle), if (wide) 22 else 19, bold = true)
        val sub = when {
          state.errorMessage != null -> state.errorMessage
          state.isLoadingUrl || state.isBuffering -> stringResource(R.string.car_shell_loading)
          track != null -> track.singer
          else -> stringResource(R.string.car_shell_start)
        }
        CarText(sub, if (wide) 15 else 13, muted = true)
      }
      if (track != null) {
        val source = if (track.isLocal) "local" else state.resolvedSource ?: track.source
        val name = stringResource(sourceDisplayNameRes(source))
        val badge = resolveSimpleQualityBadge(state, settings.playQuality)
        CarPill("$name · $badge", false, enabled = !track.isLocal, onClick = onOpenQuality)
      }
      Row(
        Modifier
          .widthIn(min = 132.dp)
          .height(52.dp)
          .clip(CircleShape)
          .background(ink.copy(.10f))
          .border(BorderStroke(1.dp, ink.copy(.14f)), CircleShape)
          .clickable(onClick = onExitCoverFlow)
          .padding(horizontal = 18.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
      ) {
        Icon(Icons.Rounded.FullscreenExit, null, Modifier.size(22.dp), tint = ink)
        CarText(stringResource(R.string.car_shell_exit_coverflow), 16, bold = true)
      }
    }

    if (items.isEmpty()) {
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

    val galleryWidth = (stageWidth - 20.dp).coerceAtLeast(360.dp)
    val galleryHeight = (stageHeight - 58.dp).coerceAtLeast(220.dp)
    val cardSide = minOf(galleryHeight * 0.74f, galleryWidth * 0.36f).coerceIn(260.dp, 500.dp)
    val overlap = cardSide * 0.54f
    val stepDp = cardSide - overlap
    val sidePadding = ((galleryWidth - cardSide) * 0.5f).coerceAtLeast(16.dp)
    val labelWidth = (cardSide * 0.80f).coerceAtLeast(150.dp)
    val densityLocal = LocalDensity.current
    val cardPx = with(densityLocal) { cardSide.toPx().coerceAtLeast(1f) }
    val stepPx = with(densityLocal) { stepDp.toPx().coerceAtLeast(1f) }

    val listState = rememberLazyListState(initialFirstVisibleItemIndex = activeIndex)
    LaunchedEffect(items.size, activeIndex) {
      if (activeIndex in items.indices && !listState.isScrollInProgress) {
        listState.scrollToItem(activeIndex, 0)
      }
    }
    val snapLayoutInfoProvider = remember(listState) {
      SnapLayoutInfoProvider(listState, SnapPosition.Center)
    }
    val lowFrictionFling = remember(snapLayoutInfoProvider) {
      snapFlingBehavior(
        snapLayoutInfoProvider = snapLayoutInfoProvider,
        decayAnimationSpec = exponentialDecay(frictionMultiplier = 0.62f),
        snapAnimationSpec = spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = 260f),
      )
    }

    val centerIndex by remember(listState) {
      derivedStateOf {
        val info = listState.layoutInfo
        val visible = info.visibleItemsInfo
        if (visible.isEmpty()) return@derivedStateOf activeIndex
        val vpCenter = (info.viewportStartOffset + info.viewportEndOffset) * 0.5f
        var bestIdx = visible.first().index
        var bestDist = Float.MAX_VALUE
        for (i in visible.indices) {
          val v = visible[i]
          val d = abs((v.offset + v.size * 0.5f) - vpCenter)
          if (d < bestDist) {
            bestDist = d
            bestIdx = v.index
          }
        }
        bestIdx
      }
    }

    LazyRow(
      state = listState,
      flingBehavior = lowFrictionFling,
      contentPadding = PaddingValues(horizontal = sidePadding),
      horizontalArrangement = Arrangement.spacedBy(-overlap),
      verticalAlignment = Alignment.CenterVertically,
      modifier = Modifier.weight(1f).fillMaxWidth(),
    ) {
      itemsIndexed(
        items = items,
        key = { idx, song -> "${song.source}|${song.id}|$idx" },
      ) { index, song ->
        val isCurrentPlaying = song.id == track?.id
        val z = when {
          index == centerIndex -> 20_000f
          index < centerIndex -> index.toFloat()
          else -> (10_000 - index).toFloat()
        }

        Box(
          modifier = Modifier
            .width(cardSide)
            .fillMaxHeight()
            .zIndex(z),
          contentAlignment = Alignment.Center,
        ) {
          Column(
            modifier = Modifier
              .fillMaxWidth()
              .graphicsLayer {
                val norm = computeCoverFlowNorm(listState, index, centerIndex, stepPx)
                val absNorm = abs(norm)
                translationX = sign(norm) * (cardPx * 0.27f) * absNorm.coerceIn(0f, 1f)
              }
              .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
              ) {
                val shouldSwitch = state.queue.isNotEmpty() &&
                  (index != state.currentIndex || state.isPlayingPlayLater)
                onSelectAlbum(index, shouldSwitch)
              },
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
          ) {
            // Opaque 3D CoverFlow sleeve: AsyncImage DisplayList recorded ONCE, never re-drawn!
            Box(
              modifier = Modifier
                .size(cardSide)
                .graphicsLayer {
                  val norm = computeCoverFlowNorm(listState, index, centerIndex, stepPx)
                  val absNorm = abs(norm)
                  val s = when {
                    absNorm <= 1f -> 1f - 0.20f * absNorm
                    else -> (0.80f - 0.025f * (absNorm - 1f)).coerceAtLeast(0.68f)
                  }
                  scaleX = s
                  scaleY = s
                  val angleFrac = (absNorm / 0.92f).coerceIn(0f, 1f)
                  rotationY = -sign(norm) * angleFrac * 40f
                  cameraDistance = 12f * density
                }
                .clip(COVERFLOW_CARD_SHAPE),
            ) {
              CoverFlowAlbumThumb(url = song.img)
              // Single-rect hardware alpha dimmer (0 offscreen FBOs, 0 AsyncImage invalidation!)
              Spacer(
                Modifier
                  .matchParentSize()
                  .graphicsLayer {
                    val norm = computeCoverFlowNorm(listState, index, centerIndex, stepPx)
                    alpha = (abs(norm) * 0.14f).coerceIn(0f, 0.42f)
                  }
                  .background(Color.Black),
              )
            }

            // Static-layout horizontal title/artist: scaled & alpha-modulated purely in GPU without FBOs
            Column(
              modifier = Modifier
                .width(labelWidth)
                .graphicsLayer {
                  compositingStrategy = CompositingStrategy.ModulateAlpha
                  val norm = computeCoverFlowNorm(listState, index, centerIndex, stepPx)
                  val absNorm = abs(norm)
                  val labelScale = (1f - 0.20f * absNorm.coerceIn(0f, 1f))
                  scaleX = labelScale
                  scaleY = labelScale
                  alpha = (1f - 0.14f * absNorm.coerceAtMost(4f)).coerceAtLeast(0.45f)
                },
              horizontalAlignment = Alignment.CenterHorizontally,
              verticalArrangement = Arrangement.spacedBy(3.dp),
            ) {
              Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
              ) {
                if (isCurrentPlaying) {
                  Icon(Icons.Rounded.GraphicEq, null, Modifier.size(18.dp), tint = accent)
                }
                Text(
                  text = song.name,
                  color = ink,
                  fontSize = (if (wide) 20 else 17).sp,
                  fontWeight = FontWeight.Bold,
                  maxLines = 1,
                  overflow = TextOverflow.Ellipsis,
                  textAlign = TextAlign.Center,
                )
              }
              if (song.singer.isNotBlank()) {
                Text(
                  text = song.singer,
                  color = ink.copy(alpha = 0.68f),
                  fontSize = (if (wide) 15 else 13).sp,
                  maxLines = 1,
                  overflow = TextOverflow.Ellipsis,
                  textAlign = TextAlign.Center,
                )
              }
            }
          }
        }
      }
    }
  }
}

@Composable
private fun CoverFlowAlbumThumb(url: String?) {
  val context = LocalContext.current
  val hdUrl = remember(url) { resolveHdAlbumArtUrl(url, 800) }
  var fallbackToRaw by remember(url) { mutableStateOf(false) }
  val activeUrl = if (fallbackToRaw || hdUrl.isNullOrBlank()) url else hdUrl
  val hasUrl = !activeUrl.isNullOrBlank()
  val request = remember(activeUrl) {
    if (!hasUrl) null
    else {
      ImageRequest.Builder(context)
        .data(activeUrl)
        .size(COVERFLOW_DECODE_PX)
        .allowRgb565(true)
        .allowHardware(true)
        .crossfade(false)
        .build()
    }
  }
  if (!hasUrl || request == null) {
    Box(Modifier.fillMaxSize().background(COVERFLOW_FALLBACK_BRUSH), contentAlignment = Alignment.Center) {
      Icon(Icons.Rounded.GraphicEq, null, Modifier.size(72.dp), tint = Color.White.copy(.72f))
    }
  } else {
    AsyncImage(
      model = request,
      contentDescription = null,
      onError = {
        if (!fallbackToRaw && !url.isNullOrBlank() && activeUrl != url) {
          fallbackToRaw = true
        }
      },
      modifier = Modifier.fillMaxSize().background(Color(0xFF1A2230)),
      contentScale = ContentScale.Crop,
    )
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
  var syncedPage by remember(pagerState) { mutableIntStateOf(pagerState.settledPage) }
  val latestNext by rememberUpdatedState(onNext)
  val latestPrev by rememberUpdatedState(onPrev)

  LaunchedEffect(pagerState, enabled) {
    if (!enabled) return@LaunchedEffect
    syncedPage = pagerState.settledPage
    snapshotFlow { pagerState.settledPage }
      .drop(1)
      .collect { settled ->
        val delta = settled - syncedPage
        if (delta != 0) {
          syncedPage = settled
          if (delta > 0) latestNext() else latestPrev()
        }
      }
  }

  val nextPreview = remember(state.currentTrack?.id, state.currentIndex, state.queue.size, state.playMode, state.playLaterQueue.size) {
    if (state.playMode == PlayMode.RANDOM) {
      AppGraph.playbackManager.peekNextTrackReadOnly()
    } else {
      peekQueueTrack(state, 1)
    }
  }

  VerticalPager(
    state = pagerState,
    modifier = Modifier.size(side),
    userScrollEnabled = enabled,
    beyondViewportPageCount = 1,
  ) { page ->
    val relative = page - syncedPage
    val previewTrack = when (relative) {
      0 -> state.currentTrack
      1 -> nextPreview
      else -> peekQueueTrack(state, relative)
    }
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
private fun CarProgress(fallbackDuration: Double, enabled: Boolean = true) {
  val progressState = AppGraph.playbackManager.progress.collectAsStateWithLifecycle()
  var dragging by remember { mutableStateOf(false) }
  var dragFraction by remember { mutableFloatStateOf(0f) }
  var trackWidthPx by remember { mutableFloatStateOf(1f) }
  val barHeight by animateDpAsState(if (dragging) 10.dp else 6.dp, label = "car_seek_height")
  val thumbRadius by animateDpAsState(if (dragging) 10.dp else 7.dp, label = "car_seek_thumb")
  val ink = carInk()

  Spacer(Modifier.height(2.dp))
  Box(
    modifier = Modifier
      .fillMaxWidth()
      .height(36.dp)
      .onSizeChanged { trackWidthPx = it.width.coerceAtLeast(1).toFloat() }
      .pointerInput(fallbackDuration, enabled) {
        if (!enabled) return@pointerInput
        detectTapGestures { offset ->
          val dur = progressState.value.durationSec.takeIf { it > 0 } ?: fallbackDuration
          if (dur <= 0) return@detectTapGestures
          val frac = (offset.x / trackWidthPx).coerceIn(0f, 1f)
          AppGraph.playbackManager.seekTo(frac * dur)
        }
      }
      .pointerInput(fallbackDuration, enabled) {
        if (!enabled) return@pointerInput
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

// High-FPS 8295 cockpit lyrics: zero BoxWithConstraints subcomposition, zero Offscreen FBO
// allocations, zero per-row animation objects, paused scroll animations while offscreen.
@Composable
private fun CarLyrics(
  state: PlaybackUiState,
  wide: Boolean,
  viewportHeight: Dp,
  isActive: Boolean,
  showTranslation: Boolean,
) {
  val index by AppGraph.playbackManager.activeLyricIndex.collectAsStateWithLifecycle()
  val lines = state.lyrics
  if (lines.isEmpty()) {
    CarText(stringResource(R.string.car_shell_no_lyrics), 22, muted = true)
    return
  }
  val current = index.coerceIn(lines.indices)
  val listState = rememberLazyListState(initialFirstVisibleItemIndex = current)
  val ink = carInk()
  val edgePad = (viewportHeight * 0.36f).coerceIn(48.dp, 220.dp)
  val centerOffsetPx = with(LocalDensity.current) { -(viewportHeight * 0.32f).roundToPx() }

  LaunchedEffect(state.currentTrack?.id, isActive) {
    if (isActive) {
      listState.scrollToItem(current, centerOffsetPx)
    }
  }
  LaunchedEffect(current) {
    if (isActive && !listState.isScrollInProgress) {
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
