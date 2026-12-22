package com.openminis.app.tools

/** Closed, debug-only inputs. No callers can supply parameters or an action name. */
internal object InvalidActionFixturePolicy {
    enum class NegativeTap(private val x: Int, private val y: Int) {
        A(-101, -201), B(-102, -202), C(-103, -203);
        fun arguments(): String = "{\"action\":\"tap\",\"x\":$x,\"y\":$y}"
    }
    enum class Category { INVALID, COOLDOWN, SCREEN_MISSING, UNEXPECTED_SUCCESS, OTHER }
    val sequence = listOf(NegativeTap.A, NegativeTap.B, NegativeTap.C)
    val expected = listOf(Category.INVALID, Category.INVALID, Category.INVALID, Category.COOLDOWN)
    const val INTERVAL_MS = 800L // production minimum is 750 ms; delay after completion

    fun category(success: Boolean, output: String): Category = when {
        success -> Category.UNEXPECTED_SUCCESS
        output.startsWith("Error: bad action arguments —") -> Category.INVALID
        output.startsWith("UI safety: ui_action cooling down; retry in ") -> Category.COOLDOWN
        output == "UI action unavailable: SCREEN is disabled." -> Category.SCREEN_MISSING
        else -> Category.OTHER
    }
}
