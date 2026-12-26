package com.startips.xmusic

import com.startips.xmusic.ui.car.RailFrame
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RailMotionTest {
  @Test fun identicalSamplesDuringQuickReversalCannotEndAnimation() {
    var f = RailFrame(2f)
    repeat(6) { f = f.step(1f, false, false, 0f, 1f / 60) }
    repeat(7) { f = f.step(0f, false, false, 0f, 1f / 60) }
    val duplicate = f.step(0f, false, false, 0f, 0f)
    assertEquals(f, duplicate)
    assertTrue(!duplicate.settled(0f, false, 0f))
    repeat(60) { f = f.step(0f, false, false, 0f, 1f / 60) }
    assertTrue(f.settled(0f, false, 0f))
    assertTrue(!f.settled(0f, true, 0f))
  }

  @Test fun pressWithoutMovingLiftsThenSettlesToMatte() {
    var f = RailFrame(1f)
    repeat(60) { f = f.step(1f, true, false, .4f, 1f / 60) }
    assertEquals(RailFrame(1f, lift = 1f, light = .4f), f)
    repeat(60) { f = f.step(1f, false, false, 0f, 1f / 60) }
    assertEquals(RailFrame(1f), f)
  }

  @Test fun tapStaysVisibleEvenIfFirstCompositionBlocksAFrame() {
    val first = RailFrame(0f).step(2f, false, false, 0f, .22f)
    assertTrue(first.lift > .45f && first.position in 0.05f..0.65f)
    assertTrue(first.stretch > 0f)
    var f = first
    repeat(100) { f = f.step(2f, false, false, 0f, 1f / 90) }
    assertEquals(RailFrame(2f), f)
  }

  @Test fun reversalKeepsVelocityAndDoesNotJumpBetweenSlots() {
    var f = RailFrame(0f)
    repeat(5) { f = f.step(2f, false, false, 0f, 1f / 60) }
    val before = f
    f = f.step(0f, false, false, 0f, .003f)
    assertTrue(f.velocity > 0f && f.position > before.position && f.position - before.position < .1f)
    repeat(140) {
      f = f.step(0f, false, false, 0f, 1f / 120)
      assertTrue(f.position in -.061f..2.061f)
    }
    assertEquals(RailFrame(0f), f)
  }

  @Test fun dragTracksFingerAndReleasesAtNearestTab() {
    var f = RailFrame(1f)
    repeat(16) { f = f.step(1.72f, true, true, -.7f, 1f / 60) }
    assertEquals(1.72f, f.position, .005f)
    repeat(60) { f = f.step(2f, false, false, 0f, 1f / 60) }
    assertEquals(RailFrame(2f), f)
  }
}
