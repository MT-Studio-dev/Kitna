package app.kitna

import app.kitna.data.ReportWindowState
import app.kitna.data.selectReportWindow
import org.junit.Assert.*
import org.junit.Test

class BugReportWindowSelectionTest {
    @Test fun focusedDialogIsCapturedInsteadOfUnderlyingActivity() {
        assertEquals(1, selectReportWindow(listOf(ReportWindowState(true, false, false), ReportWindowState(true, true, false)), 0))
    }
    @Test fun visibleSecureWindowPreventsFallbackCaptureEvenWithoutFocus() {
        assertNull(selectReportWindow(listOf(ReportWindowState(true, true, false), ReportWindowState(true, false, true)), 0))
    }
    @Test fun hiddenSecureWindowDoesNotBlockCurrentAppScreen() {
        assertEquals(0, selectReportWindow(listOf(ReportWindowState(true, true, false), ReportWindowState(false, false, true)), 0))
    }
    @Test fun noFocusedWindowFallsBackOnlyToVisibleActivity() {
        assertEquals(0, selectReportWindow(listOf(ReportWindowState(true, false, false), ReportWindowState(true, false, false)), 0))
        assertNull(selectReportWindow(listOf(ReportWindowState(false, false, false)), 0))
        assertNull(selectReportWindow(emptyList(), 0))
    }
}
