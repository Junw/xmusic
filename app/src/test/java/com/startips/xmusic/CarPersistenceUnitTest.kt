package com.startips.xmusic

import com.startips.xmusic.data.car.*
import com.startips.xmusic.data.musicsdk.common.MusicTrack
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class CarPersistenceUnitTest {
  private class FakeStorage : CarStorage {
    override val dispatcher = Dispatchers.IO
    val values = mutableMapOf<String, String>()
    var badKey: String? = null
    var failWrite = false

    override fun read(key: String): String? {
      if (key == badKey) throw IOException("read failed")
      return values[key]
    }

    override fun write(entries: List<Pair<String, String>>, remove: List<String>) {
      if (failWrite) throw IOException("write failed")
      remove.forEach { values.remove(it) }
      values.putAll(entries)
    }
  }

  private val store = FakeStorage()
  private val favorites = CarFavorites(store)
  private val mix = DailyMixStore(store)
  private val a = CarFavoritePlaylist("wy", "123", "Road")
  private val b = a.copy(source = "tx")
  private val artist = CarFavoriteArtist("Jay")
  private val binding = CarDailyBoundPlaylist("wy", "123", "123", "Daily")
  private val track = MusicTrack(
    id = "wy-1", source = "wy", songId = "1", name = "One",
    singer = "Jay", albumName = "Test", durationSec = 180.0,
  )

  @Test fun failedReadIsRetriedBeforeMutationAndDoesNotBlockArtists() = runBlocking {
    store.values[FAVORITE_PLAYLISTS] = CarFavoritePlaylist.listToJson(listOf(a))
    store.badKey = FAVORITE_PLAYLISTS
    assertFalse(favorites.ensureHydrated())
    assertEquals(FavoriteChange.FAILED, favorites.togglePlaylist(b))
    assertEquals(FavoriteChange.ADDED, favorites.toggleArtist(artist))
    store.badKey = null
    assertEquals(FavoriteChange.ADDED, favorites.togglePlaylist(b))
    val restart = CarFavorites(store)
    assertTrue(restart.ensureHydrated())
    assertEquals(listOf(b, a), restart.playlists.value)
    assertEquals(listOf(artist), restart.artists.value)
  }

  @Test fun malformedEntriesAreNeverReplacedWithEmptyData() = runBlocking {
    for (invalid in listOf("broken", "", "[{}]", "[null]")) {
      store.values[FAVORITE_ARTISTS] = invalid
      assertEquals(FavoriteChange.FAILED, favorites.toggleArtist(artist))
      assertEquals(invalid, store.values[FAVORITE_ARTISTS])
    }
    store.failWrite = true
    store.values.clear()
    assertEquals(FavoriteChange.FAILED, favorites.toggleArtist(artist))
    assertEquals(FavoriteChange.FAILED, favorites.togglePlaylist(a))
    assertTrue(favorites.artists.value.isEmpty())
    assertTrue(favorites.playlists.value.isEmpty())
    assertTrue(store.values.isEmpty())
  }

  @Test fun concurrentAddsSurviveRestartAndRemovalIsIdempotent() = runBlocking {
    (1..20).map { id -> async { favorites.togglePlaylist(a.copy(id = id.toString())) } }.awaitAll()
    val restart = CarFavorites(store)
    assertTrue(restart.ensureHydrated())
    assertEquals(20, restart.playlists.value.size)
    assertEquals(favorites.playlists.value, restart.playlists.value)
    repeat(2) { assertEquals(FavoriteChange.REMOVED, restart.togglePlaylist(a.copy(id = "1"), removeOnly = true)) }
    assertEquals(19, CarBackup.read(store).playlists.size)
  }

  @Test fun failedDailyChangesKeepCacheAndStaleSyncCannotResurrectBinding() = runBlocking {
    assertTrue(mix.saveBindingAndTracks(binding, listOf(track)))
    val version = mix.currentBindingVersion()
    val old = store.values.toMap()
    store.failWrite = true
    assertFalse(mix.saveBindingAndTracks(binding.copy(source = "tx"), listOf(track)))
    assertFalse(mix.clearBinding())
    assertFalse(mix.commitSyncedTracks(version, binding.bindingKey, listOf(track.copy(name = "New")), updatedName = "New"))
    assertEquals(old, store.values)
    assertEquals(binding, mix.boundPlaylist.value)
    assertEquals(version, mix.currentBindingVersion())
    assertEquals(listOf(track), mix.peekFreshTracksForToday())
    store.failWrite = false
    assertTrue(mix.clearBinding())
    assertFalse(mix.commitSyncedTracks(version, binding.bindingKey, listOf(track)))
    assertNull(mix.boundPlaylist.value)
    assertTrue(store.values.isEmpty())
  }

  @Test fun backupRoundTripRefreshesMemoryAndRejectsIncompleteBackup() = runBlocking {
    val data = CarBackup(listOf(a, b), listOf(artist), binding)
    val root = JSONObject().put("carLibrary", data.toJson())
    assertTrue(favorites.ensureHydrated())
    assertTrue(mix.ensureHydrated())
    requireNotNull(CarBackup.parse(JSONObject(root.toString()))).restore(store, favorites, mix)
    assertEquals(data, CarBackup.read(store))
    assertEquals(listOf(a, b), favorites.playlists.value)
    assertEquals(listOf(artist), favorites.artists.value)
    assertEquals(binding, mix.boundPlaylist.value)
    assertNull(CarBackup.parse(JSONObject()))
    root.getJSONObject("carLibrary").remove("artists")
    assertTrue(runCatching { CarBackup.parse(root) }.isFailure)
    assertEquals(data, CarBackup.read(store))
    val empty = CarBackup(emptyList(), emptyList(), null)
    store.failWrite = true
    assertTrue(runCatching { empty.restore(store, favorites, mix) }.isFailure)
    assertEquals(listOf(a, b), favorites.playlists.value)
    store.failWrite = false
    empty.restore(store, favorites, mix)
    assertEquals(empty, CarBackup.read(store))
    assertNull(mix.boundPlaylist.value)
  }
}
