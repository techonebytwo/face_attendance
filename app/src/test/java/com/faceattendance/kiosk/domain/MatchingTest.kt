package com.faceattendance.kiosk.domain

import com.faceattendance.kiosk.Fixtures
import com.faceattendance.kiosk.core.math.VectorMath
import com.faceattendance.kiosk.domain.model.KioskSettings
import com.faceattendance.kiosk.domain.model.MatchStrategy
import com.faceattendance.kiosk.domain.recognition.CooldownTracker
import com.faceattendance.kiosk.domain.recognition.GalleryEntry
import com.faceattendance.kiosk.domain.recognition.MatchDecision
import com.faceattendance.kiosk.domain.recognition.TemplateMatcher
import com.faceattendance.kiosk.domain.recognition.TemporalConfirmer
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertInstanceOf
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class MatchingTest {
    private val s = KioskSettings()
    private val alice = Fixtures.identity(1)
    private val bob = Fixtures.identity(2)

    private fun matcher(vararg e: GalleryEntry) = TemplateMatcher().apply { setGallery(e.toList()) }
    private fun gallery(id: Long, base: FloatArray, n: Int = 8) = GalleryEntry(id, (0 until n).map { Fixtures.sample(base, 0.3f, it + id.toInt() * 100) })

    @Test fun genuineAcceptedImpostorRejected() {
        val m = matcher(gallery(1, alice), gallery(2, bob))
        val d = m.match(Fixtures.sample(alice, 0.3f, 999), s)
        assertInstanceOf(MatchDecision.Accepted::class.java, d)
        assertEquals(1L, (d as MatchDecision.Accepted).employeeId)
        // A stranger never matches.
        assertInstanceOf(MatchDecision.RejectedLowScore::class.java, m.match(Fixtures.identity(3), s))
    }

    @Test fun thresholdIsInclusiveAndStrict() {
        val probe = VectorMath.l2Normalize(floatArrayOf(1f, 0f))
        val tmpl = floatArrayOf(0.6f, 0.8f) // cosine exactly 0.6
        val m = matcher(GalleryEntry(1, listOf(tmpl)))
        assertInstanceOf(MatchDecision.Accepted::class.java, m.match(probe, s.copy(matchThreshold = 0.6f, marginThreshold = 0f)))
        assertInstanceOf(MatchDecision.RejectedLowScore::class.java, m.match(probe, s.copy(matchThreshold = 0.61f, marginThreshold = 0f)))
    }

    @Test fun marginRejectsLookAlikes() {
        val twinA = Fixtures.identity(10)
        val twinB = Fixtures.sample(twinA, 0.15f, 11) // very similar person
        val m = matcher(GalleryEntry(1, listOf(twinA)), GalleryEntry(2, listOf(twinB)))
        val d = m.match(Fixtures.sample(twinA, 0.05f, 12), s)
        assertInstanceOf(MatchDecision.RejectedMargin::class.java, d)
    }

    @Test fun strategies() {
        val scores = floatArrayOf(0.9f, 0.5f, 0.7f, 0.2f)
        assertEquals(0.9f, TemplateMatcher.aggregate(scores, 4, MatchStrategy.BEST), 1e-6f)
        assertEquals((0.9f + 0.7f + 0.5f) / 3, TemplateMatcher.aggregate(scores, 4, MatchStrategy.MEAN_TOP3), 1e-6f)
        assertEquals(0.9f, TemplateMatcher.aggregate(floatArrayOf(0.9f), 1, MatchStrategy.MEAN_TOP3), 1e-6f)
    }

    @Test fun meanTop3IsStricterThanBestForOneLuckyTemplate() {
        // One template accidentally close to an impostor; the others are not.
        val impostor = Fixtures.identity(50)
        val lucky = Fixtures.sample(impostor, 0.4f, 1)
        val e = GalleryEntry(1, listOf(lucky) + (0 until 7).map { Fixtures.sample(alice, 0.3f, it) })
        val m = matcher(e)
        val best = m.rank(impostor, MatchStrategy.BEST)[0].score
        val mean = m.rank(impostor, MatchStrategy.MEAN_TOP3)[0].score
        assertTrue(mean < best)
    }

    @Test fun emptyGalleryAndDimensionSafety() {
        assertEquals(MatchDecision.EmptyGallery, TemplateMatcher().match(alice, s))
        assertThrows(IllegalArgumentException::class.java) {
            TemplateMatcher().setGallery(listOf(GalleryEntry(1, listOf(FloatArray(128) { 1f })), GalleryEntry(2, listOf(FloatArray(192) { 1f }))))
        }
        // Probe of wrong dimension is never matched.
        val m = matcher(gallery(1, alice))
        assertTrue(m.rank(FloatArray(192) { 1f }, MatchStrategy.BEST).isEmpty())
    }

    @Test fun matchThresholdCannotBeLoosenedBelowFloor() {
        assertEquals(KioskSettings.MIN_MATCH_THRESHOLD, KioskSettings(matchThreshold = 0.1f).validated().matchThreshold)
        assertTrue(KioskSettings().matchThreshold >= 0.6f)
    }

    @Test fun temporalThreeOfFive() {
        val c = TemporalConfirmer(5, 3)
        assertNull(c.add(1, 7L)); assertNull(c.add(1, null)); assertNull(c.add(1, 7L))
        assertEquals(7L, c.add(1, 7L))
    }

    @Test fun temporalConflictBlocks() {
        val c = TemporalConfirmer(5, 3)
        c.add(1, 7L); c.add(1, 7L); c.add(1, 8L)
        assertNull(c.add(1, 7L), "two identities in the window must never confirm")
        // conflict ages out of the window
        c.add(1, 7L); c.add(1, 7L)
        assertNull(c.add(1, 7L)) // window still holds 8? [7,8,7,7,7] -> yes conflict
        assertEquals(7L, c.add(1, 7L)) // [8 dropped] -> [7,7,7,7,7]
    }

    @Test fun temporalResetsOnTrackChange() {
        val c = TemporalConfirmer(5, 3)
        c.add(1, 7L); c.add(1, 7L)
        assertNull(c.add(2, 7L), "new person (track) must start over")
    }

    @Test fun cooldown() {
        val cd = CooldownTracker()
        assertFalse(cd.isCoolingDown(1, 0, 60_000))
        cd.mark(1, 1_000)
        assertTrue(cd.isCoolingDown(1, 60_999, 60_000))
        assertFalse(cd.isCoolingDown(1, 61_000, 60_000))
        assertFalse(cd.isCoolingDown(2, 2_000, 60_000))
    }
}
