package macroforge.logic

import macroforge.Point
import org.opencv.core.Core
import org.opencv.core.Mat
import org.opencv.core.Rect
import org.opencv.imgproc.Imgproc

/**
 * Measures how far a pannable map moved between two screenshots (OpenCV phase correlation), so a
 * [MapSweep.Recording] knows what each drag really did.
 */
object ViewShift {
    /** Phase correlation below this confidence is no measurement. */
    private const val MIN_RESPONSE = 0.05

    /**
     * How far the content of [before] moved to [after] (both grey, same size), as fractions of the
     * screen, looking only at [area] (fractions) so fixed buttons and bars don't pull the result to zero.
     * [expected] is the finger's drag: the content follows the finger, so the result's sign is set
     * to agree with it. Null when the two pictures don't correlate.
     */
    fun measure(before: Mat, after: Mat, area: MapSweep.Safe, expected: Point): Point? {
        val w = before.cols(); val h = before.rows()
        if (w == 0 || h == 0 || after.cols() != w || after.rows() != h) return null
        val r = Rect((area.xMin * w).toInt(), (area.yMin * h).toInt(), (area.width * w).toInt(), (area.height * h).toInt())
        val a = Mat(); val b = Mat(); val win = Mat()
        try {
            Mat(before, r).convertTo(a, org.opencv.core.CvType.CV_32F)
            Mat(after, r).convertTo(b, org.opencv.core.CvType.CV_32F)
            Imgproc.createHanningWindow(win, a.size(), org.opencv.core.CvType.CV_32F)
            val resp = DoubleArray(1)
            val s = Imgproc.phaseCorrelate(a, b, win, resp)
            var x: Double; var y: Double
            if (resp[0] >= MIN_RESPONSE) {
                x = s.x / w; y = s.y / h
            } else {
                // phase correlation lost a big pan over a repeating picture: find where a patch went instead
                val m = byPatch(before, after, r, expected) ?: return null
                x = m.x; y = m.y
            }
            if (x * expected.x + y * expected.y < 0) { x = -x; y = -y }
            return Point(x, y)
        } finally { a.release(); b.release(); win.release() }
    }

    /** A patch match below this score is no measurement. */
    private const val MIN_PATCH_SCORE = 0.7

    /**
     * Where the content of [before] went in [after], by finding a patch of [before] in [after]
     * (normalised cross-correlation). The patch is cut from the side the content moves away from, so
     * it is still on screen after a big pan; null when no patch matches well.
     */
    private fun byPatch(before: Mat, after: Mat, r: Rect, expected: Point): Point? {
        val w = before.cols(); val h = before.rows()
        val pw = r.width * 2 / 5; val ph = r.height * 2 / 5
        if (pw < 16 || ph < 16) return null
        // content follows the finger: it leaves the side opposite to the drag
        val px = when { expected.x > 0.05 -> r.x; expected.x < -0.05 -> r.x + r.width - pw; else -> r.x + (r.width - pw) / 2 }
        val py = when { expected.y > 0.05 -> r.y; expected.y < -0.05 -> r.y + r.height - ph; else -> r.y + (r.height - ph) / 2 }
        val patch = Mat(before, Rect(px, py, pw, ph))
        val res = Mat()
        try {
            Imgproc.matchTemplate(Mat(after, r), patch, res, Imgproc.TM_CCOEFF_NORMED)
            val best = Core.minMaxLoc(res)
            if (best.maxVal < MIN_PATCH_SCORE) return null
            val x = (r.x + best.maxLoc.x - px) / w
            val y = (r.y + best.maxLoc.y - py) / h
            return Point(x, y)
        } finally { res.release() }
    }
}
