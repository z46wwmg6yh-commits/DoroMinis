package com.openminis.app.ui.settings

import android.os.SystemClock
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.openminis.app.tools.AgentToolSwitch
import com.openminis.app.tools.InvalidActionFixturePolicy as Policy
import com.openminis.app.tools.UiActionTool
import kotlinx.coroutines.*
import java.util.UUID

/** Process-local single run. No persistence, reset, external input or session rotation. */
private object InvalidActionRun {
    enum class Phase { NEW, WAITING, DONE, STOPPED }
    val sessionId = "p5-invalid-" + UUID.randomUUID().toString()
    var phase by mutableStateOf(Phase.NEW)
    var running by mutableStateOf(false)
    var summary by mutableStateOf("未运行；只验收非法参数，不验收有效动作或读屏。")
    var readyAt = 0L
    var expiresAt = 0L // fail closed before the production 60s idle session eviction
}

/** Only main's empty-argument bridge call can render this debug-only inline UI. */
@Composable
fun P5InvalidActionEntryBridge() = InvalidActionFixtureEntry()

@Composable
private fun InvalidActionFixtureEntry() {
    val context = LocalContext.current.applicationContext
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val focused = LocalWindowInfo.current.isWindowFocused
    val scope = rememberCoroutineScope()
    var job by remember { mutableStateOf<Job?>(null) }
    val state = InvalidActionRun

    fun stop() {
        if (job?.isActive == true) {
            job?.cancel()
            state.running = false
            state.phase = InvalidActionRun.Phase.STOPPED
            state.summary += "\nSTOPPED：未继续或重放；本次不判通过。"
        }
    }
    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_PAUSE || event == Lifecycle.Event.ON_STOP ||
                event == Lifecycle.Event.ON_DESTROY) stop()
        }
        lifecycle.addObserver(observer)
        onDispose { stop(); lifecycle.removeObserver(observer) }
    }
    LaunchedEffect(focused) { if (!focused) stop() } // never resumes a sequence

    fun startRun(checkCooldown: Boolean) {
        if (state.running || !focused || !lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) return
        if (!AgentToolSwitch.SCREEN.isEnabled(context)) {
            state.summary = "SCREEN_MISSING：请另行手动配置 SCREEN；入口不会自动修改。"
            return
        }
        if (checkCooldown && SystemClock.elapsedRealtime() >= state.expiresAt) {
            state.phase = InvalidActionRun.Phase.STOPPED
            state.summary += "\n会话保留验收窗口已过；未调用工具，不以新 guard 冒充冷却恢复。"
            return
        }
        if (checkCooldown && SystemClock.elapsedRealtime() < state.readyAt) {
            state.summary += "\n尚未真实等待满30秒；未调用工具。"
            return
        }
        state.running = true
        job = scope.launch {
            suspend fun call(input: Policy.NegativeTap): Policy.Category {
                ensureActive()
                val result = withContext(Dispatchers.Default) {
                    ensureActive()
                    check(!checkCooldown || SystemClock.elapsedRealtime() < state.expiresAt)
                    UiActionTool.execute(context, input.arguments(), state.sessionId)
                }
                ensureActive()
                val category = Policy.category(result.success, result.output)
                // No raw output, args, session identifier, image or tool metadata retained.
                state.summary += "\nsuccess=${result.success} / ${category.name}"
                return category
            }
            try {
                if (checkCooldown) {
                    val category = call(Policy.NegativeTap.A)
                    state.phase = if (category == Policy.Category.INVALID) InvalidActionRun.Phase.DONE
                        else InvalidActionRun.Phase.STOPPED
                    state.summary += if (category == Policy.Category.INVALID)
                        "\n同 session 冷却后返回 INVALID（不是 COOLDOWN）。"
                    else "\n冷却后类别不符；本次不判通过。"
                } else {
                    state.summary = "生产 UiActionTool.execute 固定序列："
                    for (input in Policy.sequence) {
                        if (call(input) != Policy.Category.INVALID) {
                            state.phase = InvalidActionRun.Phase.STOPPED
                            return@launch
                        }
                        delay(Policy.INTERVAL_MS)
                    }
                    // Completion of the third failure starts production's real 30s cooldown.
                    state.readyAt = SystemClock.elapsedRealtime() + 30_000L
                    if (call(Policy.NegativeTap.A) == Policy.Category.COOLDOWN) {
                        state.expiresAt = SystemClock.elapsedRealtime() + 55_000L
                        state.phase = InvalidActionRun.Phase.WAITING
                        state.summary += "\n请真实等待至少30秒后手动点击检查；不自动续跑。"
                    } else state.phase = InvalidActionRun.Phase.STOPPED
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                state.phase = InvalidActionRun.Phase.STOPPED
                state.summary += "\nOTHER：异常详情省略，本次不判通过。"
            } finally {
                state.running = false
            }
        }
    }

    SettingsSection(footer = "DEBUG / 仅负坐标拒绝；无真实手势、读屏、模型或主机调用。离页停止，不自动续跑。") {
        Column {
            Text("P5 非法动作验收（进程内固定会话，无重置入口）")
            Text(state.summary)
            TextButton(enabled = !state.running && state.phase == InvalidActionRun.Phase.NEW,
                onClick = { startRun(false) }) { Text("开始：三次非法参数 → 冷却") }
            TextButton(enabled = !state.running && state.phase == InvalidActionRun.Phase.WAITING,
                onClick = { startRun(true) }) { Text("真实等待30秒后：同会话手动检查") }
            TextButton(enabled = state.running, onClick = { stop() }) { Text("停止本地序列") }
        }
    }
}
