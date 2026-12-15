package top.dzhz.plugin.pomodoro

import android.os.Handler
import android.os.Looper
import android.util.AtomicFile
import com.xjtu.toolbox.plugin.api.Plugin
import com.xjtu.toolbox.plugin.api.PluginContext
import com.xjtu.toolbox.plugin.api.PluginEntry
import com.xjtu.toolbox.plugin.api.PluginTimerHost
import com.xjtu.toolbox.plugin.api.PluginTimerListener
import com.xjtu.toolbox.plugin.api.PluginTool
import org.json.JSONObject
import java.io.File
import java.io.FileNotFoundException
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit

class PomodoroEntry : PluginEntry {
    override fun create(context: PluginContext): Plugin = PomodoroPlugin(context)
}

private class PomodoroPlugin(context: PluginContext) : Plugin, PluginTimerListener {
    private val controller = PomodoroController(context)
    private val page = PomodoroPage(context.applicationContext, controller)

    override fun pages() = listOf(page)
    override fun tools() = emptyList<PluginTool>()

    override fun onTimerElapsed(endsAtMs: Long) {
        controller.update(expectedDeadline = endsAtMs)
    }
}

internal class PomodoroController(private val context: PluginContext) {
    private val host = context as PluginTimerHost
    private val main = Handler(Looper.getMainLooper())
    private val work = ThreadPoolExecutor(0, 1, 15, TimeUnit.SECONDS, LinkedBlockingQueue())

    @Volatile var state: PomodoroState? = null
        private set

    private val file by lazy { AtomicFile(File(context.dataDir(), "pomodoro.json")) }

    fun hasDndAccess() = host.hasTimerDndAccess()

    fun submit(change: (PomodoroState, Long) -> PomodoroState, done: (Exception?) -> Unit) {
        work.execute {
            val failure = try {
                update(change = change)
                null
            } catch (e: Exception) {
                e
            }
            main.post { done(failure) }
        }
    }

    @Synchronized
    fun update(
        expectedDeadline: Long? = null,
        change: (PomodoroState, Long) -> PomodoroState = { current, _ -> current },
    ) {
        val previous = state ?: readState()
        if (expectedDeadline != null && previous.timer.endsAt != expectedDeadline) return
        val now = System.currentTimeMillis()
        val advanced = previous.timer.completeIfDue(previous.settings, now)
        val updated = change(previous.copy(timer = advanced), now)
        if (updated != previous) writeState(updated)
        state = updated

        if (advanced != previous.timer) {
            // 页面可能先于闹钟发现到期。提醒前撤掉旧阶段的勿扰请求。
            host.cancelTimer()
            context.notify("${previous.timer.phase.label}结束", "下一阶段：${updated.timer.phase.label}")
        }
        val deadline = updated.timer.endsAt
        val synced = if (deadline == null) {
            host.cancelTimer()
        } else {
            val focusDnd = updated.timer.phase == PomodoroPhase.FOCUS && updated.settings.focusDnd
            host.scheduleTimer(deadline, focusDnd)
        }
        if (!synced) {
            if (deadline != null) {
                val paused = updated.copy(timer = updated.timer.pause(now))
                writeState(paused)
                state = paused
                host.cancelTimer()
            }
            error("宿主计时排程失败")
        }
    }

    private fun readState(): PomodoroState {
        val bytes = try {
            file.readFully()
        } catch (_: FileNotFoundException) {
            return PomodoroState()
        }
        val json = JSONObject(bytes.toString(Charsets.UTF_8))
        val settings = PomodoroSettings(
            focusMinutes = json.getInt("focus"),
            shortBreakMinutes = json.getInt("short"),
            longBreakMinutes = json.getInt("long"),
            longBreakEvery = json.getInt("interval"),
            autoStart = json.getBoolean("auto"),
            focusDnd = json.getBoolean("dnd"),
        )
        val timer = PomodoroTimer(
            phase = PomodoroPhase.valueOf(json.getString("phase")),
            completedInCycle = json.getInt("completed"),
            durationMs = json.getLong("duration"),
            pausedRemainingMs = json.optionalLong("remaining"),
            startedAt = json.optionalLong("startedAt"),
            endsAt = json.optionalLong("endsAt"),
        )
        return PomodoroState(timer, settings)
    }

    private fun JSONObject.optionalLong(key: String): Long? = if (isNull(key)) null else getLong(key)

    private fun writeState(state: PomodoroState) {
        val (timer, settings) = state
        val bytes = JSONObject()
            .put("focus", settings.focusMinutes)
            .put("short", settings.shortBreakMinutes)
            .put("long", settings.longBreakMinutes)
            .put("interval", settings.longBreakEvery)
            .put("auto", settings.autoStart)
            .put("dnd", settings.focusDnd)
            .put("phase", timer.phase.name)
            .put("completed", timer.completedInCycle)
            .put("duration", timer.durationMs)
            .put("remaining", timer.pausedRemainingMs)
            .put("startedAt", timer.startedAt)
            .put("endsAt", timer.endsAt)
            .toString().toByteArray(Charsets.UTF_8)
        val output = file.startWrite()
        try {
            output.write(bytes)
            file.finishWrite(output)
        } catch (e: Exception) {
            file.failWrite(output)
            throw e
        }
    }
}
