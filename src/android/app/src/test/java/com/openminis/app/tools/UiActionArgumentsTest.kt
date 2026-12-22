package com.openminis.app.tools

import org.junit.Assert.*
import org.junit.Test

/** Pure policy tests only, NOT evidence of Android UiActionTool.execute invocation. */
class UiActionArgumentsTest {
    @Test fun negativeCoordinatesNeverEnterForegroundPermissionOrHostContinuation() {
        var hostCalls = 0
        for (value in listOf(-101, -102, -103)) {
            val plan = UiActionArguments.prepare("tap", { value }, { _, default -> default })
            val category = UiActionArguments.dispatch(plan, { it.name }, {
                hostCalls++
                "HOST"
            })
            assertEquals("INVALID", category)
        }
        assertEquals(0, hostCalls)
    }

    @Test fun missingCoordinateNeverReachesHost() {
        var hostCalls = 0
        val plan = UiActionArguments.prepare("tap", { key -> if (key == "x") -101 else null },
            { _, default -> default })
        assertEquals(UiActionArguments.Error.INVALID,
            UiActionArguments.dispatch(plan, { it }, { hostCalls++; null }))
        assertEquals(0, hostCalls)
    }
}
