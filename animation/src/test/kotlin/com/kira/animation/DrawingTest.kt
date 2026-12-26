package com.kira.animation

import kotlin.test.*

class DrawingTest {
    private val rect = Shape(Kind.RECT, listOf(Point(0f, 0f), Point(10f, 10f)), -1, 2f)

    @Test fun hitAndContains() {
        assertTrue(rect.hit(Point(0f, 5f), 1f))
        assertFalse(rect.hit(Point(5f, 5f), 1f))
        assertTrue(rect.contains(Point(5f, 5f)))
        assertTrue(rect.copy(fill = -1).hit(Point(5f, 5f), 1f))
    }

    @Test fun inverseTransform() {
        val p = Transform(10f, 0f, 90f, 2f).toLocal(Point(10f, 2f))
        assertEquals(1f, p.x, 0.001f)
        assertEquals(0f, p.y, 0.001f)
    }

    @Test fun undoRedo() {
        val h = History(0).push(1).push(2)
        assertEquals(1, h.undo().present)
        assertEquals(2, h.undo().redo().present)
        assertEquals(3, h.undo().push(3).redo().present)
    }

    @Test fun saveAndLoad() {
        val project = Project(fps = 30, layers = listOf(Layer(listOf(rect), Track().keyAll(0))))
        assertEquals(project, decodeProject(project.encode()))
        assertFailsWith<IllegalArgumentException> { decodeProject(project.copy(version = 99).encode()) }
    }

    @Test fun penEditingAndPick() {
        val path = Shape(Kind.PEN, listOf(Point(0f, 0f)), -1, 2f, handles = listOf(Point(0f, 0f)))
            .addAnchor(Point(10f, 0f)).setHandle(1, Point(10f, 5f))
        assertEquals(Point(0f, 5f), path.handles[1])
        assertEquals(10f, path.outline().last().x, 0.001f)
        assertEquals(Pick(0, 1), pick(listOf(path), Point(10f, 0f), 2f))
        assertEquals(Point(11f, 1f), path.move(Point(1f, 1f)).points[1])
    }

    @Test fun moveKeysAndSnap() {
        val track = Track().setKey(Property.X, 0, 1f).setKey(Property.X, 10, 2f)
        assertEquals(setOf(0, 20), track.moveKeys(10, 20).keyedFrames)
        assertEquals(50, frameAt(50.4f, 100f, 101))
        assertEquals(100, frameAt(500f, 100f, 101))
    }

    @Test fun shortHandleDoesNotHideAnchor() {
        val path = Shape(Kind.PEN, listOf(Point(0f, 0f)), -1, 2f, handles = listOf(Point(0.5f, 0f)))
        assertEquals(Pick(0, 0), pick(listOf(path), Point(0f, 0f), 4f))
        assertEquals(Pick(0, 0, true), pick(listOf(path), Point(0.5f, 0f), 4f))
    }

    @Test fun opensFileSavedBy03() {
        val old = """{"version":1,"fps":24,"layers":[{"shapes":[{"kind":"RECT","points":[{"x":0,"y":0},{"x":10,"y":10}],"color":-1,"width":2}],"track":{"channels":{"X":{"keys":[{"frame":0,"value":5}]}}}}]}"""
        val layer = decodeProject(old).layers.single()
        assertEquals(5f, layer.track.value(Property.X, 0), 0.001f)
        assertEquals(5, layer.shapes.single().sides)
    }

    @Test fun historyIsBounded() {
        var history = History(0)
        repeat(150) { history = history.push(it + 1) }
        assertEquals(100, history.past.size)
    }

    @Test fun rejectsUnsortedKeys() {
        assertFailsWith<IllegalArgumentException> { Channel(listOf(Keyframe(5, 0f), Keyframe(1, 0f))) }
    }

    @Test fun graphEditsAndBezierEasing() {
        val track = Track().setKey(Property.X, 0, 0f).setKey(Property.X, 10, 100f)
            .setCurve(Property.X, 0, Curve(0f, 1f, 1f, 1f))
        assertEquals(87.5f, track.value(Property.X, 5), 0.1f)
        assertEquals(Curve(0f, 1f, 1f, 1f), track.setKey(Property.X, 0, 5f).channels.getValue(Property.X)[0]?.curve)
        val moved = track.moveKey(Property.X, 10, 12, 40f)
        assertEquals(40f, moved.value(Property.X, 12), 0.001f)
        assertEquals(0, moved.channels.getValue(Property.X).freeFrame(0, 12))
    }

    @Test fun layerOperations() {
        val project = Project(layers = listOf(Layer(name = "A"), Layer(name = "B")))
        assertEquals(listOf("B", "A"), project.moveLayer(0, 1).layers.map { it.name })
        assertEquals(listOf("A", "A copy", "B"), project.duplicateLayer(0).layers.map { it.name })
    }

    @Test fun boundsFollowLayerTransform() {
        val p = Transform(10f, 0f, 90f, 2f).toCanvas(Point(1f, 0f))
        assertEquals(10f, p.x, 0.001f)
        assertEquals(2f, p.y, 0.001f)
        assertEquals(Point(0f, 0f) to Point(10f, 10f), Project(layers = listOf(Layer(listOf(rect)))).bounds(0))
        assertEquals(null, Project().bounds(0))
    }
}
