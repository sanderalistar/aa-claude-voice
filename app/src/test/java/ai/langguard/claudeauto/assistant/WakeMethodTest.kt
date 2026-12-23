package ai.langguard.claudeauto.assistant

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WakeMethodTest {
    private val all = WakeMethod.entries.toSet()

    @Test
    fun automaticTriesTheAvailableMethodsPowerButtonFirst() {
        val plan = WakeMethod.plan(pinned = null, available = all, failed = emptySet())
        // Never the ones that may open a text chat on the phone.
        assertEquals(listOf(WakeMethod.POWER_BUTTON, WakeMethod.SHOW_ASSIST, WakeMethod.VOICE_SESSION), plan)
        assertEquals(WakeMethod.POWER_BUTTON, plan.first())
    }

    @Test
    fun automaticSkipsUnavailableAndFailedMethods() {
        val plan = WakeMethod.plan(
            pinned = null,
            available = setOf(WakeMethod.POWER_BUTTON, WakeMethod.SHOW_ASSIST, WakeMethod.VOICE_COMMAND),
            failed = setOf(WakeMethod.POWER_BUTTON),
        )
        assertEquals(listOf(WakeMethod.SHOW_ASSIST), plan)
    }

    @Test
    fun aConfirmedMethodIsUsedOnItsOwn() {
        val plan = WakeMethod.plan(pinned = WakeMethod.VOICE_SESSION, available = all, failed = emptySet())
        assertEquals(listOf(WakeMethod.VOICE_SESSION), plan)
    }

    @Test
    fun aConfirmedMethodThatIsNoLongerAvailableIsDropped() {
        // Confirmed "Power-button assist", then switched the assistant back to another app: it must
        // not wake that assistant instead.
        val plan = WakeMethod.plan(
            pinned = WakeMethod.POWER_BUTTON,
            available = setOf(WakeMethod.VOICE_COMMAND),
            failed = emptySet(),
        )
        assertTrue(plan.isEmpty())
    }

    @Test
    fun aMethodAutomaticModeSkipsCanStillBeChosen() {
        val plan = WakeMethod.plan(pinned = WakeMethod.ASSIST_ACTIVITY, available = all, failed = emptySet())
        assertEquals(listOf(WakeMethod.ASSIST_ACTIVITY), plan)
    }

    @Test
    fun nothingAvailableMeansNothingToTry() {
        assertTrue(WakeMethod.plan(pinned = null, available = emptySet(), failed = emptySet()).isEmpty())
    }

    @Test
    fun onlySessionsCanShowOverASecureLockScreen() {
        val usable = WakeMethod.usableWhileSecurelyLocked(WakeMethod.entries, AssistantMode.SESSION)
        assertEquals(listOf(WakeMethod.POWER_BUTTON, WakeMethod.SHOW_ASSIST, WakeMethod.VOICE_SESSION), usable)
    }

    @Test
    fun anAppScreenAssistantCantBeWokenThroughTheLockScreen() {
        val usable = WakeMethod.usableWhileSecurelyLocked(
            listOf(WakeMethod.POWER_BUTTON, WakeMethod.ASSIST_ACTIVITY, WakeMethod.HANDS_FREE),
            AssistantMode.ACTIVITY,
        )
        assertTrue(usable.isEmpty())
    }

    @Test
    fun onlyTheWindowBoundMethodsWaitForFocus() {
        assertEquals(setOf(WakeMethod.SHOW_ASSIST, WakeMethod.VOICE_SESSION), WakeMethod.entries.filter { it.needsFocus }.toSet())
        assertFalse(WakeMethod.POWER_BUTTON.needsFocus)
    }
}
