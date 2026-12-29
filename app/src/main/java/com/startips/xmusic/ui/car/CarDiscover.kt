package com.startips.xmusic.ui.car

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.startips.xmusic.R
import com.startips.xmusic.core.AppGraph
import com.startips.xmusic.data.backup.BackupRepository
import com.startips.xmusic.data.car.CarDailyBoundPlaylist
import com.startips.xmusic.data.car.CarDailyMixStore
import com.startips.xmusic.data.car.filterAndSortPlaylists
import com.startips.xmusic.data.car.formatPlayCountBadge
import com.startips.xmusic.data.car.interleaveUniquePlaylists
import com.startips.xmusic.data.car.interleaveUniqueTracks
import com.startips.xmusic.data.car.pickDiverseBoards
import com.startips.xmusic.data.car.pickRandomFeaturedPlaylists
import com.startips.xmusic.data.car.withCarSearchPermit
import com.startips.xmusic.data.musicsdk.common.LeaderboardItem
import com.startips.xmusic.data.musicsdk.common.MusicTrack
import com.startips.xmusic.data.musicsdk.common.SongListItem
import com.startips.xmusic.data.script.UserApiStatus
import com.startips.xmusic.data.storage.fetchOnlinePlaylistFull
import com.startips.xmusic.data.storage.normalizePlaylistSourceListId
import com.startips.xmusic.playback.PlaybackUiState
import com.startips.xmusic.ui.components.list.sourceDisplayNameRes
import com.startips.xmusic.ui.components.m3e.LocalXmusicSnackbar
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.format.DateTimeFormatter

private data class MultiDiscoverState(
  val playlists: List<SongListItem> = emptyList(),
  val playlistsPage: Int = 1,
  val hasMorePlaylists: Boolean = true,
  val hotTracks: List<MusicTrack> = emptyList(),
  val boards: List<LeaderboardItem> = emptyList(),
  val loading: Boolean = true,
  val failed: Boolean = false,
)

private val CHART_CARD_TINTS = listOf(
  Color(0xFF3E8CA6),
  Color(0xFF6B5CC2),
  Color(0xFFC25874),
  Color(0xFF3A9B7E),
  Color(0xFFC77F42),
  Color(0xFF4B74C4),
)

private val MORE_CARD_SHAPE = RoundedCornerShape(18.dp)
private val CHART_CARD_SHAPE = RoundedCornerShape(20.dp)
private val SHORTCUT_CARD_SHAPE = RoundedCornerShape(22.dp)
private val HEAT_BADGE_SHAPE = RoundedCornerShape(10.dp)

@Composable
internal fun CarDiscover(
  state: PlaybackUiState,
  favorites: Set<String>,
  isActive: Boolean = true,
  modifier: Modifier,
  onSettings: () -> Unit,
) {
  val player = AppGraph.playbackManager
  val status by AppGraph.userApiRepository.status.collectAsStateWithLifecycle()
  val allSources = musicSources()
  val activeSources = remember(allSources) { allSources.take(3).ifEmpty { listOf("wy") } }
  val scope = rememberCoroutineScope()
  val ink = carInk()
  val dark = ink == Color.White

  var searching by rememberSaveable { mutableStateOf(false) }
  var showAllPlaylists by rememberSaveable { mutableStateOf(false) }
  var showDailyMix by rememberSaveable { mutableStateOf(false) }
  var playlistPlatformFilter by rememberSaveable { mutableStateOf<String?>(null) }
  var playlistSortByHeat by rememberSaveable { mutableStateOf(false) }
  var detailId by rememberSaveable { mutableStateOf<String?>(null) }
  var detailSource by rememberSaveable { mutableStateOf("") }
  var detailTitle by rememberSaveable { mutableStateOf("") }
  var detailIsChart by rememberSaveable { mutableStateOf(false) }
  var retry by remember { mutableIntStateOf(0) }
  var playlistShuffleSeed by remember { mutableLongStateOf(System.currentTimeMillis()) }

  var discover by remember(activeSources, retry) { mutableStateOf(MultiDiscoverState()) }
  var loadingMorePlaylists by remember(activeSources, retry) { mutableStateOf(false) }

  // Multi-platform SWR discovery loader: uses fresh disk/memory cache directly when available
  // (0 network calls), and limits concurrent refreshes via withCarSearchPermit to avoid 8295 IO storms.
  LaunchedEffect(activeSources, retry) {
    val cache = AppGraph.browseCacheRepository
    val forceRefresh = retry > 0

    // 1. Instant warm-start from disk/memory cache across sources (including hot tracks)
    val plLookups = activeSources.map { src ->
      src to runCatching { cache.readCachedSongList(src, "") }.getOrNull()
    }
    val boardLookups = activeSources.map { src ->
      src to runCatching { cache.readCachedLeaderboards(src) }.getOrNull()
    }
    val warmPlaylists = interleaveUniquePlaylists(plLookups.map { it.second?.data?.list.orEmpty() })
    val warmBoards = pickDiverseBoards(boardLookups.map { it.second?.data.orEmpty() }, maxCount = 12)
    val warmHotLookups = boardLookups.mapNotNull { (src, lookup) ->
      val list = lookup?.data.orEmpty()
      val hotBoard = list.firstOrNull {
        it.name.contains("热歌") || it.name.contains("飙升") || it.name.contains("热门")
      } ?: list.firstOrNull()
      hotBoard?.let { src to runCatching { cache.readCachedLeaderboardDetail(src, it.bangId) }.getOrNull() }
    }
    val warmHotTracks = interleaveUniqueTracks(
      warmHotLookups.map { it.second?.data?.list.orEmpty().take(12) },
      limit = 16,
    )

    val playlistsFresh = !forceRefresh && warmPlaylists.isNotEmpty() && plLookups.any { it.second?.isStale == false }
    val boardsFresh = !forceRefresh && warmBoards.isNotEmpty() && boardLookups.any { it.second?.isStale == false }
    val hotFresh = !forceRefresh && warmHotTracks.isNotEmpty() && warmHotLookups.any { it.second?.isStale == false }

    if (warmPlaylists.isNotEmpty() || warmBoards.isNotEmpty() || warmHotTracks.isNotEmpty()) {
      discover = discover.copy(
        playlists = warmPlaylists,
        boards = warmBoards,
        hotTracks = warmHotTracks,
        loading = !(playlistsFresh && boardsFresh && hotFresh),
      )
    }
    if (playlistsFresh && boardsFresh && hotFresh) {
      return@LaunchedEffect
    }

    // 2. Refresh only missing or stale sections using bounded concurrency
    try {
      coroutineScope {
        val plDeferred: List<Deferred<List<SongListItem>>>? =
          if (playlistsFresh) null else activeSources.map { src ->
            async {
              try {
                withCarSearchPermit { cache.fetchSongListPage(src, "", 1).list }
              } catch (ce: CancellationException) {
                throw ce
              } catch (_: Exception) {
                emptyList()
              }
            }
          }
        val boardDeferred: List<Deferred<Pair<String, List<LeaderboardItem>>>>? =
          if (boardsFresh) null else activeSources.map { src ->
            async {
              try {
                src to withCarSearchPermit { cache.fetchLeaderboards(src) }
              } catch (ce: CancellationException) {
                throw ce
              } catch (_: Exception) {
                src to emptyList()
              }
            }
          }

        val freshPlaylists = plDeferred?.awaitAll()?.let(::interleaveUniquePlaylists).orEmpty()
        val boardPairs = boardDeferred?.awaitAll() ?: boardLookups.map { it.first to it.second?.data.orEmpty() }
        val freshBoards = if (boardsFresh) discover.boards else pickDiverseBoards(boardPairs.map { it.second }, maxCount = 12)

        discover = discover.copy(
          playlists = freshPlaylists.ifEmpty { discover.playlists },
          boards = freshBoards.ifEmpty { discover.boards },
          loading = !hotFresh && (freshPlaylists.isEmpty() && freshBoards.isEmpty() && discover.playlists.isEmpty()),
          failed = freshPlaylists.isEmpty() && freshBoards.isEmpty() && discover.playlists.isEmpty(),
        )

        if (!hotFresh) {
          val hotTrackBatches = boardPairs.mapNotNull { (src, list) ->
            val hotBoard = list.firstOrNull {
              it.name.contains("热歌") || it.name.contains("飙升") || it.name.contains("热门")
            } ?: list.firstOrNull()
            hotBoard?.let { src to it.bangId }
          }.take(3).map { (src, bangId) ->
            async {
              try {
                withCarSearchPermit { cache.fetchLeaderboardDetail(src, bangId).list.take(12) }
              } catch (ce: CancellationException) {
                throw ce
              } catch (_: Exception) {
                emptyList()
              }
            }
          }.awaitAll()

          val mergedHotTracks = interleaveUniqueTracks(hotTrackBatches, limit = 16)
          discover = discover.copy(
            hotTracks = mergedHotTracks.ifEmpty { discover.hotTracks },
            loading = false,
          )
        } else {
          discover = discover.copy(loading = false)
        }
      }
    } catch (ce: CancellationException) {
      throw ce
    } catch (_: Exception) {
      discover = discover.copy(loading = false, failed = discover.playlists.isEmpty())
    }
  }

  fun loadNextPlaylistPage(onlySource: String? = null) {
    if (loadingMorePlaylists) return
    val targetSources = if (!onlySource.isNullOrBlank()) listOf(onlySource) else activeSources
    if (onlySource.isNullOrBlank() && !discover.hasMorePlaylists) return
    loadingMorePlaylists = true
    val nextPage = if (onlySource.isNullOrBlank()) discover.playlistsPage + 1 else {
      val existingCount = discover.playlists.count { it.source.equals(onlySource, ignoreCase = true) }
      (existingCount / 20) + 1
    }
    val cache = AppGraph.browseCacheRepository
    scope.launch {
      try {
        val batches = coroutineScope {
          targetSources.map { src ->
            async {
              try {
                withCarSearchPermit { cache.fetchSongListPage(src, "", nextPage).list }
              } catch (ce: CancellationException) {
                throw ce
              } catch (_: Exception) {
                emptyList()
              }
            }
          }.awaitAll()
        }
        val freshInterleaved = interleaveUniquePlaylists(batches)
        val existingKeys = discover.playlists.mapTo(HashSet()) { "${it.source}|${it.id}" }
        val existingNames = discover.playlists.mapTo(HashSet()) { it.name.trim().lowercase() }
        val newlyAdded = freshInterleaved.filter { item ->
          existingKeys.add("${item.source}|${item.id}") &&
            (item.name.isBlank() || existingNames.add(item.name.trim().lowercase()))
        }
        discover = discover.copy(
          playlists = discover.playlists + newlyAdded,
          playlistsPage = if (onlySource.isNullOrBlank() && newlyAdded.isNotEmpty()) nextPage else discover.playlistsPage,
          hasMorePlaylists = if (onlySource.isNullOrBlank()) newlyAdded.isNotEmpty() else discover.hasMorePlaylists,
        )
      } finally {
        loadingMorePlaylists = false
      }
    }
  }

  // When filtering by a platform in "All Playlists" that wasn't fetched yet, load its page 1 on demand.
  LaunchedEffect(showAllPlaylists, playlistPlatformFilter) {
    val src = playlistPlatformFilter
    if (showAllPlaylists && !src.isNullOrBlank() && discover.playlists.none { it.source.equals(src, ignoreCase = true) }) {
      loadNextPlaylistPage(onlySource = src)
    }
  }

  Column(modifier, verticalArrangement = Arrangement.spacedBy(10.dp)) {
    if (searching) {
      CarSearchPanel(state, favorites, isActive = isActive) { searching = false }
      return@Column
    }

    if (showDailyMix) {
      BackHandler(enabled = isActive) { showDailyMix = false }
      CarDailyRecommendView(
        currentTrackId = state.currentTrack?.id,
        favorites = favorites,
        fallbackHotTracks = discover.hotTracks,
        onBack = { showDailyMix = false },
      )
      return@Column
    }

    val openId = detailId
    if (openId != null) {
      BackHandler(enabled = isActive) { detailId = null }
      CarOnlineDetailView(
        title = detailTitle,
        source = detailSource,
        id = openId,
        isChart = detailIsChart,
        currentTrackId = state.currentTrack?.id,
        favorites = favorites,
        onBack = { detailId = null },
      )
      return@Column
    }

    if (showAllPlaylists) {
      BackHandler(enabled = isActive) { showAllPlaylists = false }
      BrowseHeader(stringResource(R.string.car_shell_featured), back = { showAllPlaylists = false })
      // Sort (default / by heat) + Platform filter bar
      Row(
        Modifier
          .fillMaxWidth()
          .horizontalScroll(rememberScrollState()),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
      ) {
        CarPill(stringResource(R.string.car_discover_sort_default), !playlistSortByHeat) {
          playlistSortByHeat = false
        }
        CarPill(stringResource(R.string.car_discover_sort_heat), playlistSortByHeat) {
          playlistSortByHeat = true
        }
        Box(Modifier.width(1.dp).height(28.dp).background(ink.copy(.18f)))
        CarPill(stringResource(R.string.car_discover_all_platforms), playlistPlatformFilter == null) {
          playlistPlatformFilter = null
        }
        allSources.forEach { src ->
          CarPill(stringResource(sourceDisplayNameRes(src)), playlistPlatformFilter == src) {
            playlistPlatformFilter = src
          }
        }
      }
      val visiblePlaylists = remember(discover.playlists, playlistPlatformFilter, playlistSortByHeat) {
        filterAndSortPlaylists(discover.playlists, playlistPlatformFilter, playlistSortByHeat)
      }
      val playlistRows = remember(visiblePlaylists) { visiblePlaylists.chunked(5) }
      if (loadingMorePlaylists && visiblePlaylists.isEmpty()) {
        LinearProgressIndicator(Modifier.fillMaxWidth())
      }
      LazyColumn(Modifier.weight(1f).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        items(playlistRows, key = { row -> row.joinToString("|") { "${it.source}:${it.id}" } }) { rowItems ->
          Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            rowItems.forEach { entry ->
              PlaylistCard(entry, Modifier.weight(1f)) {
                detailTitle = entry.name
                detailSource = entry.source
                detailId = entry.id
                detailIsChart = false
              }
            }
            repeat(5 - rowItems.size) { Spacer(Modifier.weight(1f)) }
          }
        }
        if (discover.hasMorePlaylists || playlistPlatformFilter != null) {
          item(key = "all_playlists_load_more") {
            Box(Modifier.fillMaxWidth().padding(vertical = 8.dp), contentAlignment = Alignment.Center) {
              CarPill(
                label = stringResource(if (loadingMorePlaylists) R.string.car_shell_loading else R.string.car_shell_load_more),
                selected = false,
                enabled = !loadingMorePlaylists,
                onClick = { loadNextPlaylistPage(onlySource = playlistPlatformFilter) },
              )
            }
          }
        }
      }
      return@Column
    }

    BrowseHeader(
      title = stringResource(R.string.car_shell_discover),
      onRefresh = {
        playlistShuffleSeed = System.currentTimeMillis()
        retry++
      },
      search = { searching = true },
    )

    val featuredPlaylists = remember(discover.playlists, playlistShuffleSeed) {
      pickRandomFeaturedPlaylists(discover.playlists, playlistShuffleSeed, limit = 20)
    }
    val featuredColumns = remember(featuredPlaylists) { featuredPlaylists.chunked(2) }
    val hotTrackPairs = remember(discover.hotTracks) { discover.hotTracks.chunked(2) }
    LazyColumn(
      modifier = Modifier.weight(1f).fillMaxWidth(),
      verticalArrangement = Arrangement.spacedBy(14.dp),
      contentPadding = PaddingValues(bottom = 12.dp),
    ) {
      // Zone 1: 4 Quick-action Hero Cards (Daily Mix + Resume + Radio + Favorites)
      item(key = "discover_shortcuts") {
        ShortcutRow(state, status, player, dark, onOpenDailyMix = { showDailyMix = true })
      }

      if (status !is UserApiStatus.Ready) {
        item(key = "discover_no_source") {
          CarPill(stringResource(R.string.car_shell_no_source), false, onClick = onSettings)
        }
      }

      if (discover.loading && discover.playlists.isEmpty() && discover.boards.isEmpty()) {
        item(key = "discover_loading") { LinearProgressIndicator(Modifier.fillMaxWidth()) }
      }
      if (discover.failed) {
        item(key = "discover_failed") {
          CarPill(stringResource(R.string.car_shell_failed), false) { retry++ }
        }
      }

      // Zone 2: Curated Multi-platform Charts (right below Discover shortcuts, above Featured Playlists)
      if (discover.boards.isNotEmpty()) {
        item(key = "discover_boards") {
          Column(Modifier.padding(top = 4.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            CarText(stringResource(R.string.car_shell_charts), 21, bold = true)
            LazyRow(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
              items(discover.boards.size, key = { idx ->
                val b = discover.boards[idx]
                "${b.source}|${b.bangId}"
              }) { idx ->
                val board = discover.boards[idx]
                val tint = CHART_CARD_TINTS[idx % CHART_CARD_TINTS.size]
                val gradStart = if (dark) tint.copy(.38f) else tint.copy(.22f)
                val gradEnd = if (dark) tint.copy(.14f) else tint.copy(.08f)
                Row(
                  Modifier
                    .width(196.dp)
                    .height(78.dp)
                    .clip(CHART_CARD_SHAPE)
                    .background(Brush.linearGradient(listOf(gradStart, gradEnd)))
                    .border(BorderStroke(1.dp, ink.copy(if (dark) .16f else .10f)), CHART_CARD_SHAPE)
                    .clickable {
                      detailTitle = board.name
                      detailSource = board.source
                      detailId = board.bangId
                      detailIsChart = true
                    }
                    .padding(horizontal = 18.dp),
                  verticalAlignment = Alignment.CenterVertically,
                ) {
                  CarText(board.name, 17, bold = true, modifier = Modifier.weight(1f))
                  Icon(Icons.Rounded.PlayArrow, null, Modifier.size(24.dp), tint = ink.copy(.82f))
                }
              }
            }
          }
        }
      }

      // Zone 3: Multi-platform Featured Playlists — 2 rows, randomized each session / shuffle
      if (featuredColumns.isNotEmpty()) {
        item(key = "discover_playlists") {
          Column(Modifier.padding(top = 4.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(
              Modifier.fillMaxWidth(),
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
              CarText(stringResource(R.string.car_shell_featured), 21, bold = true, modifier = Modifier.weight(1f))
              CarPill(stringResource(R.string.car_discover_daily_refresh), false) {
                playlistShuffleSeed = System.currentTimeMillis()
                if (discover.playlists.size < 24 && discover.hasMorePlaylists && !loadingMorePlaylists) {
                  loadNextPlaylistPage()
                }
              }
              CarPill(stringResource(R.string.car_discover_view_all), false) { showAllPlaylists = true }
            }
            LazyRow(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
              items(
                items = featuredColumns,
                key = { col -> col.joinToString("|") { "${it.source}:${it.id}" } },
              ) { col ->
                Column(
                  Modifier.width(152.dp),
                  verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                  col.forEach { entry ->
                    PlaylistCard(entry, Modifier.fillMaxWidth()) {
                      detailTitle = entry.name
                      detailSource = entry.source
                      detailId = entry.id
                      detailIsChart = false
                    }
                  }
                }
              }
              if (discover.hasMorePlaylists) {
                item(key = "load_more_playlists") {
                  Column(
                    Modifier
                      .width(132.dp)
                      .height(318.dp)
                      .clip(MORE_CARD_SHAPE)
                      .background(ink.copy(if (dark) .09f else .07f))
                      .border(BorderStroke(1.dp, ink.copy(.12f)), MORE_CARD_SHAPE)
                      .clickable(enabled = !loadingMorePlaylists, onClick = ::loadNextPlaylistPage),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterVertically),
                  ) {
                    Icon(Icons.Rounded.Add, null, Modifier.size(34.dp))
                    CarText(
                      stringResource(if (loadingMorePlaylists) R.string.car_shell_loading else R.string.car_shell_load_more),
                      15,
                      muted = true,
                    )
                  }
                }
              }
            }
          }
        }
      }

      // Zone 4: Multi-platform Hot Songs
      if (hotTrackPairs.isNotEmpty()) {
        item(key = "discover_hot_header") {
          Row(
            Modifier.fillMaxWidth().padding(top = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
          ) {
            CarText(stringResource(R.string.car_discover_hot_songs), 21, bold = true, modifier = Modifier.weight(1f))
            CarPill(stringResource(R.string.car_shell_all), true) {
              player.playTrack(discover.hotTracks.first(), discover.hotTracks)
            }
          }
        }
        itemsIndexed(
          items = hotTrackPairs,
          key = { _, pair -> "hot_" + pair.joinToString("|") { "${it.source}:${it.id}" } },
        ) { rowIdx, pair ->
          Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            pair.forEachIndexed { colIdx, song ->
              Box(Modifier.weight(1f)) {
                CarTrackRow(
                  track = song,
                  playing = song.id == state.currentTrack?.id,
                  favorite = song.id in favorites,
                  rank = rowIdx * 2 + colIdx + 1,
                ) {
                  player.playTrack(song, discover.hotTracks)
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

@Composable
internal fun CarOnlineDetailView(
  title: String,
  source: String,
  id: String,
  isChart: Boolean,
  currentTrackId: String?,
  favorites: Set<String>,
  onBack: () -> Unit,
) {
  val cache = AppGraph.browseCacheRepository
  val scope = rememberCoroutineScope()
  var tracks by remember(source, id, isChart) { mutableStateOf<List<MusicTrack>>(emptyList()) }
  var page by remember(source, id, isChart) { mutableIntStateOf(1) }
  var hasMore by remember(source, id, isChart) { mutableStateOf(false) }
  var loading by remember(source, id, isChart) { mutableStateOf(true) }
  var loadingMore by remember(source, id, isChart) { mutableStateOf(false) }
  var failed by remember(source, id, isChart) { mutableStateOf(false) }
  var retry by remember { mutableIntStateOf(0) }

  LaunchedEffect(source, id, isChart, retry) {
    loading = true
    failed = false
    val cached = runCatching {
      if (isChart) cache.readCachedLeaderboardDetail(source, id)?.data?.list
      else cache.readCachedSongListDetail(source, id)?.data?.list
    }.getOrNull().orEmpty()
    if (cached.isNotEmpty()) tracks = cached
    try {
      if (isChart) {
        val res = cache.fetchLeaderboardDetailPage(source, id, page = 1)
        tracks = res.data.list
        page = res.data.page
        hasMore = res.hasMore
      } else {
        val res = cache.fetchSongListDetailPage(source, id, page = 1)
        tracks = res.data.list
        page = res.data.page
        hasMore = res.hasMore
      }
      loading = false
    } catch (ce: CancellationException) {
      throw ce
    } catch (_: Exception) {
      loading = false
      failed = true
    }
  }

  Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
    Row(
      Modifier.fillMaxWidth().height(64.dp),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
      CarAction(Icons.AutoMirrored.Rounded.ArrowBack, R.string.car_shell_back, 62.dp, onClick = onBack)
      CarText(title, 26, bold = true, modifier = Modifier.weight(1f))
      if (tracks.isNotEmpty()) {
        CarPill(stringResource(R.string.car_shell_all), true) {
          AppGraph.playbackManager.playTrack(tracks.first(), tracks)
        }
      }
    }
    if (loading && tracks.isEmpty()) LinearProgressIndicator(Modifier.fillMaxWidth())
    if (failed) {
      val msg = if (tracks.isEmpty()) R.string.car_shell_failed else R.string.car_shell_offline
      CarPill(stringResource(msg), false) { retry++ }
    }
    if (tracks.isEmpty() && !loading && !failed) {
      Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
        CarText(stringResource(R.string.car_shell_empty), 20, muted = true)
      }
    } else if (tracks.isNotEmpty()) {
      LazyColumn(Modifier.weight(1f).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        items(tracks, key = { "${it.source}|${it.id}" }) { song ->
          CarTrackRow(song, song.id == currentTrackId, song.id in favorites) {
            AppGraph.playbackManager.playTrack(song, tracks)
          }
        }
        if (hasMore) {
          item(key = "detail_load_more") {
            Box(Modifier.fillMaxWidth().padding(vertical = 12.dp), contentAlignment = Alignment.Center) {
              CarPill(
                label = stringResource(if (loadingMore) R.string.car_shell_loading else R.string.car_shell_load_more),
                selected = false,
                enabled = !loadingMore,
              ) {
                loadingMore = true
                val nextPage = page + 1
                scope.launch {
                  try {
                    if (isChart) {
                      val res = cache.fetchLeaderboardDetailPage(source, id, page = nextPage)
                      tracks = res.data.list
                      page = res.data.page
                      hasMore = res.hasMore
                    } else {
                      val res = cache.fetchSongListDetailPage(source, id, page = nextPage)
                      tracks = res.data.list
                      page = res.data.page
                      hasMore = res.hasMore
                    }
                  } catch (ce: CancellationException) {
                    throw ce
                  } catch (_: Exception) {
                    failed = true
                  } finally {
                    loadingMore = false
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
private fun CarDailyRecommendView(
  currentTrackId: String?,
  favorites: Set<String>,
  fallbackHotTracks: List<MusicTrack>,
  onBack: () -> Unit,
) {
  val todayKey = remember { LocalDate.now().toString() }
  val todayLabel = remember { LocalDate.now().format(DateTimeFormatter.ofPattern("MM/dd")) }
  val bound by CarDailyMixStore.boundPlaylist.collectAsStateWithLifecycle()
  val snackbar = LocalXmusicSnackbar.current
  val resources = LocalResources.current
  val scope = rememberCoroutineScope()

  var refreshSeq by remember { mutableIntStateOf(0) }
  var showBindDialog by remember { mutableStateOf(false) }
  var tracks by remember {
    mutableStateOf(CarDailyMixStore.peekFreshTracksForToday(todayKey).orEmpty())
  }
  var loading by remember { mutableStateOf(tracks.isEmpty()) }
  var failed by remember { mutableStateOf(false) }

  LaunchedEffect(todayKey, bound?.bindingKey, refreshSeq) {
    CarDailyMixStore.ensureHydrated()
    val currentBound = CarDailyMixStore.boundPlaylist.value
    val forceRefresh = refreshSeq > 0
    if (!forceRefresh) {
      val fresh = CarDailyMixStore.peekFreshTracksForToday(todayKey)
      if (!fresh.isNullOrEmpty()) {
        tracks = fresh
        loading = false
        failed = false
        return@LaunchedEffect
      }
    }
    loading = true
    failed = false
    try {
      if (currentBound != null) {
        val (resolvedName, freshTracks) = CarDailyMixStore.fetchBoundPlaylistTracks(currentBound)
        if (freshTracks.isNotEmpty()) {
          val updated = if (resolvedName != currentBound.name) currentBound.copy(name = resolvedName) else currentBound
          CarDailyMixStore.saveBindingAndTracks(updated, freshTracks, dateKey = todayKey)
          tracks = freshTracks
          if (forceRefresh) {
            snackbar?.show(resources.getString(R.string.car_library_refreshed, updated.name, freshTracks.size))
          }
        } else {
          failed = tracks.isEmpty()
          if (forceRefresh) snackbar?.show(resources.getString(R.string.car_library_refresh_failed))
        }
      } else {
        val excludeIds = if (forceRefresh) tracks.mapTo(HashSet()) { it.id } else emptySet()
        val batch = AppGraph.privateRadioEngine.generateBatch(
          batchSize = 24,
          excludeTrackIds = excludeIds,
        ).tracks
        val resolved = batch.ifEmpty {
          if (forceRefresh && fallbackHotTracks.size > 1) fallbackHotTracks.shuffled() else fallbackHotTracks
        }
        if (resolved.isNotEmpty()) {
          CarDailyMixStore.saveTodayTracks(resolved, dateKey = todayKey)
          tracks = resolved
        } else {
          failed = tracks.isEmpty()
        }
      }
    } catch (ce: CancellationException) {
      throw ce
    } catch (_: Exception) {
      if (currentBound == null && fallbackHotTracks.isNotEmpty() && tracks.isEmpty()) {
        tracks = fallbackHotTracks
      } else {
        failed = tracks.isEmpty()
        if (forceRefresh) snackbar?.show(resources.getString(R.string.car_library_refresh_failed))
      }
    } finally {
      loading = false
    }
  }

  if (showBindDialog) {
    CarBindDailyPlaylistDialog(
      currentBound = bound,
      onBound = { binding, fetchedTracks ->
        showBindDialog = false
        scope.launch {
          CarDailyMixStore.saveBindingAndTracks(binding, fetchedTracks, dateKey = todayKey)
          tracks = fetchedTracks
          failed = false
          loading = false
          snackbar?.show(
            resources.getString(R.string.car_discover_daily_bind_success, binding.name, fetchedTracks.size),
          )
        }
      },
      onUnbind = {
        showBindDialog = false
        scope.launch {
          CarDailyMixStore.clearBinding()
          tracks = emptyList()
          refreshSeq++
          snackbar?.show(resources.getString(R.string.car_discover_daily_unbind_success))
        }
      },
      onDismiss = { showBindDialog = false },
    )
  }

  val ink = carInk()
  Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
    Row(
      Modifier.fillMaxWidth().height(64.dp),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
      CarAction(Icons.AutoMirrored.Rounded.ArrowBack, R.string.car_shell_back, 62.dp, onClick = onBack)
      Column(Modifier.weight(1f)) {
        CarText("${stringResource(R.string.car_discover_daily)} · $todayLabel", 25, bold = true)
        if (bound != null) {
          CarText(stringResource(R.string.car_discover_daily_bound, bound!!.name), 14, muted = true)
        }
      }
      Row(
        Modifier
          .clip(CircleShape)
          .background(ink.copy(.10f))
          .border(BorderStroke(1.dp, ink.copy(.14f)), CircleShape)
          .clickable { showBindDialog = true }
          .heightIn(min = 52.dp)
          .padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(7.dp),
      ) {
        Icon(Icons.Rounded.Link, null, Modifier.size(21.dp), tint = ink)
        CarText(
          stringResource(if (bound != null) R.string.car_discover_daily_change_bind else R.string.car_discover_daily_bind),
          16,
          bold = true,
        )
      }
      Row(
        Modifier
          .clip(CircleShape)
          .background(ink.copy(.10f))
          .border(BorderStroke(1.dp, ink.copy(.14f)), CircleShape)
          .clickable(enabled = !loading) { refreshSeq++ }
          .heightIn(min = 52.dp)
          .padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(7.dp),
      ) {
        Icon(Icons.Rounded.Refresh, null, Modifier.size(21.dp), tint = ink)
        CarText(
          stringResource(if (bound != null) R.string.car_library_refresh else R.string.car_discover_daily_refresh),
          16,
          bold = true,
        )
      }
      if (tracks.isNotEmpty()) {
        CarPill(stringResource(R.string.car_shell_all), true) {
          AppGraph.playbackManager.playTrack(tracks.first(), tracks)
        }
      }
    }
    if (loading) LinearProgressIndicator(Modifier.fillMaxWidth())
    if (failed && tracks.isEmpty()) {
      CarPill(stringResource(R.string.car_shell_failed), false) { refreshSeq++ }
    } else if (tracks.isNotEmpty()) {
      CarTracks(tracks, currentTrackId, favorites)
    }
  }
}

@Composable
private fun CarBindDailyPlaylistDialog(
  currentBound: CarDailyBoundPlaylist?,
  onBound: (CarDailyBoundPlaylist, List<MusicTrack>) -> Unit,
  onUnbind: () -> Unit,
  onDismiss: () -> Unit,
) {
  val scope = rememberCoroutineScope()
  val resources = LocalResources.current
  val sources = AppGraph.musicSdkRegistry.orderedSources
  var selectedSource by remember { mutableStateOf(currentBound?.source?.takeIf { it in sources } ?: sources.firstOrNull() ?: "wy") }
  var input by remember { mutableStateOf(currentBound?.rawInput.orEmpty()) }
  var binding by remember { mutableStateOf(false) }
  var errorText by remember { mutableStateOf<String?>(null) }

  AlertDialog(
    onDismissRequest = { if (!binding) onDismiss() },
    title = { Text(stringResource(R.string.car_discover_daily_bind_title)) },
    text = {
      Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(stringResource(R.string.car_discover_daily_bind_tip), style = MaterialTheme.typography.bodySmall)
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
        if (currentBound != null) {
          OutlinedButton(
            onClick = onUnbind,
            enabled = !binding,
            modifier = Modifier.fillMaxWidth().height(46.dp),
          ) {
            Text(stringResource(R.string.car_discover_daily_unbind))
          }
        }
      }
    },
    confirmButton = {
      Button(
        enabled = !binding && input.isNotBlank(),
        onClick = {
          val clean = input.trim()
          val src = BackupRepository.detectSourceFromPlaylistInput(clean, selectedSource)
          binding = true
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
              if (fetched.tracks.isEmpty()) {
                throw IllegalStateException(resources.getString(R.string.car_library_import_failed))
              }
              val title = fetched.info?.name?.trim()?.takeIf { it.isNotEmpty() } ?: normalizedId
              CarDailyBoundPlaylist(
                source = src,
                sourceListId = normalizedId,
                rawInput = clean,
                name = title,
              ) to fetched.tracks
            }.onSuccess { (boundPl, fetchedTracks) ->
              binding = false
              onBound(boundPl, fetchedTracks)
            }.onFailure { err ->
              binding = false
              errorText = err.message ?: resources.getString(R.string.car_library_import_failed)
            }
          }
        },
      ) {
        Text(stringResource(if (binding) R.string.car_shell_loading else R.string.common_confirm))
      }
    },
    dismissButton = {
      TextButton(enabled = !binding, onClick = onDismiss) {
        Text(stringResource(R.string.car_shell_close))
      }
    },
  )
}

@Composable
private fun ShortcutRow(
  state: PlaybackUiState,
  status: UserApiStatus,
  player: com.startips.xmusic.playback.PlaybackManager,
  dark: Boolean,
  onOpenDailyMix: () -> Unit,
) {
  val library = AppGraph.playlistRepository
  val liked by library.favoriteTracks.collectAsStateWithLifecycle()
  val recent by library.recentTracks.collectAsStateWithLifecycle()
  val boundDaily by CarDailyMixStore.boundPlaylist.collectAsStateWithLifecycle()
  LaunchedEffect(Unit) { CarDailyMixStore.ensureHydrated() }
  Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
    Shortcut(
      R.string.car_discover_daily,
      boundDaily?.name ?: stringResource(R.string.car_discover_daily_sub),
      Color(0xFFD9843B),
      dark = dark,
      enabled = status is UserApiStatus.Ready,
      onClick = onOpenDailyMix,
    )
    Shortcut(
      R.string.car_shell_resume,
      state.currentTrack?.name ?: recent.firstOrNull()?.name.orEmpty(),
      Color(0xFF3596AF),
      dark = dark,
      enabled = state.currentTrack != null || recent.isNotEmpty(),
    ) {
      if (state.currentTrack == null) recent.firstOrNull()?.let { player.playTrack(it, recent) }
      else if (!state.isPlaying) player.togglePlayPause()
    }
    Shortcut(
      R.string.car_shell_radio,
      state.privateRadioError.orEmpty(),
      Color(0xFF7263BF),
      dark = dark,
      enabled = !state.privateRadioLoading && status is UserApiStatus.Ready,
    ) { player.togglePrivateRadio() }
    Shortcut(
      R.string.car_shell_favorites,
      trackCountLabel(liked.size),
      Color(0xFFCA5570),
      dark = dark,
      enabled = liked.isNotEmpty(),
    ) { liked.firstOrNull()?.let { player.playTrack(it, liked) } }
  }
}

@Composable
private fun PlaylistCard(entry: SongListItem, modifier: Modifier = Modifier, onClick: () -> Unit) {
  val heatBadge = remember(entry.playCount) { formatPlayCountBadge(entry.playCount) }
  Column(modifier.clickable(onClick = onClick), verticalArrangement = Arrangement.spacedBy(7.dp)) {
    Box(Modifier.fillMaxWidth().aspectRatio(1f)) {
      CarArt(entry.img, side = 152.dp, modifier = Modifier.fillMaxSize())
      if (heatBadge != null) {
        Row(
          Modifier
            .align(Alignment.TopEnd)
            .padding(7.dp)
            .clip(HEAT_BADGE_SHAPE)
            .background(Color(0xA80A1018))
            .padding(horizontal = 7.dp, vertical = 3.dp),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(2.dp),
        ) {
          Icon(Icons.Rounded.PlayArrow, null, Modifier.size(14.dp), tint = Color.White)
          Text(
            text = heatBadge,
            color = Color.White,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
          )
        }
      }
    }
    CarText(entry.name, 15, bold = true)
  }
}

@Composable
private fun RowScope.Shortcut(
  label: Int,
  subtitle: String,
  color: Color,
  dark: Boolean,
  enabled: Boolean,
  onClick: () -> Unit,
) {
  val ink = carInk()
  val startAlpha = if (dark) .40f else .24f
  val endAlpha = if (dark) .14f else .08f
  Row(
    Modifier
      .weight(1f)
      .height(82.dp)
      .clip(SHORTCUT_CARD_SHAPE)
      .background(Brush.linearGradient(listOf(color.copy(startAlpha), color.copy(endAlpha))))
      .border(BorderStroke(1.dp, ink.copy(if (dark) .16f else .10f)), SHORTCUT_CARD_SHAPE)
      .clickable(enabled = enabled, onClick = onClick)
      .padding(horizontal = 16.dp),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Column(Modifier.weight(1f)) {
      CarText(stringResource(label), 19, bold = true, muted = !enabled)
      if (subtitle.isNotBlank()) CarText(subtitle, 15, muted = true)
    }
    if (enabled) Icon(Icons.Rounded.PlayArrow, null, Modifier.size(30.dp))
  }
}
