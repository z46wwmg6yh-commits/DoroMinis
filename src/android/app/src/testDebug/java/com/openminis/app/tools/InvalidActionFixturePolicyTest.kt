package com.openminis.app.tools

import org.junit.Assert.*
import org.junit.Test
import com.openminis.app.tools.InvalidActionFixturePolicy as Policy

/** Debug closed-input/category tests. No host, mock execute, guard or clock. */
class InvalidActionFixturePolicyTest {
    @Test fun onlyThreeDistinctNegativeIntegerTapSignaturesAreExpressible() {
        assertEquals(listOf("A", "B", "C"), Policy.NegativeTap.values().map { it.name })
        assertEquals(Policy.NegativeTap.values().toList(), Policy.sequence)
        val signatures = Policy.sequence.map { it.arguments() }
        assertEquals(3, signatures.toSet().size)
        var hostCalls = 0
        for (json in signatures) {
            assertTrue(json.matches(Regex("""\{"action":"tap","x":-\d+,"y":-\d+\}""")))
            val negativeValues = Regex("-\\d+").findAll(json).map { it.value.toInt() }.toList()
            assertEquals(2, negativeValues.size)
            assertTrue(negativeValues.all { it < 0 })
            val plan = UiActionArguments.prepare("tap", { key ->
                negativeValues[if (key == "x") 0 else 1]
            }, { _, default -> default })
            assertEquals(UiActionArguments.Error.INVALID,
                UiActionArguments.dispatch(plan, { it }, { hostCalls++; null }))
        }
        assertEquals(0, hostCalls)
        assertTrue(Policy.INTERVAL_MS >= 750L)
    }

    @Test fun fixedCategoriesRequireProductionSuccessAndOutputTogether() {
        val observed = listOf(
            Policy.category(false, "Error: bad action arguments — omitted"),
            Policy.category(false, "Error: bad action arguments — omitted"),
            Policy.category(false, "Error: bad action arguments — omitted"),
            Policy.category(false, "UI safety: ui_action cooling down; retry in 29900 ms."),
        )
        assertEquals(Policy.expected, observed)
        assertEquals(Policy.Category.INVALID,
            Policy.category(false, "Error: bad action arguments — omitted"))
        assertEquals(Policy.Category.UNEXPECTED_SUCCESS,
            Policy.category(true, "Error: bad action arguments — omitted"))
        assertEquals(Policy.Category.SCREEN_MISSING,
            Policy.category(false, "UI action unavailable: SCREEN is disabled."))
        assertEquals(Policy.Category.OTHER, Policy.category(false, "untrusted output"))
        assertEquals(Policy.Category.OTHER,
            Policy.category(false, "UI safety: repeated ui_action limit (3) reached; retry after 30000 ms."))
    }
}
