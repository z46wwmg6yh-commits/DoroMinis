package com.openminis.app.automation

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.openminis.app.R
import com.openminis.app.logging.AppLogger

/**
 * [Doro fusion / Ultra conditional automation] The LOCAL automation runner v1.
 *
 * What this does, and only this:
 *  - registers ONE dynamic BroadcastReceiver while the app process is alive
 *    and the master switch is ON, listening to three system broadcasts:
 *    charging connected, battery level, screen on/off;
 *  - schedules ONE AlarmManager alarm for daily TIME rules
 *    (AutomationTimeScheduler) and consumes it through AutomationAlarmReceiver;
 *  - when an event matches an enabled, valid rule (same rules as the settings
 *    preview) and the rule is not in cooldown / over its daily cap, applies
 *    the rule's action: write a local run record, or post a local notification;
 *  - writes the counters and one bounded run record to this app's private
 *    SharedPreferences.
 *
 * What this does NOT do:
 *  - no service, no foreground service, no boot receiver: when the process is
 *    force-stopped the broadcast listener is gone; the single TIME alarm is
 *    the only thing the system holds, and it is cancelled with the switch and
 *    re-armed at the next app start (or settings change);
 *  - no Wi-Fi, foreground-app or notification-listener source in this build
 *    — those triggers are saved but never fired here;
 *  - no shell, no model call, no file write outside prefs, no network, no
 *    session opening, no permission request;
 *  - unregistering (switch off) stops everything immediately.
 */
object AutomationRuntime {
    private const val TAG = "AutomationRuntime"
    const val CHANNEL_ID = "minis_automation_rules"
    const val ACTION_TIME_ALARM = "com.openminis.app.automation.TIME_ALARM"
    private const val NOTIFY_TAG = "automation-rule"

    @Volatile private var appContext: Context? = null
    @Volatile private var registered: Boolean = false
    private var receiver: BroadcastReceiver? = null
    /** Last battery percent seen, so one level does not run rules twice. */
    @Volatile private var lastBatteryPercent: Int = -1

    /** Called once from MinisApp.onCreate after the DB is up. */
    fun install(context: Context) {
        appContext = context.applicationContext
        syncRegistration()
    }

    /**
     * Register the dynamic receiver iff the master switch is ON, unregister it
     * when it is OFF. Safe to call repeatedly; called after every switch flip.
     */
    @Synchronized
    fun syncRegistration() {
        val ctx = appContext ?: return
        val want = runCatching { AutomationExecutionStore.isRunnerEnabled(ctx) }.getOrDefault(false)
        if (want && !registered) register(ctx)
        if (!want && registered) unregister(ctx)
        AutomationTimeScheduler.reschedule(ctx)
    }

    /** Rule list changed: re-arm (or clear) the daily-time alarm. */
    fun onRulesChanged(context: Context) {
        AutomationTimeScheduler.reschedule(context.applicationContext)
    }

    private fun register(ctx: Context) {
        val r = object : BroadcastReceiver() {
            override fun onReceive(c: Context, intent: Intent) {
                runCatching { handleBroadcast(ctx, intent) }.onFailure {
                    AppLogger.warning(
                        TAG,
                        "automation event failed: ${it.javaClass.simpleName}: ${it.message}",
                    )
                }
            }
        }
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_POWER_CONNECTED)
            addAction(Intent.ACTION_BATTERY_CHANGED)
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_SCREEN_OFF)
        }
        runCatching {
            // System broadcasts still reach a NOT_EXPORTED receiver; third
            // party apps cannot spoof these actions into it.
            ContextCompat.registerReceiver(ctx, r, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
            receiver = r
            registered = true
            AppLogger.info(TAG, "automation runner receiver registered")
        }.onFailure {
            AppLogger.warning(TAG, "register failed: ${it.javaClass.simpleName}: ${it.message}")
        }
    }

    private fun unregister(ctx: Context) {
        val r = receiver
        receiver = null
        registered = false
        if (r != null) runCatching { ctx.unregisterReceiver(r) }
        AppLogger.info(TAG, "automation runner receiver unregistered")
    }

    /** Map one system broadcast to a simulated-style event, or null. */
    private fun eventFor(intent: Intent): AutomationEventSimulator.SimulatedEvent? {
        return when (intent.action) {
            Intent.ACTION_POWER_CONNECTED ->
                AutomationEventSimulator.SimulatedEvent(AutomationTrigger.CHARGING, "")
            Intent.ACTION_SCREEN_ON ->
                AutomationEventSimulator.SimulatedEvent(AutomationTrigger.SCREEN, "on")
            Intent.ACTION_SCREEN_OFF ->
                AutomationEventSimulator.SimulatedEvent(AutomationTrigger.SCREEN, "off")
            Intent.ACTION_BATTERY_CHANGED -> {
                val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
                val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, 100)
                if (level < 0 || scale <= 0) return null
                val percent = (level * 100 / scale).coerceIn(0, 100)
                if (percent == lastBatteryPercent) return null
                lastBatteryPercent = percent
                AutomationEventSimulator.SimulatedEvent(
                    AutomationTrigger.BATTERY_LEVEL,
                    percent.toString(),
                )
            }
            else -> null
        }
    }

    private fun handleBroadcast(ctx: Context, intent: Intent) {
        if (!AutomationExecutionStore.isRunnerEnabled(ctx)) return
        val event = eventFor(intent) ?: return
        if (AutomationEventSimulator.validateEvent(event) != null) return
        val rules = AutomationRuleStore.load(ctx)
        val now = System.currentTimeMillis()
        val plan = AutomationExecutionPolicy.plan(
            rules = rules,
            event = event,
            state = AutomationExecutionStore.loadState(ctx),
            nowMs = now,
        )
        if (plan.fire.isEmpty()) return
        AutomationExecutionStore.saveState(ctx, plan.state)
        for (rule in plan.fire) fireRule(ctx, rule, event, now)
    }

    /** Apply one matched rule's local action and append its run record. */
    private fun fireRule(
        ctx: Context,
        rule: AutomationRule,
        event: AutomationEventSimulator.SimulatedEvent,
        now: Long,
    ) {
        val outcome = runCatching {
            when (rule.actionType) {
                AutomationActionType.LOG -> AutomationExecutionLogPolicy.Outcome.LOGGED
                AutomationActionType.NOTIFY ->
                    if (postNotification(ctx, rule)) {
                        AutomationExecutionLogPolicy.Outcome.NOTIFIED
                    } else {
                        AutomationExecutionLogPolicy.Outcome.NOTIFY_UNAVAILABLE
                    }
            }
        }.getOrElse { AutomationExecutionLogPolicy.Outcome.ERROR }
        AutomationExecutionStore.prependLog(
            ctx,
            AutomationExecutionLogPolicy.record(rule, event.value, outcome, now),
        )
        AppLogger.info(TAG, "rule fired action=${rule.actionType.wire} outcome=${outcome.wire}")
    }

    /**
     * Called by AutomationAlarmReceiver when the daily-time alarm fires
     * (possibly a little late). Runs every enabled TIME rule that became due
     * since the last check, then re-arms the next alarm.
     */
    fun onTimeAlarm(context: Context) {
        val ctx = context.applicationContext
        if (appContext == null) appContext = ctx
        runCatching {
            if (!AutomationExecutionStore.isRunnerEnabled(ctx)) {
                AutomationTimeScheduler.reschedule(ctx)
                return
            }
            val now = System.currentTimeMillis()
            val rules = AutomationRuleStore.load(ctx)
            val lastCheck = AutomationExecutionStore.loadTimeLastCheck(ctx)
            val due = AutomationTimePolicy.dueParams(rules, lastCheck, now)
            var state = AutomationExecutionStore.loadState(ctx)
            for (param in due) {
                val event = AutomationEventSimulator.SimulatedEvent(AutomationTrigger.TIME, param)
                if (AutomationEventSimulator.validateEvent(event) != null) continue
                val plan = AutomationExecutionPolicy.plan(rules, event, state, now)
                if (plan.fire.isEmpty()) continue
                state = plan.state
                for (rule in plan.fire) fireRule(ctx, rule, event, now)
            }
            AutomationExecutionStore.saveState(ctx, state)
            AutomationTimeScheduler.reschedule(ctx)
        }.onFailure {
            AppLogger.warning(TAG, "time alarm failed: ${it.javaClass.simpleName}: ${it.message}")
        }
    }

    /** Post one local notification for [rule]; false when not allowed/failed. */
    private fun postNotification(ctx: Context, rule: AutomationRule): Boolean {
        ensureChannel(ctx)
        val nm = NotificationManagerCompat.from(ctx)
        if (!nm.areNotificationsEnabled()) return false
        val body = rule.actionNote.ifBlank { rule.name }
        val builder = NotificationCompat.Builder(ctx, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(ctx.getString(R.string.automation_exec_notif_title, rule.name))
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setCategory(NotificationCompat.CATEGORY_STATUS)
        val launch = ctx.packageManager.getLaunchIntentForPackage(ctx.packageName)
        if (launch != null) {
            launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            val pi = PendingIntent.getActivity(
                ctx,
                rule.id.hashCode(),
                launch,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            builder.setContentIntent(pi)
        }
        return try {
            nm.notify(NOTIFY_TAG, rule.id.hashCode(), builder.build())
            true
        } catch (se: SecurityException) {
            AppLogger.info(TAG, "notification denied (POST_NOTIFICATIONS not granted)")
            false
        }
    }

    private fun ensureChannel(ctx: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = ContextCompat.getSystemService(ctx, NotificationManager::class.java) ?: return
        if (manager.getNotificationChannel(CHANNEL_ID) != null) return
        val channel = NotificationChannel(
            CHANNEL_ID,
            ctx.getString(R.string.automation_exec_notif_channel_name),
            NotificationManager.IMPORTANCE_DEFAULT,
        ).apply {
            description = ctx.getString(R.string.automation_exec_notif_channel_desc)
            setShowBadge(true)
        }
        manager.createNotificationChannel(channel)
    }
}
