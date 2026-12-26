package com.startips.xmusic.ui.car

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.startips.xmusic.R
import com.startips.xmusic.core.AppGraph
import com.startips.xmusic.data.musicsdk.common.LeaderboardItem
import com.startips.xmusic.data.musicsdk.common.MusicTrack
import com.startips.xmusic.data.musicsdk.common.SongListItem
import com.startips.xmusic.data.script.UserApiStatus
import com.startips.xmusic.playback.PlaybackUiState
import kotlinx.coroutines.CancellationException

private data class Section<T>(val items: List<T> = emptyList(), val loading: Boolean = true, val failed: Boolean = false)

// Cache, network and error state are independent per section. No prefetch on the player page.
@Composable
private fun <T> cachedSection(
  cacheKey: String, read: suspend () -> List<T>?, fetch: suspend () -> List<T>,
): Section<T> = key(cacheKey) {
  val result by produceState(Section<T>()) {
    try {
      val cached = read().orEmpty()
      if (cached.isNotEmpty()) value = Section(cached, loading = true)
      val fresh = fetch()
      value = Section(fresh.ifEmpty { cached }, loading = false, failed = fresh.isEmpty() && cached.isNotEmpty())
    } catch (e: CancellationException) {
      throw e
    } catch (_: Exception) {
      value = value.copy(loading = false, failed = true)
    }
  }
  result
}

@Composable
private fun SectionInfo(section: Section<*>, retry: () -> Unit) {
  if (section.loading && section.items.isEmpty()) LinearProgressIndicator(Modifier.fillMaxWidth())
  if (section.failed) {
    val message = if (section.items.isEmpty()) R.string.car_shell_failed else R.string.car_shell_offline
    CarPill(stringResource(message), false, onClick = retry)
  }
}

@Composable
internal fun CarDiscover(
  state: PlaybackUiState, favorites: Set<String>, preview: Boolean,
  modifier: Modifier, onSettings: () -> Unit,
) {
  val player = AppGraph.playbackManager
  val library = AppGraph.playlistRepository
  val status by AppGraph.userApiRepository.status.collectAsStateWithLifecycle()
  val liked by library.favoriteTracks.collectAsStateWithLifecycle()
  val recent by library.recentTracks.collectAsStateWithLifecycle()
  val downloaded by library.downloadedTracks.collectAsStateWithLifecycle()
  val source = musicSources().firstOrNull() ?: "wy"
  val cache = AppGraph.browseCacheRepository
  var searching by rememberSaveable { mutableStateOf(false) }
  var detailId by rememberSaveable { mutableStateOf<String?>(null) }
  var detailSource by rememberSaveable { mutableStateOf("") }
  var title by rememberSaveable { mutableStateOf("") }
  var chart by rememberSaveable { mutableStateOf(false) }
  var retry by remember { mutableIntStateOf(0) }
  val id = detailId
  Column(modifier, verticalArrangement = Arrangement.spacedBy(10.dp)) {
    if (searching && preview) {
      CarSearchPanel(state, favorites) { searching = false }
      return@Column
    }
    if (id != null && preview) {
      BackHandler { detailId = null }
      BrowseHeader(title, back = { detailId = null })
      val songs = cachedSection<MusicTrack>("$detailSource/$chart/$id/$retry", read = {
        if (chart) cache.readCachedLeaderboardDetail(detailSource, id)?.data?.list
        else cache.readCachedSongListDetail(detailSource, id)?.data?.list
      }, fetch = {
        if (chart) cache.fetchLeaderboardDetail(detailSource, id).list
        else cache.fetchSongListDetail(detailSource, id).list
      })
      SectionInfo(songs) { retry++ }
      if (songs.items.isNotEmpty() || (!songs.loading && !songs.failed)) {
        CarTracks(songs.items, state.currentTrack?.id, favorites)
      }
      return@Column
    }
    BrowseHeader(stringResource(R.string.car_shell_discover), search = if (preview) ({ searching = true }) else null)
    Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(16.dp)) {
      Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        Shortcut(R.string.car_shell_resume, state.currentTrack?.name ?: recent.firstOrNull()?.name.orEmpty(), Color(0xFF3596AF),
          enabled = state.currentTrack != null || recent.isNotEmpty()) {
          if (state.currentTrack == null) recent.firstOrNull()?.let { player.playTrack(it, recent) }
          else if (!state.isPlaying) player.togglePlayPause()
        }
        Shortcut(R.string.car_shell_radio, state.privateRadioError.orEmpty(), Color(0xFF7263BF),
          enabled = !state.privateRadioLoading && status is UserApiStatus.Ready) { player.togglePrivateRadio() }
        Shortcut(R.string.car_shell_favorites, trackCountLabel(liked.size), Color(0xFFCA5570),
          enabled = liked.isNotEmpty()) { liked.firstOrNull()?.let { player.playTrack(it, liked) } }
      }
      if (!preview) {
        CarText(stringResource(R.string.car_shell_downloads), 21, bold = true)
        downloaded.take(6).forEach { song ->
          CarTrackRow(song, song.id == state.currentTrack?.id, song.id in favorites) { player.playTrack(song, downloaded) }
        }
        return@Column
      }
      if (status !is UserApiStatus.Ready) {
        CarPill(stringResource(R.string.car_shell_no_source), false, onClick = onSettings)
      }
      val featured = cachedSection<SongListItem>("$source/list/$retry",
        read = { cache.readCachedSongList(source, "")?.data?.list },
        fetch = { cache.fetchSongListPage(source, "", 1).list })
      val boards = cachedSection<LeaderboardItem>("$source/board/$retry",
        read = { cache.readCachedLeaderboards(source)?.data },
        fetch = { cache.fetchLeaderboards(source) })
      CarText(stringResource(R.string.car_shell_featured), 21, bold = true)
      SectionInfo(featured) { retry++ }
      LazyRow(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        items(featured.items.take(10)) { entry ->
          Column(Modifier.width(160.dp).clickable {
            title = entry.name
            detailSource = source
            detailId = entry.id
            chart = false
          }, verticalArrangement = Arrangement.spacedBy(7.dp)) {
            CarArt(entry.img, 160.dp)
            CarText(entry.name, 16, bold = true)
          }
        }
      }
      if (boards.items.isNotEmpty()) CarText(stringResource(R.string.car_shell_charts), 21, bold = true)
      SectionInfo(boards) { retry++ }
      Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        boards.items.take(8).forEach { board ->
          CarPill(board.name, false) {
            title = board.name
            detailSource = source
            detailId = board.bangId
            chart = true
          }
        }
      }
    }
  }
}

@Composable
private fun RowScope.Shortcut(label: Int, subtitle: String, color: Color, enabled: Boolean, onClick: () -> Unit) {
  Row(
    Modifier.weight(1f).height(86.dp).clip(RoundedCornerShape(22.dp))
      .background(Brush.linearGradient(listOf(color.copy(.43f), color.copy(.13f))))
      .clickable(enabled = enabled, onClick = onClick).padding(horizontal = 16.dp),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Column(Modifier.weight(1f)) {
      CarText(stringResource(label), 19, bold = true, muted = !enabled)
      if (subtitle.isNotBlank()) CarText(subtitle, 15, muted = true)
    }
    if (enabled) Icon(Icons.Rounded.PlayArrow, null, Modifier.size(32.dp))
  }
}
