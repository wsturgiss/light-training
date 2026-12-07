package com.wsturgiss.training

import androidx.compose.foundation.gestures.snapping.rememberSnapFlingBehavior
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import com.thelightphone.sdk.ui.LightText
import com.thelightphone.sdk.ui.LightTextVariant
import kotlin.math.abs

private const val VISIBLE_ROWS = 3

private const val NEIGHBOR_NUDGE_DP = 10

// Wrapping wheels repeat the range this many times, centred on the value.
private const val WRAP_CYCLE_COUNT = 401

// Heading size / Title size.
private const val NEIGHBOR_SCALE = 38f / 115f

private const val NEIGHBOR_ALPHA = 0.55f

/** Snapping scroll wheel over [range]; [wraps] makes it loop like a clock. */
@Composable
fun WheelNumberPicker(
    value: Int,
    range: IntRange,
    onValueChange: (Int) -> Unit,
    modifier: Modifier = Modifier,
    wraps: Boolean = false,
    enabled: Boolean = true,
    formatValue: (Int) -> String = { it.toString() },
) = BoxWithConstraints(modifier = modifier, contentAlignment = Alignment.Center) {
    val itemHeight = maxHeight / VISIBLE_ROWS
    val cycleSize = range.count()
    val cycleCount = if (wraps) WRAP_CYCLE_COUNT else 1
    val totalItems = cycleSize * cycleCount

    fun valueAt(index: Int): Int = range.first + (index % cycleSize + cycleSize) % cycleSize
    fun indexOfValueNear(target: Int, anchorIndex: Int): Int {
        val anchorCycleStart = anchorIndex - (anchorIndex % cycleSize + cycleSize) % cycleSize
        val offset = ((target - range.first) % cycleSize + cycleSize) % cycleSize
        val candidate = anchorCycleStart + offset
        return listOf(candidate - cycleSize, candidate, candidate + cycleSize)
            .filter { it in 0 until totalItems }
            .minByOrNull { abs(it - anchorIndex) }
            ?: candidate.coerceIn(0, totalItems - 1)
    }

    val listState = rememberLazyListState(
        initialFirstVisibleItemIndex = indexOfValueNear(value, anchorIndex = (totalItems / 2)),
    )
    val flingBehavior = rememberSnapFlingBehavior(listState)

    // Read only in draw lambdas and the snapshotFlow; reading it in composition recomposes per tick.
    val centeredIndexState = remember {
        derivedStateOf {
            val layoutInfo = listState.layoutInfo
            val viewportCenter = (layoutInfo.viewportStartOffset + layoutInfo.viewportEndOffset) / 2
            layoutInfo.visibleItemsInfo
                .minByOrNull { abs((it.offset + it.size / 2) - viewportCenter) }
                ?.index
                ?: listState.firstVisibleItemIndex
        }
    }

    LaunchedEffect(value) {
        if (listState.isScrollInProgress) return@LaunchedEffect
        if (valueAt(listState.firstVisibleItemIndex) == value && listState.firstVisibleItemScrollOffset == 0) return@LaunchedEffect
        listState.scrollToItem(indexOfValueNear(value, anchorIndex = listState.firstVisibleItemIndex))
    }

    // Report while scrolling, not after: confirming mid-snap would otherwise save the old value.
    val currentValue by rememberUpdatedState(value)
    val currentOnValueChange by rememberUpdatedState(onValueChange)
    LaunchedEffect(listState, cycleSize, range.first) {
        snapshotFlow { valueAt(centeredIndexState.value) }
            .collect { centeredValue ->
                if (centeredValue != currentValue) currentOnValueChange(centeredValue)
            }
    }

    LazyColumn(
        state = listState,
        flingBehavior = flingBehavior,
        userScrollEnabled = enabled,
        contentPadding = PaddingValues(vertical = itemHeight),
        modifier = Modifier.fillMaxSize(),
    ) {
        items(totalItems, key = { it }) { index ->
            val text = formatValue(valueAt(index))
            // One Text per row; selection styling is draw-only, for cheap flings.
            Box(
                modifier = Modifier
                    .height(itemHeight)
                    .fillMaxWidth()
                    .graphicsLayer {
                        val isCentered = index == centeredIndexState.value
                        translationY = when {
                            isCentered -> 0f
                            index < centeredIndexState.value -> NEIGHBOR_NUDGE_DP.dp.toPx()
                            else -> -NEIGHBOR_NUDGE_DP.dp.toPx()
                        }
                        alpha = if (isCentered) 1f else NEIGHBOR_ALPHA
                        scaleX = if (isCentered) 1f else NEIGHBOR_SCALE
                        scaleY = if (isCentered) 1f else NEIGHBOR_SCALE
                    },
                contentAlignment = Alignment.Center,
            ) {
                LightText(
                    text = text,
                    variant = LightTextVariant.Title,
                    maxLines = 1,
                    modifier = Modifier.fitWidthToParent(),
                )
            }
        }
    }
}

private fun Modifier.fitWidthToParent(): Modifier = layout { measurable, constraints ->
    val placeable = measurable.measure(constraints.copy(minWidth = 0, maxWidth = Constraints.Infinity))
    val maxWidth = constraints.maxWidth
    val width = placeable.width.coerceAtMost(maxWidth)
    val scale = if (maxWidth > 0 && placeable.width > maxWidth) {
        maxWidth.toFloat() / placeable.width.toFloat()
    } else {
        1f
    }
    layout(width, placeable.height) {
        placeable.placeWithLayer(
            x = (width - placeable.width) / 2,
            y = 0,
        ) {
            scaleX = scale
            scaleY = scale
        }
    }
}
