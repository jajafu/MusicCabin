package com.metrolist.music.photo

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PhotoFrameMvModePreferenceTest {
    @Test
    fun `defaults to photo mode when nothing is persisted`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val repo = PhotoFrameMvModeRepository(
                readPersisted = { false },
                writePersisted = {},
                scope = scope,
            )
            assertNull(repo.mvMode.value)
            assertFalse(repo.ensureLoaded())
            assertEquals(false, repo.mvMode.value)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `persists mode across repository recreation`() = runBlocking {
        var persisted = false
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val first = PhotoFrameMvModeRepository(
                readPersisted = { persisted },
                writePersisted = { persisted = it },
                scope = scope,
            )
            assertFalse(first.ensureLoaded())
            first.set(true).join()
            assertEquals(true, first.mvMode.value)
            assertTrue(persisted)

            val reopened = PhotoFrameMvModeRepository(
                readPersisted = { persisted },
                writePersisted = { persisted = it },
                scope = scope,
            )
            assertTrue(reopened.ensureLoaded())
            assertEquals(true, reopened.mvMode.value)

            reopened.set(false).join()
            assertFalse(persisted)

            val third = PhotoFrameMvModeRepository(
                readPersisted = { persisted },
                writePersisted = { persisted = it },
                scope = scope,
            )
            assertFalse(third.ensureLoaded())
            assertEquals(false, third.mvMode.value)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `user toggle before load finishes is not overwritten by stale disk value`() = runBlocking {
        val diskGate = CompletableDeferred<Boolean>()
        var persisted = false
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val repo = PhotoFrameMvModeRepository(
                readPersisted = { diskGate.await() },
                writePersisted = { persisted = it },
                scope = scope,
            )
            val loadJob = launch { repo.ensureLoaded() }
            val writeJob = repo.set(true)
            diskGate.complete(false)
            loadJob.join()
            writeJob.join()

            assertEquals(true, repo.mvMode.value)
            assertTrue(persisted)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `rapid toggles converge on the final selected mode`() = runBlocking {
        val writeGate = CompletableDeferred<Unit>()
        val written = mutableListOf<Boolean>()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val repo = PhotoFrameMvModeRepository(
                readPersisted = { false },
                writePersisted = { value ->
                    if (written.isEmpty()) {
                        writeGate.await()
                    }
                    written.add(value)
                },
                scope = scope,
            )
            val job1 = repo.set(true)
            val job2 = repo.set(false)
            val job3 = repo.set(true)
            writeGate.complete(Unit)
            job1.join()
            job2.join()
            job3.join()

            assertEquals(true, repo.mvMode.value)
            assertEquals(true, written.last())
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `cancelled load leaves state unloaded instead of caching false`() = runBlocking {
        val readStarted = CompletableDeferred<Unit>()
        val diskGate = CompletableDeferred<Boolean>()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            var calls = 0
            val repo = PhotoFrameMvModeRepository(
                readPersisted = {
                    calls++
                    if (calls == 1) {
                        readStarted.complete(Unit)
                        diskGate.await()
                    } else {
                        true
                    }
                },
                writePersisted = {},
                scope = scope,
            )
            val cancelledLoad = launch { repo.ensureLoaded() }
            readStarted.await()
            cancelledLoad.cancel()
            cancelledLoad.join()

            assertNull(repo.mvMode.value)
            assertTrue(repo.ensureLoaded())
            assertEquals(true, repo.mvMode.value)
        } finally {
            scope.cancel()
        }
    }
}
