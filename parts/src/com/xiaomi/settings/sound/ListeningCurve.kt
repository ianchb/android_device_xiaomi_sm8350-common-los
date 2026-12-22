// SPDX-License-Identifier: Apache-2.0
package com.xiaomi.settings.sound

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.xiaomi.settings.R
import kotlin.math.ln

@Composable
internal fun Curve(data: FloatArray) {
    val colors = MaterialTheme.colorScheme
    Surface(color = colors.surfaceContainerLow, shape = RoundedCornerShape(24.dp)) {
        Column(
            Modifier.fillMaxWidth().padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            when (data.size) {
                12 ->
                    repeat(2) { ear ->
                        val color = if (ear == 0) colors.primary else colors.tertiary
                        Text(
                            stringResource(
                                if (ear == 0) R.string.mi_ear_scan_left_ear
                                else R.string.mi_ear_scan_right_ear
                            ),
                            color = color,
                            style = MaterialTheme.typography.titleSmall,
                        )
                        Plot(data.copyOfRange(ear * 6, ear * 6 + 6), color, true)
                    }
                8 -> Plot(data, colors.primary, false)
            }
        }
    }
}

@Composable
private fun Plot(values: FloatArray, color: Color, hearing: Boolean) {
    val levels = List(values.size) { animateFloatAsState(values[it]) }
    val grid = MaterialTheme.colorScheme.outlineVariant
    val max = if (hearing) -18 else 12
    val min = if (hearing) -66 else -12
    val labels =
        if (hearing) listOf("250", "500", "1K", "2K", "4K", "8K") else listOf("300", "1K", "4K")
    Row {
        Column(
            Modifier.height(if (hearing) 96.dp else 200.dp).width(34.dp),
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            for (db in max downTo min step if (hearing) 12 else 6) Text(
                db.toString(),
                style = MaterialTheme.typography.labelSmall,
            )
        }
        Canvas(
            Modifier.weight(1f)
                .height(if (hearing) 96.dp else 200.dp)
                .padding(vertical = 8.dp)
                .semantics { contentDescription = values.joinToString() + " dB" }
        ) {
            repeat(5) {
                val y = size.height * it / 4
                drawLine(grid, Offset(0f, y), Offset(size.width, y), 1.dp.toPx())
            }
            val line = Path()
            var previous = Offset.Zero
            levels.forEachIndexed { i, level ->
                val value = level.value
                val x = size.width * (if (hearing) i / 5f else ln(i + 1f) / ln(8f))
                val y =
                    size.height * (max - value.coerceIn(min.toFloat(), max.toFloat())) / (max - min)
                if (i == 0) line.moveTo(x, y)
                else {
                    val mid = (previous.x + x) / 2
                    line.cubicTo(mid, previous.y, mid, y, x, y)
                }
                previous = Offset(x, y)
            }
            drawPath(line, color, style = Stroke(2.dp.toPx()))
            line.lineTo(size.width, size.height)
            line.lineTo(0f, size.height)
            line.close()
            drawPath(
                line,
                Brush.verticalGradient(listOf(color.copy(alpha = .32f), Color.Transparent)),
            )
        }
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text("dB", style = MaterialTheme.typography.labelSmall)
        labels.forEach { Text(it, style = MaterialTheme.typography.labelSmall) }
        Text("Hz", style = MaterialTheme.typography.labelSmall)
    }
}
