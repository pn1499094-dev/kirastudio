package com.kira.motion

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.*
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kira.animation.*
import kotlin.math.roundToInt

object Ui {
    val bg = Color(0xFF1E1B26)
    val panel = Color(0xFF2A2635)
    val raised = Color(0xFF3A3449)
    val accent = Color(0xFF7C4DDB)
    val pink = Color(0xFFF9A8D4)
    val playhead = Color(0xFFFBBF24)
}

private val pastel = listOf(
    0xFF2B2140, 0xFFFFFFFF, 0xFFF9A8D4, 0xFFF472B6, 0xFFEF4444, 0xFFFDBA74,
    0xFFFDE68A, 0xFFBBF7D0, 0xFF5EEAD4, 0xFF93C5FD, 0xFFA78BFA, 0xFF7C3AED,
).map { Color(it) }

@Composable
fun Editor(vm: EditorViewModel) {
    LaunchedEffect(vm.playing, vm.fps) {
        if (!vm.playing) return@LaunchedEffect
        val start = vm.frame
        val origin = withFrameNanos { it }
        while (true) withFrameNanos { vm.frame = playbackFrame(start, it - origin, vm.fps, vm.length) }
    }
    val saveAs = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { it?.let(vm::saveAs) }
    val open = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { it?.let(vm::open) }
    var renaming by remember { mutableStateOf<Int?>(null) } // -1 is the project
    Column(Modifier.fillMaxSize().safeDrawingPadding()) {
        TopBar(vm, { saveAs.launch("${vm.project.name}.kira.json") }, { open.launch(arrayOf("*/*")) }, { renaming = -1 })
        if (vm.studio) ToolOptions(vm)
        vm.error?.let { Text(it, color = MaterialTheme.colorScheme.error, fontSize = 12.sp) }
        Box(Modifier.weight(1f).fillMaxWidth()) {
            EditorCanvas(vm, Modifier.fillMaxSize())
            ToolRail(vm, Modifier.align(Alignment.CenterStart))
            SidePanel(vm, Modifier.align(Alignment.TopEnd)) { renaming = it }
        }
        Timeline(vm)
    }
    renaming?.let { target ->
        val old = if (target < 0) vm.project.name else vm.layers[target].label(target)
        RenameDialog(old, { name ->
            if (target < 0) vm.renameProject(name.ifBlank { old }) else vm.renameLayer(target, name)
            renaming = null
        }, { renaming = null })
    }
}

@Composable
private fun TopBar(vm: EditorViewModel, saveAs: () -> Unit, open: () -> Unit, rename: () -> Unit) {
    var menu by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().background(Ui.panel).padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(28.dp).background(Ui.pink, RoundedCornerShape(8.dp)), contentAlignment = Alignment.Center) {
            Text("K", color = Ui.bg, fontWeight = FontWeight.Bold)
        }
        Text(
            "${vm.project.name} ▾", Modifier.weight(1f).clickable(onClick = rename).padding(8.dp),
            maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
        Glyph("↶", vm.canUndo) { vm.undo() }
        Glyph("↷", vm.canRedo) { vm.redo() }
        Glyph("⤓") { if (!vm.saveAgain()) saveAs() }
        Glyph(if (vm.playing) "❚❚" else "►") { vm.playing = !vm.playing }
        Box {
            Glyph("⋮") { menu = true }
            DropdownMenu(menu, { menu = false }) {
                listOf<Pair<String, () -> Unit>>(
                    "New project" to { vm.newProject() },
                    "Open…" to open,
                    "Save as…" to saveAs,
                    (if (vm.grid) "Hide grid" else "Show grid") to { vm.grid = !vm.grid },
                    (if (vm.onion) "Onion skin off" else "Onion skin on") to { vm.onion = !vm.onion },
                    (if (vm.lightPaper) "Dark canvas" else "Light canvas") to { vm.lightPaper = !vm.lightPaper },
                    (if (vm.studio) "Compact mode" else "Studio mode") to { vm.studio = !vm.studio },
                ).forEach { (label, action) ->
                    DropdownMenuItem(text = { Text(label) }, onClick = { menu = false; action() })
                }
            }
        }
    }
}

@Composable
private fun ToolOptions(vm: EditorViewModel) {
    val density = LocalDensity.current.density
    Row(
        Modifier.fillMaxWidth().background(Ui.panel).horizontalScroll(rememberScrollState()).padding(horizontal = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        when (vm.tool) {
            Tool.BRUSH, Tool.PEN -> {
                Chip("Brush", vm.tool == Tool.BRUSH) { vm.tool = Tool.BRUSH }
                Chip("Bézier pen", vm.tool == Tool.PEN) { vm.tool = Tool.PEN }
                if (vm.tool == Tool.PEN) Chip("Finish path") { vm.finishPath() }
            }
            Tool.LINE, Tool.RECT, Tool.ELLIPSE, Tool.POLYGON ->
                listOf(Tool.LINE, Tool.RECT, Tool.ELLIPSE, Tool.POLYGON).forEach { t ->
                    Chip(t.name.lowercase(), vm.tool == t) { vm.tool = t }
                }
            Tool.SELECT -> Text("Kéo điểm neo, tay cầm hoặc hình", fontSize = 12.sp)
            Tool.MOVE -> Text("Kéo để di chuyển layer", fontSize = 12.sp)
            Tool.ERASER -> Text("Chạm hình để xóa", fontSize = 12.sp)
            else -> Text("Chạm hình kín để tô", fontSize = 12.sp)
        }
        Chip("⛶ Fit") { vm.fit(density) }
    }
    if (vm.tool == Tool.MOVE) {
        Knob("Rotation", vm.track.value(Property.ROTATION, vm.frame), -360f..360f, vm::end) { vm.set(Property.ROTATION, it) }
        Knob("Scale", vm.track.value(Property.SCALE, vm.frame), 0.1f..4f, vm::end) { vm.set(Property.SCALE, it) }
    }
    if (vm.tool == Tool.POLYGON) Knob("Sides", vm.sides, 3f..12f) { vm.sides = it }
}

@Composable
private fun ToolRail(vm: EditorViewModel, modifier: Modifier) {
    val current = when (vm.tool) {
        Tool.PEN -> Tool.BRUSH
        Tool.LINE, Tool.ELLIPSE, Tool.POLYGON -> Tool.RECT
        else -> vm.tool
    }
    Column(modifier.padding(4.dp).background(Ui.panel, RoundedCornerShape(14.dp)).verticalScroll(rememberScrollState()).padding(3.dp)) {
        listOf(
            Triple("↖", "Select", Tool.SELECT), Triple("✥", "Transform", Tool.MOVE), Triple("✎", "Draw", Tool.BRUSH),
            Triple("▢", "Shape", Tool.RECT), Triple("⌫", "Eraser", Tool.ERASER), Triple("◉", "Fill", Tool.FILL),
        ).forEach { (icon, label, tool) ->
            Column(
                Modifier.size(48.dp).background(if (current == tool) Ui.accent else Color.Transparent, RoundedCornerShape(10.dp))
                    .clickable { vm.tool = tool },
                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center,
            ) {
                Text(icon, fontSize = 18.sp)
                Text(label, fontSize = 9.sp)
            }
        }
    }
}

@Composable
private fun SidePanel(vm: EditorViewModel, modifier: Modifier, rename: (Int) -> Unit) {
    Column(modifier.padding(4.dp), horizontalAlignment = Alignment.End) {
        Row {
            Chip("Style", vm.panel == 1) { vm.panel = if (vm.panel == 1) 0 else 1 }
            Chip("Layers", vm.panel == 2) { vm.panel = if (vm.panel == 2) 0 else 2 }
        }
        if (vm.panel != 0) Column(
            Modifier.width(200.dp).background(Ui.panel, RoundedCornerShape(12.dp)).verticalScroll(rememberScrollState()).padding(8.dp),
        ) {
            if (vm.panel == 1) StylePanel(vm) else LayersPanel(vm, rename)
        }
    }
}

@Composable
private fun StylePanel(vm: EditorViewModel) {
    val shape = vm.pickedShape
    val color: Color? = when {
        shape == null -> if (vm.editFill) vm.fillColor else vm.color
        vm.editFill -> shape.fill?.let { Color(it) }
        else -> Color(shape.color)
    }
    val hsv = FloatArray(3).also { android.graphics.Color.colorToHSV((color ?: Color.White).toArgb(), it) }
    fun choose(c: Color) { if (vm.editFill) vm.setFill(c) else vm.setStroke(c) }
    if (shape != null) Text("Đang sửa hình đã chọn", color = Ui.pink, fontSize = 11.sp)
    Row {
        Chip("Stroke", !vm.editFill) { vm.editFill = false }
        Chip("Fill", vm.editFill) { vm.editFill = true }
    }
    if (vm.editFill) Chip("No fill", color == null) { vm.setFill(null); vm.end() }
    pastel.chunked(6).forEach { row ->
        Row {
            row.forEach { c ->
                Box(Modifier.padding(1.dp).size(28.dp).background(if (c == color) Ui.accent else Ui.raised).padding(3.dp).background(c).clickable { choose(c); vm.end() })
            }
        }
    }
    Small("Hue", hsv[0], 0f..360f, vm::end) { choose(Color.hsv(it.coerceIn(0f, 360f), hsv[1], hsv[2])) }
    Small("Saturation %", hsv[1] * 100, 0f..100f, vm::end) { choose(Color.hsv(hsv[0], (it / 100).coerceIn(0f, 1f), hsv[2])) }
    Small("Brightness %", hsv[2] * 100, 0f..100f, vm::end) { choose(Color.hsv(hsv[0], hsv[1], (it / 100).coerceIn(0f, 1f))) }
    Small("Width", shape?.width ?: vm.brush, 1f..40f, vm::end) { vm.setWidth(it) }
    Small("Opacity %", (shape?.let { Color(it.color).alpha } ?: vm.opacity) * 100, 10f..100f, vm::end) { vm.setAlpha(it / 100) }
}

@Composable
private fun LayersPanel(vm: EditorViewModel, rename: (Int) -> Unit) {
    vm.layers.indices.reversed().forEach { i ->
        val layer = vm.layers[i]
        Row(
            Modifier.fillMaxWidth().padding(vertical = 2.dp)
                .background(if (i == vm.selected) Ui.accent else Ui.raised, RoundedCornerShape(6.dp))
                .clickable { vm.selected = i },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Glyph(if (layer.visible) "◉" else "○") { vm.toggleVisible(i) }
            Glyph(if (layer.locked) "🔒" else "🔓") { vm.toggleLock(i) }
            Text(layer.label(i), Modifier.weight(1f), fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Glyph("✎") { rename(i) }
        }
    }
    Row(Modifier.horizontalScroll(rememberScrollState())) {
        Chip("+ New") { vm.addLayer() }
        Chip("Duplicate") { vm.duplicateLayer(vm.selected) }
        Chip("▲") { vm.moveLayer(vm.selected, 1) }
        Chip("▼") { vm.moveLayer(vm.selected, -1) }
        Chip("Delete") { vm.deleteLayer() }
    }
}

@Composable
private fun Timeline(vm: EditorViewModel) {
    var height by remember { mutableStateOf(150.dp) }
    Column(Modifier.fillMaxWidth().background(Ui.panel)) {
        if (vm.studio) Box(
            Modifier.fillMaxWidth().height(16.dp).pointerInput(Unit) {
                detectVerticalDragGestures { _, dy -> height = (height - dy.toDp()).coerceIn(80.dp, 320.dp) }
            },
            contentAlignment = Alignment.Center,
        ) { Box(Modifier.size(48.dp, 4.dp).background(Color.Gray, RoundedCornerShape(2.dp))) }
        Row(Modifier.horizontalScroll(rememberScrollState()), verticalAlignment = Alignment.CenterVertically) {
            Glyph("|◄") { vm.seek(0) }
            Glyph("◄") { vm.seek(vm.frame - 1) }
            Glyph(if (vm.playing) "❚❚" else "►") { vm.playing = !vm.playing }
            Glyph("►|") { vm.seek(vm.frame + 1) }
            Text("${vm.frame} / ${vm.length - 1}", Modifier.padding(horizontal = 6.dp), color = Ui.playhead)
            Chip("${vm.fps} fps") { vm.cycleFps() }
            Chip("◇ Key") { vm.addKey() }
            Chip("Delete key") { vm.deleteKey() }
            Chip("Copy") { vm.copy() }
            Chip("Paste") { vm.paste() }
            Chip("Easing") { vm.cycleEasing() }
            Chip("Zoom −") { vm.timelineZoom = (vm.timelineZoom / 2).coerceAtLeast(1f) }
            Chip("Zoom +") { vm.timelineZoom = (vm.timelineZoom * 2).coerceAtMost(8f) }
        }
        if (vm.studio) {
            Row {
                listOf("CHANNELS", "SEQUENCER", "MOTION GRAPH").forEachIndexed { i, name ->
                    Chip(name, vm.tab == i) { vm.tab = i }
                }
            }
            Box(Modifier.height(if (vm.tab == 2) maxOf(height, 236.dp) else height)) {
                when (vm.tab) {
                    0 -> Channels(vm)
                    1 -> Sequencer(vm)
                    else -> GraphEditor(vm)
                }
            }
        }
    }
}

@Composable
fun Ruler(vm: EditorViewModel, width: Dp) {
    Canvas(
        Modifier.width(width).padding(horizontal = 12.dp).height(22.dp).pointerInput(Unit) {
            awaitEachGesture {
                val down = awaitFirstDown()
                vm.seek(frameAt(down.position.x, size.width.toFloat(), vm.length))
                drag(down.id) {
                    it.consume()
                    vm.seek(frameAt(it.position.x, size.width.toFloat(), vm.length))
                }
            }
        },
    ) {
        val step = size.width / (vm.length - 1)
        val paint = android.graphics.Paint()
        paint.color = android.graphics.Color.LTGRAY
        paint.textSize = 10.sp.toPx()
        for (f in 0 until vm.length step 6) drawContext.canvas.nativeCanvas.drawText("$f", f * step, size.height - 4f, paint)
        drawRect(Ui.playhead, Offset(vm.frame * step - 4f, 0f), Size(8f, size.height))
    }
}

fun DrawScope.diamond(center: Offset, color: Color) {
    val r = 5.dp.toPx()
    rotate(45f, center) { drawRect(color, Offset(center.x - r, center.y - r), Size(2 * r, 2 * r)) }
}

@Composable
private fun Channels(vm: EditorViewModel) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val width = maxWidth * vm.timelineZoom
        Column(Modifier.verticalScroll(rememberScrollState()).horizontalScroll(rememberScrollState())) {
            Ruler(vm, width)
            Property.entries.forEach { property ->
                Text(property.name, Modifier.padding(start = 12.dp), fontSize = 10.sp)
                Canvas(
                    Modifier.width(width).padding(horizontal = 12.dp).height(20.dp).pointerInput(property) {
                        detectTapGestures { vm.seek(frameAt(it.x, size.width.toFloat(), vm.length)) }
                    },
                ) {
                    val step = size.width / (vm.length - 1)
                    drawLine(Ui.raised, Offset(0f, center.y), Offset(size.width, center.y), 2f)
                    vm.track.channels[property]?.keys?.forEach { diamond(Offset(it.frame * step, center.y), Ui.pink) }
                    drawLine(Ui.playhead, Offset(vm.frame * step, 0f), Offset(vm.frame * step, size.height), 3f)
                }
            }
        }
    }
}

@Composable
private fun Glyph(symbol: String, enabled: Boolean = true, onClick: () -> Unit) {
    Text(
        symbol, Modifier.clickable(enabled = enabled, onClick = onClick).padding(horizontal = 9.dp, vertical = 8.dp),
        color = if (enabled) Color.White else Color.Gray, fontSize = 18.sp,
    )
}

@Composable
private fun Chip(label: String, on: Boolean = false, onClick: () -> Unit) {
    Text(
        label,
        Modifier.padding(2.dp).background(if (on) Ui.accent else Ui.raised, RoundedCornerShape(8.dp))
            .clickable(onClick = onClick).padding(horizontal = 9.dp, vertical = 6.dp),
        fontSize = 12.sp, color = Color.White,
    )
}

@Composable
private fun Small(label: String, value: Float, range: ClosedFloatingPointRange<Float>, done: () -> Unit, onChange: (Float) -> Unit) {
    Text("$label ${value.roundToInt()}", fontSize = 11.sp)
    Slider(value, onChange, Modifier.height(32.dp), valueRange = range, onValueChangeFinished = done)
}

@Composable
private fun RenameDialog(initial: String, done: (String) -> Unit, cancel: () -> Unit) {
    var text by remember { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = cancel,
        confirmButton = { TextButton({ done(text.trim()) }) { Text("OK") } },
        dismissButton = { TextButton(cancel) { Text("Hủy") } },
        title = { Text("Đổi tên") },
        text = { TextField(text, { text = it }, singleLine = true) },
    )
}
