package com.startips.xmusic.ui.car

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.startips.xmusic.R
import com.startips.xmusic.core.AppGraph
import com.startips.xmusic.data.car.CarAlbumGroup
import com.startips.xmusic.data.car.CarArtistGroup
import com.startips.xmusic.data.car.CarFavoriteArtist
import com.startips.xmusic.data.car.CarFavoritePlaylist
import com.startips.xmusic.data.car.CarFavoritesStore
import com.startips.xmusic.data.car.CarPlaylistResults
import com.startips.xmusic.data.car.CarResults
import com.startips.xmusic.data.car.filterAndSortPlaylists
import com.startips.xmusic.data.car.formatPlayCountBadge
import com.startips.xmusic.data.car.groupTracksByAlbum
import com.startips.xmusic.data.car.groupTracksByArtist
import com.startips.xmusic.data.car.sameRecording
import com.startips.xmusic.data.car.searchCarMusic
import com.startips.xmusic.data.car.searchCarPlaylists
import com.startips.xmusic.data.car.withCarSearchPermit
import com.startips.xmusic.data.musicsdk.common.MusicTrack
import com.startips.xmusic.data.musicsdk.common.SongListItem
import com.startips.xmusic.data.storage.BrowseCacheRepository
import com.startips.xmusic.playback.PlaybackUiState
import com.startips.xmusic.ui.components.m3e.LocalXmusicSnackbar
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val SEARCH_CARD_SHAPE = RoundedCornerShape(18.dp)
private val SEARCH_ARTIST_SHAPE = RoundedCornerShape(20.dp)

private enum class CarSearchTab(val labelRes: Int) {
  Songs(R.string.car_search_tab_songs),
  Playlists(R.string.car_search_tab_playlists),
  Artists(R.string.car_search_tab_artists),
  Albums(R.string.car_search_tab_albums),
}

@Composable
internal fun CarSearchPanel(
  state: PlaybackUiState,
  favorites: Set<String>,
  isActive: Boolean = true,
  close: () -> Unit,
) {
  var query by rememberSaveable { mutableStateOf("") }
  var submitted by rememberSaveable { mutableStateOf("") }
  var activeTab by rememberSaveable { mutableStateOf(CarSearchTab.Songs) }
  var openedPlaylist by remember { mutableStateOf<SongListItem?>(null) }
  var openedArtist by remember { mutableStateOf<CarArtistGroup?>(null) }
  var openedAlbum by remember { mutableStateOf<CarAlbumGroup?>(null) }
  val sources = musicSources()
  val history by AppGraph.searchHistoryRepository.history.collectAsStateWithLifecycle()
  val favPlaylists by CarFavoritesStore.playlists.collectAsStateWithLifecycle()
  val favArtists by CarFavoritesStore.artists.collectAsStateWithLifecycle()
  val snackbar = LocalXmusicSnackbar.current
  val resources = LocalResources.current
  LaunchedEffect(Unit) { CarFavoritesStore.ensureHydrated() }

  fun commitSearch(raw: String) {
    val clean = raw.trim()
    query = clean
    submitted = clean
    openedPlaylist = null
    openedArtist = null
    openedAlbum = null
    if (clean.isNotEmpty()) {
      runCatching { AppGraph.searchHistoryRepository.add(clean) }
    }
  }

  // Drill-down views inside search
  val pl = openedPlaylist
  if (pl != null) {
    BackHandler(enabled = isActive) { openedPlaylist = null }
    CarOnlineDetailView(
      title = pl.name,
      source = pl.source,
      id = pl.id,
      isChart = false,
      currentTrackId = state.currentTrack?.id,
      favorites = favorites,
      coverUrl = pl.img,
      author = pl.author,
      playCount = pl.playCount,
      onBack = { openedPlaylist = null },
    )
    return
  }

  val artist = openedArtist
  if (artist != null) {
    BackHandler(enabled = isActive) { openedArtist = null }
    val isArtistFav = favArtists.any { it.normalizedKey == artist.name.trim().lowercase() }
    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
      Row(
        Modifier.fillMaxWidth().height(64.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
      ) {
        CarAction(Icons.AutoMirrored.Rounded.ArrowBack, R.string.car_shell_back, 62.dp) { openedArtist = null }
        CarText(artist.name, 26, bold = true, modifier = Modifier.weight(1f))
        CarAction(
          icon = if (isArtistFav) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
          label = R.string.car_shell_favorite,
          size = 58.dp,
          liked = isArtistFav,
        ) {
          scope.launch {
            val added = CarFavoritesStore.toggleArtist(CarFavoriteArtist(artist.name, artist.coverUrl))
            snackbar?.show(resources.getString(if (added) R.string.car_fav_added else R.string.car_fav_removed))
          }
        }
        if (artist.tracks.isNotEmpty()) {
          CarPill(stringResource(R.string.car_shell_all), true) {
            AppGraph.playbackManager.playTrack(artist.tracks.first(), artist.tracks)
          }
        }
      }
      CarTracks(artist.tracks, state.currentTrack?.id, favorites)
    }
    return
  }

  val album = openedAlbum
  if (album != null) {
    BackHandler(enabled = isActive) { openedAlbum = null }
    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
      Row(
        Modifier.fillMaxWidth().height(64.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
      ) {
        CarAction(Icons.AutoMirrored.Rounded.ArrowBack, R.string.car_shell_back, 62.dp) { openedAlbum = null }
        Column(Modifier.weight(1f)) {
          CarText(album.name, 24, bold = true)
          if (album.artist.isNotBlank()) CarText(album.artist, 15, muted = true)
        }
        if (album.tracks.isNotEmpty()) {
          CarPill(stringResource(R.string.car_shell_all), true) {
            AppGraph.playbackManager.playTrack(album.tracks.first(), album.tracks)
          }
        }
      }
      CarTracks(album.tracks, state.currentTrack?.id, favorites)
    }
    return
  }

  BackHandler(enabled = isActive, onBack = close)

  // Auto-submit slightly after user stops typing for hands-free car convenience
  LaunchedEffect(query) {
    val clean = query.trim()
    if (clean.isEmpty()) {
      submitted = ""
    } else if (clean != submitted) {
      delay(420)
      commitSearch(clean)
    }
  }

  // Live search tips while typing
  val tips by produceState<List<String>>(emptyList(), query) {
    val clean = query.trim()
    if (clean.isEmpty()) {
      value = emptyList()
      return@produceState
    }
    delay(220)
    value = runCatching { AppGraph.musicSdkRegistry.getSearchTips(clean) }.getOrDefault(emptyList()).take(8)
  }

  // Hot search words for empty state (skip network if cache is fresh)
  val hotWords by produceState<List<String>>(emptyList()) {
    val cachedEntry = AppGraph.browseCacheRepository.peekHotSearch("wy")
    if (cachedEntry != null && cachedEntry.value.isNotEmpty()) {
      value = cachedEntry.value
      if (cachedEntry.isFresh(BrowseCacheRepository.TTL_LIST_MS)) return@produceState
    }
    val fetched = runCatching { AppGraph.browseCacheRepository.fetchHotSearch("wy") }.getOrDefault(emptyList())
    if (fetched.isNotEmpty()) value = fetched
  }

  val ink = carInk()
  val accent = LocalCarAccent.current
  Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
    // Cockpit-styled frosted search input row
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
      CarAction(Icons.AutoMirrored.Rounded.ArrowBack, R.string.car_shell_back, 60.dp, onClick = close)
      OutlinedTextField(
        value = query,
        onValueChange = { query = it },
        singleLine = true,
        textStyle = TextStyle(color = ink, fontSize = 18.sp),
        placeholder = { Text(stringResource(R.string.car_search_placeholder), color = ink.copy(.55f), fontSize = 17.sp) },
        trailingIcon = if (query.isNotEmpty()) {
          {
            CarAction(Icons.Rounded.Close, R.string.car_shell_close, 44.dp) {
              query = ""
              submitted = ""
            }
          }
        } else null,
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        keyboardActions = KeyboardActions(onSearch = { commitSearch(query) }),
        colors = OutlinedTextFieldDefaults.colors(
          focusedTextColor = ink,
          unfocusedTextColor = ink,
          cursorColor = accent,
          focusedContainerColor = ink.copy(.09f),
          unfocusedContainerColor = ink.copy(.07f),
          focusedBorderColor = accent.copy(.75f),
          unfocusedBorderColor = ink.copy(.16f),
        ),
        modifier = Modifier.weight(1f),
        shape = CircleShape,
      )
    }

    // Search tips horizontal strip when typing
    if (tips.isNotEmpty() && query.trim() != submitted) {
      Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
      ) {
        tips.forEach { tip ->
          CarPill(tip, false) { commitSearch(tip) }
        }
      }
    }

    val keyword = submitted.trim()
    if (keyword.isEmpty()) {
      // Empty state: History + Hot search keywords
      LazyColumn(Modifier.weight(1f).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(18.dp)) {
        if (history.isNotEmpty()) {
          item {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
              Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                CarText(stringResource(R.string.car_search_history), 20, bold = true, modifier = Modifier.weight(1f))
                Row(
                  Modifier.clip(CircleShape).clickable { AppGraph.searchHistoryRepository.clear() }
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                  verticalAlignment = Alignment.CenterVertically,
                  horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                  Icon(Icons.Rounded.DeleteOutline, null, Modifier.size(18.dp), tint = carInk().copy(.65f))
                  CarText(stringResource(R.string.car_search_clear), 15, muted = true)
                }
              }
              FlowPillGrid(history.take(12)) { commitSearch(it) }
            }
          }
        }
        if (hotWords.isNotEmpty()) {
          item {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
              CarText(stringResource(R.string.car_search_hot), 20, bold = true)
              FlowPillGrid(hotWords.take(18)) { commitSearch(it) }
            }
          }
        }
      }
      return@Column
    }

    // 4 Sub-tabs: 歌曲 | 歌单 | 歌手 | 专辑
    Row(
      Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
      horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
      CarSearchTab.entries.forEach { tab ->
        CarPill(stringResource(tab.labelRes), activeTab == tab) { activeTab = tab }
      }
    }

    // Shared incremental track search + pagination (serves Songs, Artists, and Albums)
    val scope = rememberCoroutineScope()
    var songPage by remember(keyword, sources) { mutableIntStateOf(1) }
    var extraSongs by remember(keyword, sources) { mutableStateOf<List<MusicTrack>>(emptyList()) }
    var loadingMoreSongs by remember(keyword, sources) { mutableStateOf(false) }
    var hasMoreSongs by remember(keyword, sources) { mutableStateOf(true) }

    val baseSongResult by produceState(initialValue = CarResults(pending = sources.size), keyword, sources) {
      val repo = AppGraph.playlistRepository
      val local = withContext(Dispatchers.Default) {
        (repo.localTracks.value + repo.downloadedTracks.value + repo.favoriteTracks.value)
          .filter { it.name.contains(keyword, true) || it.singer.contains(keyword, true) || it.albumName.contains(keyword, true) }
          .distinctBy { it.id }
      }
      val localIds = local.mapTo(HashSet()) { it.id }
      searchCarMusic(sources) { source ->
        AppGraph.musicSdkRegistry.get(source)?.searchMusic(keyword, 1, 24)?.list.orEmpty()
      }.collect { batch ->
        value = batch.copy(tracks = local + batch.tracks.filterNot { it.id in localIds })
      }
    }

    val allSongs = remember(baseSongResult.tracks, extraSongs) {
      if (extraSongs.isEmpty()) baseSongResult.tracks
      else {
        val merged = baseSongResult.tracks.toMutableList()
        for (t in extraSongs) {
          if (merged.none { sameRecording(it, t) }) merged.add(t)
        }
        merged
      }
    }

    // Native multi-source playlist search + pagination (runs lazily when Playlists tab is active)
    var playlistPage by remember(keyword, sources) { mutableIntStateOf(1) }
    var extraPlaylists by remember(keyword, sources) { mutableStateOf<List<SongListItem>>(emptyList()) }
    var loadingMorePlaylists by remember(keyword, sources) { mutableStateOf(false) }
    var hasMorePlaylists by remember(keyword, sources) { mutableStateOf(true) }

    val basePlaylistResult by produceState(
      initialValue = CarPlaylistResults(pending = sources.size),
      keyword, sources, activeTab == CarSearchTab.Playlists,
    ) {
      if (activeTab != CarSearchTab.Playlists) return@produceState
      searchCarPlaylists(sources) { source ->
        AppGraph.musicSdkRegistry.get(source)?.searchSongLists(keyword, 1, 16)?.list.orEmpty()
      }.collect { value = it }
    }

    val allPlaylists = remember(basePlaylistResult.playlists, extraPlaylists) {
      val merged = if (extraPlaylists.isEmpty()) basePlaylistResult.playlists
      else {
        val seen = basePlaylistResult.playlists.mapTo(HashSet()) { "${it.source}|${it.id}" }
        basePlaylistResult.playlists + extraPlaylists.filter { seen.add("${it.source}|${it.id}") }
      }
      filterAndSortPlaylists(merged, platformFilter = null, sortByHeat = true)
    }

    when (activeTab) {
      CarSearchTab.Songs -> {
        if (baseSongResult.pending > 0) LinearProgressIndicator(Modifier.fillMaxWidth())
        if (baseSongResult.failures > 0 && allSongs.isNotEmpty()) {
          CarText(stringResource(R.string.car_shell_partial), 14, muted = true)
        }
        val empty = when {
          baseSongResult.pending > 0 -> R.string.car_shell_loading
          baseSongResult.failures > 0 -> R.string.car_shell_partial
          else -> R.string.car_shell_no_match
        }
        if (allSongs.isEmpty()) {
          Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
            CarText(stringResource(empty), 20, muted = true)
          }
        } else {
          LazyColumn(Modifier.weight(1f).fillMaxWidth()) {
            items(allSongs, key = { "${it.source}|${it.id}" }) { track ->
              CarTrackRow(track, track.id == state.currentTrack?.id, track.id in favorites) {
                AppGraph.playbackManager.playTrack(track, allSongs)
              }
            }
            if (hasMoreSongs && baseSongResult.pending == 0) {
              item {
                Box(Modifier.fillMaxWidth().padding(vertical = 12.dp), contentAlignment = Alignment.Center) {
                  CarPill(
                    label = stringResource(if (loadingMoreSongs) R.string.car_shell_loading else R.string.car_shell_load_more),
                    selected = false,
                    enabled = !loadingMoreSongs,
                  ) {
                    loadingMoreSongs = true
                    val nextPage = songPage + 1
                    scope.launch {
                      val added = fetchMoreTracks(sources, keyword, nextPage)
                      if (added.isEmpty()) {
                        hasMoreSongs = false
                      } else {
                        songPage = nextPage
                        extraSongs = extraSongs + added
                      }
                      loadingMoreSongs = false
                    }
                  }
                }
              }
            }
          }
        }
      }

      CarSearchTab.Playlists -> {
        if (basePlaylistResult.pending > 0) LinearProgressIndicator(Modifier.fillMaxWidth())
        if (allPlaylists.isEmpty()) {
          Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
            val emptyRes = if (basePlaylistResult.pending > 0) R.string.car_shell_loading else R.string.car_shell_no_match
            CarText(stringResource(emptyRes), 20, muted = true)
          }
        } else {
          val playlistPairs = remember(allPlaylists) { allPlaylists.chunked(2) }
          LazyColumn(Modifier.weight(1f).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            items(playlistPairs, key = { pair -> pair.joinToString("|") { "${it.source}:${it.id}" } }) { pair ->
              Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                pair.forEach { item ->
                  val heatBadge = remember(item.playCount) { formatPlayCountBadge(item.playCount) }
                  val isPlFav = favPlaylists.any { it.source == item.source && it.id == item.id }
                  Row(
                    Modifier
                      .weight(1f)
                      .height(92.dp)
                      .clip(SEARCH_CARD_SHAPE)
                      .background(ink.copy(.075f))
                      .border(BorderStroke(1.dp, ink.copy(.10f)), SEARCH_CARD_SHAPE)
                      .clickable { openedPlaylist = item }
                      .padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                  ) {
                    CarArt(item.img, 68.dp)
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                      CarText(item.name, 18, bold = true)
                      Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                      ) {
                        if (heatBadge != null) {
                          Row(
                            Modifier
                              .clip(RoundedCornerShape(8.dp))
                              .background(ink.copy(.12f))
                              .padding(horizontal = 7.dp, vertical = 2.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(2.dp),
                          ) {
                            Icon(Icons.Rounded.PlayArrow, null, Modifier.size(13.dp), tint = ink.copy(.85f))
                            Text(heatBadge, color = ink.copy(.90f), fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                          }
                        }
                        val sub = buildList {
                          if (item.author.isNotBlank()) add(item.author)
                          if (item.total > 0) add(trackCountLabel(item.total))
                        }.joinToString(" · ")
                        if (sub.isNotBlank()) CarText(sub, 13, muted = true)
                      }
                    }
                    CarAction(
                      icon = if (isPlFav) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
                      label = R.string.car_shell_favorite,
                      size = 50.dp,
                      liked = isPlFav,
                    ) {
                      scope.launch {
                        val added = CarFavoritesStore.togglePlaylist(
                          CarFavoritePlaylist(
                            source = item.source,
                            id = item.id,
                            name = item.name,
                            img = item.img,
                            author = item.author,
                            playCount = item.playCount,
                          ),
                        )
                        snackbar?.show(resources.getString(if (added) R.string.car_fav_added else R.string.car_fav_removed))
                      }
                    }
                  }
                }
                if (pair.size == 1) Spacer(Modifier.weight(1f))
              }
            }
            if (hasMorePlaylists && basePlaylistResult.pending == 0) {
              item {
                Box(Modifier.fillMaxWidth().padding(vertical = 10.dp), contentAlignment = Alignment.Center) {
                  CarPill(
                    label = stringResource(if (loadingMorePlaylists) R.string.car_shell_loading else R.string.car_shell_load_more),
                    selected = false,
                    enabled = !loadingMorePlaylists,
                  ) {
                    loadingMorePlaylists = true
                    val nextPage = playlistPage + 1
                    scope.launch {
                      val added = fetchMorePlaylists(sources, keyword, nextPage)
                      if (added.isEmpty()) {
                        hasMorePlaylists = false
                      } else {
                        playlistPage = nextPage
                        extraPlaylists = extraPlaylists + added
                      }
                      loadingMorePlaylists = false
                    }
                  }
                }
              }
            }
          }
        }
      }

      CarSearchTab.Artists -> {
        if (baseSongResult.pending > 0) LinearProgressIndicator(Modifier.fillMaxWidth())
        val artists = remember(allSongs, keyword) { groupTracksByArtist(allSongs, keyword) }
        if (artists.isEmpty()) {
          Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
            val emptyRes = if (baseSongResult.pending > 0) R.string.car_shell_loading else R.string.car_shell_no_match
            CarText(stringResource(emptyRes), 20, muted = true)
          }
        } else {
          val artistPairs = remember(artists) { artists.chunked(2) }
          LazyColumn(Modifier.weight(1f).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            items(artistPairs, key = { pair -> pair.joinToString("|") { it.name } }) { pair ->
              Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                pair.forEach { group ->
                  val isArtistFav = favArtists.any { it.normalizedKey == group.name.trim().lowercase() }
                  Row(
                    Modifier
                      .weight(1f)
                      .height(86.dp)
                      .clip(SEARCH_ARTIST_SHAPE)
                      .background(ink.copy(.075f))
                      .border(BorderStroke(1.dp, ink.copy(.10f)), SEARCH_ARTIST_SHAPE)
                      .clickable { openedArtist = group }
                      .padding(horizontal = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                  ) {
                    Box(Modifier.size(60.dp).clip(CircleShape)) { CarArt(group.coverUrl, 60.dp) }
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                      CarText(group.name, 19, bold = true)
                      CarText(trackCountLabel(group.tracks.size), 14, muted = true)
                    }
                    CarAction(
                      icon = if (isArtistFav) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
                      label = R.string.car_shell_favorite,
                      size = 50.dp,
                      liked = isArtistFav,
                    ) {
                      scope.launch {
                        val added = CarFavoritesStore.toggleArtist(CarFavoriteArtist(group.name, group.coverUrl))
                        snackbar?.show(resources.getString(if (added) R.string.car_fav_added else R.string.car_fav_removed))
                      }
                    }
                  }
                }
                if (pair.size == 1) Spacer(Modifier.weight(1f))
              }
            }
          }
        }
      }

      CarSearchTab.Albums -> {
        if (baseSongResult.pending > 0) LinearProgressIndicator(Modifier.fillMaxWidth())
        val albums = remember(allSongs, keyword) { groupTracksByAlbum(allSongs, keyword) }
        if (albums.isEmpty()) {
          Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
            val emptyRes = if (baseSongResult.pending > 0) R.string.car_shell_loading else R.string.car_shell_no_match
            CarText(stringResource(emptyRes), 20, muted = true)
          }
        } else {
          val albumPairs = remember(albums) { albums.chunked(2) }
          LazyColumn(Modifier.weight(1f).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            items(albumPairs, key = { pair -> pair.joinToString("|") { "${it.name}:${it.artist}" } }) { pair ->
              Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                pair.forEach { group ->
                  Row(
                    Modifier
                      .weight(1f)
                      .height(88.dp)
                      .clip(SEARCH_CARD_SHAPE)
                      .background(ink.copy(.075f))
                      .border(BorderStroke(1.dp, ink.copy(.10f)), SEARCH_CARD_SHAPE)
                      .clickable { openedAlbum = group }
                      .padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                  ) {
                    CarArt(group.coverUrl, 64.dp)
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                      CarText(group.name, 18, bold = true)
                      val sub = listOf(group.artist, trackCountLabel(group.tracks.size))
                        .filter { it.isNotBlank() }.joinToString(" · ")
                      CarText(sub, 14, muted = true)
                    }
                  }
                }
                if (pair.size == 1) Spacer(Modifier.weight(1f))
              }
            }
          }
        }
      }
    }
  }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FlowPillGrid(items: List<String>, onClick: (String) -> Unit) {
  FlowRow(
    modifier = Modifier.fillMaxWidth(),
    horizontalArrangement = Arrangement.spacedBy(10.dp),
    verticalArrangement = Arrangement.spacedBy(10.dp),
  ) {
    items.forEach { word ->
      CarPill(word, false) { onClick(word) }
    }
  }
}

private suspend fun fetchMoreTracks(sources: List<String>, keyword: String, page: Int): List<MusicTrack> =
  coroutineScope {
    sources.distinct().map { src ->
      async {
        try {
          withCarSearchPermit {
            AppGraph.musicSdkRegistry.get(src)?.searchMusic(keyword, page, 24)?.list.orEmpty()
          }
        } catch (ce: CancellationException) {
          throw ce
        } catch (_: Exception) {
          emptyList()
        }
      }
    }.awaitAll().flatten()
  }

private suspend fun fetchMorePlaylists(sources: List<String>, keyword: String, page: Int): List<SongListItem> =
  coroutineScope {
    sources.distinct().map { src ->
      async {
        try {
          withCarSearchPermit {
            AppGraph.musicSdkRegistry.get(src)?.searchSongLists(keyword, page, 16)?.list.orEmpty()
          }
        } catch (ce: CancellationException) {
          throw ce
        } catch (_: Exception) {
          emptyList()
        }
      }
    }.awaitAll().flatten()
  }
