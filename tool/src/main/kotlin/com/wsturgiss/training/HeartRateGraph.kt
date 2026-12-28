package com.wsturgiss.training

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.thelightphone.sdk.ui.LightText
import com.thelightphone.sdk.ui.LightTextVariant
import com.thelightphone.sdk.ui.LightThemeTokens
import com.wsturgiss.training.heartrate.GraphAxis
import com.wsturgiss.training.heartrate.GraphScale
import com.wsturgiss.training.heartrate.HrPoint
import com.wsturgiss.training.heartrate.clockTime
import com.wsturgiss.training.heartrate.graphAxis
import com.wsturgiss.training.heartrate.graphSegments
import com.wsturgiss.training.heartrate.graphTicks
import java.time.ZoneId

private val GRAPH_HEIGHT = 180.dp

/** Space above and below the plot, so the top and bottom labels aren't cut off. */
private val PLOT_PADDING = 10.dp
private val Y_LABEL_WIDTH = 44.dp
private val LINE_WIDTH = 3.dp

/**
 * Heart rate over [startUnix, endUnix] as a line, broken where the strap was off. The y labels
 * are ticks from [graphTicks]; the x labels are the window's start and end clock times.
 */
@Composable
internal fun HeartRateGraph(
    points: List<HrPoint>,
    startUnix: Long,
    endUnix: Long,
    zone: ZoneId,
    modifier: Modifier = Modifier,
) {
    val axis = graphAxis(points) ?: return
    val line = LightThemeTokens.colors.content
    val secondary = LightThemeTokens.colors.contentSecondary
    Column(modifier = modifier.fillMaxWidth()) {
        Row(modifier = Modifier.fillMaxWidth().height(GRAPH_HEIGHT)) {
            AxisLabels(
                labels = graphTicks(axis).map { "$it" to it },
                axis = axis,
                alignEnd = true,
                modifier = Modifier.width(Y_LABEL_WIDTH).fillMaxHeight().padding(end = 6.dp),
            )
            Canvas(modifier = Modifier.weight(1f).fillMaxHeight().padding(vertical = PLOT_PADDING)) {
                val stroke = LINE_WIDTH.toPx()
                val scale = GraphScale(startUnix, endUnix, axis, size.width, size.height)
                drawLine(secondary, Offset(0f, size.height), Offset(size.width, size.height), strokeWidth = 1.dp.toPx())
                for (segment in graphSegments(points)) {
                    if (segment.size == 1) {
                        val p = segment.single()
                        drawCircle(line, radius = stroke, center = Offset(scale.x(p.unix), scale.y(p.bpm)))
                        continue
                    }
                    val path = Path()
                    segment.forEachIndexed { i, p ->
                        if (i == 0) path.moveTo(scale.x(p.unix), scale.y(p.bpm)) else path.lineTo(scale.x(p.unix), scale.y(p.bpm))
                    }
                    drawPath(path, line, style = Stroke(width = stroke, cap = StrokeCap.Round, join = StrokeJoin.Round))
                }
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth().padding(start = Y_LABEL_WIDTH, top = 4.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            LightText(text = clockTime(startUnix, zone), variant = LightTextVariant.Fine, lighten = true)
            LightText(text = clockTime(endUnix, zone), variant = LightTextVariant.Fine, lighten = true)
        }
    }
}

/**
 * Small labels each centred on its bpm's height in the plot (which is inset by [PLOT_PADDING]
 * top and bottom, as the Canvas is). [alignEnd] puts them against the right edge.
 */
@Composable
private fun AxisLabels(
    labels: List<Pair<String, Int>>,
    axis: GraphAxis,
    alignEnd: Boolean,
    modifier: Modifier = Modifier,
    plotPadding: Dp = PLOT_PADDING,
) {
    Layout(
        modifier = modifier,
        content = {
            labels.forEach { (text, _) ->
                LightText(
                    text = text,
                    variant = LightTextVariant.Fine,
                    lighten = true,
                    align = if (alignEnd) TextAlign.End else TextAlign.Start,
                    maxLines = 1,
                )
            }
        },
    ) { measurables, constraints ->
        val loose = constraints.copy(minWidth = 0, minHeight = 0)
        val placeables = measurables.map { it.measure(loose) }
        val pad = plotPadding.roundToPx()
        val plotHeight = (constraints.maxHeight - 2 * pad).coerceAtLeast(1)
        val scale = GraphScale(0, 1, axis, 0f, plotHeight.toFloat())
        layout(constraints.maxWidth, constraints.maxHeight) {
            placeables.forEachIndexed { i, p ->
                val y = pad + scale.y(labels[i].second.toDouble()).toInt() - p.height / 2
                val x = if (alignEnd) constraints.maxWidth - p.width else 0
                p.place(x, y)
            }
        }
    }
}
