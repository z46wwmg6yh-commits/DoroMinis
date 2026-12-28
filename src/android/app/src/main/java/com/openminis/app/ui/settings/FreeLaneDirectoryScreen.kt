package com.openminis.app.ui.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.openminis.app.R
import com.openminis.app.data.model.ProviderConfig
import com.openminis.app.provider.freelane.FreeLaneHealthProbe
import com.openminis.app.provider.freelane.FreeLaneHealthPolicy
import com.openminis.app.provider.freelane.FreeLaneAddPolicy
import com.openminis.app.provider.freelane.FreeLaneDirectory
import com.openminis.app.provider.freelane.FreeLaneProviderImport
import com.openminis.app.ui.quota.rememberProviderRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

/**
 * [DoroMinis free-lane] Single-page Rikka-style directory screen.
 *
 * Two independent actions, both explicit:
 *  - refresh one lane (existing, one confirmed GET /models);
 *  - add a lane as a real provider for the models the user ticked, only after
 *    the consent checkbox is on. Nothing is pre-selected, no default model or
 *    group is switched, and no network refresh follows the creation.
 */
@Composable
fun FreeLaneDirectoryScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val repository = rememberProviderRepository()
    var states by remember { mutableStateOf(FreeLaneDirectory.loadLocal(context)) }
    var confirm by remember { mutableStateOf<FreeLaneDirectory.Lane?>(null) }
    var busy by remember { mutableStateOf<String?>(null) }
    // Per-lane UI state. Nothing is selected or consented by default.
    var selected by remember { mutableStateOf<Map<String, Set<String>>>(emptyMap()) }
    var consented by remember { mutableStateOf<Map<String, Boolean>>(emptyMap()) }
    var adding by remember { mutableStateOf<String?>(null) }
    var outcomes by remember { mutableStateOf<Map<String, FreeLaneProviderImport.Outcome>>(emptyMap()) }
    // [Doro fusion / free-lane remove] Undo entry: only the instance this
    // page created can be removed, after a confirmation dialog.
    var removing by remember { mutableStateOf<String?>(null) }
    var confirmRemove by remember { mutableStateOf<FreeLaneDirectory.Lane?>(null) }
    var removeOutcomes by remember { mutableStateOf<Map<String, FreeLaneProviderImport.RemoveOutcome>>(emptyMap()) }
    // [Doro fusion] Last measured refresh round-trip per lane (ms), local only.
    var refreshMs by remember { mutableStateOf<Map<String, Long>>(emptyMap()) }
    // [Doro fusion] Explicit health probe result per lane (HTTP code + ms, local only).
    var probeResult by remember { mutableStateOf<Map<String, FreeLaneHealthProbe.Result>>(emptyMap()) }
    var probing by remember { mutableStateOf<String?>(null) }
    val providerConfig by remember(repository) {
        repository?.config ?: MutableStateFlow(ProviderConfig())
    }.collectAsState()

    SettingsScaffold(title = stringResource(R.string.free_lane_title), onBack = onBack) {
        SettingsSection(footer = stringResource(R.string.free_lane_disclaimer)) {
            Column(Modifier.fillMaxWidth().padding(16.dp)) {
                Text(stringResource(R.string.free_lane_intro))
            }
        }
        states.forEach { st ->
            val lane = st.lane
            val picked = selected[lane.id].orEmpty()
            val supported = FreeLaneAddPolicy.laneSupported(lane)
            val outcome = outcomes[lane.id]
            SettingsSection(header = lane.label, footer = null) {
                Column(Modifier.fillMaxWidth().padding(16.dp)) {
                    Text(lane.base)
                    Text(stringResource(R.string.free_lane_source, st.source, st.status))
                    val pr0 = probeResult[lane.id]
                    if (pr0 == null) {
                        Text(stringResource(R.string.free_lane_health_unverified))
                    } else {
                        // [Doro fusion / free-lane health status] Classified probe result.
                        val status = FreeLaneHealthPolicy.classify(pr0.ok, pr0.code)
                        Text(
                            stringResource(R.string.free_lane_health_status, healthStatusLabel(status)),
                            style = MaterialTheme.typography.bodySmall,
                        )
                        val tip = FreeLaneHealthPolicy.advice(status, st.models.size)
                        if (tip != "none") {
                            Text(
                                stringResource(
                                    when (tip) {
                                        "wait" -> R.string.free_lane_advice_wait
                                        "key" -> R.string.free_lane_advice_key
                                        else -> R.string.free_lane_advice_try_other
                                    },
                                ),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    if (st.models.isEmpty()) Text(stringResource(R.string.free_lane_empty))
                    st.models.forEach { m -> Text("• ${m.id}  [${m.freeEvidence}]") }
                    OutlinedButton(
                        enabled = busy == null,
                        onClick = { confirm = lane },
                        modifier = Modifier.padding(top = 8.dp),
                    ) { Text(if (busy == lane.id) stringResource(R.string.free_lane_refreshing) else stringResource(R.string.free_lane_refresh)) }
                    OutlinedButton(
                        enabled = probing == null,
                        onClick = {
                            probing = lane.id
                            scope.launch {
                                val res = FreeLaneHealthProbe.probe(lane)
                                probeResult = probeResult + (lane.id to res)
                                probing = null
                            }
                        },
                        modifier = Modifier.padding(top = 4.dp),
                    ) { Text(if (probing == lane.id) stringResource(R.string.free_lane_probing) else stringResource(R.string.free_lane_probe)) }
                    probeResult[lane.id]?.let { pr ->
                        Text(
                            stringResource(R.string.free_lane_probe_result, pr.code, pr.ms, pr.detail),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    refreshMs[lane.id]?.let { ms ->
                        Text(
                            stringResource(R.string.free_lane_refresh_ms, ms),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }

                    Spacer(Modifier.height(12.dp))
                    Text(stringResource(R.string.free_lane_pick_models))
                    st.models.forEach { m ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(
                                checked = m.id in picked,
                                onCheckedChange = { checked ->
                                    val next = picked.toMutableSet()
                                    if (checked) next.add(m.id) else next.remove(m.id)
                                    selected = selected + (lane.id to next.toSet())
                                    outcomes = outcomes - lane.id
                                },
                            )
                            Text(m.id)
                        }
                    }
                    when {
                        !supported -> {
                            Text(
                                stringResource(R.string.free_lane_add_unsupported),
                                modifier = Modifier.padding(top = 8.dp),
                            )
                        }
                        repository == null -> {
                            Text(
                                stringResource(R.string.free_lane_add_need_repo),
                                modifier = Modifier.padding(top = 8.dp),
                            )
                        }
                        else -> {
                            val repo: com.openminis.app.data.repository.ProviderRepository = repository
                            Text(
                                stringResource(
                                    when (lane) {
                                        FreeLaneDirectory.Lane.ZEN -> R.string.free_lane_add_zen_note
                                        FreeLaneDirectory.Lane.KILO -> R.string.free_lane_add_kilo_note
                                    },
                                ),
                                modifier = Modifier.padding(top = 8.dp),
                            )
                            Row(verticalAlignment = Alignment.Top) {
                                Checkbox(
                                    checked = consented[lane.id] == true,
                                    onCheckedChange = { c ->
                                        consented = consented + (lane.id to c)
                                        outcomes = outcomes - lane.id
                                    },
                                )
                                Text(stringResource(R.string.free_lane_add_consent))
                            }
                            OutlinedButton(
                                enabled = adding == null && picked.isNotEmpty() && consented[lane.id] == true,
                                onClick = {
                                    val ids = picked.toList()
                                    adding = lane.id
                                    outcomes = outcomes - lane.id
                                    scope.launch {
                                        val result = FreeLaneProviderImport.addToProviders(repo, lane, ids)
                                        outcomes = outcomes + (lane.id to result)
                                        adding = null
                                    }
                                },
                                modifier = Modifier.padding(top = 8.dp),
                            ) {
                                Text(if (adding == lane.id) stringResource(R.string.free_lane_add_busy) else stringResource(R.string.free_lane_add_button))
                            }
                        }
                    }
                    outcome?.let { o ->
                        Column(Modifier.padding(top = 8.dp)) {
                            if (!o.ok) {
                                val detail = when (o.error) {
                                    "empty_selection" -> stringResource(R.string.free_lane_add_err_empty)
                                    "lane_unsupported" -> stringResource(R.string.free_lane_add_err_unsupported)
                                    else -> o.error ?: stringResource(R.string.free_lane_add_err_generic)
                                }
                                Text(stringResource(R.string.free_lane_add_result_failed, detail))
                            } else {
                                Text(
                                    stringResource(
                                        if (o.createdInstance) R.string.free_lane_add_result_created
                                        else R.string.free_lane_add_result_reused,
                                        o.instanceLabel,
                                        o.createdModels,
                                        o.skippedModels,
                                        o.failedModels,
                                    ),
                                )
                                if (o.failedModels > 0) {
                                    Text(stringResource(R.string.free_lane_add_result_failed_models, o.failedModels))
                                }
                                when {
                                    o.groupCreated -> Text(stringResource(R.string.free_lane_add_result_group_new, o.groupName.orEmpty()))
                                    o.groupUpdated -> Text(stringResource(R.string.free_lane_add_result_group_updated, o.groupName.orEmpty()))
                                    o.groupKept -> Text(stringResource(R.string.free_lane_add_result_group_kept, o.groupName.orEmpty()))
                                    else -> {}
                                }
                                Text(stringResource(R.string.free_lane_add_result_no_default))
                            }
                        }
                    }
                    // [Doro fusion / free-lane remove] Only shown when an
                    // instance created by this page exists for the lane.
                    val ownInstance = providerConfig.instances.firstOrNull {
                        FreeLaneAddPolicy.isOwnInstance(it.label, it.customBaseURL, lane)
                    }
                    if (ownInstance != null) {
                        Column(Modifier.padding(top = 12.dp)) {
                            Text(stringResource(R.string.free_lane_remove_present, ownInstance.label))
                            OutlinedButton(
                                enabled = removing == null,
                                onClick = { confirmRemove = lane },
                                modifier = Modifier.padding(top = 4.dp),
                            ) {
                                Text(
                                    if (removing == lane.id) stringResource(R.string.free_lane_remove_busy)
                                    else stringResource(R.string.free_lane_remove_button),
                                )
                            }
                            removeOutcomes[lane.id]?.let { r ->
                                if (!r.ok) {
                                    Text(stringResource(R.string.free_lane_remove_failed, r.error.orEmpty()))
                                } else if (r.removed) {
                                    Text(stringResource(R.string.free_lane_remove_done, r.removedModels))
                                } else {
                                    Text(stringResource(R.string.free_lane_remove_none))
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    confirm?.let { lane ->
        AlertDialog(
            onDismissRequest = { confirm = null },
            title = { Text(stringResource(R.string.free_lane_confirm_title, lane.label)) },
            text = { Text(stringResource(R.string.free_lane_confirm_body, lane.modelsUrl)) },
            confirmButton = {
                TextButton(onClick = {
                    confirm = null
                    busy = lane.id
                    scope.launch {
                        val startedAt = System.currentTimeMillis()
                        val updated = FreeLaneDirectory.refresh(context, lane)
                        refreshMs = refreshMs + (lane.id to (System.currentTimeMillis() - startedAt))
                        states = FreeLaneDirectory.loadLocal(context).map {
                            if (it.lane == lane) updated else it
                        }
                        busy = null
                    }
                }) { Text(stringResource(R.string.free_lane_confirm)) }
            },
            dismissButton = { TextButton(onClick = { confirm = null }) { Text(stringResource(R.string.free_lane_cancel)) } },
        )
    }

    confirmRemove?.let { lane ->
        AlertDialog(
            onDismissRequest = { confirmRemove = null },
            title = { Text(stringResource(R.string.free_lane_remove_confirm_title, FreeLaneAddPolicy.instanceLabel(lane))) },
            text = { Text(stringResource(R.string.free_lane_remove_confirm_body)) },
            confirmButton = {
                TextButton(onClick = {
                    val target = lane
                    confirmRemove = null
                    val repo = repository
                    if (repo == null) return@TextButton
                    removing = target.id
                    scope.launch {
                        val r = FreeLaneProviderImport.removeFromProviders(repo, target)
                        removeOutcomes = removeOutcomes + (target.id to r)
                        removing = null
                    }
                }) { Text(stringResource(R.string.free_lane_remove_confirm)) }
            },
            dismissButton = { TextButton(onClick = { confirmRemove = null }) { Text(stringResource(R.string.free_lane_cancel)) } },
        )
    }
}

@Composable
private fun healthStatusLabel(status: String): String = stringResource(
    when (status) {
        "ok" -> R.string.free_lane_health_ok
        "limited" -> R.string.free_lane_health_limited
        "refused" -> R.string.free_lane_health_refused
        else -> R.string.free_lane_health_unreachable
    },
)
