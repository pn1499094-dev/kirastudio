package com.kira.motion

import android.app.Application
import androidx.compose.runtime.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import android.net.Uri
import androidx.compose.ui.geometry.Offset
import kotlin.math.roundToInt
import androidx.compose.ui.unit.IntSize
import com.kira.animation.*
import java.io.File
import kotlin.math.hypot
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class Tool { MOVE, BRUSH, LINE, RECT, ELLIPSE, POLYGON, PEN, SELECT, ERASER, FILL }

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class EditorViewModel(app: Application) : AndroidViewModel(app) {
    val length = 120
    private val file = File(app.filesDir, "autosave.json")
    private val io = Dispatchers.IO.limitedParallelism(1)
    private var history by mutableStateOf(History(Project()))
    private var ready = false
    private var editing = false
    var zoom by mutableFloatStateOf(1f)
    var pan by mutableStateOf(Offset.Zero)
    var onion by mutableStateOf(false)
    var graph by mutableStateOf(false)
    var graphProperty by mutableStateOf(Property.X)
    var sides by mutableFloatStateOf(5f)
    var timelineZoom by mutableFloatStateOf(1f)
    private var penAt: Pair<Int, Int>? = null
    private var grab: Pick? = null
    private var last = Point(0f, 0f)

    var frame by mutableIntStateOf(0)
    var playing by mutableStateOf(false)
    var selected by mutableIntStateOf(0)
    var tool by mutableStateOf(Tool.BRUSH)
    var color by mutableStateOf(Color(0xFF2B2140))
    var fillColor by mutableStateOf<Color?>(null)
    var editFill by mutableStateOf(false)
    var grid by mutableStateOf(true)
    var lightPaper by mutableStateOf(true)
    var studio by mutableStateOf(true)
    var panel by mutableIntStateOf(0)
    var tab by mutableIntStateOf(1)
    private var target: Uri? = null
    var viewSize by mutableStateOf(IntSize.Zero)
    private var pickedAt by mutableStateOf<Pair<Int, Int>?>(null)
    var brush by mutableFloatStateOf(6f)
    var opacity by mutableFloatStateOf(1f)
    var draft by mutableStateOf<Shape?>(null)
        private set
    var error by mutableStateOf<String?>(null)
        private set
    private var clipboard by mutableStateOf<Map<Property, Keyframe>>(emptyMap())

    val project get() = history.present
    val layers get() = project.layers
    val fps get() = project.fps
    val track get() = layers[selected.coerceIn(layers.indices)].track
    val canUndo get() = history.past.isNotEmpty()
    val canRedo get() = history.future.isNotEmpty()
    val canPaste get() = clipboard.isNotEmpty()
    private val ink get() = color.copy(alpha = opacity).toArgb()

    init {
        viewModelScope.launch {
            val saved = withContext(io) {
                if (!file.exists()) null
                else runCatching { decodeProject(file.readText()) }.onFailure {
                    file.renameTo(File(file.path + ".bad"))
                    error = "Autosave was unreadable; kept as autosave.json.bad"
                }.getOrNull()
            }
            if (saved != null) history = History(saved)
            ready = true
        }
    }

    private fun save() {
        val snapshot = project
        viewModelScope.launch(io) {
            runCatching {
                val temp = File(file.path + ".tmp")
                temp.writeText(snapshot.encode())
                check(temp.renameTo(file)) { "rename failed" }
            }.onFailure { error = "Autosave failed: ${it.message}" }
        }
    }

    // All changes in one gesture become one undo step.
    private fun edit(change: (Project) -> Project) {
        if (!ready) return
        playing = false
        val next = change(project)
        if (next == project) return
        history = if (editing) history.amend(next) else history.push(next)
        editing = true
    }
    fun end() { if (editing) { editing = false; save() } }
    private fun once(change: (Project) -> Project) { end(); edit(change); end() }

    private fun Project.onLayer(change: (Layer) -> Layer) =
        copy(layers = layers.mapIndexed { i, l -> if (i == selected && !l.locked) change(l) else l })
    private fun Project.onTrack(change: (Track) -> Track) = onLayer { it.copy(track = change(it.track)) }

    fun undo() { end(); history = history.undo(); clamp(); save() }
    fun redo() { end(); history = history.redo(); clamp(); save() }
    private fun clamp() { playing = false; selected = selected.coerceAtMost(layers.lastIndex); pickedAt = null }

    fun seek(to: Int) { playing = false; frame = to.coerceIn(0, length - 1) }
    fun cycleFps() = once { it.copy(fps = when (it.fps) { 12 -> 24; 24 -> 30; 30 -> 60; else -> 12 }) }
    fun set(property: Property, value: Float) = edit { p -> p.onTrack { it.setKey(property, frame, value) } }
    fun addKey() = once { p -> p.onTrack { it.keyAll(frame) } }
    fun deleteKey() = once { p -> p.onTrack { it.removeKeys(frame) } }
    fun copy() { clipboard = track.copyKeys(frame) }
    fun paste() = once { p -> p.onTrack { it.pasteKeys(clipboard, frame) } }
    fun cycleEasing() = once { p -> p.onTrack { it.cycleEasing(frame) } }
    fun addLayer() { once { it.copy(layers = it.layers + Layer()) }; selected = layers.lastIndex }
    fun deleteLayer() {
        once { p -> if (p.layers.size == 1 || p.layers[selected].locked) p else p.copy(layers = p.layers.filterIndexed { i, _ -> i != selected }) }
        clamp()
    }
    fun newProject() { once { Project() }; clamp(); frame = 0; target = null }

    fun press(at: Point) {
        if (!ready || !layers[selected].visible || layers[selected].locked) return
        playing = false
        val t = track.evaluate(frame)
        val p = t.toLocal(at)
        val scale = t.scale.coerceAtLeast(0.001f)
        val width = brush / scale
        val reach = 16f / (zoom * scale)
        last = p
        grab = null
        if (tool != Tool.PEN) penAt = null
        draft = when (tool) {
            Tool.BRUSH -> Shape(Kind.BRUSH, listOf(p), ink, width)
            Tool.LINE, Tool.RECT, Tool.ELLIPSE, Tool.POLYGON ->
                Shape(Kind.valueOf(tool.name), listOf(p, p), ink, width, sides = sides.roundToInt(),
                    fill = if (tool == Tool.LINE) null else fillColor?.copy(alpha = opacity)?.toArgb())
            else -> null
        }
        when (tool) {
            Tool.ERASER -> erase(p)
            Tool.FILL -> fill(p)
            Tool.SELECT -> {
                grab = pick(layers[selected].shapes, p, reach)
                pickedAt = grab?.let { selected to it.shape }
            }
            Tool.PEN -> anchor(p, width, reach)
            else -> Unit
        }
    }

    private fun Project.onShape(index: Int, change: (Shape) -> Shape) =
        onLayer { l -> l.copy(shapes = l.shapes.mapIndexed { i, s -> if (i == index) change(s) else s }) }

    private fun anchor(p: Point, width: Float, reach: Float) {
        val shapes = layers[selected].shapes
        val open = shapes.lastOrNull()?.takeIf { penAt == selected to shapes.lastIndex && it.kind == Kind.PEN && !it.closed }
        if (open == null) {
            penAt = selected to shapes.size
            val path = Shape(Kind.PEN, listOf(p), ink, width, handles = listOf(Point(0f, 0f)))
            edit { project -> project.onLayer { it.copy(shapes = it.shapes + path) } }
        } else {
            val close = open.points.size > 2 && distance(p, open.points[0], open.points[0]) <= reach
            edit { it.onShape(shapes.lastIndex) { s -> if (close) s.copy(closed = true) else s.addAnchor(p) } }
            if (close) penAt = null
        }
    }

    fun drag(at: Point, dx: Float, dy: Float) {
        if (tool == Tool.MOVE) {
            edit { p -> p.onTrack {
                it.setKey(Property.X, frame, it.value(Property.X, frame) + dx)
                    .setKey(Property.Y, frame, it.value(Property.Y, frame) + dy)
            } }
            return
        }
        val p = track.evaluate(frame).toLocal(at)
        val from = last
        last = p
        when (tool) {
            Tool.ERASER -> erase(p)
            Tool.PEN -> {
                val i = layers[selected].shapes.lastIndex
                val slop = 8f / (zoom * track.evaluate(frame).scale.coerceAtLeast(0.001f))
                if (penAt == selected to i) edit { it.onShape(i) { s ->
                    val anchor = s.points.last()
                    s.setHandle(s.points.lastIndex, if (hypot(p.x - anchor.x, p.y - anchor.y) < slop) anchor else p)
                } }
            }
            Tool.SELECT -> {
                val g = grab ?: return
                edit { it.onShape(g.shape) { s ->
                    val by = p - from
                    when {
                        g.handle -> s.setHandle(g.node, s.points[g.node] + s.handles[g.node] + by)
                        g.node >= 0 -> s.moveNode(g.node, s.points[g.node] + by)
                        else -> s.move(by)
                    }
                } }
            }
            else -> {
                val d = draft ?: return
                if (d.kind != Kind.BRUSH) draft = d.copy(points = listOf(d.points[0], p))
                else if (hypot(p.x - d.points.last().x, p.y - d.points.last().y) > 1.5f) draft = d.copy(points = d.points + p)
            }
        }
    }

    fun release() {
        draft?.takeIf { it.kind == Kind.BRUSH || it.points[0] != it.points[1] }
            ?.let { shape -> edit { p -> p.onLayer { it.copy(shapes = it.shapes + shape) } } }
        draft = null
        end()
    }

    // A second finger arrived: roll back what the first one did.
    fun cancel() {
        if (editing) history = history.undo().copy(future = emptyList())
        editing = false
        draft = null
        grab = null
    }

    fun navigate(centroid: Offset, panBy: Offset, zoomBy: Float) {
        val next = (zoom * zoomBy).coerceIn(0.25f, 8f)
        pan = centroid - (centroid - pan) * (next / zoom) + panBy
        zoom = next
    }
    fun resetView() { zoom = 1f; pan = Offset.Zero }
    fun finishPath() { penAt = null }

    // The shape last touched with Select; style changes apply to it.
    val pickedShape: Shape?
        get() = pickedAt?.takeIf { tool == Tool.SELECT && it.first == selected }
            ?.let { layers[selected].shapes.getOrNull(it.second) }
    private fun restyle(change: (Shape) -> Shape) {
        val at = pickedAt ?: return
        if (pickedShape != null) edit { it.onShape(at.second, change) }
    }
    fun setStroke(c: Color) { color = c; restyle { it.copy(color = ink) } }
    fun setFill(c: Color?) { fillColor = c; restyle { it.copy(fill = c?.copy(alpha = opacity)?.toArgb()) } }
    fun setWidth(w: Float) { brush = w; restyle { it.copy(width = w) } }
    fun setAlpha(a: Float) {
        opacity = a
        restyle { s -> s.copy(color = Color(s.color).copy(alpha = a).toArgb(), fill = s.fill?.let { Color(it).copy(alpha = a).toArgb() }) }
    }

    fun fit(density: Float) {
        val (min, max) = project.bounds(frame) ?: return resetView()
        val width = maxOf(max.x - min.x, 1f) * density
        val height = maxOf(max.y - min.y, 1f) * density
        zoom = (minOf(viewSize.width / width, viewSize.height / height) * 0.75f).coerceIn(0.25f, 8f)
        pan = Offset(-(min.x + max.x) / 2, -(min.y + max.y) / 2) * (density * zoom)
    }
    fun moveKey(from: Int, to: Int, value: Float) = edit { p -> p.onTrack { it.moveKey(graphProperty, from, to, value) } }
    fun setCurve(frame: Int, curve: Curve) = edit { p -> p.onTrack { it.setCurve(graphProperty, frame, curve) } }
    fun moveKeys(layer: Int, from: Int, to: Int) { selected = layer; once { p -> p.onTrack { it.moveKeys(from, to) } } }

    private val resolver get() = getApplication<Application>().contentResolver

    fun renameProject(name: String) = once { it.copy(name = name) }
    fun renameLayer(i: Int, name: String) = once { p -> p.editLayer(i) { it.copy(name = name) } }
    fun toggleVisible(i: Int) = once { p -> p.editLayer(i) { it.copy(visible = !it.visible) } }
    fun toggleLock(i: Int) = once { p -> p.editLayer(i) { it.copy(locked = !it.locked) } }
    fun duplicateLayer(i: Int) { pickedAt = null; once { it.duplicateLayer(i) }; selected = (i + 1).coerceAtMost(layers.lastIndex) }
    fun moveLayer(i: Int, by: Int) { pickedAt = null; once { it.moveLayer(i, by) }; selected = (i + by).coerceIn(layers.indices) }
    fun saveAgain(): Boolean { saveAs(target ?: return false); return true }

    fun saveAs(uri: Uri) {
        target = uri
        val snapshot = project
        viewModelScope.launch(io) {
            runCatching { resolver.openOutputStream(uri, "wt")!!.use { it.write(snapshot.encode().toByteArray()) } }
                .onFailure { error = "Save failed: ${it.message}" }
        }
    }

    fun open(uri: Uri) {
        viewModelScope.launch {
            runCatching { withContext(io) { resolver.openInputStream(uri)!!.use { decodeProject(it.readBytes().decodeToString()) } } }
                .onSuccess { loaded -> error = null; target = null; once { loaded }; clamp(); frame = 0 }
                .onFailure { error = "Could not open: ${it.message}" }
        }
    }

    private fun erase(at: Point) = edit { p -> p.onLayer { l -> l.copy(shapes = l.shapes.filterNot { it.hit(at, 10f) }) } }

    private fun fill(at: Point) = edit { p -> p.onLayer { l ->
        val top = l.shapes.indexOfLast { it.contains(at) }
        l.copy(shapes = l.shapes.mapIndexed { i, s -> if (i == top) s.copy(fill = fillColor?.copy(alpha = opacity)?.toArgb() ?: ink) else s })
    } }
}
