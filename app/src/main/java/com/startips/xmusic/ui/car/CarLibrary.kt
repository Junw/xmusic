package com.startips.xmusic.ui.car

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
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
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.startips.xmusic.R
import com.startips.xmusic.core.AppGraph
import com.startips.xmusic.data.car.CarResults
import com.startips.xmusic.data.car.searchCarMusic
import com.startips.xmusic.data.musicsdk.common.MusicTrack
import com.startips.xmusic.data.script.UserApiStatus
import com.startips.xmusic.playback.PlaybackUiState
import com.startips.xmusic.ui.components.m3e.LocalXmusicSnackbar
import kotlinx.coroutines.delay

@Composable
internal fun trackCountLabel(count: Int) = pluralStringResource(R.plurals.car_shell_tracks, count, count)

@Composable
internal fun CarPill(label: String, selected: Boolean, enabled: Boolean = true, onClick: () -> Unit) {
  Box(
    Modifier.clip(CircleShape).background(carInk().copy(if (selected) .21f else .07f))
      .clickable(enabled = enabled, onClick = onClick).heightIn(min = 48.dp).padding(horizontal = 18.dp),
    contentAlignment = Alignment.Center,
  ) { CarText(label, 16, bold = selected) }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun CarTrackRow(track: MusicTrack, playing: Boolean, favorite: Boolean, play: () -> Unit) {
  var showMenu by remember(track.id) { mutableStateOf(false) }
  val snackbar = LocalXmusicSnackbar.current
  val resources = LocalResources.current
  if (showMenu) {
    AlertDialog(
      onDismissRequest = { showMenu = false },
      title = { Text(track.name, maxLines = 1) },
      text = {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
          if (track.singer.isNotBlank()) {
            Text(track.singer, style = MaterialTheme.typography.bodyMedium)
          }
          Row(
            Modifier
              .fillMaxWidth()
              .height(60.dp)
              .clip(RoundedCornerShape(16.dp))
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
              .clip(RoundedCornerShape(16.dp))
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
    Modifier.fillMaxWidth().height(78.dp).clip(RoundedCornerShape(18.dp))
      .background(if (playing) carInk().copy(.12f) else Color.Transparent)
      .combinedClickable(onClick = play, onLongClick = { showMenu = true })
      .padding(start = 12.dp),
    horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically,
  ) {
    CarArt(track.img, 54.dp)
    Column(Modifier.weight(1f)) {
      CarText(track.name, 19, bold = true)
      CarText(listOf(track.singer, track.albumName).filter { it.isNotBlank() }.joinToString(" · "), 15, muted = true)
    }
    if (playing) Icon(Icons.Rounded.GraphicEq, null, Modifier.size(24.dp))
    CarText(track.interval, 16, muted = true)
    CarAction(
      if (favorite) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
      R.string.car_shell_favorite, 74.dp, liked = favorite,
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
    LazyColumn(Modifier.fillMaxSize()) {
      items(tracks) { track ->
        CarTrackRow(track, track.id == current, track.id in favorites) {
          AppGraph.playbackManager.playTrack(track, tracks)
        }
      }
    }
  }
}

@Composable
internal fun BrowseHeader(title: String, back: (() -> Unit)? = null, search: (() -> Unit)? = null) {
  Row(Modifier.fillMaxWidth().height(64.dp), verticalAlignment = Alignment.CenterVertically) {
    if (back != null) CarAction(Icons.AutoMirrored.Rounded.ArrowBack, R.string.car_shell_back, 60.dp, onClick = back)
    CarText(title, 28, bold = true, modifier = Modifier.weight(1f))
    if (search != null) {
      Row(
        Modifier.clip(CircleShape).background(carInk().copy(.08f)).clickable(onClick = search)
          .padding(horizontal = 20.dp).height(54.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
      ) {
        Icon(Icons.Rounded.Search, null)
        CarText(stringResource(R.string.car_shell_search), 17, muted = true)
      }
    }
  }
}

@Composable
internal fun CarLibrary(state: PlaybackUiState, favorites: Set<String>, preview: Boolean, modifier: Modifier) {
  val repo = AppGraph.playlistRepository
  var category by rememberSaveable { mutableIntStateOf(0) }
  var selected by rememberSaveable { mutableStateOf<String?>(null) }
  var searching by rememberSaveable { mutableStateOf(false) }
  val labels = listOf(R.string.car_shell_favorites, R.string.car_shell_recent, R.string.car_shell_downloads,
    R.string.car_shell_local, R.string.car_shell_playlists)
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
  Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
    if (searching && preview) {
      CarSearchPanel(state, favorites) { searching = false }
      return@Column
    }
    BackHandler(userList != null) { selected = null }
    BrowseHeader(
      userList?.name ?: stringResource(R.string.car_shell_library),
      back = if (userList == null) null else ({ selected = null }),
      search = if (preview) ({ searching = true }) else null,
    )
    Row(verticalAlignment = Alignment.CenterVertically) {
      Row(Modifier.weight(1f).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(9.dp)) {
        labels.take(if (preview) labels.size else 3).forEachIndexed { i, id ->
          CarPill(stringResource(id), category == i) { category = i; selected = null }
        }
      }
      if (tracks.isNotEmpty()) CarPill(stringResource(R.string.car_shell_all), true) {
        AppGraph.playbackManager.playTrack(tracks.first(), tracks)
      }
    }
    if (category == 4 && userList == null && lists.isNotEmpty()) {
      LazyColumn(Modifier.fillMaxSize()) {
        items(lists, key = { it.id }) { list ->
          Row(Modifier.fillMaxWidth().clickable { selected = list.id }.height(76.dp), verticalAlignment = Alignment.CenterVertically) {
            CarText(list.name, 20, bold = true, modifier = Modifier.weight(1f))
            CarText(trackCountLabel(counts[list.id] ?: 0), 16, muted = true)
          }
        }
      }
    } else key(category, selected) {
      CarTracks(if (preview) tracks else tracks.take(6), state.currentTrack?.id, favorites)
    }
  }
}

@Composable
internal fun musicSources(): List<String> {
  val status by AppGraph.userApiRepository.status.collectAsStateWithLifecycle()
  val supported = (status as? UserApiStatus.Ready)?.sources?.filterValues { "musicUrl" in it.actions }?.keys.orEmpty()
  val ordered = AppGraph.musicSdkRegistry.orderedSources
  return ordered.filter { it in supported }.ifEmpty { ordered }
}

@Composable
internal fun CarSearchPanel(state: PlaybackUiState, favorites: Set<String>, close: () -> Unit) {
  BackHandler(onBack = close)
  var query by rememberSaveable { mutableStateOf("") }
  val sources = musicSources()
  Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
    CarAction(Icons.AutoMirrored.Rounded.ArrowBack, R.string.car_shell_back, 62.dp, onClick = close)
    OutlinedTextField(
      value = query, onValueChange = { query = it }, singleLine = true,
      placeholder = { Text(stringResource(R.string.car_shell_search)) },
      modifier = Modifier.weight(1f), shape = CircleShape,
    )
  }
  val keyword = query.trim()
  if (keyword.isEmpty()) return
  key(keyword, sources) {
    val repo = AppGraph.playlistRepository
    val result by produceState(initialValue = CarResults(pending = sources.size)) {
      delay(300)
      val local = (repo.localTracks.value + repo.downloadedTracks.value + repo.favoriteTracks.value)
        .filter { it.name.contains(keyword, true) || it.singer.contains(keyword, true) }.distinctBy { it.id }
      val localIds = local.mapTo(HashSet()) { it.id }
      searchCarMusic(sources) { source ->
        AppGraph.musicSdkRegistry.get(source)?.searchMusic(keyword, 1, 24)?.list.orEmpty()
      }.collect { batch ->
        value = batch.copy(tracks = local + batch.tracks.filterNot { it.id in localIds })
      }
    }
    if (result.pending > 0) LinearProgressIndicator(Modifier.fillMaxWidth())
    if (result.failures > 0 && result.tracks.isNotEmpty()) CarText(stringResource(R.string.car_shell_partial), 15, muted = true)
    val empty = when {
      result.pending > 0 -> R.string.car_shell_loading
      result.failures > 0 -> R.string.car_shell_partial
      else -> R.string.car_shell_no_match
    }
    CarTracks(result.tracks, state.currentTrack?.id, favorites, empty)
  }
}
