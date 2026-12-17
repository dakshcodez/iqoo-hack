package com.gharparakh.livescan

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.rememberUpdatedState
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.compose.LocalLifecycleOwner

/**
 * Runs [start] while the screen is resumed and [stop] when it pauses or goes away, so the
 * microphone and sensors never keep running behind another app, the lock screen or the home
 * screen. A screen that only stops on dispose keeps recording when the user presses Home,
 * because the composition stays alive in the back stack.
 *
 * [stop] runs at most once per [start].
 */
class ForegroundOnly(
    private val start: () -> Unit,
    private val stop: () -> Unit,
) : LifecycleEventObserver, AutoCloseable {
    private var running = false

    override fun onStateChanged(source: LifecycleOwner, event: Lifecycle.Event) {
        when (event) {
            Lifecycle.Event.ON_RESUME -> if (!running) { running = true; start() }
            Lifecycle.Event.ON_PAUSE, Lifecycle.Event.ON_DESTROY -> close()
            else -> Unit
        }
    }

    /** Stops if running. Call when the screen leaves the composition. */
    override fun close() {
        if (running) { running = false; stop() }
    }
}

/** Compose wrapper for [ForegroundOnly]. Changing [key] stops and starts again with the new lambdas. */
@Composable
fun WhileResumed(key: Any?, start: () -> Unit, stop: () -> Unit) {
    val owner = LocalLifecycleOwner.current
    val currentStart = rememberUpdatedState(start)
    val currentStop = rememberUpdatedState(stop)
    DisposableEffect(owner, key) {
        val session = ForegroundOnly({ currentStart.value() }, { currentStop.value() })
        owner.lifecycle.addObserver(session)
        onDispose {
            owner.lifecycle.removeObserver(session)
            session.close()
        }
    }
}
