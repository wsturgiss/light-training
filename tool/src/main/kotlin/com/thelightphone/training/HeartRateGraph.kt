package com.thelightphone.training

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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.thelightphone.sdk.ui.LightText
import com.thelightphone.sdk.ui.LightTextVariant
import com.thelightphone.sdk.ui.LightThemeTokens
import com.thelightphone.training.heartrate.GraphScale
import com.thelightphone.training.heartrate.HrPoint
import com.thelightphone.training.heartrate.clockTime
import com.thelightphone.training.heartrate.graphAxis
import com.thelightphone.training.heartrate.graphSegments
import java.time.ZoneId

private val GRAPH_HEIGHT = 180.dp
private val Y_LABEL_WIDTH = 44.dp
private val LINE_WIDTH = 3.dp

/**
 * Heart rate over [startUnix, endUnix] as a line, broken where the strap was off. The y labels
 * are the axis's bpm range, the x labels the window's start and end clock times.
 */
@Composable
internal fun HeartRateGraph(points: List<HrPoint>, startUnix: Long, endUnix: Long, zone: ZoneId, modifier: Modifier = Modifier) {
    val axis = graphAxis(points) ?: return
    val line = LightThemeTokens.colors.content
    val baseline = LightThemeTokens.colors.contentSecondary
    Column(modifier = modifier.fillMaxWidth()) {
        Row(modifier = Modifier.fillMaxWidth().height(GRAPH_HEIGHT)) {
            Column(
                modifier = Modifier.width(Y_LABEL_WIDTH).fillMaxHeight().padding(end = 6.dp),
                verticalArrangement = Arrangement.SpaceBetween,
                horizontalAlignment = Alignment.End,
            ) {
                LightText(text = "${axis.highBpm}", variant = LightTextVariant.Fine, lighten = true, align = TextAlign.End)
                LightText(text = "${axis.lowBpm}", variant = LightTextVariant.Fine, lighten = true, align = TextAlign.End)
            }
            Canvas(modifier = Modifier.weight(1f).fillMaxHeight().padding(vertical = 8.dp)) {
                val stroke = LINE_WIDTH.toPx()
                val scale = GraphScale(startUnix, endUnix, axis, size.width, size.height)
                drawLine(baseline, Offset(0f, size.height), Offset(size.width, size.height), strokeWidth = 1.dp.toPx())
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
