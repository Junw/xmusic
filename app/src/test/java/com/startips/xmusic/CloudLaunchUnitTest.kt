package com.startips.xmusic

import com.startips.xmusic.ui.splash.CloudTimeline
import com.startips.xmusic.ui.splash.CloudPlaybackClock
import com.startips.xmusic.ui.splash.SplashTimingPolicy
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CloudLaunchUnitTest {
  @Test fun slowFirstCompositionDoesNotConsumeTheAnimation() {
    val clock = CloudPlaybackClock()
    assertEquals(0L, clock.tick(6300L, false))
    assertEquals(80L, clock.tick(8600L, true))
    assertEquals(96L, clock.tick(8616L, true))
    assertEquals(176L, clock.tick(10616L, true))
  }

  @Test fun cloudReleaseWaitsForContentAndResumesWithoutJumping() {
    val clock = CloudPlaybackClock()
    for (now in 0L..1600L step 16) clock.tick(now, false)
    assertEquals(CloudTimeline.RELEASE_MS, clock.tick(1616L, false))
    assertEquals(CloudTimeline.RELEASE_MS + 16, clock.tick(1632L, true))
    for (now in 1648L..3000L step 16) clock.tick(now, true)
    assertEquals(CloudTimeline.END_MS, clock.tick(3016L, true))
  }

  @Test fun backgroundFinishesOpeningBeforeCloudsRelease() {
    assertEquals(0f, CloudTimeline.expansion(360), 0f)
    assertEquals(1f, CloudTimeline.expansion(CloudTimeline.RELEASE_MS), 0f)
    assertEquals(0f, CloudTimeline.reveal(CloudTimeline.RELEASE_MS), 0f)
    assertEquals(1f, CloudTimeline.reveal(CloudTimeline.END_MS), 0f)
    assertTrue(CloudTimeline.END_MS < SplashTimingPolicy.MAX_TIMEOUT_MS)
    var previous = 0f
    for (ms in 0L..CloudTimeline.END_MS) {
      val progress = CloudTimeline.expansion(ms) + CloudTimeline.reveal(ms)
      assertTrue(progress >= previous && progress <= 2f)
      previous = progress
    }
  }

  @Test fun everyCloudFrameIsReachableAndBounded() {
    val indices = (CloudTimeline.RELEASE_MS until CloudTimeline.END_MS).map { CloudTimeline.frameAt(it) }
    assertEquals((0 until CloudTimeline.FRAME_COUNT).toList(), indices.distinct())
    assertEquals(0, CloudTimeline.frameAt(0))
    assertEquals(CloudTimeline.FRAME_COUNT - 1, CloudTimeline.frameAt(9000))
    assertEquals(30, CloudTimeline.frameAt(CloudTimeline.RELEASE_MS + 500))
  }

  @Test fun allCloudAssetsArePresentWithAlpha() {
    val folder = listOf(File("src/main/assets/cloud_launch"), File("app/src/main/assets/cloud_launch"))
      .first { it.isDirectory }
    for (index in 0 until CloudTimeline.FRAME_COUNT) {
      val frame = File(folder, "$index.webp")
      val header = frame.inputStream().use { stream ->
        val bytes = ByteArray(21)
        assertEquals(21, stream.read(bytes))
        bytes
      }
      assertEquals("WEBP", String(header, 8, 4, Charsets.US_ASCII))
      assertEquals("VP8X", String(header, 12, 4, Charsets.US_ASCII))
      assertTrue("Missing alpha in $frame", header[20].toInt() and 0x10 != 0)
    }
  }
}
