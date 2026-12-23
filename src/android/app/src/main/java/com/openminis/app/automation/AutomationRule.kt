package com.openminis.app.automation

/**
 * [Doro fusion / Ultra conditional automation] The rule MODEL only.
 *
 * What this is: the editable data a user can keep (one trigger + one note),
 * stored as a local list. What this is NOT: a scheduler, a service, an event
 * listener or an executor. Nothing in this package observes Wi-Fi, charging,
 * screen, foreground apps or notifications, and nothing runs a rule. The
 * settings page says so in its footer.
 *
 * Every trigger here is one Ultra's audit listed as a rule source
 * (`automation/RuleSpec`); the wire strings are this app's own, no vendor code
 * was copied, and no Android permission is requested by this package.
 *
 * [Doro fusion 2026-12-24] The local runner (AutomationRuntime) is now wired
 * for the three triggers in AutomationExecutionPolicy.LIVE_TRIGGERS (charging,
 * battery level, screen). A rule still starts switched off; the master switch
 * on the settings page is off by default; the only actions are a local run
 * record and a local notification (AutomationActionType). Rules for the other
 * triggers are saved but not watched yet.
 */
enum class AutomationTrigger(val wire: String, val needsParam: Boolean) {
    /** Param is 24h `HH:MM`. */
    TIME("time", true),
    /** Param is an SSID name (1-64 chars). */
    WIFI("wifi", true),
    /** No param: charging started. */
    CHARGING("charging", false),
    /** Param is a percentage 1-100 (the level the rule is about). */
    BATTERY_LEVEL("battery_level", true),
    /** Param is `on` or `off`. */
    SCREEN("screen", true),
    /** Param is an Android package name. */
    FOREGROUND_APP("foreground_app", true),
    /** Param is a package name or keyword to match (1-64 chars). */
    NOTIFICATION("notification", true);

    companion object {
        fun parse(raw: String?): AutomationTrigger? =
            entries.firstOrNull { it.wire == raw?.trim()?.lowercase() }
    }
}

/**
 * One saved rule. [actionNote] is free text the user writes for themselves:
 * when the local runner fires the rule it is copied into the local run record
 * or used as the body of the local notification — never sent anywhere.
 * [actionType] picks between the two local actions (default [LOG]).
 */
data class AutomationRule(
    val id: String,
    val name: String,
    val trigger: AutomationTrigger,
    val param: String = "",
    val actionNote: String = "",
    val actionType: AutomationActionType = AutomationActionType.LOG,
    val enabled: Boolean = false,
    val createdAtMs: Long = 0L,
    val updatedAtMs: Long = 0L,
)
