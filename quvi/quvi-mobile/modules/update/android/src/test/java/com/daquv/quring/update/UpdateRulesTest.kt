package com.daquv.quring.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Purpose: invariant. A wrong yes here ends the app under the person, or puts in an app that is not this one. */
class UpdateRulesTest {
  private fun holds(
    inFront: Boolean = false, page: Page = Page.CLEAR, elsewhere: Boolean = false, awayMs: Long = UpdateRules.AWAY_MS, unasked: Boolean = true,
    sinceFailedMs: Long? = null,
  ) = UpdateRules.holdsInstall(inFront, page, elsewhere, awayMs, unasked, sinceFailedMs)

  @Test fun `goes in behind other apps once nothing would be lost`() = assertNull(holds())

  @Test fun `each thing by itself holds it`() {
    assertNotNull(holds(inFront = true))
    assertNotNull(holds(page = Page.HOLDS))
    assertNotNull(holds(elsewhere = true))
    assertNotNull(holds(awayMs = UpdateRules.AWAY_MS - 1))
    assertNotNull(holds(unasked = false))
    assertNotNull(holds(sinceFailedMs = 1000))
  }

  @Test fun `a process nobody opened has no page to lose, however short it stands`() = assertNull(holds(page = Page.NONE, awayMs = 0))

  @Test fun `a failed try is made again after a day, also when the clock was set back`() {
    assertNull(holds(sinceFailedMs = UpdateRules.DAY_MS))
    assertNull(holds(sinceFailedMs = -5000))
  }

  @Test fun `Android lets an app update itself unasked from 12 on, when the person allowed it to install`() {
    assertTrue(UpdateRules.goesInUnasked(31, mayInstall = true, refused = false))
    assertFalse(UpdateRules.goesInUnasked(30, mayInstall = true, refused = false))
    assertFalse(UpdateRules.goesInUnasked(36, mayInstall = false, refused = false))
    assertFalse(UpdateRules.goesInUnasked(36, mayInstall = true, refused = true))
  }

  @Test fun `Android's question comes up only in front of a page that holds nothing, once a day`() {
    fun may(inFront: Boolean = true, page: Page = Page.CLEAR, unasked: Boolean = false, asked: Long? = null, failed: Long? = null) =
      UpdateRules.mayAsk(inFront, page, unasked, asked, failed)
    assertTrue(may())
    assertTrue(may(asked = UpdateRules.DAY_MS))
    assertFalse(may(inFront = false))
    assertFalse(may(page = Page.HOLDS))
    assertFalse(may(unasked = true))
    assertFalse(may(asked = 1000))
    assertFalse(may(failed = 1000))
  }

  @Test fun `a prepared question is not shown over what was begun since, nor once the person left`() {
    assertTrue(UpdateRules.mayShow(inFront = true, page = Page.CLEAR))
    assertFalse(UpdateRules.mayShow(inFront = true, page = Page.HOLDS))
    assertFalse(UpdateRules.mayShow(inFront = true, page = Page.NONE))
    assertFalse(UpdateRules.mayShow(inFront = false, page = Page.CLEAR))
  }

  @Test fun `only the newer version of this very app is taken`() {
    fun refusal(app: String? = "a", code: Long = 2, signers: Set<String> = setOf("k"), wanted: Long = 2) =
      UpdateRules.refusal("a", 1, setOf("k"), app, code, signers, wanted)
    assertNull(refusal())
    assertNotNull(refusal(app = null))
    assertNotNull(refusal(app = "a.trial"))
    assertNotNull(refusal(code = 3))
    assertNotNull(refusal(code = 1, wanted = 1))
    assertNotNull(refusal(signers = setOf("other")))
    assertNotNull(refusal(signers = emptySet()))
    assertNotNull(UpdateRules.refusal("a", 1, emptySet(), "a", 2, emptySet(), 2))
  }

  @Test fun `a version's number is the one the build gives it`() {
    assertEquals(1_002_003L, UpdateRules.codeOf("1.2.3"))
    assertEquals(1L, UpdateRules.codeOf("0.0.0"))
    assertNull(UpdateRules.codeOf("1.2"))
    assertNull(UpdateRules.codeOf("../1.2.3"))
  }

  @Test fun `the person is told of a newer version, and of nothing else put in`() {
    assertTrue(UpdateRules.tells("0.9.0", "0.10.0"))
    assertFalse(UpdateRules.tells("0.10.0", "0.10.0"))
    assertFalse(UpdateRules.tells("0.10.0", "0.9.0"))
    assertFalse(UpdateRules.tells(null, "0.10.0"))
  }

  @Test fun `a metered network is spared for three days`() {
    assertNotNull(UpdateRules.holdsDownload(true, UpdateRules.METERED_AFTER_MS - 1))
    assertNull(UpdateRules.holdsDownload(true, UpdateRules.METERED_AFTER_MS))
    assertNull(UpdateRules.holdsDownload(false, 0))
  }
}
