package com.openminis.app.ui.workflow

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import com.openminis.app.data.db.AppDatabase
import com.openminis.app.ui.settings.SettingsScaffold
import com.openminis.app.ui.settings.SettingsSection
import com.openminis.app.workflow.ManualWorkflowRuntime
import com.openminis.app.workflow.ManualWorkflowPolicy
import com.openminis.app.workflow.ModelStepRunner
import com.openminis.app.workflow.WorkflowStepPolicy
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Rikka-style step cards with separate execution and acceptance states. */
@Composable
fun WorkflowRunScreen(runId: String, onBack: () -> Unit) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val runtime = remember { ManualWorkflowRuntime(AppDatabase.getInstance(context)) }
    val scope = rememberCoroutineScope()
    var snapshot by remember(runId) { mutableStateOf<ManualWorkflowRuntime.Snapshot?>(null) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var note by remember(runId) { mutableStateOf("") }
    var cancelPrompt by remember { mutableStateOf(false) }
    // [Doro fusion / Ultra workflow model steps] Confirm before a model step
    // sends the step prompt to the model (it costs a model call).
    var modelPrompt by remember { mutableStateOf(false) }
    var modelNote by remember { mutableStateOf<String?>(null) }
    suspend fun reload() { snapshot = withContext(Dispatchers.IO) { runtime.load(runId) } }
    fun action(action: ManualWorkflowRuntime.Action) {
        if (busy) return
        busy = true
        scope.launch {
            try {
                withContext(Dispatchers.IO) { runtime.act(runId, action, note) }
                note = ""
                error = null
                reload()
            } catch (e: CancellationException) { throw e
            } catch (_: Exception) {
                error = "操作未完成，请重新打开运行记录核对状态；未自动重试。"
                try { reload() } catch (e: CancellationException) { throw e } catch (_: Exception) { }
            } finally { busy = false }
        }
    }
    LaunchedEffect(runId) {
        try { reload() } catch (e: CancellationException) { throw e
        } catch (_: Exception) { error = "运行记录或模板版本不可用；没有执行任何模型或工具。" }
    }
    SettingsScaffold(title = "人工工作流运行", onBack = onBack) {
        SettingsSection(footer = "人工步骤自行完成并确认；模型步骤会把渲染后的提示词发给当前默认模型一次，回复记入步骤；若该步骤声明了检查，回复后自动运行并记结果（通过则前进，未通过则本次运行失败）。没有检查的步骤由你人工验收；返回页面不会取消记录，也不会自动推进。") {
            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                val s = snapshot
                if (s == null) Text("运行记录加载中或不可用") else {
                    Text("版本 ${s.run.templateVersion} · ${s.run.id.take(8)}")
                    Text("运行：${s.run.state}  /  验收：${s.run.acceptanceState}")
                    s.run.lastError?.let { Text("人工验收未通过", color = MaterialTheme.colorScheme.error) }
                    if (s.run.state == "SUCCEEDED") Text("全部步骤已由人工验收通过（非自动产物验证）")
                    if (s.run.state == "CANCELLED") Text("已取消，不算完成；未验收步骤不计通过")
                    // [Doro fusion] Copy every step's rendered prompt at once.
                    TextButton(onClick = {
                        val sb = StringBuilder()
                        s.definition.steps.forEachIndexed { i, st ->
                            sb.append("# ").append(i + 1).append(". ").append(st.title).append("\n")
                                .append(runtime.renderedQuery(s, st)).append("\n\n")
                        }
                        clipboard.setText(AnnotatedString(sb.toString().trim()))
                    }) { Text("复制全部步骤提示词") }
                    s.definition.steps.forEachIndexed { index, step ->
                        val attempt = s.attempts.lastOrNull { it.stepId == step.id }
                        val results = s.results.filter { it.stepId == step.id && it.attemptNo == attempt?.attemptNo }
                        Column(Modifier.fillMaxWidth()
                            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f), RoundedCornerShape(10.dp))
                            .padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text("${index + 1}. ${step.title}", style = MaterialTheme.typography.titleSmall)
                            Text("执行：${attempt?.state ?: "PENDING"}   验收：${results.lastOrNull()?.verdict ?: "NOT_RUN"}",
                                style = MaterialTheme.typography.labelMedium)
                            Text(runtime.renderedQuery(s, step))
                            // [Doro fusion] Copy this step's rendered prompt.
                            TextButton(onClick = {
                                clipboard.setText(AnnotatedString(runtime.renderedQuery(s, step)))
                            }) { Text("复制本步骤提示词") }
                            results.forEach { result -> Text(result.detail ?: "人工验收记录", style = MaterialTheme.typography.bodySmall) }
                            if (index == s.currentIndex && WorkflowStepPolicy.isModelStep(step)) {
                                val running = attempt?.state == "RUNNING"
                                if (running) {
                                    Text("模型步骤执行中…请等待回复。")
                                } else if (WorkflowStepPolicy.canRunModel(s.run.state, attempt?.state)) {
                                    Button(enabled = !busy, onClick = { modelPrompt = true }) { Text("用模型执行此步骤") }
                                    Text("会把上面的提示词发给当前默认模型一次（消耗一次模型调用），回复记入本步骤；仍需你人工验收。")
                                }
                            }
                            if (index == s.currentIndex && step.manual && ManualWorkflowPolicy.canBegin(s.run.state, attempt?.state)) {
                                Button(enabled = !busy, onClick = { action(ManualWorkflowRuntime.Action.BEGIN) }) { Text("手动开始此步骤") }
                            }
                            if (index == s.currentIndex && step.manual && ManualWorkflowPolicy.canConfirm(s.run.state, attempt?.state)) {
                                Text("请在应用外自行完成上述人工任务；此按钮只确认执行，不代表验收通过。")
                                Button(enabled = !busy, onClick = { action(ManualWorkflowRuntime.Action.CONFIRM_EXECUTION) }) { Text("确认人工执行完成") }
                            }
                            if (index == s.currentIndex && ManualWorkflowPolicy.canAccept(s.run.state, attempt?.state, s.run.acceptanceState)) {
                                OutlinedTextField(value = note, onValueChange = { if (it.length <= 2000) note = it },
                                    label = { Text("人工验收依据（必填，不填秘密）") }, modifier = Modifier.fillMaxWidth(), enabled = !busy)
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    TextButton(enabled = !busy && note.isNotBlank(), onClick = { action(ManualWorkflowRuntime.Action.ACCEPT_PASS) }) { Text("人工验收通过") }
                                    TextButton(enabled = !busy && note.isNotBlank(), onClick = { action(ManualWorkflowRuntime.Action.ACCEPT_FAIL) }) { Text("人工验收不通过") }
                                }
                            }
                        }
                    }
                    if (ManualWorkflowPolicy.canCancel(s.run.state)) {
                        TextButton(enabled = !busy, onClick = { cancelPrompt = true }) { Text("取消运行") }
                    }
                }
            }
        }
    }
    if (modelPrompt) AlertDialog(
        onDismissRequest = { if (!busy) modelPrompt = false },
        title = { Text("用模型执行此步骤？") },
        text = { Text("会把本步骤渲染后的提示词发给当前默认模型一次（消耗一次模型调用）。回复只记入本步骤，仍由你人工验收；失败则本次运行标记为失败。") },
        confirmButton = {
            TextButton(enabled = !busy, onClick = {
                modelPrompt = false
                if (busy) return@TextButton
                busy = true
                scope.launch {
                    try {
                        val out = withContext(Dispatchers.IO) { ModelStepRunner.run(context, runId) }
                        modelNote = out.message
                        error = if (out.ok) null else out.message
                        reload()
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        error = "模型步骤未完成；请重新打开运行记录核对状态。"
                        try { reload() } catch (e: CancellationException) { throw e } catch (_: Exception) { }
                    } finally { busy = false }
                }
            }) { Text("确认调用模型") }
        },
        dismissButton = { TextButton(onClick = { modelPrompt = false }) { Text("返回") } },
    )
    if (cancelPrompt) AlertDialog(onDismissRequest = { cancelPrompt = false },
        title = { Text("取消此运行？") }, text = { Text("保留步骤与验收历史，不再推进；取消不算成功完成。") },
        confirmButton = { TextButton(onClick = { cancelPrompt = false; action(ManualWorkflowRuntime.Action.CANCEL) }) { Text("确认取消") } },
        dismissButton = { TextButton(onClick = { cancelPrompt = false }) { Text("返回") } })
}
