package top.dzhz.plugin.pomodoro


internal enum class PomodoroPhase(val label: String) {
    FOCUS("专注"),
    SHORT_BREAK("短休息"),
    LONG_BREAK("长休息"),
}

internal data class PomodoroSettings(
    val focusMinutes: Int = 25,
    val shortBreakMinutes: Int = 5,
    val longBreakMinutes: Int = 15,
    val longBreakEvery: Int = 4,
    val autoStart: Boolean = false,
    val focusDnd: Boolean = false,
) {
    fun duration(phase: PomodoroPhase): Long = 60_000L * when (phase) {
        PomodoroPhase.FOCUS -> focusMinutes
        PomodoroPhase.SHORT_BREAK -> shortBreakMinutes
        PomodoroPhase.LONG_BREAK -> longBreakMinutes
    }
}

internal data class PomodoroTimer(
    val phase: PomodoroPhase = PomodoroPhase.FOCUS,
    val completedInCycle: Int = 0,
    val durationMs: Long = 25 * 60_000L,
    val pausedRemainingMs: Long? = null,
    val startedAt: Long? = null,
    val endsAt: Long? = null,
) {
    fun remaining(now: Long): Long =
        (endsAt?.minus(now) ?: pausedRemainingMs ?: durationMs).coerceIn(0, durationMs)

    fun start(now: Long): PomodoroTimer = if (endsAt == null) {
        copy(startedAt = now, endsAt = now + remaining(now), pausedRemainingMs = null)
    } else this

    fun pause(now: Long): PomodoroTimer = if (endsAt != null) {
        copy(startedAt = null, endsAt = null, pausedRemainingMs = remaining(now))
    } else this

    fun reset(settings: PomodoroSettings): PomodoroTimer =
        PomodoroTimer(phase, completedInCycle, settings.duration(phase))

    private fun next(settings: PomodoroSettings, completed: Boolean): PomodoroTimer {
        var count = completedInCycle
        val nextPhase = when (phase) {
            PomodoroPhase.FOCUS -> {
                if (completed) count++
                if (completed && count >= settings.longBreakEvery) PomodoroPhase.LONG_BREAK
                else PomodoroPhase.SHORT_BREAK
            }
            PomodoroPhase.SHORT_BREAK -> PomodoroPhase.FOCUS
            PomodoroPhase.LONG_BREAK -> {
                count = 0
                PomodoroPhase.FOCUS
            }
        }
        return PomodoroTimer(nextPhase, count, settings.duration(nextPhase))
    }

    fun skip(settings: PomodoroSettings, now: Long): PomodoroTimer =
        next(settings, completed = false).let { if (settings.autoStart) it.start(now) else it }

    fun completeIfDue(settings: PomodoroSettings, now: Long): PomodoroTimer {
        val deadline = endsAt ?: return this
        if (now < deadline) return this
        val next = next(settings, completed = true)
        // 短暂延迟仍沿用原定边界。错过整个下一阶段时停在待开始，避免后台空算多轮专注。
        return if (settings.autoStart && now - deadline < next.durationMs) next.start(deadline) else next
    }
}

internal data class PomodoroState(
    val timer: PomodoroTimer = PomodoroTimer(),
    val settings: PomodoroSettings = PomodoroSettings(),
)
