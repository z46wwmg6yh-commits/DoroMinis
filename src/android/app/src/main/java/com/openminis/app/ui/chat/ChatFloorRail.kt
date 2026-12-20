package com.openminis.app.ui.chat

import android.content.Context
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.openminis.app.R
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/** One tick of the message floor rail: maps a message group to the LazyColumn index. */
internal data class FloorTick(val lazyIndex: Int, val key: String)

/**
 * DoroMinis: message locator ("floor rail").
 *
 * One tick per message group (user bubble / assistant reply / card), drawn on
 * the left or right edge of the chat list. Tap a tick to jump to that message;
 * drag along the rail to scrub. The tick nearest the viewport's visual top is
 * highlighted.
 *
 * [flatItems] is chronological (oldest first). The LazyColumn renders
 * `flatItems.asReversed()` with reverseLayout=true, so data index
 * `d = n - 1 - flatIndex`.
 */
internal fun buildFloorRailTicks(flatItems: List<FlatChatItem>): List<FloorTick> {
    val n = flatItems.size
    if (n == 0) return emptyList()
    val ticks = ArrayList<FloorTick>()
    var currentKey: String? = null
    var groupLastFlatIndex = -1
    fun flush() {
        val k = currentKey ?: return
        if (groupLastFlatIndex >= 0) {
            ticks.add(FloorTick(lazyIndex = n - 1 - groupLastFlatIndex, key = k))
        }
    }
    flatItems.forEachIndexed { flatIndex, item ->
        val key = item.floorMessageKey() ?: return@forEachIndexed
        if (key != currentKey) {
            flush()
            currentKey = key
            groupLastFlatIndex = flatIndex
        } else {
            groupLastFlatIndex = flatIndex
        }
    }
    flush()
    return ticks
}

private fun FlatChatItem.floorMessageKey(): String? = when (this) {
    is FlatChatItem.UserBubble -> "m:" + message.id.substringBefore('#')
    is FlatChatItem.ScheduledTaskCardItem -> "m:" + message.id.substringBefore('#')
    is FlatChatItem.AgentCallbackCard -> "m:" + message.id.substringBefore('#')
    is FlatChatItem.AssistantHeader -> "m:" + messageId.substringBefore('#')
    is FlatChatItem.AssistantText -> "m:" + messageId.substringBefore('#')
    is FlatChatItem.AssistantMarkdownBlock -> "m:" + messageId.substringBefore('#')
    is FlatChatItem.AssistantThinking -> "m:" + messageId.substringBefore('#')
    is FlatChatItem.AssistantToolUse -> "m:" + messageId.substringBefore('#')
    is FlatChatItem.AssistantToolGroup -> "m:" + messageId.substringBefore('#')
    is FlatChatItem.AssistantInfo -> "m:" + messageId.substringBefore('#')
    is FlatChatItem.AssistantTyping -> "m:" + messageId.substringBefore('#')
    is FlatChatItem.AssistantError -> "m:" + messageId.substringBefore('#')
    is FlatChatItem.AssistantUsage -> "m:" + messageId.substringBefore('#')
    is FlatChatItem.AssistantLegacyContent -> "m:" + messageId.substringBefore('#')
    is FlatChatItem.RoundLabel -> "m:" + messageId.substringBefore('#')
}

/**
 * The rail overlay itself. [alignRight] puts it on the right edge (default);
 * callers place it with `Modifier.align(...)`.
 */
@Composable
internal fun ChatFloorRail(
    listState: LazyListState,
    ticks: List<FloorTick>,
    alignRight: Boolean,
    modifier: Modifier = Modifier,
) {
    if (ticks.isEmpty()) return
    val scope = rememberCoroutineScope()
    val accent = MaterialTheme.colorScheme.primary
    val dim = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.35f)

    val activeTick by remember(ticks) {
        derivedStateOf {
            val visible = listState.layoutInfo.visibleItemsInfo
            if (visible.isEmpty()) return@derivedStateOf -1
            // reverseLayout: the visual top is the largest visible index.
            val topIndex = visible.maxOf { it.index }
            // ticks are chronological (largest lazyIndex first = top-most).
            val idx = ticks.indexOfFirst { it.lazyIndex <= topIndex }
            if (idx < 0) ticks.lastIndex else idx
        }
    }

    fun tickAtY(y: Float, h: Float, padPx: Float): Int {
        if (ticks.size == 1) return 0
        val usable = (h - 2 * padPx).coerceAtLeast(1f)
        val frac = ((y - padPx) / usable).coerceIn(0f, 1f)
        return (frac * (ticks.size - 1)).roundToInt().coerceIn(0, ticks.lastIndex)
    }

    Box(
        modifier = modifier
            .width(24.dp)
            .fillMaxHeight()
            .pointerInput(ticks, listState) {
                detectTapGestures { pos ->
                    val pad = 10.dp.toPx()
                    val idx = tickAtY(pos.y, size.height.toFloat(), pad)
                    scope.launch {
                        runCatching { listState.animateScrollToItem(ticks[idx].lazyIndex) }
                    }
                }
            }
            .pointerInput(ticks, listState) {
                var lastScrubbed = -1
                detectDragGestures(
                    onDragStart = { pos ->
                        val pad = 10.dp.toPx()
                        val idx = tickAtY(pos.y, size.height.toFloat(), pad)
                        lastScrubbed = idx
                        scope.launch { runCatching { listState.scrollToItem(ticks[idx].lazyIndex) } }
                    },
                    onDrag = { change, _ ->
                        change.consume()
                        val pad = 10.dp.toPx()
                        val idx = tickAtY(change.position.y, size.height.toFloat(), pad)
                        if (idx != lastScrubbed) {
                            lastScrubbed = idx
                            scope.launch { runCatching { listState.scrollToItem(ticks[idx].lazyIndex) } }
                        }
                    },
                )
            },
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val n = ticks.size
            val pad = 10.dp.toPx()
            val usable = (size.height - 2 * pad).coerceAtLeast(1f)
            val xCenter = if (alignRight) size.width - 6.dp.toPx() else 6.dp.toPx()
            val minGap = if (n > 1) usable / (n - 1) else usable
            val tickH = (minGap * 0.6f).coerceIn(2.dp.toPx(), 10.dp.toPx())
            for (i in 0 until n) {
                val y = if (n == 1) size.height / 2f else pad + usable * i / (n - 1)
                val active = i == activeTick
                val len = if (active) 14.dp.toPx() else 6.dp.toPx()
                val color = if (active) accent else dim
                drawRoundRect(
                    color = color,
                    topLeft = Offset(xCenter - len / 2f, y - tickH / 2f),
                    size = Size(len, tickH),
                    cornerRadius = CornerRadius(tickH / 2f, tickH / 2f),
                )
            }
        }
    }
}

/** Footer text under a reply: "第 N 轮对话". */
@Composable
internal fun RoundNumberFooter(round: Int, modifier: Modifier = Modifier) {
    Text(
        text = stringResource(R.string.chat_round_number, round),
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.55f),
        textAlign = TextAlign.Start,
        modifier = modifier
            .fillMaxWidth()
            .padding(start = 4.dp, top = 1.dp, bottom = 4.dp),
    )
}

/** Reads the two chat-display prefs from appearance_prefs (with listener support). */
internal object ChatDisplayPrefs {
    const val MODE_OFF = 0
    const val MODE_RIGHT = 1
    const val MODE_LEFT = 2
    const val KEY_FLOOR_RAIL_MODE = "chat_floor_rail_mode"
    const val KEY_SHOW_ROUND_NUMBER = "chat_show_round_number"
    const val DEFAULT_FLOOR_RAIL_MODE = MODE_RIGHT
    const val DEFAULT_SHOW_ROUND_NUMBER = true

    fun floorRailMode(context: Context): Int =
        com.openminis.app.ui.settings.getAppearancePrefs(context)
            .getInt(KEY_FLOOR_RAIL_MODE, DEFAULT_FLOOR_RAIL_MODE)

    fun showRoundNumber(context: Context): Boolean =
        com.openminis.app.ui.settings.getAppearancePrefs(context)
            .getBoolean(KEY_SHOW_ROUND_NUMBER, DEFAULT_SHOW_ROUND_NUMBER)
}
