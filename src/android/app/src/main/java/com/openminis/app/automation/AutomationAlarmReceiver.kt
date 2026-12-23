package com.openminis.app.automation

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/**
 * [Doro fusion / automation runner v2] Manifest-declared target for the
 * runner's single daily-time AlarmManager alarm. Not exported: only this
 * app's own PendingIntent reaches it. Everything it does lives in
 * [AutomationRuntime.onTimeAlarm] (master switch check, due rules, caps,
 * local action, next alarm).
 */
class AutomationAlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != AutomationRuntime.ACTION_TIME_ALARM) return
        AutomationRuntime.onTimeAlarm(context)
    }
}
