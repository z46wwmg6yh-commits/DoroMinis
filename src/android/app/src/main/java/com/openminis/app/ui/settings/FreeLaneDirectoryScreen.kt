package com.openminis.app.ui.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.openminis.app.R
import com.openminis.app.provider.freelane.FreeLaneDirectory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun FreeLaneDirectoryScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var states by remember { mutableStateOf(FreeLaneDirectory.loadLocal(context)) }
    var confirm by remember { mutableStateOf<FreeLaneDirectory.Lane?>(null) }
    var busy by remember { mutableStateOf<String?>(null) }

    SettingsScaffold(title = stringResource(R.string.free_lane_title), onBack = onBack) {
        SettingsSection(footer = stringResource(R.string.free_lane_disclaimer)) {
            Column(Modifier.fillMaxWidth().padding(16.dp)) {
                Text(stringResource(R.string.free_lane_intro))
            }
        }
        states.forEach { st ->
            val lane = st.lane
            SettingsSection(header = lane.label, footer = null) {
                Column(Modifier.fillMaxWidth().padding(16.dp)) {
                    Text(lane.base)
                    Text(stringResource(R.string.free_lane_source, st.source, st.status))
                    Text(stringResource(R.string.free_lane_health_unverified))
                    if (st.models.isEmpty()) Text(stringResource(R.string.free_lane_empty))
                    st.models.forEach { m -> Text("• ${m.id}  [${m.freeEvidence}]") }
                    OutlinedButton(
                        enabled = busy == null,
                        onClick = { confirm = lane },
                        modifier = Modifier.padding(top = 8.dp),
                    ) { Text(if (busy == lane.id) stringResource(R.string.free_lane_refreshing) else stringResource(R.string.free_lane_refresh)) }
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
                        val updated = FreeLaneDirectory.refresh(context, lane)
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
}
