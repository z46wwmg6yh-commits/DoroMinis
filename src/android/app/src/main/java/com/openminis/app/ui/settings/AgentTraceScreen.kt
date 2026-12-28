package com.openminis.app.ui.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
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
import com.openminis.app.trace.AgentSupervisionPolicy
import com.openminis.app.trace.AgentTracePolicy
import com.openminis.app.trace.AgentTraceReader
import com.openminis.app.trace.AgentTraceStore
import com.openminis.app.trace.TraceDetail
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * [Doro fusion / Rikka agent trace] One read-only page.
 *
 * Lists the sessions that already have trace files, the traces of the picked
 * session, and the event timeline of the picked trace. There are no delete,
 * export, upload or re-run buttons in this slice: the page only reads the
 * JSONL files that ChatViewModel writes under
 * `<session workspace>/.traces/`. Files never leave the device.
 */
@Composable
fun AgentTraceScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val filesDir = context.applicationContext.filesDir
    val scope = rememberCoroutineScope()

    var sessions by remember { mutableStateOf<List<String>>(emptyList()) }
    var selectedSession by remember { mutableStateOf<String?>(null) }
    var files by remember { mutableStateOf<List<File>>(emptyList()) }
    var selectedTraceId by remember { mutableStateOf<String?>(null) }
    var detail by remember { mutableStateOf<TraceDetail?>(null) }
    var loading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    fun loadSessions() {
        scope.launch {
            loading = true
            error = null
            val result = runCatching {
                withContext(Dispatchers.IO) { AgentTraceStore.listSessionsWithTraces(filesDir) }
            }
            result.onSuccess { list ->
                sessions = list
                if (selectedSession == null || selectedSession !in list) {
                    selectedSession = list.firstOrNull()
                }
            }.onFailure {
                error = it::class.simpleName ?: "error"
            }
            loading = false
        }
    }

    fun loadTraceList(sessionId: String) {
        scope.launch {
            loading = true
            error = null
            selectedTraceId = null
            detail = null
            val result = runCatching {
                withContext(Dispatchers.IO) { AgentTraceStore.listTraceFiles(filesDir, sessionId) }
            }
            result.onSuccess { files = it }
                .onFailure {
                    files = emptyList()
                    error = it::class.simpleName ?: "error"
                }
            loading = false
        }
    }

    fun loadTrace(sessionId: String, traceId: String) {
        scope.launch {
            loading = true
            error = null
            val result = runCatching {
                withContext(Dispatchers.IO) {
                    val file = AgentTraceStore.traceFile(filesDir, sessionId, traceId) ?: return@withContext null
                    val raw = AgentTraceStore.readRaw(file)
                    AgentTraceReader.read(
                        traceId = traceId,
                        sessionId = sessionId,
                        filePath = file.absolutePath,
                        sizeBytes = file.length(),
                        lastModifiedMs = file.lastModified(),
                        raw = raw,
                    )
                }
            }
            result.onSuccess { detail = it }
                .onFailure {
                    detail = null
                    error = it::class.simpleName ?: "error"
                }
            loading = false
        }
    }

    val clipboard = LocalClipboardManager.current
    LaunchedEffect(Unit) { loadSessions() }
    LaunchedEffect(selectedSession) {
        selectedSession?.let { loadTraceList(it) }
    }

    SettingsScaffold(title = stringResource(R.string.trace_title), onBack = onBack) {
        SettingsSection(
            header = stringResource(R.string.trace_section_session),
            footer = stringResource(R.string.trace_footer),
        ) {
            Column(Modifier.fillMaxWidth().padding(16.dp)) {
                TextButton(onClick = { loadSessions() }) {
                    Text(stringResource(R.string.trace_rescan))
                }
                if (sessions.isEmpty() && !loading) {
                    Text(stringResource(R.string.trace_no_sessions))
                }
                for (sid in sessions) {
                    val active = sid == selectedSession
                    TextButton(onClick = { selectedSession = sid }) {
                        Text((if (active) "● " else "○ ") + sid.take(12))
                    }
                }
            }
        }

        SettingsSection(header = stringResource(R.string.trace_section_list)) {
            Column(Modifier.fillMaxWidth().padding(16.dp)) {
                if (loading) Text(stringResource(R.string.trace_loading))
                if (error != null) Text(stringResource(R.string.trace_error, error ?: ""))
                if (files.isEmpty() && !loading && selectedSession != null) {
                    Text(stringResource(R.string.trace_no_traces))
                }
                for (file in files) {
                    val id = file.name.removeSuffix(AgentTraceStore.TRACE_EXTENSION)
                    val active = id == selectedTraceId
                    TextButton(
                        enabled = !loading,
                        onClick = {
                            val sid = selectedSession ?: return@TextButton
                            selectedTraceId = id
                            loadTrace(sid, id)
                        },
                    ) {
                        Text(
                            (if (active) "● " else "○ ") +
                                AgentTracePolicy.formatTimestamp(file.lastModified()) +
                                " · " + AgentTracePolicy.formatBytes(file.length()),
                        )
                    }
                }
            }
        }

        SettingsSection(header = stringResource(R.string.trace_section_detail)) {
            Column(Modifier.fillMaxWidth().padding(16.dp)) {
                val current = detail
                if (current == null) {
                    Text(if (loading) stringResource(R.string.trace_loading) else stringResource(R.string.trace_pick))
                } else {
                    val s = current.summary
                    Text(stringResource(R.string.trace_verdict, AgentTracePolicy.terminalLabel(s.terminalState)))
                    val reason = AgentTracePolicy.terminalReasonLabel(s.terminalReason)
                    if (reason.isNotEmpty()) Text(reason)
                    if (s.error.isNotEmpty()) Text(stringResource(R.string.trace_stop_reason, s.error))
                    Text(
                        stringResource(
                            R.string.trace_meta,
                            s.provider.ifEmpty { "?" },
                            AgentTracePolicy.formatDuration(s.durationMs),
                            s.eventCount,
                            s.toolCalls,
                            s.toolFailures,
                        ),
                    )
                    if (s.promptPreview.isNotEmpty()) {
                        Text(stringResource(R.string.trace_prompt_preview, s.promptPreview))
                    }
                    if (current.evidenceGaps.isNotEmpty()) {
                        Text(
                            stringResource(
                                R.string.trace_gaps,
                                current.evidenceGaps.joinToString("；"),
                            ),
                        )
                    }
                    val supervision = AgentSupervisionPolicy.evaluate(current.events)
                    Text(
                        stringResource(R.string.supervision_header),
                        modifier = Modifier.padding(top = 12.dp),
                    )
                    if (supervision.findings.isEmpty()) {
                        Text(stringResource(R.string.supervision_none), modifier = Modifier.padding(top = 4.dp))
                    } else {
                        supervision.findings.forEach { finding ->
                            Text(
                                AgentSupervisionPolicy.findingLine(finding),
                                modifier = Modifier.padding(top = 4.dp),
                            )
                        }
                    }
                    // [Doro fusion] Copy the advisory supervision summary as text.
                    TextButton(onClick = {
                        val sb = StringBuilder()
                        sb.append("turns=").append(supervision.turns)
                            .append(" toolCalls=").append(supervision.toolCalls)
                            .append(" toolResults=").append(supervision.toolResults)
                            .append(" failures=").append(supervision.failures)
                            .append(" errors=").append(supervision.errors).append("\n")
                        if (supervision.findings.isEmpty()) sb.append("没有发现需要提醒的模式\n")
                        else supervision.findings.forEach { sb.append(AgentSupervisionPolicy.findingLine(it)).append("\n") }
                        clipboard.setText(AnnotatedString(sb.toString().trim()))
                    }) { Text(stringResource(R.string.trace_copy_supervision)) }
                    Text(
                        stringResource(R.string.supervision_note),
                        modifier = Modifier.padding(top = 4.dp),
                    )
                    Text(
                        stringResource(R.string.trace_events_header, current.events.size),
                        modifier = Modifier.padding(top = 12.dp),
                    )
                    current.events.forEach { event ->
                        Text(
                            AgentTraceReader.eventLine(event),
                            modifier = Modifier.padding(top = 4.dp),
                        )
                    }
                }
            }
        }

        // [Doro fusion / Feed] Local activity feed.
        FeedSection()
    }
}
