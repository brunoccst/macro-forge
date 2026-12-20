package macroforge.logic

import macroforge.Point
import org.opencv.core.Core
import org.opencv.core.CvType
import org.opencv.core.Mat
import org.opencv.core.Rect
import org.opencv.imgproc.Imgproc

/**
 * Measures how far a pannable map moved between two screenshots (OpenCV phase correlation), so a
 * [MapSweep.Recording] knows what each drag really did.
 */
object ViewShift {
    /** Phase correlation below this confidence is no measurement. */
    internal const val MIN_RESPONSE = 0.05

    /** A grey picture as floats, so the shift logic runs without OpenCV (unit tests use their own [Engine]). */
    class Gray(val w: Int, val h: Int, val px: FloatArray) {
        fun crop(x: Int, y: Int, cw: Int, ch: Int): Gray {
            val out = FloatArray(cw * ch)
            for (j in 0 until ch) System.arraycopy(px, (y + j) * w + x, out, j * cw, cw)
            return Gray(cw, ch, out)
        }
    }

    /** A residual shift in pixels (content of the first picture moved to the second) and how sure it is. */
    class Hit(val dx: Double, val dy: Double, val response: Double)

    /** Finds the small residual shift between two same-size windows; null when they don't correlate. */
    fun interface Engine { fun correlate(a: Gray, b: Gray): Hit? }

    /** Phase correlation with a Hanning window. */
    private val openCv = Engine { a, b ->
        val ma = Mat(a.h, a.w, CvType.CV_32F); val mb = Mat(b.h, b.w, CvType.CV_32F); val win = Mat()
        try {
            ma.put(0, 0, a.px); mb.put(0, 0, b.px)
            Imgproc.createHanningWindow(win, ma.size(), CvType.CV_32F)
            val resp = DoubleArray(1)
            val s = Imgproc.phaseCorrelate(ma, mb, win, resp)
            Hit(s.x, s.y, resp[0])
        } finally { ma.release(); mb.release(); win.release() }
    }

    /** Smallest window (pixels, each side) a candidate may correlate. */
    private const val MIN_WINDOW = 24

    /**
     * How far the content of [before] moved to [after] (both grey, same size), as fractions of the
     * screen, looking only at [area] (fractions) so fixed buttons and bars don't pull the result to zero.
     * [expected] is the finger's drag: the content follows the finger, so it is a hint. See [measure] with an [Engine].
     */
    fun measure(before: Mat, after: Mat, area: MapSweep.Safe, expected: Point): Point? {
        val w = before.cols(); val h = before.rows()
        if (w == 0 || h == 0 || after.cols() != w || after.rows() != h) return null
        val ga = toGray(before); val gb = toGray(after)
        measure(ga, gb, area, expected, openCv)?.let { return it }
        // phase correlation lost it: find where a patch went instead
        val r = Rect((area.xMin * w).toInt(), (area.yMin * h).toInt(), (area.width * w).toInt(), (area.height * h).toInt())
        val m = byPatch(before, after, r, expected) ?: return null
        return if (m.x * expected.x + m.y * expected.y < 0) null else m
    }

    private fun toGray(m: Mat): Gray {
        val f = Mat()
        try {
            m.convertTo(f, CvType.CV_32F)
            val px = FloatArray(f.cols() * f.rows())
            f.get(0, 0, px)
            return Gray(f.cols(), f.rows(), px)
        } finally { f.release() }
    }

    /**
     * The finger's drag is a hint of the shift: for each hint (the drag, half of it for a pan an edge cut
     * short, and none) the window of [before] is moved back by the hint, so only a small residual is left
     * for [engine] to find; the hint plus that residual is the candidate. The most certain candidate wins.
     * A result against the drag's direction is no measurement (content follows the finger).
     */
    fun measure(before: Gray, after: Gray, area: MapSweep.Safe, expected: Point, engine: Engine): Point? {
        val w = before.w; val h = before.h
        if (w == 0 || h == 0 || after.w != w || after.h != h) return null
        val rx = (area.xMin * w).toInt(); val ry = (area.yMin * h).toInt()
        val rw = (area.width * w).toInt(); val rh = (area.height * h).toInt()
        val hints = listOf(expected, Point(expected.x / 2, expected.y / 2), Point(0.0, 0.0))
        var best: Point? = null
        var bestResp = MIN_RESPONSE
        val tried = HashSet<Pair<Int, Int>>()
        for (hint in hints) {
            val hx = Math.round(hint.x * w).toInt(); val hy = Math.round(hint.y * h).toInt()
            if (!tried.add(hx to hy)) continue
            // after-window: the area, cut to where the content moved by the hint is still inside the area
            val ax = maxOf(rx, rx + hx); val ay = maxOf(ry, ry + hy)
            val ax2 = minOf(rx + rw, rx + rw + hx); val ay2 = minOf(ry + rh, ry + rh + hy)
            val cw = ax2 - ax; val ch = ay2 - ay
            if (cw < MIN_WINDOW || ch < MIN_WINDOW) continue
            val a = before.crop(ax - hx, ay - hy, cw, ch)
            val b = after.crop(ax, ay, cw, ch)
            val hit = engine.correlate(a, b) ?: continue
            if (hit.response <= bestResp) continue
            val x = (hx + hit.dx) / w; val y = (hy + hit.dy) / h
            if (x * expected.x + y * expected.y < 0) continue
            best = Point(x, y); bestResp = hit.response
        }
        return best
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
