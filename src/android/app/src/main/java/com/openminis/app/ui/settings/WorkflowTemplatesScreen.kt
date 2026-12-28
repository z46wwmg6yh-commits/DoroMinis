package com.openminis.app.ui.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.openminis.app.R
import com.openminis.app.data.db.AppDatabase
import com.openminis.app.data.db.WorkflowTemplateEntity
import com.openminis.app.workflow.WorkflowModel
import com.openminis.app.workflow.WorkflowTemplateStore
import com.openminis.app.workflow.ManualWorkflowRuntime
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.activity.compose.BackHandler
import androidx.room.withTransaction
import com.openminis.app.ui.workflow.WorkflowRunScreen
import androidx.compose.runtime.saveable.rememberSaveable
import com.openminis.app.data.db.WorkflowRunEntity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** [Fusion] Versioned templates and explicit, DB-backed human workflow runs. */
@Composable
fun WorkflowTemplatesScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val scope = rememberCoroutineScope()
    val store = remember {
        WorkflowTemplateStore(context, AppDatabase.getInstance(context).workflowDao())
    }
    val runtime = remember { ManualWorkflowRuntime(AppDatabase.getInstance(context)) }
    var selectedRun by rememberSaveable { mutableStateOf<String?>(null) }
    var history by remember { mutableStateOf<List<WorkflowRunEntity>>(emptyList()) }
    var preparing by remember { mutableStateOf<WorkflowTemplateEntity?>(null) }
    var deleting by remember { mutableStateOf<WorkflowTemplateEntity?>(null) }
    var definition by remember { mutableStateOf<WorkflowModel.Definition?>(null) }
    var parameters by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
    var busy by remember { mutableStateOf(false) }
    var templates by remember { mutableStateOf<List<WorkflowTemplateEntity>>(emptyList()) }
    var creating by remember { mutableStateOf(false) }
    var name by remember { mutableStateOf("") }
    var description by remember { mutableStateOf("") }
    var query by remember { mutableStateOf("") }
    var extraQueries by remember { mutableStateOf<List<String>>(emptyList()) }
    // [Doro fusion / Ultra workflow model steps] When on, the steps are model
    // steps (executed by the current default model); off = manual steps.
    var modelSteps by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    suspend fun reload() {
        templates = withContext(Dispatchers.IO) { store.list() }
        history = withContext(Dispatchers.IO) { runtime.history() }
    }
    LaunchedEffect(selectedRun) {
        try { reload() } catch (e: CancellationException) { throw e }
        catch (_: Exception) { error = "工作流记录加载失败" }
    }
    if (selectedRun != null) {
        BackHandler { selectedRun = null }
        WorkflowRunScreen(runId = selectedRun!!, onBack = { selectedRun = null })
        return
    }

    SettingsScaffold(title = stringResource(R.string.workflows_title), onBack = onBack) {
        SettingsSection(footer = "默认不执行。模板可含人工步骤或模型步骤：人工步骤你自己做、点确认；模型步骤由你点「用模型执行此步骤」时调用一次当前默认模型；两种都由你人工验收。自动检查尚未接入。删除模板会清除已结束运行的历史。") {
            Column(Modifier.fillMaxWidth().padding(16.dp)) {
                Button(onClick = { creating = true; name = ""; description = ""; query = ""; extraQueries = emptyList(); error = null }) {
                    Text(stringResource(R.string.workflows_new))
                }
                if (error != null) Text(error!!, modifier = Modifier.padding(top = 8.dp))
            }
        }
        SettingsSection(header = stringResource(R.string.workflows_list)) {
            Column(Modifier.fillMaxWidth().padding(16.dp)) {
                if (templates.isEmpty()) Text(stringResource(R.string.workflows_empty))
                else TextButton(onClick = {
                    val txt = templates.joinToString("\n") { t ->
                        t.name + " (v" + t.currentVersion + ")" + (t.description?.let { " — " + it } ?: "")
                    }
                    clipboard.setText(AnnotatedString(txt))
                }) { Text(stringResource(R.string.workflows_copy_all)) }
                templates.forEach { t ->
                    Column(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
                        Text(t.name)
                        if (!t.description.isNullOrBlank()) Text(t.description ?: "")
                        Text(stringResource(R.string.workflows_version, t.currentVersion))
                        Row(Modifier.padding(top = 4.dp)) {
                            TextButton(enabled = !busy, onClick = {
                                busy = true
                                scope.launch {
                                    try {
                                        definition = withContext(Dispatchers.IO) { store.definition(t.id, t.currentVersion) }
                                        parameters = emptyMap()
                                        preparing = t
                                        error = null
                                    } catch (e: CancellationException) { throw e }
                                    catch (_: Exception) { error = "模板读取失败" }
                                    finally { busy = false }
                                }
                            }) { Text("准备人工运行") }
                            TextButton(enabled = !busy, onClick = { deleting = t }) {
                                Text(stringResource(R.string.projects_delete))
                            }
                        }
                    }
                }
            }
        }
        SettingsSection(header = "人工运行记录（点击恢复查看，不自动执行）") {
            Column(Modifier.fillMaxWidth().padding(16.dp)) {
                if (history.isEmpty()) Text("暂无运行记录")
                history.forEach { run ->
                    TextButton(onClick = { selectedRun = run.id }) {
                        Text("${templates.firstOrNull { it.id == run.templateId }?.name ?: "工作流"} · ${run.id.take(8)} · ${run.state} / ${run.acceptanceState}")
                    }
                }
            }
        }

        // [Doro fusion / Routines] Local routine prompt templates.
        RoutineSection()
    }

    if (deleting != null) AlertDialog(onDismissRequest = { if (!busy) deleting = null },
        title = { Text("删除模板和已结束运行历史？") },
        text = { Text("将清除该模板的版本、已结束步骤与验收记录。存在未结束运行时拒绝删除。此操作不可撤销。") },
        confirmButton = { TextButton(enabled = !busy, onClick = {
            val target = deleting ?: return@TextButton
            busy = true
            scope.launch {
                try {
                    withContext(Dispatchers.IO) {
                        AppDatabase.getInstance(context).withTransaction {
                            val deletion = store.delete(target.id)
                            check(deletion !is WorkflowTemplateStore.Result.Rejected) { "删除被拒绝" }
                            deletion
                        }
                    }
                    error = null
                    deleting = null
                    reload()
                } catch (e: CancellationException) { throw e }
                catch (_: Exception) { error = "删除未完成；如有未结束运行，请先取消。没有自动重试。" }
                finally { busy = false }
            }
        }) { Text("确认删除") } },
        dismissButton = { TextButton(enabled = !busy, onClick = { deleting = null }) { Text("返回") } })

    if (preparing != null) {
        val d = definition
        val supported = d != null && com.openminis.app.workflow.WorkflowStepPolicy.supported(d)
        AlertDialog(onDismissRequest = { if (!busy) preparing = null },
            title = { Text("创建人工运行记录") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    Text(if (supported) "仅创建 READY 记录；开始、执行、人工验收分别点击。人工步骤你自己做；模型步骤会在你点「用模型执行此步骤」时调用模型一次。"
                        else "模板含自动验收、子代理指定或格式不受支持，已拒绝启动；不会静默改写旧模板。")
                    d?.params?.forEach { param ->
                        OutlinedTextField(value = parameters[param] ?: "", onValueChange = { parameters = parameters + (param to it) },
                            label = { Text(param) }, enabled = !busy, modifier = Modifier.fillMaxWidth())
                    }
                    error?.let { Text(it) }
                }
            },
            confirmButton = { TextButton(enabled = supported && !busy, onClick = {
                val template = preparing ?: return@TextButton
                busy = true
                scope.launch {
                    try {
                        val id = withContext(Dispatchers.IO) { runtime.create(template.id, parameters) }
                        preparing = null
                        selectedRun = id
                        error = null
                    } catch (e: CancellationException) { throw e }
                    catch (_: Exception) { error = "创建失败：请核对参数和模板是否为纯人工步骤。" }
                    finally { busy = false }
                }
            }) { Text("显式创建记录") } },
            dismissButton = { TextButton(enabled = !busy, onClick = { preparing = null }) { Text("返回") } })
    }
    if (creating) {
        AlertDialog(
            onDismissRequest = { creating = false },
            title = { Text(stringResource(R.string.workflows_new)) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    OutlinedTextField(value = name, onValueChange = { name = it; error = null },
                        singleLine = true, label = { Text(stringResource(R.string.projects_name)) },
                        modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(value = description, onValueChange = { description = it },
                        singleLine = true, label = { Text(stringResource(R.string.workflows_description)) },
                        modifier = Modifier.fillMaxWidth().padding(top = 8.dp))
                    OutlinedTextField(value = query, onValueChange = { query = it; error = null },
                        label = { Text(stringResource(R.string.workflows_step_query)) },
                        modifier = Modifier.fillMaxWidth().padding(top = 8.dp))
                    extraQueries.forEachIndexed { index, value ->
                        OutlinedTextField(value = value, onValueChange = { updated ->
                            extraQueries = extraQueries.mapIndexed { i, old -> if (i == index) updated else old }
                        }, label = { Text("人工步骤 ${index + 2}") }, modifier = Modifier.fillMaxWidth())
                    }
                    TextButton(enabled = extraQueries.size < 19, onClick = { extraQueries = extraQueries + "" }) { Text("添加人工步骤") }
                    Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                        Text("由模型执行这些步骤（模型步骤）", modifier = Modifier.weight(1f))
                        androidx.compose.material3.Switch(checked = modelSteps, onCheckedChange = { modelSteps = it })
                    }
                    Text(
                        if (modelSteps) "模型步骤：执行时会把提示词发给当前默认模型一次（消耗模型调用），回复记入步骤；仍须人工验收。"
                        else "人工步骤：你自己完成，点确认后仍须单独填写验收依据。",
                    )
                    if (error != null) Text(error!!, modifier = Modifier.padding(top = 8.dp))
                }
            },
            confirmButton = {
                TextButton(enabled = !busy, onClick = {
                    val definition = WorkflowModel.Definition(
                        steps = (listOf(query) + extraQueries).mapIndexed { index, task ->
                            WorkflowModel.Step(
                                id = "step-${index + 1}",
                                title = (if (modelSteps) "模型步骤 " else "人工步骤 ") + (index + 1),
                                queryTemplate = task.trim(),
                                manual = !modelSteps,
                            )
                        },
                    )
                    busy = true
                    scope.launch {
                        try {
                            withContext(Dispatchers.IO) {
                                AppDatabase.getInstance(context).withTransaction {
                                    val saved = store.create(name.trim(), description.trim().ifBlank { null }, definition)
                                    check(saved !is WorkflowTemplateStore.Result.Rejected) { "模板保存被拒绝" }
                                }
                            }
                            creating = false
                            reload()
                        } catch (e: CancellationException) { throw e }
                        catch (_: Exception) { error = "模板保存未完成；请检查名称和所有人工步骤均已填写。" }
                        finally { busy = false }
                    }
                }) { Text(stringResource(R.string.projects_create)) }
            },
            dismissButton = { TextButton(onClick = { creating = false }) { Text(stringResource(R.string.free_lane_cancel)) } },
        )
    }
}
