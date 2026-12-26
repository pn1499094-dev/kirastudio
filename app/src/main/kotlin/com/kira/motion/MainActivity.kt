package com.kira.motion

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.*
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import kotlin.math.abs
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.layout.onSizeChanged
import androidx.lifecycle.viewmodel.compose.viewModel
import com.kira.animation.*
import kotlin.math.roundToInt

private val layerColors = listOf(Color(0xFF5B8CFF), Color(0xFFFF8A5B), Color(0xFF4DD6A7), Color(0xFFE56BD6))
private val swatches = listOf(Color.White, Color.Black, Color(0xFFE5484D), Color(0xFFFFB224), Color(0xFF46A758), Color(0xFF3E8BFF), Color(0xFF9D5BD2))

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme(colorScheme = darkColorScheme(primary = Ui.accent, background = Ui.bg, surface = Ui.bg)) {
                Surface(Modifier.fillMaxSize()) { Editor(viewModel()) }
            }
        }
    }
}

@Composable
fun EditorCanvas(vm: EditorViewModel, modifier: Modifier) {
        Canvas(
            modifier.onSizeChanged { vm.viewSize = it }.clipToBounds().background(if (vm.lightPaper) Color(0xFFF6F2FA) else Color(0xFF2B2E36))
                .pointerInput(Unit) {
                    fun centered(o: Offset) = o - Offset(size.width / 2f, size.height / 2f)
                    fun at(o: Offset) = ((centered(o) - vm.pan) / (density * vm.zoom)).let { Point(it.x, it.y) }
                    awaitEachGesture {
                        val down = awaitFirstDown()
                        vm.press(at(down.position))
                        var last = down.position
                        var navigating = false
                        while (true) {
                            val event = awaitPointerEvent()
                            val fingers = event.changes.count { it.pressed }
                            if (fingers == 0) break
                            if (fingers > 1 && !navigating) { navigating = true; vm.cancel() }
                            if (navigating) {
                                val c = event.calculateCentroid(useCurrent = false)
                                if (fingers > 1 && c != Offset.Unspecified) vm.navigate(centered(c), event.calculatePan(), event.calculateZoom())
                            } else event.changes.firstOrNull { it.id == down.id }?.let { change ->
                                val delta = (change.position - last) / (density * vm.zoom)
                                last = change.position
                                vm.drag(at(last), delta.x, delta.y)
                            }
                            event.changes.forEach { it.consume() }
                        }
                        if (!navigating) vm.release()
                    }
                }
        ) {
            fun layersAt(frame: Int, tint: Color?) = vm.layers.forEachIndexed { i, layer ->
                if (!layer.visible) return@forEachIndexed
                val t = layer.track.evaluate(frame)
                // DrawTransform cannot see DrawScope.density, so read it here.
                val unit = density * vm.zoom
                withTransform({
                    translate(center.x + vm.pan.x, center.y + vm.pan.y)
                    scale(unit, unit, Offset.Zero)
                    translate(t.x, t.y)
                    rotate(t.rotation, Offset.Zero)
                    scale(t.scale, t.scale, Offset.Zero)
                }) {
                    layer.shapes.forEach { drawShape(it, tint) }
                    if (tint == null && i == vm.selected) {
                        vm.draft?.let { drawShape(it, null) }
                        if (vm.tool == Tool.PEN || vm.tool == Tool.SELECT) drawNodes(layer.shapes, 5f / (vm.zoom * t.scale))
                    }
                }
            }
            if (vm.grid) {
                val step = 32.dp.toPx() * vm.zoom
                val line = Color(0x338B5CF6)
                var x = (center.x + vm.pan.x) % step
                while (x < size.width) { drawLine(line, Offset(x, 0f), Offset(x, size.height)); x += step }
                var y = (center.y + vm.pan.y) % step
                while (y < size.height) { drawLine(line, Offset(0f, y), Offset(size.width, y)); y += step }
            }
            if (vm.onion && !vm.playing) for (offset in listOf(-2, -1, 1, 2)) {
                val f = vm.frame + offset
                if (f in 0 until vm.length) layersAt(f, if (offset < 0) Color(0x40FF6060) else Color(0x4060FF90))
            }
            layersAt(vm.frame, null)
        }
}

@Composable
fun Sequencer(vm: EditorViewModel) {
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val width = maxWidth * vm.timelineZoom
            Column(Modifier.verticalScroll(rememberScrollState()).horizontalScroll(rememberScrollState())) {
                Ruler(vm, width)
                vm.layers.forEachIndexed { i, layer ->
                    Text(layer.label(i), Modifier.padding(start = 12.dp), fontSize = 10.sp)
                    Canvas(
                        Modifier.width(width)
                            .background(if (i == vm.selected) Color(0xFF2A2F3A) else Color.Transparent)
                            .padding(horizontal = 12.dp).height(32.dp)
                            .pointerInput(i) {
                                detectTapGestures { vm.selected = i; vm.seek(frameAt(it.x, size.width.toFloat(), vm.length)) }
                            }
                            .pointerInput(i, layer.track) {
                                awaitEachGesture {
                                    val down = awaitFirstDown()
                                    val step = size.width / (vm.length - 1f)
                                    val from = layer.track.keyedFrames.minByOrNull { abs(it * step - down.position.x) }
                                        ?.takeIf { abs(it * step - down.position.x) < 16.dp.toPx() } ?: return@awaitEachGesture
                                    val start = awaitHorizontalTouchSlopOrCancellation(down.id) { c, _ -> c.consume() }
                                        ?: return@awaitEachGesture
                                    var to = frameAt(start.position.x, size.width.toFloat(), vm.length)
                                    val dropped = horizontalDrag(start.id) { c ->
                                        c.consume()
                                        to = frameAt(c.position.x, size.width.toFloat(), vm.length)
                                        vm.seek(to)
                                    }
                                    if (dropped && to != from) vm.moveKeys(i, from, to)
                                }
                            }
                    ) {
                        val step = size.width / (vm.length - 1)
                        layer.track.keyedFrames.forEach { diamond(Offset(it * step, center.y), layerColors[i % layerColors.size]) }
                        drawLine(Color.Red, Offset(vm.frame * step, 0f), Offset(vm.frame * step, size.height), 3f)
                    }
                }
            }
        }
}

private fun DrawScope.drawNodes(shapes: List<Shape>, radius: Float) = shapes.filter { it.kind != Kind.BRUSH }.forEach { shape ->
    shape.points.forEachIndexed { i, p ->
        val anchor = Offset(p.x, p.y)
        drawCircle(Color(0xFF7C4DDB), radius, anchor)
        val h = shape.handles.getOrNull(i)?.takeIf { it != Point(0f, 0f) } ?: return@forEachIndexed
        val tip = Offset(p.x + h.x, p.y + h.y)
        drawLine(Color(0xFF7C4DDB), anchor, tip, radius / 3)
        drawCircle(Color(0xFFEC4899), radius * 0.8f, tip)
    }
}

private fun DrawScope.drawShape(shape: Shape, tint: Color?) {
    val ink = tint ?: Color(shape.color)
    val points = if (shape.kind == Kind.BRUSH) shape.points else shape.outline()
    if (points.size == 1) {
        drawCircle(ink, shape.width / 2, Offset(points[0].x, points[0].y))
        return
    }
    val path = Path()
    path.moveTo(points[0].x, points[0].y)
    if (shape.kind == Kind.BRUSH) {
        // Smooth freehand input with quadratic curves through segment midpoints.
        points.zipWithNext { a, b -> path.quadraticBezierTo(a.x, a.y, (a.x + b.x) / 2, (a.y + b.y) / 2) }
        path.lineTo(points.last().x, points.last().y)
    } else points.drop(1).forEach { path.lineTo(it.x, it.y) }
    shape.fill?.let { drawPath(path, tint ?: Color(it)) }
    drawPath(path, ink, style = Stroke(shape.width, cap = StrokeCap.Round, join = StrokeJoin.Round))
}

@Composable
private fun Action(label: String, enabled: Boolean = true, onClick: () -> Unit) {
    TextButton(onClick, enabled = enabled) { Text(label) }
}

@Composable
fun Knob(label: String, value: Float, range: ClosedFloatingPointRange<Float>, done: () -> Unit = {}, onChange: (Float) -> Unit) {
    Row(Modifier.padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Text("$label %.1f".format(value), Modifier.width(120.dp))
        Slider(value, onChange, valueRange = range, onValueChangeFinished = done)
    }
}
