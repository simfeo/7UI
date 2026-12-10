package com.idimus.sevenui

import androidx.compose.animation.core.animateIntOffsetAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import kotlin.math.ceil
import kotlin.math.roundToInt


/** Zoomed-out Apps screen: every page as a thumbnail; touch and hold one, then drag it to a new position. */
@Composable
fun DrawerPagesEditor(state: LauncherState) {
    val pages = state.layout.drawer
    var from by remember { mutableIntStateOf(-1) }
    var target by remember { mutableIntStateOf(-1) }
    var dragCenter by remember { mutableStateOf(Offset.Zero) }

    Column(
        Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.3f))
            .pointerInput(Unit) { detectTapGestures { } }
            .systemBarsPadding()
            .padding(horizontal = 24.dp, vertical = 16.dp),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.drawer_pages_edit), color = Color.White, fontSize = 20.sp)
                Text(stringResource(R.string.drawer_pages_hint), color = Color.White.copy(alpha = 0.7f), fontSize = 13.sp)
            }
            Box(
                Modifier.size(40.dp).background(Color.White.copy(alpha = 0.16f), CircleShape).clickable { state.drawerPagesEdit = false },
                contentAlignment = Alignment.Center,
            ) { Icon(Icons.Filled.Check, stringResource(R.string.close), tint = Color.White, modifier = Modifier.size(22.dp)) }
        }
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth().padding(top = 20.dp)) {
            val gap = 16.dp
            // Few pages get bigger thumbnails.
            val cols = if (pages.size <= 4) 2 else 3
            val rows = ceil(pages.size / cols.toFloat()).toInt().coerceAtLeast(1)
            // Thumbnails keep the Apps screen's proportions and shrink until every row fits.
            val ratio = Grid.drawerRows.toFloat() / Grid.drawerCols * 1.2f
            var w = (maxWidth - gap * (cols - 1)) / cols
            val maxH = (maxHeight - gap * (rows - 1)) / rows
            if (w * ratio > maxH) w = maxH / ratio
            val h = w * ratio
            val left = (maxWidth - (w * cols + gap * (cols - 1))) / 2
            val density = LocalDensity.current
            val wPx = with(density) { w.toPx() }
            val hPx = with(density) { h.toPx() }
            val gapPx = with(density) { gap.toPx() }
            val leftPx = with(density) { left.toPx() }

            fun origin(slot: Int) = IntOffset(
                (leftPx + (slot % cols) * (wPx + gapPx)).roundToInt(),
                ((slot / cols) * (hPx + gapPx)).roundToInt(),
            )
            fun slotAt(p: Offset): Int {
                val col = ((p.x - leftPx) / (wPx + gapPx)).toInt().coerceIn(0, cols - 1)
                val row = (p.y / (hPx + gapPx)).toInt().coerceAtLeast(0)
                return (row * cols + col).coerceIn(0, pages.lastIndex)
            }

            // Where each page shows while one is held: the held page lifted out and slotted in at the target.
            val order = pages.indices.toMutableList()
            if (from in pages.indices) {
                order.removeAt(from)
                order.add(target.coerceIn(0, order.size), from)
            }

            Box(
                Modifier.fillMaxSize().pointerInput(pages.size, wPx, hPx) {
                    detectDragGesturesAfterLongPress(
                        onDragStart = { p ->
                            val s = slotAt(p)
                            val o = origin(s)
                            val inside = p.x >= o.x && p.x <= o.x + wPx && p.y >= o.y && p.y <= o.y + hPx
                            if (inside) {
                                from = s
                                target = s
                                dragCenter = Offset(o.x + wPx / 2, o.y + hPx / 2)
                            }
                        },
                        onDrag = { change, delta ->
                            if (from >= 0) {
                                change.consume()
                                dragCenter += delta
                                target = slotAt(dragCenter)
                            }
                        },
                        onDragEnd = {
                            if (from >= 0 && target != from) state.moveDrawerPage(from, target)
                            from = -1
                        },
                        onDragCancel = { from = -1 },
                    )
                },
            ) {
                for (i in pages.indices) {
                    // Keyed by content so a page keeps its slide animation when indices change after a drop.
                    key(pages[i].firstOrNull() ?: "empty-$i") {
                        val held = i == from
                        val slid by animateIntOffsetAsState(origin(order.indexOf(i)), label = "pageSlot")
                        val pos = if (held) IntOffset((dragCenter.x - wPx / 2).roundToInt(), (dragCenter.y - hPx / 2).roundToInt()) else slid
                        PageThumb(
                            state, pages[i], order.indexOf(i) + 1, held,
                            Modifier
                                .offset { pos }
                                .size(w, h)
                                .zIndex(if (held) 1f else 0f)
                                .graphicsLayer {
                                    val s = if (held) 1.06f else 1f
                                    scaleX = s
                                    scaleY = s
                                },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun PageThumb(state: LauncherState, keys: List<String>, number: Int, held: Boolean, modifier: Modifier) {
    val shape = RoundedCornerShape(16.dp)
    BoxWithConstraints(
        modifier
            .then(if (held) Modifier.shadow(12.dp, shape) else Modifier)
            .background(Color(0xFF2A2A2E).copy(alpha = if (held) 0.95f else 0.75f), shape)
            .then(if (held) Modifier.border(2.dp, Color.White.copy(alpha = 0.8f), shape) else Modifier)
            .padding(6.dp),
    ) {
        val cw = maxWidth / Grid.drawerCols
        val ch = (maxHeight - 16.dp) / Grid.drawerRows
        val icon = minOf(cw, ch) * 0.78f
        keys.forEachIndexed { idx, k ->
            Box(
                Modifier.offset(cw * (idx % Grid.drawerCols), ch * (idx / Grid.drawerCols)).size(cw, ch),
                contentAlignment = Alignment.Center,
            ) {
                if (isFolderKey(k)) state.layout.folders[folderId(k)]?.let { FolderIcon(state.icons, it, icon) }
                else AppIcon(state.icons[k], icon)
            }
        }
        Text(
            "$number", color = Color.White.copy(alpha = 0.75f), fontSize = 12.sp,
            modifier = Modifier.align(Alignment.BottomCenter),
        )
    }
}
