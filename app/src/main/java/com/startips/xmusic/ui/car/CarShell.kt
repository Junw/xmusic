package com.startips.xmusic.ui.car

import androidx.activity.compose.BackHandler
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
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
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.shadow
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
import coil3.request.crossfade
import com.startips.xmusic.R
import com.startips.xmusic.core.AppGraph
import com.startips.xmusic.core.util.PowerSaveMonitor
import com.startips.xmusic.data.musicsdk.common.MusicTrack
import com.startips.xmusic.data.musicsdk.common.formatPlayTime
import com.startips.xmusic.data.storage.AppSettings
import com.startips.xmusic.playback.PlayMode
import com.startips.xmusic.playback.PlaybackUiState


private val ART_PLACEHOLDER_BRUSH = Brush.linearGradient(
  listOf(Color(0xFF4C8E9E), Color(0xFF335278), Color(0xFF4A3B66)),
)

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
  val holder = rememberSaveableStateHolder()
  val reduced = PowerSaveMonitor.rememberPowerSaveMode() || !settings.dynamicBg
  val ink = carInk()
  val dark = ink == Color.White
  val targetPalette = remember(state.coverSeedColor, settings.dynamicCoverColor, dark) {
    val rawSeed = state.coverSeedColor?.takeIf { settings.dynamicCoverColor } ?: Color(0xFFCA874C)
    harmonizeCarPalette(rawSeed, dark)
  }
  val animSpec = remember(reduced) { tween<Color>(durationMillis = if (reduced) 0 else 650) }
  val orb0State = animateColorAsState(targetPalette.primary, animSpec, label = "car_orb0")
  val orb1State = animateColorAsState(targetPalette.secondary, animSpec, label = "car_orb1")
  val orb2State = animateColorAsState(targetPalette.tertiary, animSpec, label = "car_orb2")

  fun select(next: CarTab) {
    tab = next
    focus = false
  }
  BackHandler(enabled = focus || tab != CarTab.Now || queue) {
    when {
      focus -> focus = false
      tab != CarTab.Now -> select(CarTab.Now)
      else -> queue = false
    }
  }
  CompositionLocalProvider(
    LocalContentColor provides ink,
    LocalCarAccent provides targetPalette.primary,
  ) {
    BoxWithConstraints(Modifier.fillMaxSize()) {
      val backdrop = remember(constraints.maxWidth, constraints.maxHeight, dark) {
        CarBackdrop(constraints.maxWidth, constraints.maxHeight, dark) {
          CarAmbientPalette(orb0State.value, orb1State.value, orb2State.value)
        }
      }
      Spacer(Modifier.matchParentSize().drawWithCache { onDrawBehind { backdrop.paint(this) } })
      val insets = WindowInsets.safeDrawing.asPaddingValues()
      val direction = androidx.compose.ui.platform.LocalLayoutDirection.current
      val width = maxWidth - insets.calculateLeftPadding(direction) - insets.calculateRightPadding(direction)
      val height = maxHeight - insets.calculateTopPadding() - insets.calculateBottomPadding()
      val wide = width >= 1100.dp && height >= 560.dp
      val compact = width < 800.dp || height < 420.dp
      val space = if (wide) 24.dp else 10.dp
      Row(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing).padding(space),
        horizontalArrangement = Arrangement.spacedBy(space)) {
        if (!focus || compact) CarRail(tab, reduced, backdrop, ::select, hasUpdate = hasUpdate)
        Column(Modifier.weight(1f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
          val now = tab == CarTab.Now
          val fraction = if (wide) .44f else .51f
          val body = Modifier.weight(1f).fillMaxWidth()
          holder.SaveableStateProvider(tab.name) {
            when (tab) {
              CarTab.Now -> CarNowPlaying(
                state, favorites, settings, body, fraction, wide, compact,
                focus = focus,
                queue = queue,
                onQueue = { queue = it }, onFocus = { focus = !focus },
                onLibrary = { select(CarTab.Library) }, onDiscover = { select(CarTab.Discover) },
              )
              CarTab.Discover -> CarDiscover(state, favorites, body, onSettings = onSettings)
              CarTab.Library -> CarLibrary(state, favorites, body, hasUpdate = hasUpdate, onSettings = onSettings)
            }
          }
          val miniBarShape = RoundedCornerShape(if (wide) 36.dp else 28.dp)
          Box(
            Modifier.fillMaxWidth().height(if (wide) 96.dp else 78.dp)
              .then(
                if (now) Modifier
                else Modifier
                  .clip(miniBarShape)
                  .background(ink.copy(if (dark) .095f else .065f))
                  .border(BorderStroke(1.dp, ink.copy(if (dark) .14f else .10f)), miniBarShape)
                  .padding(horizontal = if (wide) 16.dp else 10.dp),
              ),
          ) {
            Row(Modifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
              CarTransport(
                state = state,
                favorite = state.currentTrack?.id in favorites,
                wide = wide,
                compact = compact,
                inMiniBar = !now,
                modifier = if (now) Modifier.fillMaxWidth(fraction) else Modifier.weight(0.45f),
                onStart = { select(CarTab.Library) },
              )
              if (compact && now) {
                Spacer(Modifier.weight(1f))
                CarAction(
                  if (state.currentTrack?.id in favorites) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
                  R.string.car_shell_favorite, 62.dp, liked = state.currentTrack?.id in favorites,
                  enabled = state.currentTrack != null,
                ) { AppGraph.playbackManager.toggleCurrentFavorite() }
                CarAction(Icons.AutoMirrored.Rounded.QueueMusic, R.string.car_shell_queue, 62.dp) { queue = !queue }
              } else if (!now) {
                Box(
                  Modifier
                    .padding(horizontal = if (wide) 12.dp else 6.dp)
                    .width(1.dp)
                    .height(if (wide) 44.dp else 34.dp)
                    .background(ink.copy(if (dark) .14f else .10f)),
                )
                val track = state.currentTrack
                Row(
                  Modifier.weight(0.55f).fillMaxHeight(),
                  verticalAlignment = Alignment.CenterVertically,
                  horizontalArrangement = Arrangement.spacedBy(if (wide) 14.dp else 10.dp),
                ) {
                  Box(Modifier.clickable { select(CarTab.Now) }) {
                    CarArt(track?.img, if (wide) 58.dp else 46.dp)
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
                    if (wide) 56.dp else 46.dp,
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
    }
  }
}

@Composable
private fun CarMiniBarTrackWithSeek(
  track: MusicTrack,
  wide: Boolean,
  modifier: Modifier = Modifier,
  onOpenNow: () -> Unit,
) {
  val progress by AppGraph.playbackManager.progress.collectAsStateWithLifecycle()
  val duration = progress.durationSec.takeIf { it > 0 } ?: track.durationSec
  var dragging by remember(track.id) { mutableStateOf(false) }
  var dragFraction by remember(track.id) { mutableFloatStateOf(0f) }
  var trackWidthPx by remember { mutableFloatStateOf(1f) }

  val liveFraction = if (duration > 0) (progress.positionSec / duration).toFloat().coerceIn(0f, 1f) else 0f
  val shownFraction = if (dragging) dragFraction else liveFraction
  val shownSec = if (dragging && duration > 0) (dragFraction * duration) else progress.positionSec
  val barHeight by animateDpAsState(if (dragging) 7.dp else 4.5.dp, label = "mini_seek_h")
  val thumbRadius by animateDpAsState(if (dragging) 8.dp else 5.5.dp, label = "mini_seek_r")
  val ink = carInk()
  val latestDuration by rememberUpdatedState(duration)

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
      CarText(
        "${formatPlayTime(shownSec)} / ${formatPlayTime(duration)}",
        if (wide) 13 else 12,
        muted = !dragging,
      )
    }
    Box(
      modifier = Modifier
        .fillMaxWidth()
        .height(if (wide) 30.dp else 24.dp)
        .onSizeChanged { trackWidthPx = it.width.coerceAtLeast(1).toFloat() }
        .pointerInput(track.id) {
          detectTapGestures { offset ->
            val dur = latestDuration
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
internal fun CarText(text: String, size: Int, modifier: Modifier = Modifier, bold: Boolean = false, muted: Boolean = false) {
  Text(
    text, modifier, color = carInk().copy(if (muted) .69f else 1f),
    fontSize = size.sp, lineHeight = (size * 1.3f).sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
    fontWeight = if (bold) FontWeight.SemiBold else FontWeight.Normal,
  )
}

@Composable
internal fun CarArt(url: String?, side: Dp, elevated: Boolean = false) {
  val shape = RoundedCornerShape(12)
  val context = LocalContext.current
  val px = with(LocalDensity.current) { side.roundToPx().coerceIn(96, 720) }
  val request = remember(url, px) {
    url?.takeIf { it.isNotBlank() }?.let {
      ImageRequest.Builder(context)
        .data(it)
        .size(px)
        .crossfade(180)
        .build()
    }
  }
  val ink = carInk()
  val boxMod = Modifier
    .size(side)
    .then(
      if (elevated) {
        Modifier.shadow(
          elevation = 22.dp,
          shape = shape,
          ambientColor = Color.Black.copy(alpha = 0.45f),
          spotColor = Color.Black.copy(alpha = 0.55f),
        )
      } else {
        Modifier
      },
    )
    .clip(shape)
    .background(ART_PLACEHOLDER_BRUSH)
    .border(BorderStroke(1.dp, ink.copy(if (elevated) .18f else .08f)), shape)

  Box(boxMod, contentAlignment = Alignment.Center) {
    if (side >= 140.dp) {
      CoastPlaceholder()
    } else {
      Icon(Icons.Rounded.GraphicEq, null, Modifier.size(side * .54f), tint = Color.White.copy(.75f))
    }
    if (request != null) {
      AsyncImage(
        model = request,
        contentDescription = null,
        modifier = Modifier.fillMaxSize(),
        contentScale = ContentScale.Crop,
      )
    }
  }
}

// A local illustration keeps the hero artwork stable while Coil loads or the device is offline.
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
    val waves = List(36) { i ->
      val y = h * (.526f + .0045f * i)
      val x = sun.x + ((i * 17) % 13 - 6) * .007f * w
      val width = (.015f + .007f * (i * 11 % 9)) * w
      Offset(x - width, y) to Offset(x + width, y)
    }
    onDrawBehind {
      drawRect(sky)
      drawRect(glow)
      drawCircle(Color(0xFFFFF3BF), w * .069f, sun)
      drawPath(distant, Color(0xFF7B7782))
      waves.forEachIndexed { i, (a, b) ->
        drawLine(Color(0xFFFFEEC0).copy(.79f - .019f*i), a, b, h * .0025f)
      }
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
      (size * 0.50f).coerceIn(24.dp, 40.dp)
    } else {
      (size * 0.45f).coerceIn(20.dp, 32.dp)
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
    inMiniBar && wide -> 56.dp
    inMiniBar -> 46.dp
    wide -> 74.dp
    else -> 60.dp
  }
  val mainSize = when {
    inMiniBar && wide -> 62.dp
    inMiniBar -> 52.dp
    wide -> 82.dp
    else -> 68.dp
  }
  val playing = state.isPlaying
  BoxWithConstraints(modifier, contentAlignment = Alignment.Center) {
    val extra = !compact && maxWidth >= size * 4 + mainSize + 12.dp
    Row(Modifier.widthIn(max = 460.dp).fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) {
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
