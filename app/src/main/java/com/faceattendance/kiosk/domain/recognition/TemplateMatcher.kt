package com.faceattendance.kiosk.domain.recognition

import com.faceattendance.kiosk.core.math.VectorMath
import com.faceattendance.kiosk.domain.model.KioskSettings
import com.faceattendance.kiosk.domain.model.MatchStrategy

/** One employee's L2-normalised templates, held only in memory. */
class GalleryEntry(val employeeId: Long, templates: List<FloatArray>) {
    val templates: List<FloatArray> = templates.map { VectorMath.l2Normalize(it) }
}

data class Candidate(val employeeId: Long, val score: Float)

sealed interface MatchDecision {
    data class Accepted(val employeeId: Long, val score: Float, val secondScore: Float) : MatchDecision
    data class RejectedLowScore(val best: Candidate?) : MatchDecision
    data class RejectedMargin(val best: Candidate, val second: Candidate) : MatchDecision
    data object EmptyGallery : MatchDecision
}

/**
 * In-memory 1:N cosine matching over all templates. Thread-safe: the gallery is replaced atomically.
 * Acceptance requires BOTH score >= matchThreshold AND (score - best other employee's score) >= marginThreshold.
 */
class TemplateMatcher {
    @Volatile private var gallery: List<GalleryEntry> = emptyList()
    @Volatile var dimension: Int = 0
        private set

    fun setGallery(entries: List<GalleryEntry>) {
        val nonEmpty = entries.filter { it.templates.isNotEmpty() }
        val dims = nonEmpty.flatMap { e -> e.templates.map { it.size } }.toSet()
        require(dims.size <= 1) { "mixed template dimensions $dims" }
        dimension = dims.firstOrNull() ?: 0
        gallery = nonEmpty
    }

    fun entries(): List<GalleryEntry> = gallery
    fun size() = gallery.size
    fun templateCount() = gallery.sumOf { it.templates.size }

    /** Per-employee scores sorted descending. */
    fun rank(probe: FloatArray, strategy: MatchStrategy, exclude: Long? = null): List<Candidate> {
        val g = gallery
        if (g.isEmpty()) return emptyList()
        val p = VectorMath.l2Normalize(probe)
        val out = ArrayList<Candidate>(g.size)
        val scratch = FloatArray(g.maxOf { it.templates.size })
        for (e in g) {
            if (e.employeeId == exclude) continue
            if (e.templates[0].size != p.size) continue
            for (i in e.templates.indices) scratch[i] = VectorMath.dot(p, e.templates[i])
            out += Candidate(e.employeeId, aggregate(scratch, e.templates.size, strategy))
        }
        out.sortByDescending { it.score }
        return out
    }

    fun match(probe: FloatArray, s: KioskSettings): MatchDecision {
        val ranked = rank(probe, s.matchStrategy)
        if (ranked.isEmpty()) return MatchDecision.EmptyGallery
        val best = ranked[0]
        val second = ranked.getOrNull(1)
        if (best.score < s.matchThreshold) return MatchDecision.RejectedLowScore(best)
        val secondScore = second?.score ?: 0f
        if (second != null && best.score - secondScore < s.marginThreshold) return MatchDecision.RejectedMargin(best, second)
        return MatchDecision.Accepted(best.employeeId, best.score, secondScore)
    }

    companion object {
        fun aggregate(scores: FloatArray, n: Int, strategy: MatchStrategy): Float {
            if (n == 0) return -1f
            return when (strategy) {
                MatchStrategy.BEST -> { var m = -1f; for (i in 0 until n) if (scores[i] > m) m = scores[i]; m }
                MatchStrategy.MEAN_TOP3 -> {
                    val sorted = scores.copyOfRange(0, n).sortedDescending()
                    val k = minOf(3, n)
                    var s = 0f; for (i in 0 until k) s += sorted[i]; s / k
                }
            }
        }
    }
}
