package top.dzhz.plugin.pomodoro

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PomodoroTimerTest {
    private val settings = PomodoroSettings()
    private val start = 1_000_000L

    @Test
    fun defaultCycleHasThreeShortBreaksThenOneLongBreak() {
        var timer = PomodoroTimer()
        repeat(4) { index ->
            val focus = timer.start(start)
            assertEquals(25 * 60_000L, focus.durationMs)
            timer = focus.completeIfDue(settings, requireNotNull(focus.endsAt))
            val expected = if (index == 3) PomodoroPhase.LONG_BREAK else PomodoroPhase.SHORT_BREAK
            assertEquals(expected, timer.phase)
            assertEquals(index + 1, timer.completedInCycle)
            assertEquals((if (index == 3) 15 else 5) * 60_000L, timer.durationMs)
            assertNull(timer.endsAt)
            val rest = timer.start(start)
            timer = rest.completeIfDue(settings, requireNotNull(rest.endsAt))
            assertEquals(PomodoroPhase.FOCUS, timer.phase)
        }
        assertEquals(0, timer.completedInCycle)
    }

    @Test
    fun pauseAndResumeUseStoredRemainingTime() {
        val paused = PomodoroTimer().start(start).pause(start + 30_000L)
        val resumeAt = start + 86_400_000L
        assertEquals(24 * 60_000L + 30_000L, paused.remaining(resumeAt))
        val resumed = paused.start(resumeAt)
        assertEquals(resumeAt, resumed.startedAt)
        assertEquals(resumeAt + 24 * 60_000L + 30_000L, resumed.endsAt)
    }

    @Test
    fun automaticTransitionUsesDeadlineButStopsAfterMissingAnEntireStage() {
        val auto = settings.copy(autoStart = true)
        val focus = PomodoroTimer().start(start)
        val deadline = requireNotNull(focus.endsAt)
        assertEquals(focus, focus.completeIfDue(auto, deadline - 1))
        val short = focus.completeIfDue(auto, deadline + 30_000L)
        assertEquals(deadline, short.startedAt)
        assertEquals(4 * 60_000L + 30_000L, short.remaining(deadline + 30_000L))

        val missed = focus.completeIfDue(auto, deadline + 5 * 60_000L)
        assertEquals(PomodoroPhase.SHORT_BREAK, missed.phase)
        assertEquals(1, missed.completedInCycle)
        assertNull(missed.endsAt)
    }

    @Test
    fun skipDoesNotCreditFocusAndResetPreservesStageAndRound() {
        val custom = settings.copy(focusMinutes = 40, shortBreakMinutes = 3, longBreakEvery = 2)
        val focus = PomodoroTimer(completedInCycle = 1).start(start)
        val skipped = focus.skip(custom, start + 10_000L)
        assertEquals(PomodoroPhase.SHORT_BREAK, skipped.phase)
        assertEquals(1, skipped.completedInCycle)
        assertEquals(3 * 60_000L, skipped.durationMs)
        val reset = focus.reset(custom)
        assertEquals(PomodoroPhase.FOCUS, reset.phase)
        assertEquals(1, reset.completedInCycle)
        assertEquals(40 * 60_000L, reset.durationMs)
        assertNull(reset.endsAt)
        assertEquals(PomodoroPhase.LONG_BREAK, focus.completeIfDue(custom, requireNotNull(focus.endsAt)).phase)
    }
}
