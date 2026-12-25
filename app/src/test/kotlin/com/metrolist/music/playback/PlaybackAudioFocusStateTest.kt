package com.metrolist.music.playback

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaybackAudioFocusStateTest {
    @Test
    fun `duck keeps playback allowed and gain restores full volume`() {
        val state = PlaybackAudioFocusState()
        state.onFocusRequestGranted()
        assertTrue(state.hasFullAudioFocus)
        assertFalse(state.isDucked)

        state.onDuck()

        assertTrue(state.canPlayAudio)
        assertTrue(state.isDucked)
        assertFalse(state.hasFullAudioFocus)
        assertEquals(0.2f, state.volumeMultiplier)

        assertFalse(state.onFocusGain())
        assertTrue(state.canPlayAudio)
        assertTrue(state.hasFullAudioFocus)
        assertFalse(state.isDucked)
        assertEquals(1f, state.volumeMultiplier)
    }

    @Test
    fun `direct request grant clears a stuck duck multiplier`() {
        val state = PlaybackAudioFocusState()
        state.onDuck()
        assertTrue(state.isDucked)
        assertFalse(state.hasFullAudioFocus)

        state.onFocusRequestGranted()

        assertTrue(state.canPlayAudio)
        assertTrue(state.hasFullAudioFocus)
        assertFalse(state.isDucked)
        assertNull(state.duckElapsedMs)
        assertEquals(1f, state.volumeMultiplier)
    }

    @Test
    fun `duck recovery respects grace period for auto transitions but allows forced recovery`() {
        var nowMs = 1_000L
        val state = PlaybackAudioFocusState(nowMsProvider = { nowMs })
        state.onFocusRequestGranted()
        state.onDuck()

        // Immediately after entering DUCKED: auto transition must not interrupt nav voice,
        // while explicit user/foreground recovery can re-request focus.
        nowMs = 4_000L
        assertEquals(3_000L, state.duckElapsedMs)
        assertFalse(state.shouldRecoverFromDuck(force = false, gracePeriodMs = 15_000L))
        assertTrue(state.shouldRecoverFromDuck(force = true, gracePeriodMs = 15_000L))

        // Overlapping duck resets the grace period window.
        state.onDuck()
        nowMs = 18_000L
        assertEquals(14_000L, state.duckElapsedMs)
        assertFalse(state.shouldRecoverFromDuck(force = false, gracePeriodMs = 15_000L))

        // Once grace period elapses, even auto transitions are allowed to recover.
        nowMs = 19_000L
        assertEquals(15_000L, state.duckElapsedMs)
        assertTrue(state.shouldRecoverFromDuck(force = false, gracePeriodMs = 15_000L))
    }

    @Test
    fun `watchdog timeout while ducked and playing recovers full audio focus`() =
        runBlocking {
            val state = PlaybackAudioFocusState()
            state.onFocusRequestGranted()
            state.onDuck()

            val gate = CompletableDeferred<Unit>()
            var requestAttempts = 0
            val watchdog =
                DuckFocusWatchdog(
                    scope = this,
                    timeoutMs = 18_000L,
                    delayFn = { gate.await() },
                    onTimeout = {
                        if (state.isDucked) {
                            requestAttempts++
                            state.onFocusRequestGranted()
                        }
                    },
                )

            watchdog.start()
            yield()
            assertTrue(watchdog.isScheduled)
            assertTrue(state.isDucked)
            assertEquals(0.2f, state.volumeMultiplier)

            gate.complete(Unit)
            yield()

            assertEquals(1, requestAttempts)
            assertFalse(watchdog.isScheduled)
            assertTrue(state.hasFullAudioFocus)
            assertFalse(state.isDucked)
            assertEquals(1f, state.volumeMultiplier)
        }

    @Test
    fun `watchdog cancellation on gain or loss prevents stale recovery`() =
        runBlocking {
            val state = PlaybackAudioFocusState()
            state.onFocusRequestGranted()
            state.onDuck()

            val gate = CompletableDeferred<Unit>()
            var timeoutFired = false
            val watchdog =
                DuckFocusWatchdog(
                    scope = this,
                    timeoutMs = 18_000L,
                    delayFn = { gate.await() },
                    onTimeout = { timeoutFired = true },
                )

            watchdog.start()
            yield()
            assertTrue(watchdog.isScheduled)

            // AUDIOFOCUS_GAIN arrives before watchdog expires.
            watchdog.cancel()
            state.onFocusGain()
            gate.complete(Unit)
            yield()

            assertFalse(watchdog.isScheduled)
            assertFalse(timeoutFired)
            assertTrue(state.hasFullAudioFocus)
            assertEquals(1f, state.volumeMultiplier)
        }

    @Test
    fun `overlapping duck restarts watchdog and cancels previous timer`() =
        runBlocking {
            val gates = mutableListOf<CompletableDeferred<Unit>>()
            var timeoutCount = 0
            val watchdog =
                DuckFocusWatchdog(
                    scope = this,
                    timeoutMs = 18_000L,
                    delayFn = {
                        val gate = CompletableDeferred<Unit>()
                        gates.add(gate)
                        gate.await()
                    },
                    onTimeout = { timeoutCount++ },
                )

            watchdog.start()
            yield()
            watchdog.start()
            yield()

            assertEquals(2, gates.size)
            // Completing the first (superseded) timer must not trigger recovery.
            gates[0].complete(Unit)
            yield()
            assertEquals(0, timeoutCount)
            assertTrue(watchdog.isScheduled)

            // Completing the latest timer triggers recovery once.
            gates[1].complete(Unit)
            yield()
            assertEquals(1, timeoutCount)
            assertFalse(watchdog.isScheduled)
        }

    @Test
    fun `direct request grant cancels a pending automatic resume`() {
        val state = PlaybackAudioFocusState()
        state.onTransientLoss(wasPlaying = true)

        state.onFocusRequestGranted()

        assertFalse(state.onFocusGain())
    }

    @Test
    fun `transient loss resumes only after focus gain`() {
        val state = PlaybackAudioFocusState()
        state.onFocusRequestGranted()

        state.onTransientLoss(wasPlaying = true)

        assertFalse(state.canPlayAudio)
        assertFalse(state.hasFullAudioFocus)
        assertFalse(state.isDucked)
        assertTrue(state.onFocusGain())
        assertTrue(state.hasFullAudioFocus)
        assertFalse(state.onFocusGain())
    }

    @Test
    fun `repeated transient loss preserves pending resume`() {
        val state = PlaybackAudioFocusState()

        state.onTransientLoss(wasPlaying = true)
        state.onTransientLoss(wasPlaying = false)

        assertTrue(state.onFocusGain())
    }

    @Test
    fun `permanent loss cancels pending resume`() {
        val state = PlaybackAudioFocusState()
        state.onTransientLoss(wasPlaying = true)

        state.onPermanentLoss()

        assertFalse(state.canPlayAudio)
        assertFalse(state.hasFullAudioFocus)
        assertFalse(state.isDucked)
        assertEquals(1f, state.volumeMultiplier)
        assertFalse(state.onFocusGain())
    }
}
