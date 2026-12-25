package com.kira.motion

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.*
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import com.kira.animation.*

/** Maps (frame, value) to graph pixels and back. */
private class Axes(val width: Float, val height: Float, val low: Float, val high: Float, val length: Int) {
    fun at(frame: Float, value: Float) = Offset(frame / (length - 1) * width, height - (value - low) / (high - low) * height)
    fun value(y: Float) = low + (height - y) / height * (high - low)
    fun handles(a: Keyframe, b: Keyframe, c: Curve): Pair<Offset, Offset> {
        val frames = b.frame - a.frame
        val rise = b.value - a.value
        return at(a.frame + c.x1 * frames, a.value + c.y1 * rise) to at(a.frame + c.x2 * frames, a.value + c.y2 * rise)
    }
}

/** The segment under the playhead, if its easing can be edited. */
private fun Channel.editable(frame: Int): Triple<Keyframe, Keyframe, Curve>? {
    val (a, b) = segment(frame) ?: return null
    val curve = a.shape() ?: return null
    return if (a.value == b.value) null else Triple(a, b, curve)
}

private fun Channel.bounds(property: Property): Pair<Float, Float> {
    val handles = keys.zipWithNext().flatMap { (a, b) ->
        a.shape()?.let { listOf(a.value + it.y1 * (b.value - a.value), a.value + it.y2 * (b.value - a.value)) }.orEmpty()
    }
    val values = (keys.map { it.value } + handles).ifEmpty { listOf(property.default) }
    val pad = maxOf((values.max() - values.min()) * 0.15f, if (property == Property.SCALE) 0.5f else 50f)
    return values.min() - pad to values.max() + pad
}

@Composable
fun GraphEditor(vm: EditorViewModel) {
    val property = vm.graphProperty
    var frozen by remember { mutableStateOf<Pair<Float, Float>?>(null) }
    fun current() = vm.track.channels[property] ?: Channel()
    Column {
        Row(Modifier.horizontalScroll(rememberScrollState()), verticalAlignment = Alignment.CenterVertically) {
            Property.entries.forEach { p ->
                TextButton({ vm.graphProperty = p }) { Text(p.name, color = if (p == property) Color.Cyan else Color.Gray) }
            }
            Text("%.2f".format(vm.track.value(property, vm.frame)))
        }
        Canvas(
            Modifier.fillMaxWidth().height(180.dp).clipToBounds().background(Color(0xFF1E2027)).padding(14.dp)
                .pointerInput(property, vm.selected) {
                    awaitEachGesture {
                        val down = awaitFirstDown()
                        val start = current()
                        val range = start.bounds(property)
                        frozen = range
                        val axes = Axes(size.width.toFloat(), size.height.toFloat(), range.first, range.second, vm.length)
                        fun near(o: Offset) = (o - down.position).getDistance() < 22.dp.toPx()
                        val segment = start.editable(vm.frame)
                        var curve = segment?.third ?: Curve()
                        val handle = segment?.let { (a, b, c) ->
                            val (first, second) = axes.handles(a, b, c)
                            if (near(first)) 1 else if (near(second)) 2 else 0
                        } ?: 0
                        val key = start.keys.firstOrNull { near(axes.at(it.frame.toFloat(), it.value)) }
                        var at = key?.frame ?: 0
                        if (handle == 0) vm.seek(key?.frame ?: frameAt(down.position.x, axes.width, vm.length))
                        drag(down.id) { change ->
                            change.consume()
                            val p = change.position
                            if (handle > 0 && segment != null) {
                                val (a, b) = segment
                                val x = ((p.x / axes.width * (vm.length - 1) - a.frame) / (b.frame - a.frame)).coerceIn(0f, 1f)
                                val y = ((axes.value(p.y) - a.value) / (b.value - a.value)).coerceIn(-1f, 2f)
                                curve = if (handle == 1) curve.copy(x1 = x, y1 = y) else curve.copy(x2 = x, y2 = y)
                                vm.setCurve(a.frame, curve)
                            } else if (key != null) {
                                val to = current().freeFrame(at, frameAt(p.x, axes.width, vm.length))
                                val value = axes.value(p.y)
                                vm.moveKey(at, to, if (property == Property.SCALE) value.coerceAtLeast(0.05f) else value)
                                at = to
                                vm.seek(to)
                            } else vm.seek(frameAt(p.x, axes.width, vm.length))
                        }
                        vm.end()
                        frozen = null
                    }
                }
        ) {
            val channel = current()
            val (low, high) = frozen ?: channel.bounds(property)
            val axes = Axes(size.width, size.height, low, high, vm.length)
            if (0f in low..high) drawLine(Color.DarkGray, axes.at(0f, 0f), axes.at(vm.length - 1f, 0f), 2f)
            val path = Path()
            for (f in 0 until vm.length) {
                val p = axes.at(f.toFloat(), vm.track.value(property, f))
                if (f == 0) path.moveTo(p.x, p.y) else path.lineTo(p.x, p.y)
            }
            drawPath(path, Color.Cyan, style = Stroke(3f))
            channel.keys.forEach { drawCircle(Color.White, 10f, axes.at(it.frame.toFloat(), it.value)) }
            channel.editable(vm.frame)?.let { (a, b, c) ->
                val (first, second) = axes.handles(a, b, c)
                listOf(a to first, b to second).forEach { (key, tip) ->
                    drawLine(Color.Yellow, axes.at(key.frame.toFloat(), key.value), tip, 2f)
                    drawCircle(Color.Yellow, 9f, tip)
                }
            }
            val x = axes.at(vm.frame.toFloat(), low).x
            drawLine(Color.Red, Offset(x, 0f), Offset(x, size.height), 2f)
        }
    }
}
