package com.openminis.app.tools

import org.junit.Assert.*
import org.junit.Test

class UiSafetyGuardTest {
    private class Clock(var ms: Long = 100_000) { fun tick(delta: Long = 750) { ms += delta } }

    @Test fun onlyUiToolsAreGated() {
        val guard = UiSafetyGuard { 0 }
        repeat(20) { assertNull(guard.begin("app_launch", "same")) }
    }

    @Test fun fixedIntervalsAndIndependentReadLane() {
        val clock = Clock()
        val guard = UiSafetyGuard { clock.ms }
        assertNull(guard.begin("ui_action", "tap")); guard.complete("ui_action", true)
        assertNotNull(guard.begin("ui_action", "back"))
        assertNull(guard.begin("ui_read", "dump")); guard.complete("ui_read", true)
        clock.tick(249)
        assertNotNull(guard.begin("ui_read", "dump"))
        clock.tick(1)
        assertNull(guard.begin("ui_read", "dump")); guard.complete("ui_read", true)
        clock.tick(500)
        assertNull(guard.begin("ui_action", "back"))
    }

    @Test fun actionRepeatLimitAndFiniteRecovery() {
        val clock = Clock()
        val guard = UiSafetyGuard { clock.ms }
        repeat(3) {
            assertNull(guard.begin("ui_action", "tap")); guard.complete("ui_action", true); clock.tick()
        }
        assertNotNull(guard.begin("ui_action", "tap"))
        clock.tick(29_999)
        assertNotNull(guard.begin("ui_action", "different"))
        clock.tick(1)
        assertNull(guard.begin("ui_action", "tap"))
    }

    @Test fun readRepeatLimitIsMorePermissive() {
        val clock = Clock()
        val guard = UiSafetyGuard { clock.ms }
        repeat(8) {
            assertNull(guard.begin("ui_read", "dump")); guard.complete("ui_read", true); clock.tick(250)
        }
        assertNotNull(guard.begin("ui_read", "dump"))
    }

    @Test fun threeFailuresTripEvenWithDifferentArguments() {
        val clock = Clock()
        val guard = UiSafetyGuard { clock.ms }
        repeat(3) {
            assertNull(guard.begin("ui_action", "action$it")); guard.complete("ui_action", false); clock.tick()
        }
        assertNotNull(guard.begin("ui_action", "next"))
        clock.tick(UiSafetyGuard.COOLDOWN_MS)
        assertNull(guard.begin("ui_action", "next"))
    }

    @Test fun successfulCallResetsFailureStreakAndIdleResetsRepetitions() {
        val clock = Clock()
        val guard = UiSafetyGuard { clock.ms }
        listOf(false, false, true, false, false).forEachIndexed { index, success ->
            assertNull(guard.begin("ui_action", "$index")); guard.complete("ui_action", success); clock.tick()
        }
        assertNull(guard.begin("ui_action", "last")); guard.complete("ui_action", true)
        clock.tick(UiSafetyGuard.COOLDOWN_MS)
        assertNull(guard.begin("ui_action", "last"))
    }

    @Test fun inFlightCallCannotBeEvadedByAdvancingClock() {
        val clock = Clock()
        val guard = UiSafetyGuard { clock.ms }
        assertNull(guard.begin("ui_action", "tap"))
        clock.tick(60_000)
        assertNotNull(guard.begin("ui_action", "back"))
        guard.complete("ui_action", false)
        assertNull(guard.begin("ui_action", "back"))
    }

    @Test fun strictIntegerCoordinateRange() {
        assertEquals(0, UiCoordinates.parse(0))
        assertEquals(Int.MAX_VALUE, UiCoordinates.parse(Int.MAX_VALUE.toLong()))
        listOf<Any?>(null, -1, -1L, Int.MAX_VALUE.toLong() + 1, 1.5, 1.0,
            Double.NaN, Double.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY, "12", true).forEach {
            assertNull("must reject $it", UiCoordinates.parse(it))
        }
    }
}
