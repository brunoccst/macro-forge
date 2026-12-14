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
            if (resp[0] < MIN_RESPONSE) return null
            var x = s.x / w; var y = s.y / h
            if (x * expected.x + y * expected.y < 0) { x = -x; y = -y }
            return Point(x, y)
        } finally { a.release(); b.release(); win.release() }
    }
}
