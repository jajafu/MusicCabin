package com.metrolist.music.photo

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.edit
import com.metrolist.music.constants.LyricsS2tEnabledKey
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LegacyFrameS2tMigrationTest {
    @Test
    fun extractLegacyFrameS2tEnabled_parsesLegacyJsonSafely() {
        assertEquals(false, extractLegacyFrameS2tEnabled("""{"intervalSeconds":10,"s2tEnabled":false}"""))
        assertEquals(true, extractLegacyFrameS2tEnabled("""{"intervalSeconds":10,"s2tEnabled":true}"""))
        assertNull(extractLegacyFrameS2tEnabled("""{"intervalSeconds":10}"""))
        assertNull(extractLegacyFrameS2tEnabled("not json"))
        assertNull(extractLegacyFrameS2tEnabled(null))
    }

    @Test
    fun migrateLegacyFrameS2tIfNeeded_preservesDisabledPreferenceWithoutOverwritingExplicitSetting() = runBlocking {
        val dir = kotlin.io.path.createTempDirectory("s2t-migrate-test").toFile()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val dataStore = PreferenceDataStoreFactory.create(
                scope = scope,
                produceFile = { File(dir, "prefs.preferences_pb") },
            )
            // Legacy JSON had s2tEnabled=false and LyricsS2tEnabledKey not yet written -> migrate false.
            migrateLegacyFrameS2tIfNeeded(
                stored = dataStore.data.first(),
                rawSettingsJson = """{"intervalSeconds":10,"s2tEnabled":false}""",
                preferences = dataStore,
            )
            assertEquals(false, dataStore.data.first()[LyricsS2tEnabledKey])

            // User later turns it ON -> subsequent reads with stale JSON must NOT overwrite it back to false.
            dataStore.edit { it[LyricsS2tEnabledKey] = true }
            migrateLegacyFrameS2tIfNeeded(
                stored = dataStore.data.first(),
                rawSettingsJson = """{"intervalSeconds":10,"s2tEnabled":false}""",
                preferences = dataStore,
            )
            assertTrue(dataStore.data.first()[LyricsS2tEnabledKey] == true)
        } finally {
            scope.cancel()
            dir.deleteRecursively()
        }
    }
}
