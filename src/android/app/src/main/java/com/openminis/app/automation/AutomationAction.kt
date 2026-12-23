package com.openminis.app.automation

/**
 * [Doro fusion / Ultra conditional automation] What a matched rule is allowed
 * to do when the local runner (see AutomationRuntime) sees its trigger.
 *
 * Only two local actions exist in this build, and both keep everything on the
 * device inside this app's private storage:
 *  - [LOG]    append one bounded record to the local run history
 *             (`automation_execution_prefs`, never uploaded);
 *  - [NOTIFY] post one local notification (rule name + the rule's note).
 *
 * There is deliberately NO shell command, NO model call, NO file write, NO
 * network request and NO session opening as an action.
 */
enum class AutomationActionType(val wire: String) {
    LOG("log"),
    NOTIFY("notify");

    companion object {
        /**
         * Tolerant parse for stored JSON: an unknown or missing value falls
         * back to [LOG], the action with no visible side effect.
         */
        fun parse(raw: String?): AutomationActionType =
            entries.firstOrNull { it.wire == raw?.trim()?.lowercase() } ?: LOG
    }
}
