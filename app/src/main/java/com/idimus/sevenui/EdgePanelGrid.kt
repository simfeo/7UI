package com.idimus.sevenui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyGridItemInfo
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.round
import androidx.compose.ui.unit.toOffset
import androidx.compose.ui.unit.toSize

private const val COLS = 2

/** How long the finger rests on another icon before that icon makes room. */
private const val MOVE_DWELL_MS = 120L

/** The drag in progress inside the side panel; positions are relative to the grid. */
class EdgeDrag {
    var key by mutableStateOf<String?>(null)
    var finger by mutableStateOf(Offset.Zero)
    var grab = Offset.Zero

    /** The icon a drop would make a folder with, or the folder it would go into. */
    var mergeTarget by mutableStateOf<String?>(null)

    /** Above the icons, where an open folder shows its "move out" area. */
    val above get() = key != null && finger.y < 0
}

/**
 * The side panel's scrolling icons. While [editing], hold an icon and drag it to reorder, or drop
 * it on the middle of another one ([onMerge], when [canMerge] allows it). Inside a folder,
 * [onMoveOut] gets the app dropped above the icons.
 */
@Composable
fun EdgePanelGrid(
    keys: List<String>,
    editing: Boolean,
    drag: EdgeDrag,
    onMove: (key: String, target: String) -> Unit,
    canMerge: (key: String) -> Boolean,
    onMerge: (key: String, target: String) -> Unit,
    onMoveOut: ((key: String) -> Unit)?,
    modifier: Modifier = Modifier,
    grid: LazyGridState = rememberLazyGridState(),
    cell: @Composable (key: String) -> Unit,
) {
    val haptics = LocalHapticFeedback.current
    val edge = with(LocalDensity.current) { 40.dp.toPx() }
    val move by rememberUpdatedState(onMove)
    val merge by rememberUpdatedState(onMerge)
    val mergeable by rememberUpdatedState(canMerge)
    val moveOut by rememberUpdatedState(onMoveOut)

    LaunchedEffect(drag.key) {
        val key = drag.key ?: return@LaunchedEffect
        var hover: String? = null
        var since = 0L
        while (true) {
            val now = withFrameMillis { it }
            val p = drag.finger
            val over = grid.itemAt(p)
            drag.mergeTarget = over?.takeIf { it.key != key && it.isCenter(p) && mergeable(key) }?.key as String?
            val beside = ((over ?: grid.lastIfPast(p))?.key as? String)?.takeIf { it != key && drag.mergeTarget == null }
            if (beside != hover) {
                hover = beside
                since = now
            } else if (beside != null && now - since >= MOVE_DWELL_MS) {
                // The grid anchors its scroll to the first visible key and would follow it when it moves.
                grid.requestScrollToItem(grid.firstVisibleItemIndex, grid.firstVisibleItemScrollOffset)
                move(key, beside)
                hover = null
            }
            val height = grid.layoutInfo.viewportSize.height
            val push = when {
                drag.above && moveOut != null -> 0f
                p.y < edge -> p.y - edge
                p.y > height - edge -> p.y - (height - edge)
                else -> 0f
            }
            if (push != 0f) grid.scrollBy(push.coerceIn(-edge, edge) * 0.15f)
        }
    }

    Box(
        modifier.pointerInput(editing) {
            if (!editing) return@pointerInput
            detectDragGesturesAfterLongPress(
                onDragStart = { p ->
                    grid.itemAt(p)?.let {
                        drag.finger = p
                        drag.grab = p - it.offset.toOffset()
                        drag.key = it.key as String
                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                    }
                },
                onDragEnd = {
                    val key = drag.key
                    val target = drag.mergeTarget
                    val out = moveOut?.takeIf { drag.above }
                    drag.key = null
                    drag.mergeTarget = null
                    if (key != null) {
                        if (out != null) out(key) else if (target != null) merge(key, target)
                    }
                },
                onDragCancel = {
                    drag.key = null
                    drag.mergeTarget = null
                },
            ) { change, delta ->
                change.consume()
                drag.finger += delta
            }
        },
    ) {
        LazyVerticalGrid(
            GridCells.Fixed(COLS),
            Modifier.fillMaxWidth(),
            state = grid,
            userScrollEnabled = drag.key == null,
        ) {
            items(keys, key = { it }) { k ->
                // Skips drawing instead of using alpha 0, which drops the icon from accessibility after the drop.
                Box(Modifier.animateItem().drawWithContent { if (k != drag.key) drawContent() }) { cell(k) }
            }
        }
        // The lifted icon is drawn on top so that it follows the finger while its cell moves around.
        drag.key?.let { k ->
            val width = with(LocalDensity.current) { (grid.layoutInfo.viewportSize.width / COLS).toDp() }
            // Shrinks over a merge target so the highlighted icon below shows.
            val scale by animateFloatAsState(if (drag.mergeTarget != null) 0.6f else 1.1f, label = "dragScale")
            Box(Modifier.offset { (drag.finger - drag.grab).round() }.width(width).scale(scale)) { cell(k) }
        }
    }
}

private fun LazyGridState.itemAt(p: Offset): LazyGridItemInfo? =
    layoutInfo.visibleItemsInfo.firstOrNull { Rect(it.offset.toOffset(), it.size.toSize()).contains(p) }

/** The middle of an icon means "into a folder", the rest "in its place"; narrower than on Home, as the cells are. */
private fun LazyGridItemInfo.isCenter(p: Offset): Boolean {
    val fx = (p.x - offset.x) / size.width
    val fy = (p.y - offset.y) / size.height
    return fx in 0.28f..0.72f && fy in 0.15f..0.7f
}

/** Empty space after the last icon counts as the last place. */
private fun LazyGridState.lastIfPast(p: Offset): LazyGridItemInfo? =
    layoutInfo.visibleItemsInfo.lastOrNull()?.takeIf { it.index == layoutInfo.totalItemsCount - 1 && p.y > it.offset.y }
