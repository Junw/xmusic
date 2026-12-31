package com.startips.xmusic.ui.car

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import com.startips.xmusic.data.backup.BackupRepository
import com.startips.xmusic.data.car.CarFavoriteArtist
import com.startips.xmusic.data.car.CarFavoritePlaylist
import com.startips.xmusic.data.car.CarFavoritesStore
import com.startips.xmusic.data.car.formatPlayCountBadge
import com.startips.xmusic.data.car.searchCarMusic
import com.startips.xmusic.data.car.sameRecording
import com.startips.xmusic.data.car.tracksForArtist
import com.startips.xmusic.data.car.FavoriteChange
import com.startips.xmusic.data.musicsdk.common.MusicTrack
import com.startips.xmusic.data.script.UserApiStatus
import com.startips.xmusic.data.stats.ListeningStatsRepository
import com.startips.xmusic.data.storage.PlaylistAutoRefreshManager
import com.startips.xmusic.data.storage.UserPlaylistInfo
import com.startips.xmusic.data.storage.fetchOnlinePlaylistFull
import com.startips.xmusic.data.storage.normalizePlaylistSourceListId
import com.startips.xmusic.playback.PlaybackUiState
import com.startips.xmusic.ui.components.list.sourceDisplayNameRes
import com.startips.xmusic.ui.components.m3e.LocalXmusicSnackbar
import com.startips.xmusic.ui.screen.home.isRefreshablePlaylist
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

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
      .heightIn(min = 52.dp)
      .padding(horizontal = 20.dp),
    contentAlignment = Alignment.Center,
  ) {
    Text(
      text = label,
      color = textColor,
      fontSize = 17.sp,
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
  trailingAction: (@Composable () -> Unit)? = null,
  onRefresh: (() -> Unit)? = null,
  onSettings: (() -> Unit)? = null,
  hasUpdate: Boolean = false,
  search: (() -> Unit)? = null,
) {
  val ink = carInk()
  Row(
    Modifier.fillMaxWidth().height(64.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(12.dp),
  ) {
    if (back != null) CarAction(Icons.AutoMirrored.Rounded.ArrowBack, R.string.car_shell_back, 62.dp, onClick = back)
    CarText(title, 28, bold = true, modifier = Modifier.weight(1f))
    if (trailingAction != null) trailingAction()
    if (onRefresh != null) {
      Box(
        Modifier
          .size(58.dp)
          .clip(CircleShape)
          .background(ink.copy(.09f))
          .border(BorderStroke(1.dp, ink.copy(.12f)), CircleShape)
          .clickable(onClick = onRefresh),
        contentAlignment = Alignment.Center,
      ) {
        Icon(Icons.Rounded.Refresh, null, Modifier.size(27.dp), tint = ink.copy(.90f))
      }
    }
    if (onSettings != null) {
      Box(
        Modifier
          .size(58.dp)
          .clip(CircleShape)
          .background(ink.copy(.09f))
          .border(BorderStroke(1.dp, ink.copy(.12f)), CircleShape)
          .clickable(onClick = onSettings),
        contentAlignment = Alignment.Center,
      ) {
        Box {
          Icon(
            Icons.Rounded.Settings,
            stringResource(R.string.car_shell_settings),
            Modifier.size(27.dp),
            tint = ink.copy(.90f),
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
          .padding(horizontal = 22.dp)
          .height(56.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
      ) {
        Icon(Icons.Rounded.Search, null, Modifier.size(24.dp), tint = ink.copy(.88f))
        CarText(stringResource(R.string.car_shell_search), 17, muted = true)
      }
    }
  }
}

@Composable
internal fun CarLibrary(
  state: PlaybackUiState,
  favorites: Set<String>,
  isActive: Boolean = true,
  modifier: Modifier,
  hasUpdate: Boolean = false,
  onSettings: () -> Unit = {},
) {
  val repo = AppGraph.playlistRepository
  val scope = rememberCoroutineScope()
  val snackbar = LocalXmusicSnackbar.current
  val resources = LocalResources.current
  var category by rememberSaveable { mutableIntStateOf(0) }
  var favSubTab by rememberSaveable { mutableIntStateOf(0) }
  var selected by rememberSaveable { mutableStateOf<String?>(null) }
  var openedFavPlaylist by remember { mutableStateOf<CarFavoritePlaylist?>(null) }
  var openedFavArtist by remember { mutableStateOf<CarFavoriteArtist?>(null) }
  var searching by rememberSaveable { mutableStateOf(false) }
  var showImportDialog by remember { mutableStateOf(false) }
  var manualRefreshing by remember { mutableStateOf(false) }
  var pendingOverwrite by remember { mutableStateOf<Triple<UserPlaylistInfo, List<MusicTrack>, List<MusicTrack>>?>(null) }
  var pendingOverwriteStats by remember { mutableStateOf<Pair<Int, Int>>(0 to 0) }
  var refreshTick by remember { mutableIntStateOf(0) }

  val labels = listOf(
    R.string.car_shell_favorites,
    R.string.car_shell_recent,
    R.string.car_shell_downloads,
    R.string.car_shell_local,
    R.string.car_shell_playlists,
  )
  val lists by repo.userPlaylists.collectAsStateWithLifecycle()
  val counts by repo.playlistCounts.collectAsStateWithLifecycle()
  val autoRefreshingId by AppGraph.playlistAutoRefreshManager.autoRefreshingPlaylistId.collectAsStateWithLifecycle()
  val favPlaylists by CarFavoritesStore.playlists.collectAsStateWithLifecycle()
  val favArtists by CarFavoritesStore.artists.collectAsStateWithLifecycle()
  LaunchedEffect(Unit) {
    if (!CarFavoritesStore.ensureHydrated()) snackbar?.show(resources.getString(R.string.car_fav_failed))
  }
  val userList = lists.firstOrNull { it.id == selected }
  val tracks = when (category) {
    0 -> repo.favoriteTracks.collectAsStateWithLifecycle().value
    1 -> repo.recentTracks.collectAsStateWithLifecycle().value
    2 -> repo.downloadedTracks.collectAsStateWithLifecycle().value
    3 -> repo.localTracks.collectAsStateWithLifecycle().value
    else -> remember(userList?.id, counts[userList?.id], refreshTick, autoRefreshingId) {
      userList?.let { repo.getTracksSnapshot(it.id) }.orEmpty()
    }
  }

  // Daily first-open automatic sync whenever an imported online playlist is opened.
  LaunchedEffect(userList?.id) {
    val pl = userList ?: return@LaunchedEffect
    AppGraph.playlistAutoRefreshManager.onCarOpenUserPlaylistDailySync(pl.id)
  }

  val importFileLauncher = rememberLauncherForActivityResult(
    ActivityResultContracts.OpenDocument(),
  ) { uri ->
    if (uri == null) return@rememberLauncherForActivityResult
    scope.launch {
      runCatching { AppGraph.backupRepository.importSinglePlaylistFromUri(uri) }
        .onSuccess { (created, count) ->
          showImportDialog = false
          category = 4
          selected = created.id
          snackbar?.show(resources.getString(R.string.car_library_import_success, created.name, count))
        }
        .onFailure {
          snackbar?.show(resources.getString(R.string.car_library_import_failed))
        }
    }
  }

  fun manualRefreshPlaylist(pl: UserPlaylistInfo) {
    if (manualRefreshing) return
    val src = pl.source?.trim().orEmpty()
    val sid = pl.sourceListId?.trim().orEmpty()
    if (src.isEmpty() || sid.isEmpty()) return
    manualRefreshing = true
    scope.launch {
      try {
        val isStats = src == ListeningStatsRepository.SOURCE_STATS
        val freshTracks = if (isStats) {
          withContext(Dispatchers.Default) {
            AppGraph.listeningStatsRepository.resolveTracksForStatsPlaylist(sid)
          }
        } else {
          val sdk = AppGraph.musicSdkRegistry.get(src)
            ?: throw IllegalStateException("Unsupported source: $src")
          val fetched = fetchOnlinePlaylistFull(fetchPage = { page -> sdk.getSongListDetail(sid, page) })
          if (!fetched.isComplete) {
            snackbar?.show(resources.getString(R.string.car_library_refresh_incomplete))
            return@launch
          }
          fetched.tracks
        }
        if (freshTracks.isEmpty()) {
          snackbar?.show(resources.getString(R.string.car_library_refresh_failed))
          return@launch
        }
        if (repo.userPlaylists.value.none { it.id == pl.id }) return@launch
        val existing = repo.getTracksSnapshot(pl.id)
        when (PlaylistAutoRefreshManager.evaluateRefreshDiff(existing, freshTracks, allowSilentRemoval = isStats)) {
          PlaylistAutoRefreshManager.Companion.AutoRefreshOutcome.NO_CHANGE -> {
            repo.touchPlaylistUpdateTime(pl.id)
            AppGraph.playlistAutoRefreshManager.clearPendingUpdate(pl.id)
            snackbar?.show(resources.getString(R.string.car_library_refresh_up_to_date, pl.name))
          }
          PlaylistAutoRefreshManager.Companion.AutoRefreshOutcome.APPLY_SILENTLY -> {
            if (!repo.updateOnlinePlaylistTracks(pl.id, freshTracks, expectedTracks = existing)) {
              snackbar?.show(resources.getString(R.string.car_library_changed))
              return@launch
            }
            AppGraph.playlistAutoRefreshManager.clearPendingUpdate(pl.id)
            refreshTick++
            snackbar?.show(resources.getString(R.string.car_library_refreshed, pl.name, freshTracks.size))
          }
          PlaylistAutoRefreshManager.Companion.AutoRefreshOutcome.NEEDS_CONFIRM -> {
            val existingIds = existing.mapTo(HashSet()) { it.id }
            val freshIds = freshTracks.mapTo(HashSet()) { it.id }
            val addedCount = freshTracks.count { it.id !in existingIds }
            val removedCount = existing.count { it.id !in freshIds }
            pendingOverwrite = Triple(pl, freshTracks, existing)
            pendingOverwriteStats = addedCount to removedCount
          }
        }
      } catch (ce: CancellationException) {
        throw ce
      } catch (_: Exception) {
        snackbar?.show(resources.getString(R.string.car_library_refresh_failed))
      } finally {
        manualRefreshing = false
      }
    }
  }

  val overwritePair = pendingOverwrite
  if (overwritePair != null) {
    val (targetPl, freshTracks, existing) = overwritePair
    val (addedCount, removedCount) = pendingOverwriteStats
    AlertDialog(
      onDismissRequest = { pendingOverwrite = null },
      title = { Text(stringResource(R.string.car_library_refresh_confirm_title)) },
      text = {
        Text(
          stringResource(
            R.string.car_library_refresh_confirm_body,
            targetPl.name,
            addedCount,
            removedCount,
          ),
        )
      },
      confirmButton = {
        Button(
          onClick = {
            pendingOverwrite = null
            if (!repo.updateOnlinePlaylistTracks(targetPl.id, freshTracks, expectedTracks = existing)) {
              snackbar?.show(resources.getString(R.string.car_library_changed))
            } else {
              AppGraph.playlistAutoRefreshManager.clearPendingUpdate(targetPl.id)
              refreshTick++
              snackbar?.show(resources.getString(R.string.car_library_refreshed, targetPl.name, freshTracks.size))
            }
          },
        ) {
          Text(stringResource(R.string.common_confirm))
        }
      },
      dismissButton = {
        TextButton(onClick = { pendingOverwrite = null }) {
          Text(stringResource(R.string.car_shell_close))
        }
      },
    )
  }

  if (showImportDialog) {
    CarImportPlaylistDialog(
      onPickLocalFile = { importFileLauncher.launch(arrayOf("*/*")) },
      onImported = { created, count ->
        showImportDialog = false
        category = 4
        selected = created.id
        snackbar?.show(resources.getString(R.string.car_library_import_success, created.name, count))
      },
      onDismiss = { showImportDialog = false },
    )
  }

  val canRefreshCurrent = userList != null &&
    userList.isRefreshablePlaylist(AppGraph.musicSdkRegistry.orderedSources)
  val isRefreshingCurrent = manualRefreshing || (userList != null && autoRefreshingId == userList.id)
  val ink = carInk()
  Column(modifier, verticalArrangement = Arrangement.spacedBy(10.dp)) {
    if (searching) {
      CarSearchPanel(state, favorites, isActive = isActive) { searching = false }
      return@Column
    }
    val favPl = openedFavPlaylist
    if (favPl != null) {
      BackHandler(enabled = isActive) { openedFavPlaylist = null }
      CarOnlineDetailView(
        title = favPl.name,
        source = favPl.source,
        id = favPl.id,
        isChart = false,
        currentTrackId = state.currentTrack?.id,
        favorites = favorites,
        coverUrl = favPl.img,
        author = favPl.author,
        playCount = favPl.playCount,
        onBack = { openedFavPlaylist = null },
      )
      return@Column
    }
    val favArtist = openedFavArtist
    if (favArtist != null) {
      BackHandler(enabled = isActive) { openedFavArtist = null }
      CarFavoriteArtistView(
        artist = favArtist,
        currentTrackId = state.currentTrack?.id,
        favorites = favorites,
        onBack = { openedFavArtist = null },
      )
      return@Column
    }
    BackHandler(enabled = isActive && userList != null) { selected = null }
    BrowseHeader(
      title = userList?.name ?: stringResource(R.string.car_shell_library),
      back = if (userList == null) null else ({ selected = null }),
      trailingAction = if (userList != null && tracks.isNotEmpty()) {
        {
          CarPill(stringResource(R.string.car_shell_all), true) {
            AppGraph.playbackManager.playTrack(tracks.first(), tracks)
          }
        }
      } else null,
      onRefresh = if (canRefreshCurrent) ({ userList?.let(::manualRefreshPlaylist) }) else null,
      onSettings = if (userList == null) onSettings else null,
      hasUpdate = hasUpdate,
      search = { searching = true },
    )
    if (isRefreshingCurrent) {
      LinearProgressIndicator(Modifier.fillMaxWidth())
    }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
      Row(Modifier.weight(1f).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(9.dp)) {
        labels.forEachIndexed { i, id ->
          CarPill(stringResource(id), category == i) { category = i; selected = null }
        }
      }
      if (userList == null && category != 4 && !(category == 0 && favSubTab != 0) && tracks.isNotEmpty()) {
        CarPill(stringResource(R.string.car_shell_all), true) {
          AppGraph.playbackManager.playTrack(tracks.first(), tracks)
        }
      } else if (userList == null && category == 4) {
        CarPill("+ ${stringResource(R.string.car_library_import)}", true) {
          showImportDialog = true
        }
      }
    }
    if (category == 0 && userList == null) {
      Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(9.dp),
      ) {
        CarPill("${stringResource(R.string.car_search_tab_songs)} (${tracks.size})", favSubTab == 0) { favSubTab = 0 }
        CarPill("${stringResource(R.string.car_search_tab_playlists)} (${favPlaylists.size})", favSubTab == 1) { favSubTab = 1 }
        CarPill("${stringResource(R.string.car_search_tab_artists)} (${favArtists.size})", favSubTab == 2) { favSubTab = 2 }
      }
    }
    if (category == 0 && userList == null && favSubTab == 1) {
      if (favPlaylists.isEmpty()) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
          CarText(stringResource(R.string.car_fav_empty_playlists), 20, muted = true)
        }
      } else {
        val pairs = remember(favPlaylists) { favPlaylists.chunked(2) }
        LazyColumn(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
          items(pairs, key = { pair -> pair.joinToString("|") { it.key } }) { pair ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
              pair.forEach { pl ->
                val heat = remember(pl.playCount) { formatPlayCountBadge(pl.playCount) }
                Row(
                  Modifier
                    .weight(1f)
                    .height(88.dp)
                    .clip(LIBRARY_CARD_SHAPE)
                    .background(ink.copy(.08f))
                    .border(BorderStroke(1.dp, ink.copy(.10f)), LIBRARY_CARD_SHAPE)
                    .clickable { openedFavPlaylist = pl }
                    .padding(12.dp),
                  verticalAlignment = Alignment.CenterVertically,
                  horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                  CarArt(pl.img, 64.dp)
                  Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    CarText(pl.name, 18, bold = true)
                    val sub = listOfNotNull(heat, pl.author.takeIf { it.isNotBlank() }).joinToString(" · ")
                    if (sub.isNotBlank()) CarText(sub, 14, muted = true)
                  }
                  CarAction(Icons.Rounded.Favorite, R.string.car_shell_favorite, 50.dp, liked = true) {
                    scope.launch {
                      val change = CarFavoritesStore.togglePlaylist(pl, removeOnly = true)
                      snackbar?.show(resources.getString(change.messageRes))
                    }
                  }
                }
              }
              if (pair.size == 1) Spacer(Modifier.weight(1f))
            }
          }
        }
      }
    } else if (category == 0 && userList == null && favSubTab == 2) {
      if (favArtists.isEmpty()) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
          CarText(stringResource(R.string.car_fav_empty_artists), 20, muted = true)
        }
      } else {
        val pairs = remember(favArtists) { favArtists.chunked(2) }
        LazyColumn(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
          items(pairs, key = { pair -> pair.joinToString("|") { it.normalizedKey } }) { pair ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
              pair.forEach { artist ->
                Row(
                  Modifier
                    .weight(1f)
                    .height(86.dp)
                    .clip(LIBRARY_CARD_SHAPE)
                    .background(ink.copy(.08f))
                    .border(BorderStroke(1.dp, ink.copy(.10f)), LIBRARY_CARD_SHAPE)
                    .clickable { openedFavArtist = artist }
                    .padding(horizontal = 14.dp),
                  verticalAlignment = Alignment.CenterVertically,
                  horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                  Box(Modifier.size(58.dp).clip(CircleShape)) { CarArt(artist.coverUrl, 58.dp) }
                  CarText(artist.name, 19, bold = true, modifier = Modifier.weight(1f))
                  CarAction(Icons.Rounded.Favorite, R.string.car_shell_favorite, 50.dp, liked = true) {
                    scope.launch {
                      val change = CarFavoritesStore.toggleArtist(artist, removeOnly = true)
                      snackbar?.show(resources.getString(change.messageRes))
                    }
                  }
                }
              }
              if (pair.size == 1) Spacer(Modifier.weight(1f))
            }
          }
        }
      }
    } else if (category == 4 && userList == null) {
      if (lists.isEmpty()) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
          Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(14.dp)) {
            CarText(stringResource(R.string.car_shell_empty), 20, muted = true)
            CarPill("+ ${stringResource(R.string.car_library_import)}", true) { showImportDialog = true }
          }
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
private fun CarFavoriteArtistView(
  artist: CarFavoriteArtist,
  currentTrackId: String?,
  favorites: Set<String>,
  onBack: () -> Unit,
) {
  val sources = musicSources()
  val scope = rememberCoroutineScope()
  val snackbar = LocalXmusicSnackbar.current
  val resources = LocalResources.current
  val favArtists by CarFavoritesStore.artists.collectAsStateWithLifecycle()
  val isFav = favArtists.any { it.normalizedKey == artist.normalizedKey }

  var tracks by remember(artist.normalizedKey, sources) { mutableStateOf(emptyList<MusicTrack>()) }
  var nextPages by remember(artist.normalizedKey, sources) { mutableStateOf(sources.associateWith { 1 }) }
  var retrySources by remember(artist.normalizedKey, sources) { mutableStateOf(emptySet<String>()) }
  var loading by remember(artist.normalizedKey, sources) { mutableStateOf(true) }
  var request by remember(artist.normalizedKey, sources) { mutableIntStateOf(0) }

  LaunchedEffect(artist.normalizedKey, sources, request) {
    loading = true
    val requested = retrySources.ifEmpty { nextPages.keys }
    val failed = requested.toMutableSet()
    val remaining = nextPages.toMutableMap()
    val previous = tracks
    searchCarMusic(requested.toList()) { src ->
      val page = nextPages.getValue(src)
      val sdk = requireNotNull(AppGraph.musicSdkRegistry.get(src))
      val batch = sdk.searchMusic(artist.name, page, 24).list
      val matches = tracksForArtist(batch, artist.name)
      if (batch.size < 24 || (page > 1 && matches.isNotEmpty() && matches.all { song ->
          previous.any { it.source == src && it.id == song.id }
        })) remaining.remove(src) else remaining[src] = page + 1
      failed.remove(src)
      matches
    }.collect { result ->
      tracks = previous + result.tracks.filter { song -> previous.none { sameRecording(it, song) } }
    }
    retrySources = failed
    nextPages = remaining
    loading = false
  }

  Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
    Row(
      Modifier.fillMaxWidth().height(64.dp),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
      CarAction(Icons.AutoMirrored.Rounded.ArrowBack, R.string.car_shell_back, 62.dp, onClick = onBack)
      CarText(artist.name, 26, bold = true, modifier = Modifier.weight(1f))
      CarAction(
        icon = if (isFav) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
        label = R.string.car_shell_favorite,
        size = 58.dp,
        liked = isFav,
      ) {
        scope.launch {
          val added = CarFavoritesStore.toggleArtist(artist)
          snackbar?.show(resources.getString(added.messageRes))
        }
      }
      if (tracks.isNotEmpty()) {
        CarPill(stringResource(R.string.car_shell_all), true) {
          AppGraph.playbackManager.playTrack(tracks.first(), tracks)
        }
      }
    }
    if (loading) LinearProgressIndicator(Modifier.fillMaxWidth())
    Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
      if (tracks.isNotEmpty()) {
        CarTracks(tracks, currentTrackId, favorites)
      } else if (!loading) {
        CarText(stringResource(if (retrySources.isEmpty()) R.string.car_shell_no_match else R.string.car_shell_failed), 20, muted = true)
      }
    }
    if (!loading && nextPages.isNotEmpty()) {
      CarPill(stringResource(if (retrySources.isEmpty()) R.string.car_shell_load_more else R.string.common_retry), false) {
        request++
      }
    }
  }
}

@Composable
private fun CarImportPlaylistDialog(
  onPickLocalFile: () -> Unit,
  onImported: (UserPlaylistInfo, Int) -> Unit,
  onDismiss: () -> Unit,
) {
  val scope = rememberCoroutineScope()
  val resources = LocalResources.current
  val sources = AppGraph.musicSdkRegistry.orderedSources
  var selectedSource by remember { mutableStateOf(sources.firstOrNull() ?: "wy") }
  var input by remember { mutableStateOf("") }
  var importing by remember { mutableStateOf(false) }
  var errorText by remember { mutableStateOf<String?>(null) }

  AlertDialog(
    onDismissRequest = { if (!importing) onDismiss() },
    title = { Text(stringResource(R.string.car_library_import)) },
    text = {
      Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(stringResource(R.string.car_library_import_online), style = MaterialTheme.typography.labelLarge)
        Row(
          Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
          horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          sources.forEach { src ->
            FilterChip(
              selected = selectedSource == src,
              onClick = { selectedSource = src },
              label = { Text(stringResource(sourceDisplayNameRes(src))) },
            )
          }
        }
        OutlinedTextField(
          value = input,
          onValueChange = { value ->
            input = value
            errorText = null
            val detected = BackupRepository.detectSourceFromPlaylistInput(value, selectedSource)
            if (detected != selectedSource && detected in sources) {
              selectedSource = detected
            }
          },
          singleLine = true,
          placeholder = { Text(stringResource(R.string.car_library_import_hint), maxLines = 1, overflow = TextOverflow.Ellipsis) },
          modifier = Modifier.fillMaxWidth(),
        )
        if (errorText != null) {
          Text(errorText.orEmpty(), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
        }
        OutlinedButton(
          onClick = onPickLocalFile,
          enabled = !importing,
          modifier = Modifier.fillMaxWidth().height(48.dp),
        ) {
          Icon(Icons.Rounded.FolderOpen, null, Modifier.size(20.dp))
          Spacer(Modifier.width(8.dp))
          Text(stringResource(R.string.car_library_import_file))
        }
      }
    },
    confirmButton = {
      Button(
        enabled = !importing && input.isNotBlank(),
        onClick = {
          val clean = input.trim()
          val src = BackupRepository.detectSourceFromPlaylistInput(clean, selectedSource)
          importing = true
          errorText = null
          scope.launch {
            runCatching {
              val sdk = AppGraph.musicSdkRegistry.get(src) ?: AppGraph.wySdk
              val normalizedId = normalizePlaylistSourceListId(src, clean) {
                AppGraph.musicSdkRegistry.extractMiguPlaylistId(it)
              }
              val fetched = fetchOnlinePlaylistFull(
                fetchPage = { page -> sdk.getSongListDetail(clean, page) },
              )
              check(fetched.isComplete) { resources.getString(R.string.car_library_refresh_incomplete) }
              if (fetched.tracks.isEmpty()) {
                throw IllegalStateException(resources.getString(R.string.car_library_import_failed))
              }
              val title = fetched.info?.name?.ifBlank { normalizedId } ?: normalizedId
              val created = AppGraph.playlistRepository.createUserPlaylist(
                name = title,
                source = src,
                sourceListId = normalizedId,
                initialTracks = fetched.tracks,
              )
              created to fetched.tracks.size
            }.onSuccess { (created, count) ->
              importing = false
              onImported(created, count)
            }.onFailure { err ->
              importing = false
              errorText = err.message ?: resources.getString(R.string.car_library_import_failed)
            }
          }
        },
      ) {
        Text(stringResource(if (importing) R.string.car_shell_loading else R.string.common_confirm))
      }
    },
    dismissButton = {
      TextButton(enabled = !importing, onClick = onDismiss) {
        Text(stringResource(R.string.car_shell_close))
      }
    },
  )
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

internal val FavoriteChange.messageRes: Int
  get() = when (this) {
    FavoriteChange.ADDED -> R.string.car_fav_added
    FavoriteChange.REMOVED -> R.string.car_fav_removed
    FavoriteChange.FAILED -> R.string.car_fav_failed
  }
