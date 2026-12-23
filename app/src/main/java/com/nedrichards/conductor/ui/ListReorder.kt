// SPDX-License-Identifier: GPL-3.0-only WITH AdditionRef-Conductor-Cast-Exception
// See COPYING and licenses/AdditionRef-Conductor-Cast-Exception.txt.
package com.nedrichards.conductor.ui

import androidx.compose.foundation.MutatePriority
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DragHandle
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LocalPinnableContainer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import com.nedrichards.conductor.R
import kotlin.math.abs

@Composable
internal fun rememberListReorder(list: LazyListState, order: Map<String, Int>): ListReorder {
    val drag = remember(list) { ListReorder(list) }
    val orderNow by rememberUpdatedState(order)
    val edge = with(LocalDensity.current) { 64.dp.toPx() }
    LaunchedEffect(drag.source, edge) {
        if (drag.source == null) return@LaunchedEffect
        list.scroll(MutatePriority.UserInput) {
            var previous = withFrameNanos { it }
            while (drag.source != null) {
                val now = withFrameNanos { it }
                val elapsed = ((now - previous) / 1_000_000_000f).coerceAtMost(0.04f)
                previous = now
                val pressure = drag.edgePressure(edge)
                if (pressure != 0f) {
                    drag.scrolled(scrollBy(pressure * abs(pressure) * edge * 15 * elapsed))
                }
                drag.findTarget(orderNow)
            }
        }
    }
    return drag
}

internal class ListReorder(private val list: LazyListState) {
    var source by mutableStateOf<String?>(null)
        private set
    var target by mutableStateOf<String?>(null)
        private set
    var translation by mutableFloatStateOf(0f)
        private set
    private var centre = 0f
    private var pointer = 0f
    private var startingOrder = emptyMap<String, Int>()

    fun start(key: String, order: Map<String, Int>, pointerInHandle: Float, handleHeight: Int): Boolean {
        val row = list.layoutInfo.visibleItemsInfo.firstOrNull { it.key == key } ?: return false
        centre = row.offset + row.size / 2f
        pointer = centre + pointerInHandle - handleHeight / 2f
        startingOrder = order
        source = key
        target = key
        return true
    }

    fun move(distance: Float, order: Map<String, Int>) {
        centre += distance
        pointer += distance
        translation += distance
        findTarget(order)
    }

    fun scrolled(distance: Float) {
        translation += distance
    }

    fun edgePressure(edge: Float): Float {
        val viewport = list.layoutInfo
        val top = viewport.viewportStartOffset + edge
        val bottom = viewport.viewportEndOffset - edge
        return when {
            pointer < top -> ((pointer - top) / edge).coerceAtLeast(-1f)
            pointer > bottom -> ((pointer - bottom) / edge).coerceAtMost(1f)
            else -> 0f
        }
    }

    fun findTarget(order: Map<String, Int>) {
        target = list.layoutInfo.visibleItemsInfo
            .filter { it.key in order }
            .minByOrNull { abs(it.offset + it.size / 2f - centre) }
            ?.key as? String
    }

    fun finish(order: Map<String, Int>): Int? {
        findTarget(order)
        val destination = target?.takeUnless { it == source }?.let(order::get)
            ?.takeIf { startingOrder.all { (key, index) -> order[key] == index } }
        cancel()
        return destination
    }

    fun cancel() {
        source = null
        target = null
        translation = 0f
        startingOrder = emptyMap()
    }
}

@Composable
internal fun Modifier.reorderPosition(drag: ListReorder, key: String, order: Map<String, Int>): Modifier {
    val color = MaterialTheme.colorScheme.primary
    return zIndex(if (drag.source == key) 1f else 0f)
        .graphicsLayer { translationY = if (drag.source == key) drag.translation else 0f }
        .drawWithContent {
            drawContent()
            val from = drag.source?.let(order::get)
            val to = order[key]
            if (drag.target == key && from != null && to != null && from != to) {
                val y = if (from < to) size.height - 2.dp.toPx() else 2.dp.toPx()
                drawLine(color, Offset(12.dp.toPx(), y), Offset(size.width - 12.dp.toPx(), y), 3.dp.toPx())
            }
        }
}

@Composable
internal fun DragHandle(
    enabled: Boolean,
    drag: ListReorder,
    key: String,
    order: Map<String, Int>,
    onDrop: (Int) -> Unit,
) {
    val drop by rememberUpdatedState(onDrop)
    val orderNow by rememberUpdatedState(order)
    val container = LocalPinnableContainer.current
    Box(
        Modifier.size(48.dp).testTag("reorder-$key").pointerInput(enabled, drag, key, container) {
            if (!enabled) return@pointerInput
            var pin: androidx.compose.ui.layout.PinnableContainer.PinnedHandle? = null
            try {
                detectDragGestures(
                    onDragStart = { touch ->
                        if (drag.start(key, orderNow, touch.y, size.height)) pin = container?.pin()
                    },
                    onDragCancel = {
                        if (drag.source == key) drag.cancel()
                        pin?.release()
                        pin = null
                    },
                    onDragEnd = {
                        val destination = if (drag.source == key) drag.finish(orderNow) else null
                        pin?.release()
                        pin = null
                        destination?.let(drop)
                    },
                ) { change, amount ->
                    change.consume()
                    if (drag.source == key) drag.move(amount.y, orderNow)
                }
            } finally {
                if (drag.source == key) drag.cancel()
                pin?.release()
            }
        },
        contentAlignment = Alignment.Center,
    ) {
        Icon(Icons.Filled.DragHandle, stringResource(R.string.drag_to_reorder))
    }
}
