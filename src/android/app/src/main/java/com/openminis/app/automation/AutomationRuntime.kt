package com.openminis.app.automation

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.wifi.WifiInfo
import android.net.wifi.WifiManager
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
 *  - foreground-app and notification rules fire only from hooks in the app's
 *    OPTIONAL accessibility service and notification-listener service (the
 *    user must have enabled them; nothing fires while they are off), and the
 *    notification hook keeps NO notification text — only the rule's own
 *    parameter is stored in the run record;
 *  - Wi-Fi rules fire from a ConnectivityManager default-network callback;
 *    the SSID is only readable while the app holds the fine location
 *    permission (otherwise the callback runs but nothing can match), and the
 *    network that was already connected when the runner started does not
 *    fire — only a later connect/reconnect does;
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
    /** Last foreground package reported by the accessibility hook. */
    @Volatile private var lastForegroundPackage: String = ""
    /** Default-network callback for the Wi-Fi hook; null while runner is off. */
    private var networkCallback: ConnectivityManager.NetworkCallback? = null
    /** Last Wi-Fi SSID reported by the hook (quotes stripped). */
    @Volatile private var lastWifiSsid: String = ""
    /** True until the first network callback of a fresh registration settled. */
    @Volatile private var wifiPriming: Boolean = true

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
            registerNetworkHook(ctx)
        }.onFailure {
            AppLogger.warning(TAG, "register failed: ${it.javaClass.simpleName}: ${it.message}")
        }
    }

    private fun unregister(ctx: Context) {
        val r = receiver
        receiver = null
        registered = false
        if (r != null) runCatching { ctx.unregisterReceiver(r) }
        unregisterNetworkHook(ctx)
        AppLogger.info(TAG, "automation runner receiver unregistered")
    }

    private fun registerNetworkHook(ctx: Context) {
        runCatching {
            val cm = ctx.getSystemService(ConnectivityManager::class.java) ?: return
            val cb = object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) {
                    handleNetwork(ctx, cm, network)
                }
                override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
                    handleNetwork(ctx, cm, network)
                }
                override fun onLost(network: Network) {
                    lastWifiSsid = ""
                }
            }
            wifiPriming = true
            lastWifiSsid = ""
            cm.registerDefaultNetworkCallback(cb)
            networkCallback = cb
            AppLogger.info(TAG, "wifi network callback registered")
        }.onFailure {
            AppLogger.warning(TAG, "network hook failed: ${it.javaClass.simpleName}: ${it.message}")
        }
    }

    private fun unregisterNetworkHook(ctx: Context) {
        val cb = networkCallback
        networkCallback = null
        lastWifiSsid = ""
        if (cb != null) runCatching { ctx.getSystemService(ConnectivityManager::class.java)?.unregisterNetworkCallback(cb) }
    }

    private fun handleNetwork(ctx: Context, cm: ConnectivityManager, network: Network) {
        runCatching {
            if (!AutomationExecutionStore.isRunnerEnabled(ctx)) return
            val caps = cm.getNetworkCapabilities(network) ?: return
            if (!caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) {
                lastWifiSsid = ""
                return
            }
            val ssid = wifiSsid(ctx, caps)
            if (ssid == null) {
                AppLogger.info(TAG, "wifi connected but SSID unreadable (location permission or location service off?)")
                return
            }
            if (ssid == lastWifiSsid) return
            val priming = wifiPriming
            wifiPriming = false
            lastWifiSsid = ssid
            // The network already connected when the runner started is not a
            // new "connected to Wi-Fi" event; only later changes fire rules.
            if (priming) {
                AppLogger.info(TAG, "wifi hook primed (skipping the already connected network)")
                return
            }
            onWifiSsid(ctx, ssid)
        }.onFailure {
            AppLogger.warning(TAG, "wifi hook failed: ${it.javaClass.simpleName}: ${it.message}")
        }
    }

    /** SSID of a Wi-Fi network, or null without the fine location grant. */
    private fun wifiSsid(ctx: Context, caps: NetworkCapabilities): String? {
        val granted = ContextCompat.checkSelfPermission(
            ctx, android.Manifest.permission.ACCESS_FINE_LOCATION,
        ) == android.content.pm.PackageManager.PERMISSION_GRANTED
        if (!granted) return null
        // Some ROMs leave NetworkCapabilities.transportInfo empty, so fall
        // back to WifiManager.connectionInfo (same location-permission gate).
        val fromCaps: String? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            (caps.transportInfo as? WifiInfo)?.ssid
        } else {
            null
        }
        val legacy: String? = runCatching {
            ctx.applicationContext.getSystemService(WifiManager::class.java)?.connectionInfo?.ssid
        }.getOrNull()
        val raw: String? = fromCaps?.takeIf { it.isNotBlank() } ?: legacy
        val s = raw?.trim().orEmpty().trim('"')
        if (s.isEmpty() || s.length > AutomationRulePolicy.MAX_PARAM) return null
        if (s.startsWith("<unknown", ignoreCase = true) || s == "0x") return null
        return s
    }

    /** Fire WIFI rules whose parameter equals [ssid] (case-sensitive, as stored). */
    private fun onWifiSsid(ctx: Context, ssid: String) {
        val event = AutomationEventSimulator.SimulatedEvent(AutomationTrigger.WIFI, ssid)
        if (AutomationEventSimulator.validateEvent(event) != null) return
        val rules = AutomationRuleStore.load(ctx)
        val now = System.currentTimeMillis()
        val plan = AutomationExecutionPolicy.plan(rules, event, AutomationExecutionStore.loadState(ctx), now)
        if (plan.fire.isEmpty()) return
        AutomationExecutionStore.saveState(ctx, plan.state)
        for (rule in plan.fire) fireRule(ctx, rule, event, now)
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

    /**
     * Hook for the optional accessibility service: called on every window
     * state change with the foreground package. Fires FOREGROUND_APP rules
     * whose parameter equals that package. Consecutive events for the same
     * package are ignored, and nothing happens while the switch is off.
     */
    fun onForegroundPackage(context: Context, packageName: String) {
        val ctx = context.applicationContext
        if (appContext == null) appContext = ctx
        runCatching {
            if (!AutomationExecutionStore.isRunnerEnabled(ctx)) return
            val pkg = packageName.trim()
            if (pkg.isEmpty() || pkg.length > AutomationRulePolicy.MAX_PARAM) return
            if (pkg == lastForegroundPackage) return
            lastForegroundPackage = pkg
            val event = AutomationEventSimulator.SimulatedEvent(AutomationTrigger.FOREGROUND_APP, pkg)
            if (AutomationEventSimulator.validateEvent(event) != null) return
            val rules = AutomationRuleStore.load(ctx)
            val now = System.currentTimeMillis()
            val plan = AutomationExecutionPolicy.plan(rules, event, AutomationExecutionStore.loadState(ctx), now)
            if (plan.fire.isEmpty()) return
            AutomationExecutionStore.saveState(ctx, plan.state)
            for (rule in plan.fire) fireRule(ctx, rule, event, now)
        }.onFailure {
            AppLogger.warning(TAG, "foreground hook failed: ${it.javaClass.simpleName}: ${it.message}")
        }
    }

    /**
     * Hook for the optional notification-listener service: [haystack] is
     * "package title text" kept in memory only. Rules whose parameter (a
     * package name or keyword) is contained in it are fired; the run record
     * stores the rule's own parameter, NEVER the notification text.
     */
    fun onNotificationPosted(context: Context, packageName: String, title: String, text: String) {
        val ctx = context.applicationContext
        if (appContext == null) appContext = ctx
        runCatching {
            if (packageName == ctx.packageName) return // never react to our own posts
            if (!AutomationExecutionStore.isRunnerEnabled(ctx)) return
            val haystack = (packageName + " " + title + " " + text).take(1024)
            val rules = AutomationRuleStore.load(ctx)
            val params = rules.asSequence()
                .filter { it.enabled && it.trigger == AutomationTrigger.NOTIFICATION }
                .filter { AutomationRulePolicy.validate(it) == null }
                .map { it.param }
                .filter { AutomationEventSimulator.matchesValue(AutomationTrigger.NOTIFICATION, it, haystack) }
                .distinct()
                .toList()
            if (params.isEmpty()) return
            val now = System.currentTimeMillis()
            var state = AutomationExecutionStore.loadState(ctx)
            for (p in params) {
                val event = AutomationEventSimulator.SimulatedEvent(AutomationTrigger.NOTIFICATION, p)
                // Restrict the rule list to rules with this exact parameter so
                // an overlapping shorter keyword cannot fire a second time.
                val subset = rules.filter {
                    it.trigger == AutomationTrigger.NOTIFICATION && it.param.equals(p, ignoreCase = true)
                }
                val plan = AutomationExecutionPolicy.plan(subset, event, state, now)
                if (plan.fire.isEmpty()) continue
                state = plan.state
                for (rule in plan.fire) fireRule(ctx, rule, event, now)
            }
            AutomationExecutionStore.saveState(ctx, state)
        }.onFailure {
            AppLogger.warning(TAG, "notification hook failed: ${it.javaClass.simpleName}: ${it.message}")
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
