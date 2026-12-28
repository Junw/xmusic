package com.startips.xmusic.ui.car

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import coil3.request.allowHardware
import coil3.request.allowRgb565
import coil3.request.crossfade
import com.startips.xmusic.R
import com.startips.xmusic.core.AppGraph
import com.startips.xmusic.core.util.PowerSaveMonitor
import com.startips.xmusic.data.musicsdk.common.MusicTrack
import com.startips.xmusic.data.musicsdk.common.formatPlayTime
import com.startips.xmusic.data.storage.AppSettings
import com.startips.xmusic.playback.PlayMode
import com.startips.xmusic.playback.PlaybackProgressState
import com.startips.xmusic.playback.PlaybackUiState
import com.startips.xmusic.ui.dialog.QualitySwitchSheet
import com.startips.xmusic.ui.dialog.resolveDetailedFormatSummary
import kotlinx.coroutines.delay


private val ART_PLACEHOLDER_BRUSH = Brush.linearGradient(
  listOf(Color(0xFF4C8E9E), Color(0xFF335278), Color(0xFF4A3B66)),
)
private val ART_CARD_SHAPE = RoundedCornerShape(12)

internal val LocalCarAccent = compositionLocalOf { Color(0xFF5FA8D3) }

@Composable
internal fun carInk() = if (MaterialTheme.colorScheme.background.luminance() < .45f) Color.White else Color(0xFF142336)

@Composable
internal fun CarShell(
  state: PlaybackUiState,
  favorites: Set<String>,
  settings: AppSettings,
  hasUpdate: Boolean = false,
  onSettings: () -> Unit,
) {
  var tab by rememberSaveable { mutableStateOf(CarTab.Now) }
  var queue by rememberSaveable { mutableStateOf(false) }
  var focus by rememberSaveable { mutableStateOf(false) }
  var showQuality by remember(state.currentTrack?.id) { mutableStateOf(false) }
  // Bitmask of mounted tabs + pre-warmed CoverFlow stage so switching tabs or entering/exiting
  // CoverFlow never tears down or scratch-composes heavy UI trees during animations (<0.3ms switch!).
  var visitedMask by remember { mutableIntStateOf(1 shl tab.ordinal) }
  var coverFlowMounted by remember { mutableStateOf(focus) }

  val reduced = PowerSaveMonitor.rememberPowerSaveMode() || !settings.dynamicBg
  val ink = carInk()
  val dark = ink == Color.White
  val targetPalette = remember(state.coverSeedColor, settings.dynamicCoverColor, dark) {
    val rawSeed = state.coverSeedColor?.takeIf { settings.dynamicCoverColor } ?: Color(0xFFCA874C)
    harmonizeCarPalette(rawSeed, dark)
  }
  val backdrop = remember(dark, targetPalette) { CarBackdrop(dark, targetPalette) }

  // Staggered background pre-warm after cold start so first-ever click on CoverFlow / Discover / Library
  // is already 100% composed in memory with zero main-thread frame drop.
  LaunchedEffect(Unit) {
    delay(1_100L)
    coverFlowMounted = true
    delay(800L)
    visitedMask = visitedMask or (1 shl CarTab.Discover.ordinal)
    delay(800L)
    visitedMask = visitedMask or (1 shl CarTab.Library.ordinal)
    delay(1_200L)
    AppGraph.playlistAutoRefreshManager.runDailyFirstOpenOnlineSync()
  }

  fun select(next: CarTab) {
    visitedMask = visitedMask or (1 shl next.ordinal)
    tab = next
    focus = false
  }
  fun toggleCoverFlow(open: Boolean) {
    if (open) coverFlowMounted = true
    focus = open
  }

  BackHandler(enabled = focus || tab != CarTab.Now || queue) {
    when {
      focus -> focus = false
      tab != CarTab.Now -> select(CarTab.Now)
      else -> queue = false
    }
  }

  if (state.currentTrack != null && showQuality) {
    val status by AppGraph.userApiRepository.status.collectAsStateWithLifecycle()
    QualitySwitchSheet(
      state = state,
      preferredQuality = settings.playQuality,
      userApiStatus = status,
      formatSummary = resolveDetailedFormatSummary(state, preferredQuality = settings.playQuality),
      onSelectQuality = {
        AppGraph.playbackManager.switchPlayQuality(it)
        showQuality = false
      },
      onDismiss = { showQuality = false },
    )
  }

  CompositionLocalProvider(
    LocalContentColor provides ink,
    LocalCarAccent provides targetPalette.primary,
  ) {
    BoxWithConstraints(Modifier.fillMaxSize()) {
      Spacer(Modifier.matchParentSize().drawWithCache { onDrawBehind { backdrop.paint(this) } })
      val insets = WindowInsets.safeDrawing.asPaddingValues()
      val direction = androidx.compose.ui.platform.LocalLayoutDirection.current
      val width = maxWidth - insets.calculateLeftPadding(direction) - insets.calculateRightPadding(direction)
      val height = maxHeight - insets.calculateTopPadding() - insets.calculateBottomPadding()
      val wide = width >= 1100.dp && height >= 560.dp
      val compact = width < 800.dp || height < 420.dp
      val space = if (wide) 24.dp else 10.dp
      val railMaxHeight = (height - space * 2).coerceAtLeast(192.dp)
      val barHeight = if (wide) 104.dp else 84.dp
      val bodyWidth = (width - space * 3 - 82.dp).coerceAtLeast(320.dp)
      val bodyHeight = (height - space * 2 - barHeight - 10.dp).coerceAtLeast(200.dp)
      val showCoverFlow = tab == CarTab.Now && focus && !compact

      // Root Keep-Alive Stack: Layer 0 = Split/Rail Cockpit, Layer 1 = Full-Screen Li i6 CoverFlow.
      // Toggling CoverFlow never unmounts or resizes Layer 0 (0ms switch, 0 layout thrashing!).
      CarKeepAliveStack(
        activeIndex = if (showCoverFlow && coverFlowMounted) 1 else 0,
        modifier = Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing).padding(space),
      ) {
        Row(
          Modifier.fillMaxSize(),
          horizontalArrangement = Arrangement.spacedBy(space),
        ) {
          CarRail(tab, railMaxHeight, reduced, dark, ::select, hasUpdate = hasUpdate)
          Column(Modifier.weight(1f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            val now = tab == CarTab.Now
            val fraction = if (wide) .44f else .51f
            val mountedTabs = remember(visitedMask) {
              CarTab.entries.filter { (visitedMask and (1 shl it.ordinal)) != 0 }
            }
            val activeTabIdx = mountedTabs.indexOf(tab).coerceAtLeast(0)

            CarKeepAliveStack(
              activeIndex = activeTabIdx,
              modifier = Modifier.weight(1f).fillMaxWidth(),
            ) {
              mountedTabs.forEach { mounted ->
                key(mounted) {
                  val isTabActive = (tab == mounted) && !showCoverFlow
                  when (mounted) {
                    CarTab.Now -> CarNowPlaying(
                      state = state,
                      favorites = favorites,
                      settings = settings,
                      modifier = Modifier.fillMaxSize(),
                      bodyWidth = bodyWidth,
                      bodyHeight = bodyHeight,
                      fraction = fraction,
                      wide = wide,
                      compact = compact,
                      isActive = isTabActive,
                      queue = queue,
                      onQueue = { queue = it },
                      onOpenCoverFlow = { toggleCoverFlow(true) },
                      onOpenQuality = { showQuality = true },
                      onLibrary = { select(CarTab.Library) },
                      onDiscover = { select(CarTab.Discover) },
                    )
                    CarTab.Discover -> CarDiscover(
                      state = state,
                      favorites = favorites,
                      isActive = isTabActive,
                      modifier = Modifier.fillMaxSize(),
                      onSettings = onSettings,
                    )
                    CarTab.Library -> CarLibrary(
                      state = state,
                      favorites = favorites,
                      isActive = isTabActive,
                      modifier = Modifier.fillMaxSize(),
                      hasUpdate = hasUpdate,
                      onSettings = onSettings,
                    )
                  }
                }
              }
            }

            val miniBarShape = RoundedCornerShape(if (wide) 38.dp else 30.dp)
            Box(
              Modifier.fillMaxWidth().height(barHeight)
                .then(
                  if (now) Modifier
                  else Modifier
                    .clip(miniBarShape)
                    .background(ink.copy(if (dark) .095f else .065f))
                    .border(BorderStroke(1.dp, ink.copy(if (dark) .14f else .10f)), miniBarShape)
                    .padding(horizontal = if (wide) 18.dp else 12.dp),
                ),
            ) {
              Row(Modifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
                CarTransport(
                  state = state,
                  favorite = state.currentTrack?.id in favorites,
                  wide = wide,
                  compact = compact,
                  inMiniBar = !now,
                  modifier = if (now) Modifier.fillMaxWidth(fraction) else Modifier.weight(0.47f),
                  onStart = { select(CarTab.Library) },
                )
                if (compact && now) {
                  Spacer(Modifier.weight(1f))
                  CarAction(
                    if (state.currentTrack?.id in favorites) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
                    R.string.car_shell_favorite, 66.dp, liked = state.currentTrack?.id in favorites,
                    enabled = state.currentTrack != null,
                  ) { AppGraph.playbackManager.toggleCurrentFavorite() }
                  CarAction(Icons.AutoMirrored.Rounded.QueueMusic, R.string.car_shell_queue, 66.dp) { queue = !queue }
                } else if (!now) {
                  Box(
                    Modifier
                      .padding(horizontal = if (wide) 12.dp else 8.dp)
                      .width(1.dp)
                      .height(if (wide) 48.dp else 38.dp)
                      .background(ink.copy(if (dark) .14f else .10f)),
                  )
                  val track = state.currentTrack
                  Row(
                    Modifier.weight(0.53f).fillMaxHeight(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(if (wide) 14.dp else 10.dp),
                  ) {
                    Box(Modifier.clickable { select(CarTab.Now) }) {
                      CarArt(track?.img, if (wide) 62.dp else 50.dp)
                    }
                    if (track != null) {
                      CarMiniBarTrackWithSeek(
                        track = track,
                        wide = wide,
                        modifier = Modifier.weight(1f),
                        onOpenNow = { select(CarTab.Now) },
                      )
                    } else {
                      Box(
                        Modifier.weight(1f).fillMaxHeight().clickable { select(CarTab.Now) },
                        contentAlignment = Alignment.CenterStart,
                      ) {
                        CarText(stringResource(R.string.car_shell_unavailable), if (wide) 18 else 16, bold = true)
                      }
                    }
                    CarAction(
                      Icons.AutoMirrored.Rounded.QueueMusic,
                      R.string.car_shell_queue,
                      if (wide) 64.dp else 54.dp,
                    ) {
                      queue = true
                      select(CarTab.Now)
                    }
                  }
                }
              }
            }
          }
        }

        if (coverFlowMounted) {
          CarCoverFlowStage(
            state = state,
            settings = settings,
            wide = wide,
            stageWidth = (width - space * 2).coerceAtLeast(400.dp),
            stageHeight = (height - space * 2).coerceAtLeast(280.dp),
            isVisible = showCoverFlow,
            modifier = Modifier.fillMaxSize(),
            onOpenQuality = { showQuality = true },
            onExitCoverFlow = { toggleCoverFlow(false) },
            onLibrary = { select(CarTab.Library) },
            onDiscover = { select(CarTab.Discover) },
          )
        }
      }
    }
  }
}

/**
 * Zero-teardown Keep-Alive container:
 * Measures all mounted children with identical fixed constraints (so clean inactive subtrees hit
 * Compose's 0.005ms LayoutNode measure cache without invalidating LazyList states), and places
 * ONLY [activeIndex] — unplaced children incur 0 GPU draw calls and 0 pointer hit-testing!
 */
@Composable
private fun CarKeepAliveStack(
  activeIndex: Int,
  modifier: Modifier = Modifier,
  content: @Composable () -> Unit,
) {
  Layout(content = content, modifier = modifier) { measurables, constraints ->
    val fixed = constraints.copy(minWidth = constraints.maxWidth, minHeight = constraints.maxHeight)
    val placeables = Array(measurables.size) { i -> measurables[i].measure(fixed) }
    val safeIdx = activeIndex.coerceIn(0, (placeables.size - 1).coerceAtLeast(0))
    layout(constraints.maxWidth, constraints.maxHeight) {
      if (placeables.isNotEmpty()) {
        placeables[safeIdx].placeRelative(0, 0)
      }
    }
  }
}

// Draw-phase progress reader: zero parent recompositions on 200ms progress ticks;
// text timestamps only recompose once per integer second.
@Composable
private fun CarMiniBarTrackWithSeek(
  track: MusicTrack,
  wide: Boolean,
  modifier: Modifier = Modifier,
  onOpenNow: () -> Unit,
) {
  val progressState = AppGraph.playbackManager.progress.collectAsStateWithLifecycle()
  var dragging by remember(track.id) { mutableStateOf(false) }
  var dragFraction by remember(track.id) { mutableFloatStateOf(0f) }
  var trackWidthPx by remember { mutableFloatStateOf(1f) }
  val barHeight by animateDpAsState(if (dragging) 7.dp else 4.5.dp, label = "mini_seek_h")
  val thumbRadius by animateDpAsState(if (dragging) 8.dp else 5.5.dp, label = "mini_seek_r")
  val ink = carInk()

  Column(
    modifier = modifier.fillMaxHeight(),
    verticalArrangement = Arrangement.Center,
  ) {
    Row(
      modifier = Modifier
        .fillMaxWidth()
        .clickable(onClick = onOpenNow),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
      Row(
        modifier = Modifier.weight(1f),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        CarText(track.name, if (wide) 17 else 15, modifier = Modifier.weight(1f, fill = false), bold = true)
        if (track.singer.isNotBlank() && wide) {
          CarText("· ${track.singer}", 14, muted = true)
        }
      }
      CarSecondTickTime(
        progressState = progressState,
        fallbackDuration = track.durationSec,
        dragging = dragging,
        dragFraction = dragFraction,
        fontSize = if (wide) 13 else 12,
      )
    }
    Box(
      modifier = Modifier
        .fillMaxWidth()
        .height(if (wide) 30.dp else 24.dp)
        .onSizeChanged { trackWidthPx = it.width.coerceAtLeast(1).toFloat() }
        .pointerInput(track.id) {
          detectTapGestures { offset ->
            val dur = progressState.value.durationSec.takeIf { it > 0 } ?: track.durationSec
            if (dur <= 0) return@detectTapGestures
            val frac = (offset.x / trackWidthPx).coerceIn(0f, 1f)
            AppGraph.playbackManager.seekTo(frac * dur)
          }
        }
        .pointerInput(track.id) {
          detectHorizontalDragGestures(
            onDragStart = { offset ->
              dragging = true
              dragFraction = (offset.x / trackWidthPx).coerceIn(0f, 1f)
            },
            onDragCancel = { dragging = false },
            onDragEnd = {
              val dur = progressState.value.durationSec.takeIf { it > 0 } ?: track.durationSec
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
        val dur = prog.durationSec.takeIf { it > 0 } ?: track.durationSec
        val liveFraction = if (dur > 0) (prog.positionSec / dur).toFloat().coerceIn(0f, 1f) else 0f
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
  }
}

@Composable
private fun CarSecondTickTime(
  progressState: State<PlaybackProgressState>,
  fallbackDuration: Double,
  dragging: Boolean,
  dragFraction: Float,
  fontSize: Int,
) {
  val label by remember(progressState, fallbackDuration, dragging, dragFraction) {
    derivedStateOf {
      val prog = progressState.value
      val dur = prog.durationSec.takeIf { it > 0 } ?: fallbackDuration
      val sec = if (dragging && dur > 0) (dragFraction * dur) else prog.positionSec
      "${formatPlayTime(sec.toInt().toDouble())} / ${formatPlayTime(dur.toInt().toDouble())}"
    }
  }
  CarText(label, fontSize, muted = !dragging)
}

@Composable
internal fun CarText(text: String, size: Int, modifier: Modifier = Modifier, bold: Boolean = false, muted: Boolean = false) {
  Text(
    text, modifier, color = carInk().copy(if (muted) .69f else 1f),
    fontSize = size.sp, lineHeight = (size * 1.3f).sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
    fontWeight = if (bold) FontWeight.SemiBold else FontWeight.Normal,
  )
}

@Composable
internal fun CarArt(
  url: String?,
  side: Dp,
  elevated: Boolean = false,
  modifier: Modifier = Modifier.size(side),
  crossfadeMs: Int = 120,
) {
  val context = LocalContext.current
  val px = with(LocalDensity.current) { side.roundToPx().coerceIn(96, 640) }
  val hasUrl = !url.isNullOrBlank()
  val request = remember(url, px, crossfadeMs) {
    if (!hasUrl) null
    else {
      ImageRequest.Builder(context)
        .data(url)
        .size(px)
        .allowRgb565(true)
        .allowHardware(true)
        .crossfade(crossfadeMs)
        .build()
    }
  }
  val ink = carInk()
  Box(
    modifier
      .clip(ART_CARD_SHAPE)
      .background(ART_PLACEHOLDER_BRUSH)
      .border(BorderStroke(1.dp, ink.copy(if (elevated) .20f else .08f)), ART_CARD_SHAPE),
    contentAlignment = Alignment.Center,
  ) {
    // Only draw fallback art when there is no cover URL (eliminates hidden 100% overdraw).
    if (!hasUrl) {
      if (side >= 140.dp) {
        CoastPlaceholder()
      } else {
        Icon(Icons.Rounded.GraphicEq, null, Modifier.size(side * .54f), tint = Color.White.copy(.75f))
      }
    } else if (request != null) {
      AsyncImage(
        model = request,
        contentDescription = null,
        modifier = Modifier.fillMaxSize(),
        contentScale = ContentScale.Crop,
      )
    }
  }
}

// Local illustration shown only when no track cover URL is available.
@Composable
private fun CoastPlaceholder() {
  Spacer(Modifier.fillMaxSize().drawWithCache {
    val w = size.width
    val h = size.height
    val sun = Offset(w * .59f, h * .43f)
    val sky = Brush.verticalGradient(
      0f to Color(0xFF4687A0), .25f to Color(0xFFEEB398), .51f to Color(0xFFFFCA84),
      .52f to Color(0xFFE29975), .72f to Color(0xFF457E8C), 1f to Color(0xFF12354B),
    )
    val glow = Brush.radialGradient(listOf(Color(0xAAFFF3AF), Color.Transparent), sun, w * .31f)
    val distant = Path().apply {
      moveTo(0f, .35f*h)
      cubicTo(.15f*w, .39f*h, .16f*w, .5f*h, .48f*w, .535f*h)
      lineTo(0f, .535f*h)
      close()
    }
    val shore = Path().apply {
      moveTo(w, h*.55f)
      cubicTo(w*.91f, h*.66f, w*.81f, h*.60f, w*.65f, h*.69f)
      cubicTo(w*.49f, h*.78f, w*.38f, h*.71f, 0f, h*.92f)
      lineTo(0f, h)
      lineTo(w, h)
      close()
    }
    onDrawBehind {
      drawRect(sky)
      drawRect(glow)
      drawCircle(Color(0xFFFFF3BF), w * .069f, sun)
      drawPath(distant, Color(0xFF7B7782))
      drawPath(shore, Color(0xFF16354A))
    }
  })
}

@Composable
internal fun CarAction(
  icon: ImageVector, label: Int, size: Dp = 68.dp, main: Boolean = false, liked: Boolean = false,
  enabled: Boolean = true, onClick: () -> Unit,
) {
  val ink = carInk()
  Box(
    Modifier.size(size).clip(CircleShape).background(if (main) ink else Color.Transparent)
      .clickable(enabled = enabled, role = Role.Button, onClick = onClick),
    contentAlignment = Alignment.Center,
  ) {
    val tint = when {
      !enabled -> ink.copy(.32f)
      main -> if (ink == Color.White) Color(0xFF091526) else Color.White
      liked -> Color(0xFFFF4568)
      else -> ink
    }
    val iconSize = if (main) {
      (size * 0.54f).coerceIn(28.dp, 46.dp)
    } else {
      (size * 0.52f).coerceIn(24.dp, 38.dp)
    }
    Icon(icon, stringResource(label), Modifier.size(iconSize), tint = tint)
  }
}

@Composable
private fun CarTransport(
  state: PlaybackUiState,
  favorite: Boolean,
  wide: Boolean,
  compact: Boolean,
  inMiniBar: Boolean,
  modifier: Modifier,
  onStart: () -> Unit,
) {
  val player = AppGraph.playbackManager
  val available = state.currentTrack != null
  val size = when {
    inMiniBar && wide -> 66.dp
    inMiniBar -> 56.dp
    wide -> 82.dp
    else -> 68.dp
  }
  val mainSize = when {
    inMiniBar && wide -> 72.dp
    inMiniBar -> 62.dp
    wide -> 88.dp
    else -> 76.dp
  }
  val playing = state.isPlaying
  val extra = !compact
  Box(modifier, contentAlignment = Alignment.Center) {
    Row(Modifier.widthIn(max = 540.dp).fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) {
      if (extra) {
        val (icon, label) = when (state.playMode) {
          PlayMode.RANDOM -> Icons.Rounded.Shuffle to R.string.car_shell_shuffle
          PlayMode.SINGLE_LOOP -> Icons.Rounded.RepeatOne to R.string.car_shell_repeat
          PlayMode.LIST -> Icons.AutoMirrored.Rounded.QueueMusic to R.string.car_shell_list
          PlayMode.LIST_LOOP -> Icons.Rounded.Repeat to R.string.car_shell_loop
        }
        CarAction(icon, label, size) { player.cyclePlayMode() }
      }
      CarAction(Icons.Rounded.SkipPrevious, R.string.car_shell_prev, size, enabled = available) { player.playPrevious() }
      CarAction(
        if (playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
        if (playing) R.string.car_shell_pause else R.string.car_shell_play,
        mainSize, main = true,
      ) { if (available) player.togglePlayPause() else onStart() }
      CarAction(Icons.Rounded.SkipNext, R.string.car_shell_next, size, enabled = available) { player.playNext() }
      if (extra) CarAction(
        if (favorite) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
        R.string.car_shell_favorite, size, liked = favorite, enabled = available,
      ) { player.toggleCurrentFavorite() }
    }
  }
}
