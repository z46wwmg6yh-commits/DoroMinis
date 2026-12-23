package com.openminis.app.ui.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.openminis.app.R
import com.openminis.app.data.SessionPermissionPrefs
import com.openminis.app.security.SessionPermissionMode

/**
 * [Doro fusion / Ultra] Single-page editor for the session permission tier.
 *
 * The choice is written straight to [SessionPermissionPrefs] and is read by
 * `SessionPermissionGate` at the real tool dispatch entry on every call, so it
 * takes effect on the next tool call without restarting anything. The screen
 * itself does not run tools, register a service or send anything; the footer
 * says the same in the app.
 */
@Composable
fun SessionPermissionScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    var mode by remember { mutableStateOf(SessionPermissionPrefs.mode(context)) }
    var saved by remember { mutableStateOf(false) }

    fun title(m: SessionPermissionMode): String = context.getString(
        when (m) {
            SessionPermissionMode.READ_ONLY -> R.string.session_permission_mode_read_only_title
            SessionPermissionMode.CONFIRM -> R.string.session_permission_mode_confirm_title
            SessionPermissionMode.STANDARD -> R.string.session_permission_mode_standard_title
        },
    )

    fun desc(m: SessionPermissionMode): String = context.getString(
        when (m) {
            SessionPermissionMode.READ_ONLY -> R.string.session_permission_mode_read_only_desc
            SessionPermissionMode.CONFIRM -> R.string.session_permission_mode_confirm_desc
            SessionPermissionMode.STANDARD -> R.string.session_permission_mode_standard_desc
        },
    )

    SettingsScaffold(title = stringResource(R.string.session_permission_title), onBack = onBack) {
        SettingsSection(
            header = stringResource(R.string.session_permission_section_tier),
            footer = stringResource(R.string.session_permission_footer),
        ) {
            Column(Modifier.fillMaxWidth().padding(16.dp)) {
                for (m in listOf(
                    SessionPermissionMode.STANDARD,
                    SessionPermissionMode.CONFIRM,
                    SessionPermissionMode.READ_ONLY,
                )) {
                    Row(
                        verticalAlignment = Alignment.Top,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                mode = m
                                SessionPermissionPrefs.setMode(context, m)
                                saved = true
                            }
                            .padding(vertical = 8.dp),
                    ) {
                        RadioButton(
                            selected = mode == m,
                            onClick = {
                                mode = m
                                SessionPermissionPrefs.setMode(context, m)
                                saved = true
                            },
                        )
                        Column(Modifier.padding(start = 4.dp).weight(1f)) {
                            Text(title(m))
                            Text(desc(m), modifier = Modifier.padding(top = 2.dp))
                        }
                    }
                }
                if (saved) {
                    Text(
                        stringResource(R.string.session_permission_saved),
                        modifier = Modifier.padding(top = 4.dp),
                    )
                }
            }
        }
    }
}
