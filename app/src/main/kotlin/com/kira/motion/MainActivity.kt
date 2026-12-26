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
import androidx.lifecycle.viewmodel.compose.viewModel
import com.kira.animation.*
import kotlin.math.roundToInt

private val layerColors = listOf(Color(0xFF5B8CFF), Color(0xFFFF8A5B), Color(0xFF4DD6A7), Color(0xFFE56BD6))
private val swatches = listOf(Color.White, Color.Black, Color(0xFFE5484D), Color(0xFFFFB224), Color(0xFF46A758), Color(0xFF3E8BFF), Color(0xFF9D5BD2))

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme(colorScheme = darkColorScheme()) {
                Surface(Modifier.fillMaxSize()) { Editor(viewModel()) }
            }
        }
    }
}

@Composable
fun Editor(vm: EditorViewModel) {
    val saveAs = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { it?.let(vm::saveAs) }
    val open = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { it?.let(vm::open) }
    LaunchedEffect(vm.playing, vm.fps) {
        if (!vm.playing) return@LaunchedEffect
        val start = vm.frame
        val origin = withFrameNanos { it }
        while (true) withFrameNanos { vm.frame = playbackFrame(start, it - origin, vm.fps, vm.length) }
    }
    Column(Modifier.safeDrawingPadding()) {
        Row(Modifier.horizontalScroll(rememberScrollState())) {
            Action("Undo", vm.canUndo) { vm.undo() }
            Action("Redo", vm.canRedo) { vm.redo() }
            Tool.entries.forEach { tool ->
                val label = tool.name.lowercase().replaceFirstChar { it.uppercase() }
                if (vm.tool == tool) Button({ }) { Text(label) } else Action(label) { vm.tool = tool }
            }
        }
        Row(Modifier.horizontalScroll(rememberScrollState())) {
            Action(if (vm.playing) "Pause" else "Play") { vm.playing = !vm.playing }
            Action("Previous") { vm.seek(vm.frame - 1) }
            Action("Next") { vm.seek(vm.frame + 1) }
            Action("Add key") { vm.addKey() }
            Action("Delete key") { vm.deleteKey() }
            Action("Copy") { vm.copy() }
            Action("Paste", vm.canPaste) { vm.paste() }
            Action("Easing") { vm.cycleEasing() }
            Action(if (vm.graph) "Hide graph" else "Graph") { vm.graph = !vm.graph }
            Action("Add layer") { vm.addLayer() }
            Action("Delete layer", vm.layers.size > 1) { vm.deleteLayer() }
            Action("${vm.fps} fps") { vm.cycleFps() }
            Action("New project") { vm.newProject() }
            Action("Open") { open.launch(arrayOf("*/*")) }
            Action("Save as") { saveAs.launch("project.kira.json") }
            Action(if (vm.onion) "Onion off" else "Onion skin") { vm.onion = !vm.onion }
            Action("Reset view") { vm.resetView() }
            Action("Timeline −", vm.timelineZoom > 1f) { vm.timelineZoom /= 2f }
            Action("Timeline +", vm.timelineZoom < 8f) { vm.timelineZoom *= 2f }
            if (vm.tool == Tool.PEN) Action("Finish path") { vm.finishPath() }
        }
        vm.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        Canvas(
            Modifier.weight(1f).fillMaxWidth().clipToBounds().background(Color(0xFF2B2E36))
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
            if (vm.onion && !vm.playing) for (offset in listOf(-2, -1, 1, 2)) {
                val f = vm.frame + offset
                if (f in 0 until vm.length) layersAt(f, if (offset < 0) Color(0x40FF6060) else Color(0x4060FF90))
            }
            layersAt(vm.frame, null)
        }
        if (vm.graph) GraphEditor(vm) else if (vm.tool == Tool.MOVE) {
            Knob("Rotation", vm.track.value(Property.ROTATION, vm.frame), -360f..360f, vm::end) { vm.set(Property.ROTATION, it) }
            Knob("Scale", vm.track.value(Property.SCALE, vm.frame), 0.1f..4f, vm::end) { vm.set(Property.SCALE, it) }
        } else {
            Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp)) {
                swatches.forEach { c ->
                    Box(
                        Modifier.padding(4.dp).size(32.dp).background(c)
                            .border(if (vm.color == c) 3.dp else 1.dp, Color.Gray).clickable { vm.color = c }
                    )
                }
            }
            Knob("Size", vm.brush, 1f..40f) { vm.brush = it }
            if (vm.tool == Tool.POLYGON) Knob("Sides", vm.sides, 3f..12f) { vm.sides = it }
            Knob("Opacity", vm.opacity, 0.1f..1f) { vm.opacity = it }
        }
        Knob("Frame", vm.frame.toFloat(), 0f..(vm.length - 1f)) { vm.seek(it.roundToInt()) }
        if (!vm.graph) BoxWithConstraints(Modifier.fillMaxWidth()) {
            val width = maxWidth * vm.timelineZoom
            Column(Modifier.heightIn(max = 100.dp).verticalScroll(rememberScrollState()).horizontalScroll(rememberScrollState())) {
                vm.layers.forEachIndexed { i, layer ->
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
                        layer.track.keyedFrames.forEach { drawCircle(layerColors[i % layerColors.size], 10f, Offset(it * step, center.y)) }
                        drawLine(Color.Red, Offset(vm.frame * step, 0f), Offset(vm.frame * step, size.height), 3f)
                    }
                }
            }
        }
    }
}

private fun DrawScope.drawNodes(shapes: List<Shape>, radius: Float) = shapes.filter { it.kind != Kind.BRUSH }.forEach { shape ->
    shape.points.forEachIndexed { i, p ->
        val anchor = Offset(p.x, p.y)
        drawCircle(Color.Cyan, radius, anchor)
        val h = shape.handles.getOrNull(i)?.takeIf { it != Point(0f, 0f) } ?: return@forEachIndexed
        val tip = Offset(p.x + h.x, p.y + h.y)
        drawLine(Color.Cyan, anchor, tip, radius / 3)
        drawCircle(Color.White, radius * 0.8f, tip)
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
private fun Knob(label: String, value: Float, range: ClosedFloatingPointRange<Float>, done: () -> Unit = {}, onChange: (Float) -> Unit) {
    Row(Modifier.padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Text("$label %.1f".format(value), Modifier.width(120.dp))
        Slider(value, onChange, valueRange = range, onValueChangeFinished = done)
    }
}
