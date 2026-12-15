package top.dzhz.plugin.pomodoro

import android.app.AlarmManager
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.content.Context
import android.content.Intent
import android.provider.Settings
import android.util.Log
import com.xjtu.toolbox.plugin.api.PluginPage
import com.xjtu.toolbox.plugin.api.UiAlign
import com.xjtu.toolbox.plugin.api.UiButtonNode
import com.xjtu.toolbox.plugin.api.UiButtonStyle
import com.xjtu.toolbox.plugin.api.UiCardNode
import com.xjtu.toolbox.plugin.api.UiColumnNode
import com.xjtu.toolbox.plugin.api.UiFieldNode
import com.xjtu.toolbox.plugin.api.UiFlowRowNode
import com.xjtu.toolbox.plugin.api.UiListItemNode
import com.xjtu.toolbox.plugin.api.UiLoadingNode
import com.xjtu.toolbox.plugin.api.UiNode
import com.xjtu.toolbox.plugin.api.UiProgressNode
import com.xjtu.toolbox.plugin.api.UiSwitchNode
import com.xjtu.toolbox.plugin.api.UiTextColor
import com.xjtu.toolbox.plugin.api.UiTextNode
import com.xjtu.toolbox.plugin.api.UiTextStyle
import java.util.Locale

internal class PomodoroPage(
    private val context: Context,
    private val controller: PomodoroController,
) : PluginPage() {
    private val main = Handler(Looper.getMainLooper())
    private var checkedDeadline: Long? = null
    private var busy = false
    private var error: String? = null
    private var draft: List<String>? = null
    private val tick = object : Runnable {
        override fun run() {
            val deadline = controller.state?.timer?.endsAt
            if (!busy && deadline != null && deadline != checkedDeadline && System.currentTimeMillis() >= deadline) {
                checkedDeadline = deadline
                update { current, _ -> current }
            }
            invalidate()
            main.postDelayed(this, 500L)
        }
    }

    override fun id() = "timer"
    override fun title() = "番茄钟"

    override fun onResume() {
        main.removeCallbacks(tick)
        checkedDeadline = null
        error = null
        update { current, _ -> current }
        main.post(tick)
    }

    override fun onPause() {
        main.removeCallbacks(tick)
    }

    override fun render(): UiNode {
        val state = controller.state
        return UiColumnNode(buildList {
            if (state == null && error == null) add(UiLoadingNode())
            else if (state == null) add(UiButtonNode("重试", "retry", enabled = !busy))
            else if (draft == null) add(timerCard(state))
            else add(settingsCard(state, requireNotNull(draft)))
            error?.let { add(UiTextNode(it, color = UiTextColor.Error)) }
        })
    }

    private fun timerCard(state: PomodoroState): UiNode {
        val (timer, settings) = state
        val remaining = timer.remaining(System.currentTimeMillis())
        val seconds = (remaining + 999) / 1_000
        val status = when {
            timer.endsAt != null -> "计时中"
            timer.pausedRemainingMs != null -> "已暂停"
            else -> "待开始"
        }
        val round = (timer.completedInCycle + 1).coerceAtMost(settings.longBreakEvery)
        val phase = if (timer.phase == PomodoroPhase.FOCUS) "专注 · 第 $round / ${settings.longBreakEvery} 轮"
            else timer.phase.label
        return UiCardNode(UiColumnNode(
            alignment = UiAlign.Center,
            children = listOf(
                UiTextNode(phase, UiTextStyle.Section),
                UiTextNode(String.format(Locale.ROOT, "%02d:%02d", seconds / 60, seconds % 60), UiTextStyle.Display, bold = true),
                UiTextNode(status, UiTextStyle.Caption, secondary = true),
                UiProgressNode(1f - remaining.toFloat() / timer.durationMs),
                UiFlowRowNode(listOf(
                    when {
                        timer.endsAt != null -> UiButtonNode("暂停", "pause", enabled = !busy)
                        timer.pausedRemainingMs != null -> UiButtonNode("继续", "start", enabled = !busy)
                        else -> UiButtonNode("开始", "start", enabled = !busy)
                    },
                    UiButtonNode("重置", "reset", UiButtonStyle.Tonal, enabled = !busy),
                    UiButtonNode("跳过", "skip", UiButtonStyle.Tonal, enabled = !busy),
                    UiButtonNode("设置", "settings", UiButtonStyle.Plain),
                )),
            ),
        ))
    }

    private fun settingsCard(state: PomodoroState, values: List<String>): UiNode =
        UiCardNode(UiColumnNode(buildList {
            add(UiTextNode("番茄钟设置", UiTextStyle.Section))
            labels.forEachIndexed { index, label ->
                add(UiFieldNode(label, values[index], "duration/$index"))
            }
            add(UiTextNode("时长为 1–180 分钟，长休息间隔为 1–20 轮。计时或暂停中的阶段保留原时长。", UiTextStyle.Caption, secondary = true))
            add(UiSwitchNode("自动开始下一阶段", state.settings.autoStart, "auto", enabled = !busy))
            add(UiSwitchNode("专注时开启勿扰", state.settings.focusDnd, "dnd", enabled = !busy))
            if (state.settings.focusDnd && !controller.hasDndAccess()) {
                add(UiListItemNode("授权勿扰访问", "允许盒子在专注时切换勿扰", actionId = "dnd_access"))
            }
            if (context.getSystemService(AlarmManager::class.java)?.canScheduleExactAlarms() != true) {
                add(UiListItemNode("允许精确闹钟", "后台提醒可能延迟", actionId = "exact"))
            }
            add(UiListItemNode("系统通知设置", "管理盒子的插件通知", actionId = "notifications"))
            add(UiFlowRowNode(listOf(
                UiButtonNode("保存时长", "save", enabled = !busy),
                UiButtonNode("返回计时", "close", UiButtonStyle.Tonal),
            )))
        }))

    override fun onAction(actionId: String, value: String?) {
        val state = controller.state
        if (state == null) {
            if (actionId == "retry") update { current, _ -> current }
            return
        }
        error = null
        when {
            actionId.startsWith("duration/") -> {
                val index = actionId.substringAfter('/').toIntOrNull() ?: return
                val values = draft ?: return
                if (index in values.indices && value != null && value.length <= 3) {
                    draft = values.toMutableList().apply { set(index, value) }
                }
            }
            actionId == "settings" -> with(state.settings) {
                draft = listOf(focusMinutes, shortBreakMinutes, longBreakMinutes, longBreakEvery).map { it.toString() }
            }
            actionId == "close" -> draft = null
            actionId == "save" -> saveDurations()
            actionId == "auto" -> update { current, _ ->
                current.copy(settings = current.settings.copy(autoStart = value == "true"))
            }
            actionId == "dnd" -> update { current, _ ->
                current.copy(settings = current.settings.copy(focusDnd = value == "true"))
            }
            actionId == "dnd_access" -> openSettings(Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS))
            actionId == "exact" -> openSettings(
                Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, Uri.parse("package:${context.packageName}")),
            )
            actionId == "notifications" -> openSettings(
                Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName),
            )
            actionId == "retry" -> update { current, _ -> current }
            else -> update { current, now ->
                // 闹钟可能已切到下一阶段，旧阶段按钮不能影响新阶段。
                if (current.timer != state.timer) current
                else current.copy(timer = when (actionId) {
                    "start" -> current.timer.start(now)
                    "pause" -> current.timer.pause(now)
                    "reset" -> current.timer.reset(current.settings)
                    "skip" -> current.timer.skip(current.settings, now)
                    else -> current.timer
                })
            }
        }
        invalidate()
    }

    private fun saveDurations() {
        val values = draft?.mapNotNull { it.toIntOrNull() } ?: return
        if (values.size != labels.size || values.take(3).any { it !in 1..180 } || values.last() !in 1..20) {
            error = "请输入有效的时长和轮数"
            return
        }
        update(onSaved = { draft = null }) { current, _ ->
            val settings = current.settings.copy(
                focusMinutes = values[0], shortBreakMinutes = values[1],
                longBreakMinutes = values[2], longBreakEvery = values[3],
            )
            val timer = current.timer
            val ready = timer.endsAt == null && timer.pausedRemainingMs == null
            current.copy(settings = settings, timer = if (ready) timer.reset(settings) else timer)
        }
    }

    private fun update(onSaved: () -> Unit = {}, change: (PomodoroState, Long) -> PomodoroState) {
        if (busy) return
        busy = true
        controller.submit(change) { failure ->
            busy = false
            if (failure == null) onSaved()
            else {
                Log.w("Pomodoro", "番茄钟操作失败", failure)
                error = "番茄钟状态或后台排程更新失败"
            }
            invalidate()
        }
        invalidate()
    }

    private fun openSettings(intent: Intent) {
        if (runCatching { context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.isFailure) {
            error = "无法打开系统设置"
        }
    }

    private companion object {
        val labels = listOf("专注时长（分钟）", "短休息时长（分钟）", "长休息时长（分钟）", "长休息间隔（轮）")
    }
}
