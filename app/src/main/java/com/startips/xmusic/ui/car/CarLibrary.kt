package com.startips.xmusic.ui.car

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.PlaylistAdd
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.startips.xmusic.R
import com.startips.xmusic.core.AppGraph
import com.startips.xmusic.data.musicsdk.common.MusicTrack
import com.startips.xmusic.data.script.UserApiStatus
import com.startips.xmusic.playback.PlaybackUiState
import com.startips.xmusic.ui.components.m3e.LocalXmusicSnackbar

@Composable
internal fun trackCountLabel(count: Int) = pluralStringResource(R.plurals.car_shell_tracks, count, count)

@Composable
internal fun CarPill(label: String, selected: Boolean, enabled: Boolean = true, onClick: () -> Unit) {
  val ink = carInk()
  val dark = ink == Color.White
  val bg = when {
    selected && dark -> ink.copy(.24f)
    selected -> ink
    else -> ink.copy(if (dark) .09f else .075f)
  }
  val textColor = when {
    !enabled -> ink.copy(.42f)
    selected && !dark -> Color.White
    selected -> Color.White
    else -> ink.copy(.90f)
  }
  val border = if (selected && dark) {
    BorderStroke(1.dp, ink.copy(.34f))
  } else if (!selected) {
    BorderStroke(1.dp, ink.copy(if (dark) .10f else .08f))
  } else {
    null
  }
  Box(
    Modifier
      .clip(CircleShape)
      .background(bg)
      .then(if (border != null) Modifier.border(border, CircleShape) else Modifier)
      .clickable(enabled = enabled, onClick = onClick)
      .heightIn(min = 48.dp)
      .padding(horizontal = 18.dp),
    contentAlignment = Alignment.Center,
  ) {
    Text(
      text = label,
      color = textColor,
      fontSize = 16.sp,
      fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
      maxLines = 1,
      overflow = TextOverflow.Ellipsis,
    )
  }
}

private val TRACK_ROW_SHAPE = RoundedCornerShape(18.dp)
private val TRACK_MENU_ITEM_SHAPE = RoundedCornerShape(16.dp)
private val LIBRARY_CARD_SHAPE = RoundedCornerShape(20.dp)

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun CarTrackRow(
  track: MusicTrack,
  playing: Boolean,
  favorite: Boolean,
  rank: Int? = null,
  play: () -> Unit,
) {
  var showMenu by remember(track.id) { mutableStateOf(false) }
  val ink = carInk()
  val accent = LocalCarAccent.current
  val subtitle = remember(track.singer, track.albumName) {
    when {
      track.singer.isNotBlank() && track.albumName.isNotBlank() -> "${track.singer} · ${track.albumName}"
      track.singer.isNotBlank() -> track.singer
      else -> track.albumName
    }
  }
  if (showMenu) {
    val snackbar = LocalXmusicSnackbar.current
    val resources = LocalResources.current
    AlertDialog(
      onDismissRequest = { showMenu = false },
      title = { Text(track.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
      text = {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
          if (track.singer.isNotBlank()) {
            Text(track.singer, style = MaterialTheme.typography.bodyMedium)
          }
          Row(
            Modifier
              .fillMaxWidth()
              .height(60.dp)
              .clip(TRACK_MENU_ITEM_SHAPE)
              .background(MaterialTheme.colorScheme.secondaryContainer)
              .clickable {
                showMenu = false
                AppGraph.playbackManager.insertPlayNext(track)
                snackbar?.show(resources.getString(R.string.car_shell_added_next, track.name))
              }
              .padding(horizontal = 18.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
          ) {
            Icon(Icons.AutoMirrored.Rounded.PlaylistAdd, null, Modifier.size(26.dp))
            Text(stringResource(R.string.car_shell_play_next), style = MaterialTheme.typography.titleMedium)
          }
          Row(
            Modifier
              .fillMaxWidth()
              .height(60.dp)
              .clip(TRACK_MENU_ITEM_SHAPE)
              .background(MaterialTheme.colorScheme.surfaceContainerHigh)
              .clickable {
                showMenu = false
                val added = AppGraph.playlistRepository.toggleFavorite(track)
                AppGraph.playbackManager.onTrackFavoritedInUi(track, added)
              }
              .padding(horizontal = 18.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
          ) {
            Icon(
              if (favorite) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
              null,
              Modifier.size(26.dp),
              tint = if (favorite) Color(0xFFFF4568) else LocalContentColor.current,
            )
            Text(
              stringResource(if (favorite) R.string.car_shell_unfavorite else R.string.car_shell_favorite),
              style = MaterialTheme.typography.titleMedium,
            )
          }
        }
      },
      confirmButton = {
        TextButton(onClick = { showMenu = false }) { Text(stringResource(R.string.car_shell_close)) }
      },
    )
  }
  Row(
    Modifier
      .fillMaxWidth()
      .height(78.dp)
      .clip(TRACK_ROW_SHAPE)
      .background(if (playing) ink.copy(.13f) else Color.Transparent)
      .then(if (playing) Modifier.border(BorderStroke(1.dp, accent.copy(.42f)), TRACK_ROW_SHAPE) else Modifier)
      .combinedClickable(onClick = play, onLongClick = { showMenu = true })
      .padding(start = if (playing) 8.dp else 12.dp),
    horizontalArrangement = Arrangement.spacedBy(12.dp),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    if (playing) {
      Box(
        Modifier
          .width(3.5.dp)
          .height(34.dp)
          .clip(CircleShape)
          .background(accent),
      )
    }
    if (rank != null) {
      val rankColor = when (rank) {
        1 -> Color(0xFFE8A838)
        2 -> Color(0xFF9FB2C6)
        3 -> Color(0xFFD08358)
        else -> ink.copy(.52f)
      }
      Text(
        text = rank.toString(),
        color = rankColor,
        fontSize = 18.sp,
        fontWeight = if (rank <= 3) FontWeight.Bold else FontWeight.SemiBold,
        textAlign = TextAlign.Center,
        modifier = Modifier.width(26.dp),
      )
    }
    CarArt(track.img, 54.dp)
    Column(Modifier.weight(1f)) {
      CarText(track.name, 19, bold = true)
      CarText(subtitle, 15, muted = true)
    }
    if (playing) Icon(Icons.Rounded.GraphicEq, null, Modifier.size(24.dp), tint = accent)
    if (track.interval.isNotBlank()) CarText(track.interval, 15, muted = true)
    CarAction(
      if (favorite) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
      R.string.car_shell_favorite, 68.dp, liked = favorite,
    ) {
      val added = AppGraph.playlistRepository.toggleFavorite(track)
      AppGraph.playbackManager.onTrackFavoritedInUi(track, added)
    }
  }
}

@Composable
internal fun CarTracks(tracks: List<MusicTrack>, current: String?, favorites: Set<String>, empty: Int = R.string.car_shell_empty) {
  if (tracks.isEmpty()) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CarText(stringResource(empty), 20, muted = true) }
  } else {
    LazyColumn(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
      items(tracks, key = { "${it.source}|${it.id}" }) { track ->
        CarTrackRow(track, track.id == current, track.id in favorites) {
          AppGraph.playbackManager.playTrack(track, tracks)
        }
      }
    }
  }
}

@Composable
internal fun BrowseHeader(
  title: String,
  back: (() -> Unit)? = null,
  onRefresh: (() -> Unit)? = null,
  onSettings: (() -> Unit)? = null,
  hasUpdate: Boolean = false,
  search: (() -> Unit)? = null,
) {
  val ink = carInk()
  Row(
    Modifier.fillMaxWidth().height(64.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(10.dp),
  ) {
    if (back != null) CarAction(Icons.AutoMirrored.Rounded.ArrowBack, R.string.car_shell_back, 58.dp, onClick = back)
    CarText(title, 28, bold = true, modifier = Modifier.weight(1f))
    if (onRefresh != null) {
      Box(
        Modifier
          .size(52.dp)
          .clip(CircleShape)
          .background(ink.copy(.08f))
          .border(BorderStroke(1.dp, ink.copy(.10f)), CircleShape)
          .clickable(onClick = onRefresh),
        contentAlignment = Alignment.Center,
      ) {
        Icon(Icons.Rounded.Refresh, null, Modifier.size(24.dp), tint = ink.copy(.88f))
      }
    }
    if (onSettings != null) {
      Box(
        Modifier
          .size(52.dp)
          .clip(CircleShape)
          .background(ink.copy(.08f))
          .border(BorderStroke(1.dp, ink.copy(.10f)), CircleShape)
          .clickable(onClick = onSettings),
        contentAlignment = Alignment.Center,
      ) {
        Box {
          Icon(
            Icons.Rounded.Settings,
            stringResource(R.string.car_shell_settings),
            Modifier.size(24.dp),
            tint = ink.copy(.88f),
          )
          if (hasUpdate) {
            Canvas(
              modifier = Modifier
                .align(Alignment.TopEnd)
                .offset(x = 3.dp, y = (-2).dp)
                .size(8.dp),
            ) {
              drawCircle(Color(0xFFFF453A))
            }
          }
        }
      }
    }
    if (search != null) {
      Row(
        Modifier
          .clip(CircleShape)
          .background(ink.copy(.09f))
          .border(BorderStroke(1.dp, ink.copy(.12f)), CircleShape)
          .clickable(onClick = search)
          .padding(horizontal = 20.dp)
          .height(52.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
      ) {
        Icon(Icons.Rounded.Search, null, tint = ink.copy(.85f))
        CarText(stringResource(R.string.car_shell_search), 17, muted = true)
      }
    }
  }
}

@Composable
internal fun CarLibrary(
  state: PlaybackUiState,
  favorites: Set<String>,
  modifier: Modifier,
  hasUpdate: Boolean = false,
  onSettings: () -> Unit = {},
) {
  val repo = AppGraph.playlistRepository
  var category by rememberSaveable { mutableIntStateOf(0) }
  var selected by rememberSaveable { mutableStateOf<String?>(null) }
  var searching by rememberSaveable { mutableStateOf(false) }
  val labels = listOf(
    R.string.car_shell_favorites,
    R.string.car_shell_recent,
    R.string.car_shell_downloads,
    R.string.car_shell_local,
    R.string.car_shell_playlists,
  )
  val lists by repo.userPlaylists.collectAsStateWithLifecycle()
  val counts by repo.playlistCounts.collectAsStateWithLifecycle()
  val userList = lists.firstOrNull { it.id == selected }
  val tracks = when (category) {
    0 -> repo.favoriteTracks.collectAsStateWithLifecycle().value
    1 -> repo.recentTracks.collectAsStateWithLifecycle().value
    2 -> repo.downloadedTracks.collectAsStateWithLifecycle().value
    3 -> repo.localTracks.collectAsStateWithLifecycle().value
    else -> userList?.let { repo.getTracksSnapshot(it.id) }.orEmpty()
  }
  val ink = carInk()
  Column(modifier, verticalArrangement = Arrangement.spacedBy(10.dp)) {
    if (searching) {
      CarSearchPanel(state, favorites) { searching = false }
      return@Column
    }
    BackHandler(userList != null) { selected = null }
    BrowseHeader(
      title = userList?.name ?: stringResource(R.string.car_shell_library),
      back = if (userList == null) null else ({ selected = null }),
      onSettings = if (userList == null) onSettings else null,
      hasUpdate = hasUpdate,
      search = { searching = true },
    )
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
      Row(Modifier.weight(1f).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(9.dp)) {
        labels.forEachIndexed { i, id ->
          CarPill(stringResource(id), category == i) { category = i; selected = null }
        }
      }
      if (tracks.isNotEmpty()) CarPill(stringResource(R.string.car_shell_all), true) {
        AppGraph.playbackManager.playTrack(tracks.first(), tracks)
      }
    }
    if (category == 4 && userList == null) {
      if (lists.isEmpty()) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
          CarText(stringResource(R.string.car_shell_empty), 20, muted = true)
        }
      } else {
        val pairs = remember(lists) { lists.chunked(2) }
        LazyColumn(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
          items(pairs, key = { pair -> pair.joinToString("|") { it.id } }) { pair ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
              pair.forEach { list ->
                val coverUrl = remember(list.id, counts[list.id]) {
                  repo.getTracksSnapshot(list.id).firstNotNullOfOrNull { it.img?.takeIf(String::isNotBlank) }
                }
                Row(
                  Modifier
                    .weight(1f)
                    .height(88.dp)
                    .clip(LIBRARY_CARD_SHAPE)
                    .background(ink.copy(.08f))
                    .border(BorderStroke(1.dp, ink.copy(.10f)), LIBRARY_CARD_SHAPE)
                    .clickable { selected = list.id }
                    .padding(12.dp),
                  verticalAlignment = Alignment.CenterVertically,
                  horizontalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                  CarArt(coverUrl, 64.dp)
                  Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    CarText(list.name, 19, bold = true)
                    CarText(trackCountLabel(counts[list.id] ?: 0), 15, muted = true)
                  }
                }
              }
              if (pair.size == 1) Spacer(Modifier.weight(1f))
            }
          }
        }
      }
    } else key(category, selected) {
      CarTracks(tracks, state.currentTrack?.id, favorites)
    }
  }
}

@Composable
internal fun musicSources(): List<String> {
  val status by AppGraph.userApiRepository.status.collectAsStateWithLifecycle()
  val ordered = AppGraph.musicSdkRegistry.orderedSources
  return remember(status, ordered) {
    val supported = (status as? UserApiStatus.Ready)?.sources?.filterValues { "musicUrl" in it.actions }?.keys.orEmpty()
    ordered.filter { it in supported }.ifEmpty { ordered }
  }
}
