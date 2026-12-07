package com.faceattendance.kiosk.domain.quality

import com.faceattendance.kiosk.domain.model.PointF
import com.faceattendance.kiosk.domain.model.RectF
import kotlin.math.floor
import kotlin.math.sqrt

/**
 * Similarity-transform alignment from the two eye centres to canonical positions (ArcFace 112x112 template,
 * scaled to the requested output size). Works directly on the raw ARGB frame, optionally rotated, so no
 * intermediate bitmaps are allocated. Output buffers are owned by the caller and reused across frames.
 */
class FaceAligner {

    /** 2x3 affine mapping output pixel (u,v) -> upright source (x,y). */
    data class Affine(val a: Float, val b: Float, val tx: Float, val c: Float, val d: Float, val ty: Float) {
        fun mapX(u: Float, v: Float) = a * u + b * v + tx
        fun mapY(u: Float, v: Float) = c * u + d * v + ty
    }

    /**
     * Computes the transform such that the canonical left/right eye positions in the output land on the
     * detected eyes. "Left eye" means the eye that appears on the left of the upright image.
     */
    fun eyeTransform(leftEye: PointF, rightEye: PointF, outW: Int, outH: Int): Affine {
        val sx = outW / 112f; val sy = outH / 112f
        val cl = PointF(CANON_LEFT.x * sx, CANON_LEFT.y * sy)
        val cr = PointF(CANON_RIGHT.x * sx, CANON_RIGHT.y * sy)
        // Solve for similarity S (scale+rotation+translation) with S(cl)=leftEye, S(cr)=rightEye.
        val dxC = cr.x - cl.x; val dyC = cr.y - cl.y
        val dxS = rightEye.x - leftEye.x; val dyS = rightEye.y - leftEye.y
        val denom = dxC * dxC + dyC * dyC
        val a = (dxS * dxC + dyS * dyC) / denom        // s*cos
        val b = (dyS * dxC - dxS * dyC) / denom        // s*sin
        // [x;y] = [a -b; b a][u;v] + t
        val tx = leftEye.x - (a * cl.x - b * cl.y)
        val ty = leftEye.y - (b * cl.x + a * cl.y)
        return Affine(a, -b, tx, b, a, ty)
    }

    /**
     * Context crop used by the MiniFASNet liveness model, matching Minivision's `CropImage._get_new_box`:
     * the face box is scaled by [scale] (reduced if needed so it fits the frame), kept centred on the face,
     * then shifted back inside the frame instead of padding, and resized (not necessarily square) to out size.
     */
    fun contextCropTransform(box: RectF, scale: Float, upW: Int, upH: Int, outW: Int, outH: Int): Affine {
        val bw = box.width; val bh = box.height
        val sc = minOf((upH - 1) / bh, (upW - 1) / bw, scale)
        val nw = bw * sc; val nh = bh * sc
        var l = box.centerX - nw / 2f; var t = box.centerY - nh / 2f
        var r = box.centerX + nw / 2f; var b = box.centerY + nh / 2f
        if (l < 0) { r -= l; l = 0f }
        if (t < 0) { b -= t; t = 0f }
        if (r > upW - 1) { l -= r - upW + 1; r = upW - 1f }
        if (b > upH - 1) { t -= b - upH + 1; b = upH - 1f }
        // The reference implementation truncates to integer pixel corners before cropping.
        val li = l.toInt().toFloat(); val ti = t.toInt().toFloat(); val ri = r.toInt().toFloat(); val bi = b.toInt().toFloat()
        // Python slices img[t:b+1, l:r+1] (both ends inclusive), then cv2.resize maps pixel centres.
        return Affine((ri - li + 1) / outW, 0f, li, 0f, (bi - ti + 1) / outH, ti)
    }

    /**
     * Box-based crop transform (used for the liveness model, which expects a wider context crop).
     * @param scale crop side = scale * max(box w,h), centred on the box.
     */
    fun boxTransform(cx: Float, cy: Float, side: Float, outW: Int, outH: Int): Affine {
        val s = side / outW
        return Affine(s, 0f, cx - side / 2f, 0f, side / outH, cy - side / 2f)
    }

    /**
     * Samples [src] (ARGB_8888 ints, raw sensor orientation, size srcW x srcH) through [t] (defined in upright
     * coordinates) into [outRgb] (HWC float, 3 per pixel, values 0..255) and [outGray] (0..255).
     * @param rotation degrees clockwise that the raw buffer must be rotated to be upright (0/90/180/270).
     */
    fun sample(
        src: IntArray, srcW: Int, srcH: Int, rotation: Int, t: Affine,
        outW: Int, outH: Int, outRgb: FloatArray?, outGray: FloatArray?,
    ) {
        val upW = if (rotation % 180 == 0) srcW else srcH
        val upH = if (rotation % 180 == 0) srcH else srcW
        var o = 0
        for (v in 0 until outH) {
            for (u in 0 until outW) {
                val ux = t.mapX(u + 0.5f, v + 0.5f) - 0.5f
                val uy = t.mapY(u + 0.5f, v + 0.5f) - 0.5f
                var r = 0f; var g = 0f; var bl = 0f
                if (ux >= 0 && uy >= 0 && ux <= upW - 1 && uy <= upH - 1) {
                    val x0 = floor(ux).toInt(); val y0 = floor(uy).toInt()
                    val x1 = (x0 + 1).coerceAtMost(upW - 1); val y1 = (y0 + 1).coerceAtMost(upH - 1)
                    val fx = ux - x0; val fy = uy - y0
                    val p00 = src[rawIndex(x0, y0, srcW, srcH, rotation)]
                    val p10 = src[rawIndex(x1, y0, srcW, srcH, rotation)]
                    val p01 = src[rawIndex(x0, y1, srcW, srcH, rotation)]
                    val p11 = src[rawIndex(x1, y1, srcW, srcH, rotation)]
                    val w00 = (1 - fx) * (1 - fy); val w10 = fx * (1 - fy); val w01 = (1 - fx) * fy; val w11 = fx * fy
                    r = w00 * ((p00 shr 16) and 255) + w10 * ((p10 shr 16) and 255) + w01 * ((p01 shr 16) and 255) + w11 * ((p11 shr 16) and 255)
                    g = w00 * ((p00 shr 8) and 255) + w10 * ((p10 shr 8) and 255) + w01 * ((p01 shr 8) and 255) + w11 * ((p11 shr 8) and 255)
                    bl = w00 * (p00 and 255) + w10 * (p10 and 255) + w01 * (p01 and 255) + w11 * (p11 and 255)
                }
                if (outRgb != null) { outRgb[o * 3] = r; outRgb[o * 3 + 1] = g; outRgb[o * 3 + 2] = bl }
                if (outGray != null) outGray[o] = 0.299f * r + 0.587f * g + 0.114f * bl
                o++
            }
        }
    }

    companion object {
        /** ArcFace/InsightFace canonical eye centres for a 112x112 crop. */
        val CANON_LEFT = PointF(38.2946f, 51.6963f)
        val CANON_RIGHT = PointF(73.5318f, 51.5014f)

        /** Maps an upright pixel (x,y) to the raw buffer index for a buffer that needs [rotation] deg CW. */
        fun rawIndex(x: Int, y: Int, srcW: Int, srcH: Int, rotation: Int): Int = when (rotation) {
            90 -> { val rx = y; val ry = srcH - 1 - x; ry * srcW + rx }
            180 -> { val rx = srcW - 1 - x; val ry = srcH - 1 - y; ry * srcW + rx }
            270 -> { val rx = srcW - 1 - y; val ry = x; ry * srcW + rx }
            else -> y * srcW + x
        }

        fun eyeDistance(l: PointF, r: PointF) = sqrt((r.x - l.x) * (r.x - l.x) + (r.y - l.y) * (r.y - l.y))
    }
}
