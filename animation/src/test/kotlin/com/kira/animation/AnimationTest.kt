package com.kira.animation

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class AnimationTest {
    private val track = Track().setKey(Property.X, 0, 0f).setKey(Property.X, 10, 100f)

    @Test fun interpolatesAndClamps() {
        assertEquals(50f, track.value(Property.X, 5), 0.001f)
        assertEquals(100f, track.value(Property.X, 99), 0.001f)
        assertEquals(1f, track.value(Property.SCALE, 5), 0.001f)
    }

    @Test fun easeAndHold() {
        assertEquals(0.5f, Interpolation.EASE.apply(0.5f), 0.001f)
        assertTrue(Interpolation.EASE.apply(0.25f) < 0.25f)
        val held = track.cycleEasing(0).cycleEasing(0)
        assertEquals(0f, held.value(Property.X, 9), 0.001f)
    }

    @Test fun rotationKeepsFullTurnsAndScaleBlends() {
        val t = Track().setKey(Property.ROTATION, 0, 0f).setKey(Property.ROTATION, 4, 720f)
            .setKey(Property.SCALE, 0, 1f).setKey(Property.SCALE, 4, 3f)
        assertEquals(Transform(0f, 0f, 360f, 2f), t.evaluate(2))
    }

    @Test fun copyPasteDelete() {
        val pasted = track.pasteKeys(track.copyKeys(10), 20)
        assertEquals(100f, pasted.value(Property.X, 20), 0.001f)
        assertEquals(setOf(0, 10, 20), pasted.keyedFrames)
        assertEquals(setOf(0, 10), pasted.removeKeys(20).keyedFrames)
    }

    @Test fun playbackLoops() {
        assertEquals(12, playbackFrame(0, 500_000_000L, 24, 120))
        assertEquals(2, playbackFrame(118, 166_666_667L, 24, 120))
    }
}
