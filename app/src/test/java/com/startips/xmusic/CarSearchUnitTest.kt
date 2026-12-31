package com.startips.xmusic

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.startips.xmusic.ui.car.transportSizes
import com.startips.xmusic.data.car.CarDailyBoundPlaylist
import com.startips.xmusic.data.car.CarDailyCachedTracks
import com.startips.xmusic.data.car.CarFavoriteArtist
import com.startips.xmusic.data.car.CarFavoritePlaylist
import com.startips.xmusic.data.car.filterAndSortPlaylists
import com.startips.xmusic.data.car.formatPlayCountBadge
import com.startips.xmusic.data.car.groupTracksByAlbum
import com.startips.xmusic.data.car.groupTracksByArtist
import com.startips.xmusic.data.car.interleaveUniquePlaylists
import com.startips.xmusic.data.car.interleaveUniqueTracks
import com.startips.xmusic.data.car.isDifferentCalendarDay
import com.startips.xmusic.data.car.parsePlayCountHeat
import com.startips.xmusic.data.car.peekQueueTrack
import com.startips.xmusic.data.car.pickDiverseBoards
import com.startips.xmusic.data.car.pickRandomFeaturedPlaylists
import com.startips.xmusic.data.car.resolveHdAlbumArtUrl
import com.startips.xmusic.data.car.tracksForArtist
import com.startips.xmusic.data.car.sameRecording
import com.startips.xmusic.data.car.searchCarMusic
import com.startips.xmusic.data.car.searchCarPlaylists
import com.startips.xmusic.data.musicsdk.common.LeaderboardItem
import com.startips.xmusic.data.musicsdk.common.MusicTrack
import com.startips.xmusic.data.musicsdk.common.SongListDetailInfo
import com.startips.xmusic.data.musicsdk.common.SongListDetailResult
import com.startips.xmusic.data.musicsdk.common.SongListItem
import com.startips.xmusic.data.script.UserApiRepository
import com.startips.xmusic.data.storage.PlaylistAutoRefreshManager
import com.startips.xmusic.data.storage.PlaylistFetchEndReason
import com.startips.xmusic.data.storage.fetchOnlinePlaylistFull
import com.startips.xmusic.playback.PlaybackManager
import com.startips.xmusic.playback.PlaybackUiState
import java.time.ZoneOffset
import java.time.ZonedDateTime
import com.startips.xmusic.ui.car.harmonizeCarPalette
import com.startips.xmusic.ui.car.hslToColor
import com.startips.xmusic.ui.car.rgbToHsl
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Test

class CarSearchUnitTest {
  private fun song(source: String) = MusicTrack(
    id = "$source-42", source = source, songId = "42", name = "Song",
    singer = "Artist", albumName = "Album", durationSec = 200.0,
  )

  @Test fun transportFitsNarrowColumnsAndKeepsTouchTargets() {
    for (width in listOf(160, 240, 248, 286, 302, 327, 330, 340, 382, 412)) {
      for (wide in listOf(false, true)) for (mini in listOf(false, true)) {
        val (size, main, extra) = transportSizes(width.dp, wide, compact = false, inMiniBar = mini)
        assertTrue(size >= 48.dp && main >= 48.dp)
        assertTrue(size * (if (extra) 4 else 2) + main <= width.dp)
        assertEquals(width >= 248, extra)
      }
    }
  }

  @Test fun favoriteArtistIncludesDuetsButExcludesTitleOnlyMatches() {
    val solo = song("a").copy(singer = "Jay")
    val titleOnly = song("b").copy(name = "Jay")
    val duet = song("c").copy(singer = "Other / JAY")
    assertEquals(listOf(solo, duet), tracksForArtist(listOf(solo, titleOnly, duet), " jay "))
  }

  @Test fun lateHotPlaylistCannotDisplaceVisibleItems() = runBlocking {
    val first = SongListItem(id = "1", name = "One", author = "", img = null, playCount = "5", source = "wy")
    val late = first.copy(source = "tx", playCount = "10000")
    val release = CompletableDeferred<Unit>()
    var visible = emptyList<SongListItem>()
    withTimeout(5000) {
      searchCarPlaylists(listOf("wy", "tx")) { source ->
        if (source == "wy") listOf(first) else {
          release.await()
          listOf(late)
        }
      }.collect {
        visible = it.playlists
        if (visible.isNotEmpty()) release.complete(Unit)
      }
    }
    assertEquals(listOf(first, late), visible)
  }

  @Test fun keepAmbiguousOrDifferentVersionsSeparate() {
    val first = song("a")
    val other = song("b")
    assertTrue(sameRecording(first, other.copy(durationSec = 203.0)))
    assertFalse(sameRecording(first, other.copy(durationSec = 204.0)))
    assertFalse(sameRecording(first, other.copy(durationSec = 0.0)))
    assertFalse(sameRecording(first, other.copy(name = "Song (Live)")))
    assertFalse(sameRecording(first, other.copy(singer = "Cover")))
    assertFalse(sameRecording(first, other.copy(albumName = "")))
    assertFalse(sameRecording(first, first.copy(id = "another")))
  }

  @Test fun fastResultUnblocksSlowOneAndIsNeverReplaced() = runBlocking {
    val release = CompletableDeferred<Unit>()
    val fast = song("fast")
    val next = song("slow").copy(name = "Next")
    withTimeout(5_000) {
      searchCarMusic(listOf("slow", "error", "empty", "fast", "fast")) {
        when (it) {
          "slow" -> { release.await(); listOf(song(it), next) }
          "error" -> error("offline")
          "empty" -> emptyList()
          else -> listOf(fast)
        }
      }.collect { batch ->
        if (batch.tracks.isNotEmpty()) {
          assertEquals(fast, batch.tracks.first())
          release.complete(Unit)
        }
        if (batch.pending == 0) {
          assertEquals(1, batch.failures)
          assertEquals(listOf(fast, next), batch.tracks)
        }
      }
    }
    assertTrue(release.isCompleted)
  }

  @Test fun insertPlayNextPrependsAndDeduplicates() {
    val a = song("a")
    val b = song("b")
    val c = song("c")
    val first = PlaybackManager.prependPlayLaterTrack(listOf(a, b), c)
    assertEquals(listOf(c, a, b), first)
    val promoted = PlaybackManager.prependPlayLaterTrack(first, b)
    assertEquals(listOf(b, c, a), promoted)
  }

  @Test fun groupsTracksByArtistAndAlbumWithRelevanceBoost() {
    val jay1 = song("wy").copy(id = "1", name = "晴天", singer = "周杰伦", albumName = "叶惠美")
    val jay2 = song("tx").copy(id = "2", name = "以父之名", singer = "周杰伦", albumName = "叶惠美")
    val collab = song("kw").copy(id = "3", name = "珊瑚海", singer = "周杰伦、Lara", albumName = "十一月的萧邦")
    val other = song("wy").copy(id = "4", name = "江南", singer = "林俊杰", albumName = "第二天堂")

    val artists = groupTracksByArtist(listOf(other, jay1, jay2, collab), keyword = "周杰伦")
    assertEquals("周杰伦", artists.first().name)
    assertEquals(3, artists.first().tracks.size)
    assertTrue(artists.any { it.name == "Lara" && it.tracks.size == 1 })

    val albums = groupTracksByAlbum(listOf(other, jay1, jay2, collab), keyword = "叶惠美")
    assertEquals("叶惠美", albums.first().name)
    assertEquals(2, albums.first().tracks.size)
  }

  @Test fun interleavesMultiPlatformPlaylistsTracksAndBoards() = runBlocking {
    val pWy = SongListItem(id = "1", name = "热歌精选", author = "A", img = null, playCount = null, source = "wy")
    val pTxDup = SongListItem(id = "2", name = "热歌精选", author = "B", img = null, playCount = null, source = "tx")
    val pTx = SongListItem(id = "3", name = "夜色驾驶", author = "B", img = null, playCount = null, source = "tx")
    val interleavedPl = interleaveUniquePlaylists(listOf(listOf(pWy), listOf(pTxDup, pTx)))
    assertEquals(listOf(pWy, pTx), interleavedPl)

    val tWy = song("wy").copy(id = "w1", name = "晴天", singer = "周杰伦", albumName = "叶惠美", durationSec = 269.0)
    val tTxDup = song("tx").copy(id = "t1", name = "晴天", singer = "周杰伦", albumName = "叶惠美", durationSec = 270.0)
    val tKw = song("kw").copy(id = "k1", name = "夜曲", singer = "周杰伦", albumName = "十一月的萧邦", durationSec = 226.0)
    val mergedTracks = interleaveUniqueTracks(listOf(listOf(tWy), listOf(tTxDup, tKw)), limit = 10)
    assertEquals(listOf(tWy, tKw), mergedTracks)

    val bWy = LeaderboardItem(id = "1", name = "热歌榜", bangId = "1", source = "wy")
    val bTxDup = LeaderboardItem(id = "2", name = "热歌榜", bangId = "2", source = "tx")
    val bTxNew = LeaderboardItem(id = "3", name = "新歌榜", bangId = "3", source = "tx")
    assertEquals(listOf(bWy, bTxNew), pickDiverseBoards(listOf(listOf(bWy), listOf(bTxDup, bTxNew))))

    var last = 0
    searchCarPlaylists(listOf("wy", "tx")) { src ->
      if (src == "wy") listOf(pWy) else listOf(pTx)
    }.collect { last = it.playlists.size }
    assertEquals(2, last)
  }

  @Test fun harmonizesExtremeAlbumSeedsIntoReadableCockpitPalettes() {
    // Pure black / white / neon covers must clamp into glare-free dark and light ranges.
    val extremeSeeds = listOf(Color(0xFF000000), Color(0xFFFFFFFF), Color(0xFF00FF00), Color(0xFFFF0055))
    for (seed in extremeSeeds) {
      val darkPalette = harmonizeCarPalette(seed, dark = true)
      val darkHsl = rgbToHsl(darkPalette.primary)
      assertTrue("dark sat=${darkHsl[1]}", darkHsl[1] in 0.34f..0.72f)
      assertTrue("dark lig=${darkHsl[2]}", darkHsl[2] in 0.40f..0.60f)

      val lightPalette = harmonizeCarPalette(seed, dark = false)
      val lightHsl = rgbToHsl(lightPalette.primary)
      assertTrue("light sat=${lightHsl[1]}", lightHsl[1] in 0.28f..0.58f)
      assertTrue("light lig=${lightHsl[2]}", lightHsl[2] in 0.50f..0.70f)
    }

    // Round-trip HSL conversion preserves color accurately.
    val sample = Color(0xFF3A9B7E)
    val hsl = rgbToHsl(sample)
    val back = hslToColor(hsl[0], hsl[1], hsl[2])
    assertEquals(sample.red, back.red, 0.02f)
    assertEquals(sample.green, back.green, 0.02f)
    assertEquals(sample.blue, back.blue, 0.02f)
  }

  @Test fun parsesFormatsFiltersAndSortsPlaylistHeatCorrectly() {
    assertEquals(128_500_000L, parsePlayCountHeat("1.285亿"))
    assertEquals(542_000L, parsePlayCountHeat("54.2万"))
    assertEquals(12_345L, parsePlayCountHeat("12,345"))
    assertEquals(3_400L, parsePlayCountHeat("3.4k"))
    assertEquals(0L, parsePlayCountHeat(null))
    assertEquals("1.3亿", formatPlayCountBadge("1.285亿"))
    assertEquals("54.2万", formatPlayCountBadge("542000"))
    assertEquals("8560", formatPlayCountBadge("8560"))
    assertNull(formatPlayCountBadge(""))

    val p1 = SongListItem(id = "1", name = "A", author = "", img = null, playCount = "12万", source = "wy")
    val p2 = SongListItem(id = "2", name = "B", author = "", img = null, playCount = "1.5亿", source = "tx")
    val p3 = SongListItem(id = "3", name = "C", author = "", img = null, playCount = "85万", source = "wy")
    assertEquals(listOf(p2, p3, p1), filterAndSortPlaylists(listOf(p1, p2, p3), null, sortByHeat = true))
    assertEquals(listOf(p3, p1), filterAndSortPlaylists(listOf(p1, p2, p3), "wy", sortByHeat = true))
    assertEquals(listOf(p1, p3), filterAndSortPlaylists(listOf(p1, p2, p3), "wy", sortByHeat = false))
  }

  @Test fun detectsDifferentCalendarDayAndPeeksQueueTracks() {
    val zone = ZoneOffset.UTC
    val day1Evening = ZonedDateTime.of(2026, 12, 27, 23, 55, 0, 0, zone).toInstant().toEpochMilli()
    val day2Morning = ZonedDateTime.of(2026, 12, 28, 0, 5, 0, 0, zone).toInstant().toEpochMilli()
    val day2Later = ZonedDateTime.of(2026, 12, 28, 18, 0, 0, 0, zone).toInstant().toEpochMilli()
    assertTrue(isDifferentCalendarDay(null, day2Morning, zone))
    assertTrue(isDifferentCalendarDay(day1Evening, day2Morning, zone))
    assertFalse(isDifferentCalendarDay(day2Morning, day2Later, zone))

    val a = song("wy").copy(id = "a")
    val b = song("tx").copy(id = "b")
    val c = song("kw").copy(id = "c")
    val nextUp = song("kg").copy(id = "later")
    val uiState = PlaybackUiState(currentTrack = b, queue = listOf(a, b, c), currentIndex = 1, playLaterQueue = listOf(nextUp))
    assertEquals(b, peekQueueTrack(uiState, 0))
    assertEquals(nextUp, peekQueueTrack(uiState, 1))
    assertEquals(c, peekQueueTrack(uiState, 2))
    assertEquals(a, peekQueueTrack(uiState, -1))
  }

  @Test fun upgradesPlatformThumbnailsToHdAlbumArtSafely() {
    assertEquals(
      "https://p1.music.126.net/abc/123.jpg?param=800y800",
      resolveHdAlbumArtUrl("https://p1.music.126.net/abc/123.jpg?param=130y130"),
    )
    assertEquals(
      "https://y.gtimg.cn/music/photo_new/T002R800x800M000001abc.jpg",
      resolveHdAlbumArtUrl("https://y.gtimg.cn/music/photo_new/T002R300x300M000001abc.jpg"),
    )
    assertEquals(
      "https://imge.kugou.com/stdmusic/480/20240101/abc.jpg",
      resolveHdAlbumArtUrl("https://imge.kugou.com/stdmusic/150/20240101/abc.jpg"),
    )
    assertEquals(
      "https://img2.kuwo.cn/star/albumcover/500/12/34/abc.jpg",
      resolveHdAlbumArtUrl("https://img2.kuwo.cn/star/albumcover/120/12/34/abc.jpg"),
    )
    assertEquals(
      "https://example.com/custom.jpg",
      resolveHdAlbumArtUrl("https://example.com/custom.jpg"),
    )
    assertNull(resolveHdAlbumArtUrl(null))
  }

  @Test fun serializesAndRestoresDailyBoundPlaylistAndCache() {
    val bound = CarDailyBoundPlaylist(
      source = "wy",
      sourceListId = "123456789",
      rawInput = "https://music.163.com/playlist?id=123456789",
      name = "我的每日推荐",
    )
    val parsedBound = CarDailyBoundPlaylist.fromJsonString(bound.toJsonString())
    assertEquals(bound, parsedBound)
    assertEquals("wy|123456789", bound.bindingKey)
    assertNull(CarDailyBoundPlaylist.fromJsonString(""))

    val t1 = song("wy").copy(id = "wy_1", name = "晴天")
    val cache = CarDailyCachedTracks(dateKey = "2026-12-29", bindingKey = bound.bindingKey, tracks = listOf(t1))
    val parsedCache = CarDailyCachedTracks.fromJsonString(cache.toJsonString())
    assertNotNull(parsedCache)
    assertEquals("2026-12-29", parsedCache!!.dateKey)
    assertEquals(bound.bindingKey, parsedCache.bindingKey)
    assertEquals(1, parsedCache.tracks.size)
    assertEquals("晴天", parsedCache.tracks.first().name)
  }

  @Test fun shufflesFeaturedPlaylistsDeterministicallyBySeed() {
    val pool = (1..24).map { i ->
      SongListItem(id = "pl_$i", name = "歌单 $i", author = "", img = null, playCount = null, source = "wy")
    }
    val batchA = pickRandomFeaturedPlaylists(pool, seed = 1001L, limit = 16)
    val batchB = pickRandomFeaturedPlaylists(pool, seed = 2002L, limit = 16)
    assertEquals(16, batchA.size)
    assertEquals(16, batchA.map { it.id }.toSet().size)
    assertNotEquals(batchA.map { it.id }, batchB.map { it.id })
    assertEquals(batchA.map { it.id }, pickRandomFeaturedPlaylists(pool, seed = 1001L, limit = 16).map { it.id })
  }

  @Test fun onlinePlaylistFetchReportsTruncationAndUnexpectedEmptyPages() = runBlocking {
    val stubInfo = SongListDetailInfo(name = "Test", img = null, desc = null, author = "", playCount = null)
    fun pageTracks(page: Int, count: Int) = (1..count).map { i ->
      val idx = (page - 1) * count + i
      song("kg").copy(id = "kg_$idx", songId = "$idx", name = "Song $idx")
    }

    // 1. 1200-track playlist truncated by maxPages=10 (100 per page -> 1000 fetched)
    val truncated = fetchOnlinePlaylistFull(
      fetchPage = { page ->
        SongListDetailResult(
          list = pageTracks(page, 100),
          page = page,
          limit = 100,
          total = 1200,
          source = "kg",
          info = stubInfo,
        )
      },
      maxPages = 10,
    )
    assertFalse(truncated.isComplete)
    assertEquals(PlaylistFetchEndReason.TRUNCATED_MAX_PAGES, truncated.endReason)
    assertEquals(1200, truncated.knownTotal)
    assertEquals(10, truncated.loadedPages)
    assertEquals(1000, truncated.tracks.size)

    // 2. Page 2 unexpectedly returns empty while knownTotal=200
    val emptyPage2 = fetchOnlinePlaylistFull(
      fetchPage = { page ->
        if (page == 1) {
          SongListDetailResult(list = pageTracks(1, 100), page = 1, limit = 100, total = 200, source = "kg", info = stubInfo)
        } else {
          SongListDetailResult(list = emptyList(), page = 2, limit = 100, total = 200, source = "kg", info = stubInfo)
        }
      },
    )
    assertFalse(emptyPage2.isComplete)
    assertEquals(PlaylistFetchEndReason.UNEXPECTED_EMPTY_PAGE, emptyPage2.endReason)

    suspend fun withLastPage(last: List<MusicTrack>) = fetchOnlinePlaylistFull(
      fetchPage = { page ->
        SongListDetailResult(
          list = if (page == 1) pageTracks(1, 100) else last, page = page, limit = 100,
          total = 200, source = "kg", info = stubInfo,
        )
      },
    )
    assertEquals(PlaylistFetchEndReason.LOOP_DETECTED, withLastPage(pageTracks(1, 100)).endReason)
    assertEquals(PlaylistFetchEndReason.INCOMPLETE_TOTAL, withLastPage(pageTracks(2, 100).take(12)).endReason)
    assertTrue(withLastPage(pageTracks(2, 100)).isComplete)

    // 3. Complete fetch + diff checks: reorder only -> APPLY_SILENTLY; local extra track -> NEEDS_CONFIRM
    val complete = fetchOnlinePlaylistFull(
      fetchPage = { page ->
        SongListDetailResult(list = pageTracks(page, 2), page = page, limit = 2, total = 2, source = "kg", info = stubInfo)
      },
    )
    assertTrue(complete.isComplete)
    val reversed = complete.tracks.reversed()
    assertEquals(
      PlaylistAutoRefreshManager.Companion.AutoRefreshOutcome.APPLY_SILENTLY,
      PlaylistAutoRefreshManager.evaluateRefreshDiff(complete.tracks, reversed),
    )
    val withLocalExtra = complete.tracks + song("kg").copy(id = "local_extra", songId = "999", name = "Extra")
    assertEquals(
      PlaylistAutoRefreshManager.Companion.AutoRefreshOutcome.NEEDS_CONFIRM,
      PlaylistAutoRefreshManager.evaluateRefreshDiff(withLocalExtra, complete.tracks),
    )
  }

  @Test fun serializesFavoritePlaylistsArtistsAndResolvesS1Shortcut() {
    val pls = listOf(
      CarFavoritePlaylist(source = "wy", id = "101", name = "开车必听", img = "https://img/a.jpg", author = "DJ", playCount = "120万"),
    )
    assertEquals(pls, CarFavoritePlaylist.listFromJson(CarFavoritePlaylist.listToJson(pls)))

    val artists = listOf(
      CarFavoriteArtist(name = "周杰伦", coverUrl = "https://img/jay.jpg"),
    )
    assertEquals(artists, CarFavoriteArtist.listFromJson(CarFavoriteArtist.listToJson(artists)))

    assertEquals(UserApiRepository.DEFAULT_SCRIPT_URL, UserApiRepository.resolveScriptImportUrl("s1"))
    assertEquals(UserApiRepository.DEFAULT_SCRIPT_URL, UserApiRepository.resolveScriptImportUrl(" S1 "))
    assertEquals("https://example.com/a.js", UserApiRepository.resolveScriptImportUrl("https://example.com/a.js"))
  }
}
