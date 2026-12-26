package com.kira.animation

import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlin.math.*

@Serializable data class Point(val x: Float, val y: Float) {
    operator fun plus(o: Point) = Point(x + o.x, y + o.y)
    operator fun minus(o: Point) = Point(x - o.x, y - o.y)
}
@Serializable enum class Kind { BRUSH, LINE, RECT, ELLIPSE, POLYGON, PEN }

/** Vector object in layer-local units. PEN: handles[i] is anchor i's outgoing offset, mirrored for incoming. */
@Serializable data class Shape(
    val kind: Kind, val points: List<Point>, val color: Int, val width: Float, val fill: Int? = null,
    val handles: List<Point> = emptyList(), val closed: Boolean = false, val sides: Int = 5,
) {
    init {
        require(points.size >= if (kind == Kind.BRUSH || kind == Kind.PEN) 1 else 2) { "Too few points" }
        require(kind != Kind.PEN || handles.size == points.size) { "Handle mismatch" }
        require(sides >= 3) { "Too few sides" }
    }

    fun move(by: Point) = copy(points = points.map { it + by })
    fun moveNode(i: Int, to: Point) = copy(points = points.mapIndexed { j, p -> if (j == i) to else p })
    fun setHandle(i: Int, tip: Point) = copy(handles = handles.mapIndexed { j, h -> if (j == i) tip - points[i] else h })
    fun addAnchor(p: Point) = copy(points = points + p, handles = handles + Point(0f, 0f))

    fun outline(): List<Point> = when (kind) {
        Kind.BRUSH, Kind.LINE -> points
        Kind.RECT -> {
            val (a, b) = points
            listOf(a, Point(b.x, a.y), b, Point(a.x, b.y), a)
        }
        Kind.ELLIPSE, Kind.POLYGON -> {
            val (a, b) = points
            val n = if (kind == Kind.ELLIPSE) 64 else sides
            (0..n).map {
                val angle = it * 2 * PI.toFloat() / n - PI.toFloat() / 2
                Point((a.x + b.x) / 2 + abs(b.x - a.x) / 2 * cos(angle), (a.y + b.y) / 2 + abs(b.y - a.y) / 2 * sin(angle))
            }
        }
        Kind.PEN -> {
            val segments = if (closed) points.size else points.size - 1
            listOf(points[0]) + (0 until segments).flatMap { i ->
                val j = (i + 1) % points.size
                (1..24).map { cubic(points[i], points[i] + handles[i], points[j] - handles[j], points[j], it / 24f) }
            }
        }
    }

    /** Even-odd test with the outline treated as closed. */
    fun contains(p: Point): Boolean {
        val o = outline()
        var inside = false
        (o + o.first()).zipWithNext().forEach { (a, b) ->
            if ((a.y > p.y) != (b.y > p.y) && p.x < (b.x - a.x) * (p.y - a.y) / (b.y - a.y) + a.x) inside = !inside
        }
        return inside
    }

    fun hit(p: Point, radius: Float): Boolean {
        val o = outline()
        val segments = if (o.size == 1) listOf(o[0] to o[0]) else o.zipWithNext()
        return segments.any { (a, b) -> distance(p, a, b) <= radius + width / 2 } || (fill != null && contains(p))
    }
}

fun distance(p: Point, a: Point, b: Point): Float {
    val dx = b.x - a.x
    val dy = b.y - a.y
    val length = dx * dx + dy * dy
    val t = if (length == 0f) 0f else (((p.x - a.x) * dx + (p.y - a.y) * dy) / length).coerceIn(0f, 1f)
    return hypot(p.x - a.x - t * dx, p.y - a.y - t * dy)
}

/** Inverse of the layer transform: canvas point to layer-local point. */
fun Transform.toLocal(p: Point): Point {
    val angle = rotation * PI.toFloat() / 180f
    val dx = p.x - x
    val dy = p.y - y
    val k = scale.coerceAtLeast(0.001f)
    return Point((dx * cos(angle) + dy * sin(angle)) / k, (dy * cos(angle) - dx * sin(angle)) / k)
}

/** Immutable undo stack. Snapshots share unchanged objects, so each step is small. */
data class History<T>(val present: T, val past: List<T> = emptyList(), val future: List<T> = emptyList()) {
    fun push(next: T) = History(next, (past + present).takeLast(100))
    fun amend(next: T) = copy(present = next)
    fun undo() = if (past.isEmpty()) this else History(past.last(), past.dropLast(1), listOf(present) + future)
    fun redo() = if (future.isEmpty()) this else History(future.first(), past + present, future.drop(1))
}

@Serializable data class Layer(
    val shapes: List<Shape> = emptyList(), val track: Track = Track().keyAll(0),
    val name: String = "", val visible: Boolean = true, val locked: Boolean = false,
)

@Serializable data class Project(val version: Int = 1, val fps: Int = 24, val layers: List<Layer> = listOf(Layer()), val name: String = "Untitled") {
    init { require(layers.isNotEmpty() && fps > 0) { "Invalid project" } }
}

private val json = Json { encodeDefaults = true; ignoreUnknownKeys = true }
fun Project.encode(): String = json.encodeToString(this)
fun decodeProject(text: String): Project =
    json.decodeFromString<Project>(text).also { require(it.version == 1) { "Unsupported schema ${it.version}" } }

private fun cubic(a: Point, b: Point, c: Point, d: Point, t: Float): Point {
    val u = 1f - t
    fun mix(p: Float, q: Float, r: Float, s: Float) = u * u * u * p + 3 * u * u * t * q + 3 * u * t * t * r + t * t * t * s
    return Point(mix(a.x, b.x, c.x, d.x), mix(a.y, b.y, c.y, d.y))
}

data class Pick(val shape: Int, val node: Int = -1, val handle: Boolean = false)

/** Topmost handle, anchor/corner or shape body under [p]. */
fun pick(shapes: List<Shape>, p: Point, radius: Float): Pick? {
    fun near(q: Point) = hypot(p.x - q.x, p.y - q.y) <= radius
    for (i in shapes.indices.reversed()) {
        val s = shapes[i]
        val handle = s.handles.indices.firstOrNull {
            val tip = s.points[it] + s.handles[it]
            near(tip) && distance(p, tip, tip) < distance(p, s.points[it], s.points[it])
        }
        if (handle != null) return Pick(i, handle, true)
        val node = if (s.kind == Kind.BRUSH) -1 else s.points.indexOfFirst { near(it) }
        if (node >= 0) return Pick(i, node)
        if (s.hit(p, radius)) return Pick(i)
    }
    return null
}

/** Nearest frame for a touch at [x] on a timeline [width] wide. */
fun frameAt(x: Float, width: Float, length: Int) = (x / width * (length - 1)).roundToInt().coerceIn(0, length - 1)

fun Layer.label(index: Int): String = name.ifBlank { "Layer ${index + 1}" }
fun Project.editLayer(i: Int, change: (Layer) -> Layer): Project =
    copy(layers = layers.mapIndexed { j, l -> if (j == i) change(l) else l })
fun Project.duplicateLayer(i: Int): Project =
    copy(layers = layers.toMutableList().also { it.add(i + 1, layers[i].copy(name = layers[i].label(i) + " copy")) })
fun Project.moveLayer(i: Int, by: Int): Project =
    if (i + by !in layers.indices) this else copy(layers = layers.toMutableList().also { it.add(i + by, it.removeAt(i)) })

fun Transform.toCanvas(p: Point): Point {
    val angle = rotation * PI.toFloat() / 180f
    return Point(x + (p.x * cos(angle) - p.y * sin(angle)) * scale, y + (p.x * sin(angle) + p.y * cos(angle)) * scale)
}

/** Min and max corners of everything visible at [frame]; null if nothing is drawn. */
fun Project.bounds(frame: Int): Pair<Point, Point>? {
    val points = layers.filter { it.visible }.flatMap { layer ->
        val transform = layer.track.evaluate(frame)
        layer.shapes.flatMap { shape -> shape.outline().map { transform.toCanvas(it) } }
    }
    if (points.isEmpty()) return null
    return Point(points.minOf { it.x }, points.minOf { it.y }) to Point(points.maxOf { it.x }, points.maxOf { it.y })
}
