package com.kira.animation

import kotlinx.serialization.Serializable

@Serializable enum class Property(val default: Float) { X(0f), Y(0f), ROTATION(0f), SCALE(1f) }

/** How a key blends toward the next one. */
@Serializable enum class Interpolation {
    LINEAR, EASE, HOLD, BEZIER;

    fun apply(t: Float): Float = when (this) {
        LINEAR -> t
        EASE, BEZIER -> cubicBezier(t, 0.42f, 0f, 0.58f, 1f)
        HOLD -> 0f
    }
}

/** CSS-style easing. x(s) is monotonic for x1, x2 in 0..1, so bisection is safe. */
fun cubicBezier(t: Float, x1: Float, y1: Float, x2: Float, y2: Float): Float {
    if (t <= 0f) return 0f
    if (t >= 1f) return 1f
    fun point(s: Float, a: Float, b: Float): Float {
        val u = 1f - s
        return 3f * u * u * s * a + 3f * u * s * s * b + s * s * s
    }
    var lo = 0f
    var hi = 1f
    repeat(24) {
        val mid = (lo + hi) / 2f
        if (point(mid, x1, x2) < t) lo = mid else hi = mid
    }
    return point((lo + hi) / 2f, y1, y2)
}

/** Bezier easing control points: x in 0..1, y may overshoot. */
@Serializable data class Curve(val x1: Float = 0.42f, val y1: Float = 0f, val x2: Float = 0.58f, val y2: Float = 1f)

@Serializable data class Keyframe(
    val frame: Int, val value: Float,
    val interpolation: Interpolation = Interpolation.LINEAR, val curve: Curve = Curve(),
) {
    fun ease(t: Float) =
        if (interpolation == Interpolation.BEZIER) cubicBezier(t, curve.x1, curve.y1, curve.x2, curve.y2)
        else interpolation.apply(t)

    /** Handles shown in the graph; null when the segment holds. */
    fun shape(): Curve? = when (interpolation) {
        Interpolation.LINEAR -> Curve(1 / 3f, 1 / 3f, 2 / 3f, 2 / 3f)
        Interpolation.EASE -> Curve()
        Interpolation.BEZIER -> curve
        Interpolation.HOLD -> null
    }
}

/** Immutable; keys stay sorted, one per frame. */
@Serializable data class Channel(val keys: List<Keyframe> = emptyList()) {
    init { require(keys.zipWithNext().all { (a, b) -> a.frame < b.frame }) { "Keys out of order" } }

    operator fun get(frame: Int) = keys.find { it.frame == frame }
    fun set(key: Keyframe) = Channel((keys.filter { it.frame != key.frame } + key).sortedBy { it.frame })
    fun remove(frame: Int) = Channel(keys.filter { it.frame != frame })
    fun segment(frame: Int) = keys.zipWithNext().firstOrNull { (a, b) -> frame >= a.frame && frame < b.frame }
        ?: keys.zipWithNext().lastOrNull()?.takeIf { frame == it.second.frame }
    fun freeFrame(from: Int, to: Int) = if (to != from && get(to) != null) from else to

    fun valueAt(frame: Int, default: Float): Float {
        if (keys.isEmpty()) return default
        val found = keys.binarySearchBy(frame) { it.frame }
        if (found >= 0) return keys[found].value
        val next = -found - 1
        if (next == 0) return keys.first().value
        if (next == keys.size) return keys.last().value
        val a = keys[next - 1]
        val b = keys[next]
        val t = (frame - a.frame).toFloat() / (b.frame - a.frame)
        return a.value + (b.value - a.value) * a.ease(t)
    }
}

data class Transform(val x: Float, val y: Float, val rotation: Float, val scale: Float)

@Serializable data class Track(val channels: Map<Property, Channel> = emptyMap()) {
    val keyedFrames: Set<Int> get() = channels.values.flatMap { c -> c.keys.map { it.frame } }.toSet()

    fun value(property: Property, frame: Int): Float =
        channels[property]?.valueAt(frame, property.default) ?: property.default

    fun evaluate(frame: Int) = Transform(
        value(Property.X, frame), value(Property.Y, frame),
        value(Property.ROTATION, frame), value(Property.SCALE, frame),
    )

    fun setKey(property: Property, frame: Int, value: Float): Track {
        require(frame >= 0 && value.isFinite()) { "Invalid keyframe" }
        val channel = channels[property] ?: Channel()
        val key = channel[frame]?.copy(value = value) ?: Keyframe(frame, value)
        return Track(channels + (property to channel.set(key)))
    }

    fun moveKey(property: Property, from: Int, to: Int, value: Float): Track {
        val channel = channels[property] ?: return this
        val key = channel[from] ?: return this
        return Track(channels + (property to channel.remove(from).set(key.copy(frame = to, value = value))))
    }

    fun setCurve(property: Property, frame: Int, curve: Curve): Track {
        val channel = channels[property] ?: return this
        val key = channel[frame] ?: return this
        return Track(channels + (property to channel.set(key.copy(interpolation = Interpolation.BEZIER, curve = curve))))
    }

    fun keyAll(frame: Int) = Property.entries.fold(this) { t, p -> t.setKey(p, frame, t.value(p, frame)) }
    fun removeKeys(frame: Int) = Track(channels.mapValues { it.value.remove(frame) })
    fun moveKeys(from: Int, to: Int): Track {
        val keys = copyKeys(from)
        return if (keys.isEmpty() || from == to) this else removeKeys(from).pasteKeys(keys, to)
    }

    fun copyKeys(frame: Int): Map<Property, Keyframe> =
        channels.mapNotNull { (p, c) -> c[frame]?.let { p to it } }.toMap()

    fun pasteKeys(keys: Map<Property, Keyframe>, frame: Int) = Track(
        channels + keys.mapValues { (p, k) -> (channels[p] ?: Channel()).set(k.copy(frame = frame)) }
    )

    fun cycleEasing(frame: Int) = Track(channels.mapValues { (_, c) ->
        val key = c[frame] ?: return@mapValues c
        val next = Interpolation.entries[(key.interpolation.ordinal + 1) % Interpolation.entries.size]
        c.set(key.copy(interpolation = next))
    })
}

/** Frame shown [elapsedNanos] after playback began at [start], looping over [length]. */
fun playbackFrame(start: Int, elapsedNanos: Long, fps: Int, length: Int): Int =
    ((start + elapsedNanos * fps / 1_000_000_000L) % length).toInt()
