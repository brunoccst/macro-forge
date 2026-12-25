package macroforge

import org.junit.Assert.assertEquals
import org.junit.Test

class OverlayFitTest {
    @Test fun oneColumnWhileTheyFit() {
        assertEquals(1, OverlayFit.columns(count = 6, rowPx = 52, freePx = 312))
    }

    @Test fun moreColumnsOnAShortScreen() {
        assertEquals(2, OverlayFit.columns(count = 6, rowPx = 52, freePx = 311))
        assertEquals(3, OverlayFit.columns(count = 6, rowPx = 52, freePx = 104))
    }

    @Test fun neverMoreThanOneRow() {
        assertEquals(6, OverlayFit.columns(count = 6, rowPx = 52, freePx = 10))
        assertEquals(1, OverlayFit.columns(count = 0, rowPx = 52, freePx = 10))
    }

    @Test fun theHandleMovesUpOnlyByWhatIsMissingAndNotOffTheTop() {
        assertEquals(0, OverlayFit.lift(needPx = 100, freePx = 150, yPx = 300))
        assertEquals(60, OverlayFit.lift(needPx = 100, freePx = 40, yPx = 300))
        assertEquals(20, OverlayFit.lift(needPx = 100, freePx = -50, yPx = 20))
    }
}
