package com.openminis.app.ui.settings

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.outlined.Contacts
import androidx.compose.material.icons.outlined.DateRange
import androidx.compose.material.icons.outlined.LocationOn
import androidx.compose.material.icons.outlined.Message
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material.icons.outlined.Phone
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.app.ActivityCompat
import com.openminis.app.R
import com.openminis.app.device.DevicePermission
import kotlinx.coroutines.delay

private data class PermRow(
    val token: String,
    val label: String,
    val icon: ImageVector,
    val granted: Boolean,
)

/**
 * DoroMinis P1: permission guide for the Ultra device-tool set (30 tools).
 * Shows every runtime permission / special access the device tools need and
 * routes the user to the right system screen. Re-polls while visible, so
 * coming back from system Settings refreshes the rows.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DeviceToolsPermissionsScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    var tick by remember { mutableStateOf(0) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(1000)
            tick++
        }
    }
    // Reading tick inside the composition forces the rows to re-evaluate.
    val _tick = tick
    val grantedText = stringResource(R.string.device_perm_granted)
    val notGrantedText = stringResource(R.string.device_perm_not_granted)

    val specialRows = listOf(
        PermRow(
            DevicePermission.SPECIAL_NOTIFICATION_LISTENER,
            stringResource(R.string.device_perm_notification_listener),
            Icons.Outlined.Notifications,
            DevicePermission.hasSpecial(context, DevicePermission.SPECIAL_NOTIFICATION_LISTENER),
        ),
        PermRow(
            DevicePermission.SPECIAL_NOTIFICATION_POLICY,
            stringResource(R.string.device_perm_dnd),
            Icons.Outlined.Notifications,
            DevicePermission.hasSpecial(context, DevicePermission.SPECIAL_NOTIFICATION_POLICY),
        ),
        PermRow(
            DevicePermission.SPECIAL_WRITE_SETTINGS,
            stringResource(R.string.device_perm_write_settings),
            Icons.Outlined.Tune,
            DevicePermission.hasSpecial(context, DevicePermission.SPECIAL_WRITE_SETTINGS),
        ),
    ).map { it.copy(label = it.label) } // keeps _tick read above live

    val runtimeRows = listOf(
        PermRow(
            Manifest.permission.READ_CONTACTS,
            stringResource(R.string.device_perm_contacts),
            Icons.Outlined.Contacts,
            DevicePermission.runtimeGranted(context, Manifest.permission.READ_CONTACTS),
        ),
        PermRow(
            Manifest.permission.READ_CALENDAR,
            stringResource(R.string.device_perm_calendar_read),
            Icons.Outlined.DateRange,
            DevicePermission.runtimeGranted(context, Manifest.permission.READ_CALENDAR),
        ),
        PermRow(
            Manifest.permission.WRITE_CALENDAR,
            stringResource(R.string.device_perm_calendar_write),
            Icons.Outlined.DateRange,
            DevicePermission.runtimeGranted(context, Manifest.permission.WRITE_CALENDAR),
        ),
        PermRow(
            Manifest.permission.READ_SMS,
            stringResource(R.string.device_perm_sms_read),
            Icons.Outlined.Message,
            DevicePermission.runtimeGranted(context, Manifest.permission.READ_SMS),
        ),
        PermRow(
            Manifest.permission.SEND_SMS,
            stringResource(R.string.device_perm_sms_send),
            Icons.Outlined.Message,
            DevicePermission.runtimeGranted(context, Manifest.permission.SEND_SMS),
        ),
        PermRow(
            Manifest.permission.READ_CALL_LOG,
            stringResource(R.string.device_perm_call_log),
            Icons.Outlined.Phone,
            DevicePermission.runtimeGranted(context, Manifest.permission.READ_CALL_LOG),
        ),
        PermRow(
            Manifest.permission.ACCESS_FINE_LOCATION,
            stringResource(R.string.device_perm_location),
            Icons.Outlined.LocationOn,
            DevicePermission.runtimeGranted(context, Manifest.permission.ACCESS_FINE_LOCATION) ||
                DevicePermission.runtimeGranted(context, Manifest.permission.ACCESS_COARSE_LOCATION),
        ),
    )

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.device_tools_permissions_title)) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = stringResource(R.string.back),
                        )
                    }
                },
            )
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState()),
        ) {
            SettingsSection(
                header = stringResource(R.string.device_perm_section_special),
                footer = stringResource(R.string.device_perm_section_special_footer),
            ) {
                specialRows.forEachIndexed { i, row ->
                    SettingsRow(
                        icon = row.icon,
                        iconColor = if (row.granted) Color(0xFF34C759) else Color(0xFFFF9500),
                        title = row.label,
                        subtitle = if (row.granted) grantedText else notGrantedText,
                        onClick = { if (!row.granted) openSpecial(context, row.token) },
                        showChevron = !row.granted,
                        showDivider = i != specialRows.lastIndex,
                    )
                }
            }

            SettingsSection(
                header = stringResource(R.string.device_perm_section_runtime),
                footer = stringResource(R.string.device_perm_section_runtime_footer),
            ) {
                runtimeRows.forEachIndexed { i, row ->
                    SettingsRow(
                        icon = row.icon,
                        iconColor = if (row.granted) Color(0xFF34C759) else Color(0xFFFF9500),
                        title = row.label,
                        subtitle = if (row.granted) grantedText else notGrantedText,
                        onClick = {
                            if (!row.granted) {
                                val perms = if (row.token == Manifest.permission.ACCESS_FINE_LOCATION) {
                                    arrayOf(
                                        Manifest.permission.ACCESS_FINE_LOCATION,
                                        Manifest.permission.ACCESS_COARSE_LOCATION,
                                    )
                                } else arrayOf(row.token)
                                (context as? Activity)?.let {
                                    ActivityCompat.requestPermissions(it, perms, 9001)
                                }
                            }
                        },
                        showChevron = !row.granted,
                        showDivider = i != runtimeRows.lastIndex,
                    )
                }
            }

            Text(
                text = stringResource(R.string.device_perm_note_shizuku),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 12.dp),
            )
            if (_tick == Int.MIN_VALUE) Text("") // keeps the poll tick referenced
        }
    }
}

private fun openSpecial(context: Context, token: String) {
    val intent = when (token) {
        DevicePermission.SPECIAL_NOTIFICATION_LISTENER ->
            Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)
        DevicePermission.SPECIAL_NOTIFICATION_POLICY ->
            Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS)
        DevicePermission.SPECIAL_WRITE_SETTINGS ->
            Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS, Uri.parse("package:" + context.packageName))
        else -> Intent(Settings.ACTION_SETTINGS)
    }
    try {
        context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    } catch (_: Throwable) {
        try {
            context.startActivity(Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (_: Throwable) {
        }
    }
}
