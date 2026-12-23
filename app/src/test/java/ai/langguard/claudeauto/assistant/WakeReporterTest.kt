package ai.langguard.claudeauto.assistant

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class WakeReporterTest {
    @Test
    fun aResultOnlyLandsIfNothingNewerWasReported() {
        val checkIn = WakeReporter.report(WakeState.WAKING)
        val newer = WakeReporter.report(WakeState.SENT, WakeMethod.POWER_BUTTON)

        // A stale attempt finishing late must not hide the newer hand-off.
        assertFalse(WakeReporter.reportIfCurrent(checkIn, WakeState.FAILED))
        assertSame(newer, WakeReporter.status.value)

        assertTrue(WakeReporter.reportIfCurrent(newer, WakeState.LISTENING))
        assertEquals(WakeState.LISTENING, WakeReporter.status.value.state)
    }

    @Test
    fun aMissingCheckInNeverReports() {
        val before = WakeReporter.report(WakeState.IDLE)
        assertFalse(WakeReporter.reportIfCurrent(null, WakeState.FAILED))
        assertSame(before, WakeReporter.status.value)
    }

    @Test
    fun setupProblemsAreTheOnesTheDriverMustFixOnThePhone() {
        val setup = WakeState.entries.filter { it.isSetupProblem }.toSet()
        assertEquals(
            setOf(WakeState.NEEDS_PERMISSION, WakeState.NOT_ASSISTANT, WakeState.NOT_INSTALLED, WakeState.END_NEEDS_PERMISSION),
            setup,
        )
        val problems = WakeState.entries.filter { it.isProblem }.toSet()
        assertEquals(setup + WakeState.NEEDS_UNLOCK + WakeState.FAILED + WakeState.END_FAILED + WakeState.NOT_LISTENING, problems)
    }

    @Test
    fun onlyAHandOffMeansClaudeHasTheConversation() {
        val handedOff = WakeState.entries.filter { it.isHandedOff }.toSet()
        assertEquals(setOf(WakeState.SENT, WakeState.LISTENING), handedOff)
    }
}
