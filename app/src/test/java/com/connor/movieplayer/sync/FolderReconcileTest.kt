package com.connor.movieplayer.sync

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.connor.movieplayer.App
import com.connor.movieplayer.data.PendingSyncStore
import com.connor.movieplayer.data.PositionStore
import com.connor.movieplayer.data.RemoteWatchStore
import com.connor.movieplayer.data.SettingsStore
import com.connor.movieplayer.net.NetworkMonitor
import com.connor.movieplayer.net.PlaybackApi
import com.connor.movieplayer.net.PlaybackState
import com.connor.movieplayer.net.Telemetry
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * The folder-open reconcile: newer server state is adopted into the rows
 * without opening each file, older server state never regresses newer local
 * state, nothing is ever pushed, and offline / sync-off fetch nothing at all.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35])
class FolderReconcileTest {

    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val api = StubApi()
    private val positions = PositionStore(context)
    private val remoteWatch = RemoteWatchStore(context)
    private val settings = SettingsStore(context)
    private val sync = PlaybackSync(
        settings,
        api,
        PendingSyncStore(context),
        positions,
        remoteWatch,
        OnlineMonitor(context),
        rootProvider = { ROOT },
    )

    private val uri = "$ROOT/document/root%2Fshow%2F01.mp4"
    private val rp = "show/01.mp4"

    private class StubApi : PlaybackApi() {
        val served = HashMap<String, PlaybackState>()
        var getManyCalls = 0
        var lastQuery = emptyList<String>()
        val puts = mutableListOf<String>()

        override suspend fun getMany(relpaths: List<String>): Map<String, PlaybackState> {
            getManyCalls++
            lastQuery = relpaths
            return served.filterKeys { it in relpaths }
        }

        override suspend fun put(
            relpath: String,
            positionMs: Long,
            speed: Float,
            durationMs: Long,
            device: String,
            finished: Boolean
        ): String? {
            puts.add(relpath)
            return null
        }
    }

    private class OnlineMonitor(context: Context) : NetworkMonitor(context) {
        override fun isCurrentlyOnline() = true
    }

    private class OfflineMonitor(context: Context) : NetworkMonitor(context) {
        override fun isCurrentlyOnline() = false
    }

    @Before
    fun setUp() {
        // PlaybackSync reads App.get().telemetry for its folder_reconcile
        // event; the unit test has no Application.onCreate, so plant a bare
        // App with a Telemetry through reflection.
        val app = App()
        App::class.java.getDeclaredField("instance").apply {
            isAccessible = true
            set(null, app)
        }
        App::class.java.getDeclaredField("telemetry").apply {
            isAccessible = true
            set(app, Telemetry(context))
        }
    }

    private fun serve(updatedAt: String, positionMs: Long = 0L, finished: Boolean = false) {
        api.served[rp] = PlaybackState(positionMs, 1f, updatedAt, finished, emptyList())
    }

    @Test
    fun `a newer finished server doc marks the row finished without opening it`() = runBlocking {
        positions.set(uri, 600_000L) // an older local watch, superseded by mpv/web
        serve(updatedAt = "2030-01-02T00:00:00Z", finished = true)

        val adopted = sync.reconcileFolderUris(listOf(uri))

        assertEquals(1, adopted)
        assertTrue(positions.isFinished(uri))
        assertEquals(0L, positions.get(uri))
        assertEquals("2030-01-02T00:00:00Z", positions.lastSyncUpdatedAt(uri))
    }

    @Test
    fun `a newer in-progress server position becomes the row's resume line`() = runBlocking {
        serve(updatedAt = "2030-01-02T00:00:00Z", positionMs = 900_000L)

        val adopted = sync.reconcileFolderUris(listOf(uri))

        assertEquals(1, adopted)
        assertFalse(positions.isFinished(uri))
        assertEquals(900_000L, positions.get(uri))
    }

    @Test
    fun `an older server doc never regresses newer local state`() = runBlocking {
        positions.set(uri, 900_000L)
        positions.setLastSync(uri, 900_000L, "2030-06-01T00:00:00Z")
        serve(updatedAt = "2030-01-01T00:00:00Z", positionMs = 1_000L)

        val adopted = sync.reconcileFolderUris(listOf(uri))

        assertEquals(0, adopted)
        assertEquals(900_000L, positions.get(uri))
    }

    @Test
    fun `an older finished doc does not unwatch a newer in-progress file`() = runBlocking {
        positions.set(uri, 900_000L)
        positions.setLastSync(uri, 900_000L, "2030-06-01T00:00:00Z")
        serve(updatedAt = "2030-01-01T00:00:00Z", finished = true)

        sync.reconcileFolderUris(listOf(uri))

        assertFalse(positions.isFinished(uri))
        assertEquals(900_000L, positions.get(uri))
    }

    @Test
    fun `only the adopted-and-seen states are recorded, never pushed`() = runBlocking {
        serve(updatedAt = "2030-01-02T00:00:00Z", finished = true)

        sync.reconcileFolderUris(listOf(uri))

        assertEquals(emptyList<String>(), api.puts)
    }

    @Test
    fun `offline fetches nothing - the folder renders local state`() = runBlocking {
        val offline = PlaybackSync(
            settings, api, PendingSyncStore(context), positions, remoteWatch,
            OfflineMonitor(context), rootProvider = { ROOT },
        )
        serve(updatedAt = "2030-01-02T00:00:00Z", finished = true)

        val adopted = offline.reconcileFolderUris(listOf(uri))

        assertEquals(0, adopted)
        assertEquals(0, api.getManyCalls)
        assertFalse(positions.isFinished(uri))
    }

    @Test
    fun `sync disabled fetches nothing`() = runBlocking {
        settings.setSyncEnabled(false)
        serve(updatedAt = "2030-01-02T00:00:00Z", finished = true)

        val adopted = sync.reconcileFolderUris(listOf(uri))

        assertEquals(0, adopted)
        assertEquals(0, api.getManyCalls)
    }

    @Test
    fun `files outside the sync root are not fetched`() = runBlocking {
        val outside = "content://other-tree/document/elsewhere%2F02.mp4"
        serve(updatedAt = "2030-01-02T00:00:00Z", finished = true)

        val adopted = sync.reconcileFolderUris(listOf(outside))

        assertEquals(0, adopted)
        assertEquals(0, api.getManyCalls)
    }

    @Test
    fun `the batch query carries the folder's relpaths`() = runBlocking {
        serve(updatedAt = "2030-01-02T00:00:00Z", positionMs = 900_000L)

        sync.reconcileFolderUris(listOf(uri))

        assertEquals(1, api.getManyCalls)
        assertEquals(listOf(rp), api.lastQuery)
    }

    companion object {
        private const val ROOT = "content://docs/tree/root"
    }
}
