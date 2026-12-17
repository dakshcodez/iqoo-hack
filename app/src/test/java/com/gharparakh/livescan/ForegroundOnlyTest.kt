package com.gharparakh.livescan

import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import org.junit.Assert.assertEquals
import org.junit.Test

class ForegroundOnlyTest {
    private class Owner : LifecycleOwner {
        val registry = LifecycleRegistry.createUnsafe(this)
        override val lifecycle: Lifecycle get() = registry
    }

    @Test
    fun micAndSensorsStopWhenTheAppLeavesTheScreen() {
        val owner = Owner()
        val calls = mutableListOf<String>()
        val session = ForegroundOnly(start = { calls += "start" }, stop = { calls += "stop" })
        owner.registry.currentState = Lifecycle.State.RESUMED
        owner.lifecycle.addObserver(session)
        assertEquals(listOf("start"), calls)

        owner.registry.handleLifecycleEvent(Lifecycle.Event.ON_PAUSE) // home button, a call, the shade
        assertEquals(listOf("start", "stop"), calls)
        owner.registry.handleLifecycleEvent(Lifecycle.Event.ON_RESUME)
        assertEquals(listOf("start", "stop", "start"), calls)

        session.close() // the screen leaves the composition
        owner.lifecycle.removeObserver(session)
        assertEquals(listOf("start", "stop", "start", "stop"), calls)
        session.close()
        assertEquals("stop runs once", 4, calls.size)
    }

    @Test
    fun nothingStartsWhileTheScreenIsInTheBackground() {
        val owner = Owner()
        val calls = mutableListOf<String>()
        owner.registry.currentState = Lifecycle.State.CREATED
        val session = ForegroundOnly(start = { calls += "start" }, stop = { calls += "stop" })
        owner.lifecycle.addObserver(session)
        session.close()
        assertEquals(emptyList<String>(), calls)
    }
}
