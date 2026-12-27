package com.startips.xmusic.ui.car

import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import com.startips.xmusic.BuildConfig
import com.startips.xmusic.R
import com.startips.xmusic.core.AppGraph
import com.startips.xmusic.core.util.PowerSaveMonitor
import com.startips.xmusic.data.musicsdk.common.formatPlayTime
import com.startips.xmusic.data.storage.AppSettings
import com.startips.xmusic.playback.PlayMode
import com.startips.xmusic.playback.PlaybackUiState


@Composable
internal fun carInk() = if (MaterialTheme.colorScheme.background.luminance() < .45f) Color.White else Color(0xFF142336)

@Composable
internal fun CarShell(
  state: PlaybackUiState,
  favorites: Set<String>,
  settings: AppSettings,
  hasUpdate: Boolean = false,
  latestVersion: String = "",
  onSettings: () -> Unit,
  onUpdate: () -> Unit = {},
) {
  var tab by rememberSaveable { mutableStateOf(CarTab.Now) }
  var queue by rememberSaveable { mutableStateOf(false) }
  var focus by rememberSaveable { mutableStateOf(false) }
  var simpleSettings by remember { mutableStateOf(false) }
  val holder = rememberSaveableStateHolder()
  // Full interaction testing is confined to a debug AVD until a trusted
  // parked-state provider is available. Never infer parking from speed.
  val preview = BuildConfig.DEBUG && Build.HARDWARE in setOf("ranchu", "goldfish")
  val reduced = PowerSaveMonitor.rememberPowerSaveMode() || !settings.dynamicBg
  val ink = carInk()
  val dark = ink == Color.White
  val accent = state.coverSeedColor?.takeIf { settings.dynamicCoverColor } ?: Color(0xFFCA874C)
  fun select(next: CarTab) {
    tab = next
    focus = false
  }
  val settingsAction: () -> Unit = { if (preview) onSettings() else simpleSettings = true }
  BackHandler(enabled = focus || tab != CarTab.Now || queue) {
    when {
      focus -> focus = false
      tab != CarTab.Now -> select(CarTab.Now)
      else -> queue = false
    }
  }
  if (simpleSettings) {
    AlertDialog(
      onDismissRequest = { simpleSettings = false },
      title = { Text(stringResource(R.string.car_shell_settings)) },
      text = {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
          Text(stringResource(R.string.car_shell_restricted))
          OutlinedButton(
            onClick = {
              simpleSettings = false
              onUpdate()
            },
            modifier = Modifier.fillMaxWidth(),
          ) {
            Icon(Icons.Rounded.SystemUpdate, null, Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text(
              if (hasUpdate && latestVersion.isNotBlank()) {
                "${stringResource(R.string.setting_version)} · v$latestVersion"
              } else {
                stringResource(R.string.version_check_btn)
              },
            )
          }
        }
      },
      confirmButton = {
        TextButton(onClick = { simpleSettings = false }) { Text(stringResource(R.string.car_shell_close)) }
      },
      dismissButton = {
        TextButton(onClick = {
          simpleSettings = false
          AppGraph.settingsRepository.update { it.copy(carMode = false) }
        }) { Text(stringResource(R.string.car_shell_exit)) }
      },
    )
  }
  CompositionLocalProvider(LocalContentColor provides ink) {
    BoxWithConstraints(Modifier.fillMaxSize()) {
      val backdrop = remember(constraints.maxWidth, constraints.maxHeight, dark, accent) {
        CarBackdrop(constraints.maxWidth, constraints.maxHeight, dark, accent)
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
        if (!focus || compact) CarRail(tab, reduced, backdrop, ::select, settingsAction, hasUpdate = hasUpdate)
        Column(Modifier.weight(1f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
          val now = tab == CarTab.Now
          val fraction = if (wide) .44f else .51f
          val body = Modifier.weight(1f).fillMaxWidth()
          holder.SaveableStateProvider(tab.name) {
            when (tab) {
              CarTab.Now -> CarNowPlaying(
                state, favorites, settings, body, fraction, wide, compact, preview, queue,
                onQueue = { queue = it }, onFocus = { focus = !focus },
                onLibrary = { select(CarTab.Library) }, onDiscover = { select(CarTab.Discover) },
              )
              CarTab.Discover -> CarDiscover(state, favorites, preview, body, onSettings = settingsAction)
              CarTab.Library -> CarLibrary(state, favorites, preview, body)
            }
          }
          Box(
            Modifier.fillMaxWidth().height(if (wide) 94.dp else 74.dp)
              .then(if (now) Modifier else Modifier.clip(RoundedCornerShape(34.dp)).background(ink.copy(.075f))),
          ) {
            Row(Modifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
              CarTransport(
                state, state.currentTrack?.id in favorites, wide, compact,
                Modifier.fillMaxWidth(fraction),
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
                val track = state.currentTrack
                Row(
                  Modifier.weight(1f).fillMaxHeight().clickable { select(CarTab.Now) }.padding(horizontal = 12.dp),
                  verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                  CarArt(track?.img, if (wide) 62.dp else 48.dp)
                  Column(Modifier.weight(1f)) {
                    CarText(track?.name ?: stringResource(R.string.car_shell_unavailable), 19, bold = true)
                    if (track != null) CarText(track.singer, 16, muted = true)
                  }
                  if (track != null && wide) {
                    CarMiniBarTime(track.durationSec)
                  }
                }
                CarAction(Icons.AutoMirrored.Rounded.QueueMusic, R.string.car_shell_queue, if (wide) 78.dp else 60.dp) {
                  queue = true
                  select(CarTab.Now)
                }
              }
            }
            if (!now && state.currentTrack != null) {
              CarMiniBarProgress(
                fallbackDuration = state.currentTrack.durationSec,
                modifier = Modifier
                  .align(Alignment.BottomCenter)
                  .fillMaxWidth()
                  .padding(horizontal = 24.dp)
                  .height(3.5.dp),
              )
            }
          }
        }
      }
    }
  }
}

@Composable
private fun CarMiniBarTime(fallbackDuration: Double) {
  val progress by AppGraph.playbackManager.progress.collectAsStateWithLifecycle()
  val duration = progress.durationSec.takeIf { it > 0 } ?: fallbackDuration
  CarText("${formatPlayTime(progress.positionSec)} / ${formatPlayTime(duration)}", 14, muted = true)
}

@Composable
private fun CarMiniBarProgress(fallbackDuration: Double, modifier: Modifier = Modifier) {
  val progress by AppGraph.playbackManager.progress.collectAsStateWithLifecycle()
  val duration = progress.durationSec.takeIf { it > 0 } ?: fallbackDuration
  val fraction = if (duration > 0) (progress.positionSec / duration).toFloat().coerceIn(0f, 1f) else 0f
  val ink = carInk()
  Canvas(modifier) {
    val corner = CornerRadius(size.height * 0.5f, size.height * 0.5f)
    drawRoundRect(ink.copy(alpha = 0.16f), cornerRadius = corner)
    val fillW = size.width * fraction
    if (fillW > 0f) {
      drawRoundRect(ink.copy(alpha = 0.85f), size = Size(fillW, size.height), cornerRadius = corner)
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
internal fun CarArt(url: String?, side: Dp) {
  Box(
    Modifier.size(side).clip(RoundedCornerShape(12)).background(
      Brush.linearGradient(listOf(Color(0xFF539DA1), Color(0xFF355479), Color(0xFF493A64))),
    ), contentAlignment = Alignment.Center,
  ) {
    if (side >= 140.dp) {
      CoastPlaceholder()
    } else {
      Icon(Icons.Rounded.GraphicEq, null, Modifier.size(side * .54f), tint = Color.White.copy(.75f))
    }
    if (!url.isNullOrBlank()) AsyncImage(url, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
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
    Icon(icon, stringResource(label), Modifier.size(if (main) 42.dp else 32.dp), tint = tint)
  }
}

@Composable
private fun CarTransport(
  state: PlaybackUiState, favorite: Boolean, wide: Boolean, compact: Boolean, modifier: Modifier, onStart: () -> Unit,
) {
  val player = AppGraph.playbackManager
  val available = state.currentTrack != null
  val size = if (wide) 76.dp else 62.dp
  val playing = state.isPlaying
  BoxWithConstraints(modifier, contentAlignment = Alignment.Center) {
    val extra = !compact && maxWidth >= size * 5 + 16.dp
    Row(Modifier.widthIn(max = 484.dp).fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) {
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
        if (wide) 88.dp else 72.dp, main = true,
      ) { if (available) player.togglePlayPause() else onStart() }
      CarAction(Icons.Rounded.SkipNext, R.string.car_shell_next, size, enabled = available) { player.playNext() }
      if (extra) CarAction(
        if (favorite) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
        R.string.car_shell_favorite, size, liked = favorite, enabled = available,
      ) { player.toggleCurrentFavorite() }
    }
  }
}
