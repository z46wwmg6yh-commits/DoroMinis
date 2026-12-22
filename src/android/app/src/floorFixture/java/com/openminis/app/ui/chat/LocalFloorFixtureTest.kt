package com.openminis.app.ui.chat

import android.app.Application
import android.content.Context
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.runner.AndroidJUnitRunner
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

// Included in androidTest only with -PfloorFixture=true (see FLOOR_FIXTURE.md).
// This runner prevents the production Application.onCreate from being invoked.
class LocalFloorFixtureRunner : AndroidJUnitRunner() {
    override fun newApplication(cl: ClassLoader, className: String, context: Context): Application =
        super.newApplication(cl, Application::class.java.name, context)
}

class LocalFloorFixtureTest {
    @get:Rule val compose = createComposeRule()
    private val mode = mutableStateOf(ChatDisplayPrefs.MODE_RIGHT)
    private val rounds = mutableStateOf(true)
    private lateinit var listState: LazyListState
    private val accent = Color(0xFF135BCD)

    // Exactly four wholly fictional rounds / eight messages, plus footer rows.
    // No repository, preferences, ViewModel, session IDs, RPC or model calls.
    private val flat = (1..4).flatMap { round ->
        val userId = "fixture-user-$round"
        val replyId = "fixture-reply-$round"
        listOf(
            FlatChatItem.UserBubble(ChatMessage(userId, "user", "虚构提问 $round：纸月亮是什么颜色？")),
            FlatChatItem.AssistantLegacyContent(replyId, "虚构回答 $round：今天是薄荷色。", false),
            FlatChatItem.RoundLabel(replyId, round),
        )
    }
    // Always use the production grouping/index mapping, never a copied algorithm.
    private val ticks = buildFloorRailTicks(flat)

    private fun mount() {
        assertTrue("Fixture runner requires -PfloorFixture=true",
            androidx.test.platform.app.InstrumentationRegistry.getInstrumentation() is LocalFloorFixtureRunner)
        val target = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().targetContext
        assertEquals("Never target the daily app", "com.dorominis.app.floorfixture", target.packageName)
        assertEquals("Production Application must not be used", Application::class.java, target.applicationContext.javaClass)
        compose.mainClock.autoAdvance = true
        compose.setContent {
            MaterialTheme(colorScheme = androidx.compose.material3.lightColorScheme(primary = accent)) {
                listState = rememberLazyListState()
                Box(Modifier.fillMaxWidth().height(240.dp).testTag("fixture")) {
                    LazyColumn(
                        state = listState,
                        reverseLayout = true,
                        modifier = Modifier.fillMaxSize().testTag("messages"),
                    ) {
                        items(flat.asReversed(), key = { it.key }) { item ->
                            when (item) {
                                is FlatChatItem.UserBubble -> Text(item.message.content, Modifier.height(360.dp))
                                is FlatChatItem.AssistantLegacyContent -> Text(item.content, Modifier.height(360.dp))
                                is FlatChatItem.RoundLabel -> if (rounds.value) {
                                    RoundNumberFooter(item.round, Modifier.testTag("round-${item.round}"))
                                }
                                else -> error("Unexpected fixture row")
                            }
                        }
                    }
                    if (mode.value != ChatDisplayPrefs.MODE_OFF) {
                        ChatFloorRail(
                            listState, ticks, mode.value == ChatDisplayPrefs.MODE_RIGHT,
                            Modifier.align(if (mode.value == ChatDisplayPrefs.MODE_RIGHT) Alignment.CenterEnd else Alignment.CenterStart)
                                .testTag("rail"),
                        )
                    }
                }
            }
        }
        compose.waitForIdle()
        assertEquals(8, ticks.size)
    }

    @Test fun railPositionAndOff() {
        mount()
        val parent = compose.onNodeWithTag("fixture").fetchSemanticsNode().boundsInRoot
        val right = compose.onNodeWithTag("rail").fetchSemanticsNode().boundsInRoot
        assertEquals(parent.right, right.right, 1f)
        compose.runOnIdle { mode.value = ChatDisplayPrefs.MODE_LEFT }
        val left = compose.onNodeWithTag("rail").fetchSemanticsNode().boundsInRoot
        assertEquals(parent.left, left.left, 1f)
        assertTrue(left.right < parent.center.x)
        compose.runOnIdle { mode.value = ChatDisplayPrefs.MODE_OFF }
        compose.onNodeWithTag("rail").assertDoesNotExist()
        compose.onNodeWithTag("messages").assertIsDisplayed()
    }

    @Test fun tapFirstMiddleLastAndDragHighlight() {
        mount()
        // Fixed acceptance anchors for this 240dp viewport and eight floors:
        // first / fifth / last painted tick centers, away from input boundaries.
        // Not a second implementation of production tickAtY or activeTick.
        listOf(0 to 0.042f, 4 to 0.566f, 7 to 0.958f).forEach { (tick, anchor) ->
            compose.onNodeWithTag("rail").performTouchInput {
                click(Offset(center.x, height * anchor))
            }
            assertReached(tick, anchor)
        }
        compose.onNodeWithTag("rail").performTouchInput {
            swipe(Offset(center.x, height * 0.958f), Offset(center.x, height * 0.042f), 800)
        }
        assertReached(0, 0.042f)
        compose.onNodeWithTag("rail").performTouchInput {
            swipe(Offset(center.x, height * 0.042f), Offset(center.x, height * 0.958f), 800)
        }
        assertReached(7, 0.958f)
    }

    private fun assertReached(tick: Int, highlight: Float) {
        // waitForIdle advances Compose animations (autoAdvance=true); additionally
        // bound asynchronous coroutine/layout completion instead of assuming one
        // idle observation proves animateScrollToItem has reached its target.
        compose.waitForIdle()
        compose.waitUntil(timeoutMillis = 5_000) {
            !listState.isScrollInProgress && listState.layoutInfo.visibleItemsInfo.any {
                it.index == ticks[tick].lazyIndex
            }
        }
        compose.waitForIdle()
        compose.runOnIdle {
            assertFalse(listState.isScrollInProgress)
            assertTrue("Target floor row must be visible", listState.layoutInfo.visibleItemsInfo.any { it.index == ticks[tick].lazyIndex })
        }
        // Observe the actual painted primary-colored highlight. No production
        // semantics change, copied active-tick calculation, or stored screenshot.
        val pixels = compose.onNodeWithTag("rail").captureToImage().toPixelMap()
        val rows = mutableListOf<Int>()
        // Ignore image-border pixels: the right active stroke can be clipped
        // horizontally by the rail bounds. Match only solid interior color,
        // not anti-aliased edge samples; inspect the whole band, not one pixel.
        for (y in 1 until pixels.height - 1) for (x in 1 until pixels.width - 1) {
            val c = pixels[x, y]
            if (kotlin.math.abs(c.red - accent.red) < 0.02f &&
                kotlin.math.abs(c.green - accent.green) < 0.02f &&
                kotlin.math.abs(c.blue - accent.blue) < 0.02f) rows += y
        }
        assertTrue("Painted highlight must exist", rows.isNotEmpty())
        assertEquals("Highlight should follow the selected floor", highlight.toDouble(), rows.average() / pixels.height, 0.035)
        assertTrue("Only one compact highlight band should be painted",
            (rows.maxOrNull()!! - rows.minOrNull()!!).toFloat() / pixels.height < 0.08f)
    }

    @Test fun roundNumberSwitchIsLocalAndReversible() {
        mount()
        val reversed = flat.asReversed()
        for (round in 1..4) {
            val index = reversed.indexOfFirst { it is FlatChatItem.RoundLabel && it.round == round }
            compose.onNodeWithTag("messages").performScrollToIndex(index)
            val expected = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation()
                .targetContext.getString(com.openminis.app.R.string.chat_round_number, round)
            compose.onNodeWithTag("round-$round").assertIsDisplayed().assertTextEquals(expected)
        }
        compose.runOnIdle { rounds.value = false }
        for (round in 1..4) compose.onNodeWithTag("round-$round").assertDoesNotExist()
        compose.runOnIdle { rounds.value = true }
        compose.onNodeWithTag("messages").performScrollToIndex(0)
        compose.onNodeWithTag("round-4").assertIsDisplayed()
    }
}
