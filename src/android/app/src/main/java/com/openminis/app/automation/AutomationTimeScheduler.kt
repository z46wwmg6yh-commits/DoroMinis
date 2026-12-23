package com.openminis.app.automation

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import com.openminis.app.logging.AppLogger

/**
 * [Doro fusion / automation runner v2] Schedules the runner's ONE
 * AlarmManager alarm for the next enabled daily-time rule.
 *
 * Boundaries:
 *  - only ONE alarm, request code fixed, targeting [AutomationAlarmReceiver]
 *    with an explicit Intent (exported=false → only this app's PendingIntent);
 *  - uses an exact alarm only when the system allows it
 *    (canScheduleExactAlarms); otherwise falls back to an inexact
 *    setAndAllowWhileIdle alarm, which may fire a few minutes late — the
 *    runtime then decides what became due since the previous check;
 *  - cancels the alarm whenever the master switch is off or no enabled time
 *    rule remains;
 *  - records the check time so a late alarm still fires a rule that became
 *    due, without replaying older occurrences.
 */
object AutomationTimeScheduler {
    private const val TAG = "AutomationTimeScheduler"
    private const val REQUEST_CODE = 4201

    private fun pendingIntent(ctx: Context): PendingIntent {
        val intent = Intent(ctx, AutomationAlarmReceiver::class.java)
            .setAction(AutomationRuntime.ACTION_TIME_ALARM)
        return PendingIntent.getBroadcast(
            ctx,
            REQUEST_CODE,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    private fun cancelAlarm(ctx: Context, am: AlarmManager?) {
        runCatching {
            val pi = PendingIntent.getBroadcast(
                ctx,
                REQUEST_CODE,
                Intent(ctx, AutomationAlarmReceiver::class.java).setAction(AutomationRuntime.ACTION_TIME_ALARM),
                PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE,
            ) ?: return
            am?.cancel(pi)
        }
    }

    /**
     * Recompute and set (or clear) the next alarm from the current rules and
     * master switch. Safe to call on every settings change and app start.
     */
    fun reschedule(context: Context) {
        val ctx = context.applicationContext
        runCatching {
            val am = ctx.getSystemService(AlarmManager::class.java)
            if (!AutomationExecutionStore.isRunnerEnabled(ctx)) {
                cancelAlarm(ctx, am)
                return
            }
            val now = System.currentTimeMillis()
            val rules = AutomationRuleStore.load(ctx)
            val next = AutomationTimePolicy.nextAlarm(rules, now)
            AutomationExecutionStore.saveTimeLastCheck(ctx, now)
            if (next == null) {
                cancelAlarm(ctx, am)
                AppLogger.info(TAG, "no enabled time rule; alarm cleared")
                return
            }
            if (am == null) {
                AppLogger.warning(TAG, "AlarmManager unavailable; time rules will not fire")
                return
            }
            val pi = pendingIntent(ctx)
            val exact = Build.VERSION.SDK_INT < Build.VERSION_CODES.S || am.canScheduleExactAlarms()
            if (exact) {
                am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, next, pi)
            } else {
                am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, next, pi)
            }
            AppLogger.info(TAG, "time alarm scheduled exact=$exact inMs=${next - now}")
        }.onFailure {
            AppLogger.warning(TAG, "reschedule failed: ${it.javaClass.simpleName}: ${it.message}")
        }
    }
}
