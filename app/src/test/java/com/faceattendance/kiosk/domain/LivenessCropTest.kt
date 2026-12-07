package com.faceattendance.kiosk.domain

import com.faceattendance.kiosk.domain.model.RectF
import com.faceattendance.kiosk.domain.quality.FaceAligner
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource

/**
 * The MiniFASNet liveness model was trained on crops made by Minivision's CropImage._get_new_box.
 * Expected corners below were produced by running that reference Python code (scale 2.7).
 */
class LivenessCropTest {
    @ParameterizedTest
    @CsvSource(
        "640, 480, 200, 100, 180, 200, 74, 0, 505, 479",
        "480, 640, 10, 20, 150, 170, 0, 0, 405, 459",
        "480, 640, 300, 450, 160, 180, 47, 153, 479, 639",
    )
    fun matchesReferenceCrop(w: Int, h: Int, x: Int, y: Int, bw: Int, bh: Int, l: Int, t: Int, r: Int, b: Int) {
        val box = RectF(x.toFloat(), y.toFloat(), (x + bw).toFloat(), (y + bh).toFloat())
        val tr = FaceAligner().contextCropTransform(box, 2.7f, w, h, 80, 80)
        // Output pixel centre (0.5, 0.5) samples at l + (r-l+1)/80*0.5 - 0.5, i.e. the crop starts at l
        assertEquals(l.toFloat(), tr.tx, 1e-3f)
        assertEquals(t.toFloat(), tr.ty, 1e-3f)
        assertEquals((r - l + 1) / 80f, tr.a, 1e-4f)
        assertEquals((b - t + 1) / 80f, tr.d, 1e-4f)
    }
}
