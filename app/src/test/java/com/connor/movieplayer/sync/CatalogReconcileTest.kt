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
 * Watched state for catalog entries with no local file: the catalog
 * reconcile adopts finished playback docs by relpath — full-path identity
 * only, never a title or filename match — marks nothing offline or with
 * sync off, never pushes, and a successful finished push marks the store
 * at once.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35])
class CatalogReconcileTest {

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
            return "2030-01-03T00:00:00Z"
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

    private fun serve(relpath: String, finished: Boolean, updatedAt: String) {
        api.served[relpath] = PlaybackState(0L, 1f, updatedAt, finished, emptyList())
    }

    @Test
    fun `a finished doc marks the catalog relpath watched`() = runBlocking {
        serve("course/01-intro.mp4", finished = true, updatedAt = "2030-01-02T00:00:00Z")

        val marked = sync.reconcileCatalogRelpaths(listOf("course/01-intro.mp4"))

        assertEquals(1, marked)
        assertTrue(remoteWatch.isFinished("course/01-intro.mp4"))
    }

    @Test
    fun `an unfinished doc never marks watched`() = runBlocking {
        serve("course/02-next.mp4", finished = false, updatedAt = "2030-01-02T00:00:00Z")

        sync.reconcileCatalogRelpaths(listOf("course/02-next.mp4"))

        assertEquals(0, remoteWatch.changes.value)
        assertFalse(remoteWatch.isFinished("course/02-next.mp4"))
    }

    @Test
    fun `a doc for a different file with the same name never marks watched`() = runBlocking {
        // Same filename, different folder: the title-collision case. Only
        // the full relpath is the identity.
        serve("other-course/01-intro.mp4", finished = true, updatedAt = "2030-01-02T00:00:00Z")

        val marked = sync.reconcileCatalogRelpaths(listOf("course/01-intro.mp4"))

        assertEquals(0, marked)
        assertFalse(remoteWatch.isFinished("course/01-intro.mp4"))
    }

    @Test
    fun `a doc for a different file with the same prefix never marks watched`() = runBlocking {
        serve("course/01-intro.mp4/extra", finished = true, updatedAt = "2030-01-02T00:00:00Z")

        val marked = sync.reconcileCatalogRelpaths(listOf("course/01-intro.mp4"))

        assertEquals(0, marked)
        assertFalse(remoteWatch.isFinished("course/01-intro.mp4"))
    }

    @Test
    fun `slashed relpath shapes still match the doc`() = runBlocking {
        serve("course/03-slashed.mp4", finished = true, updatedAt = "2030-01-02T00:00:00Z")

        sync.reconcileCatalogRelpaths(listOf("/course/03-slashed.mp4/"))

        assertTrue(remoteWatch.isFinished("/course/03-slashed.mp4/"))
    }

    @Test
    fun `a percent-escaped catalog relpath never matches a different path`() = runBlocking {
        // No decode fuzzing: an escaped relpath with no doc is unwatched,
        // even when a same-named decoded path exists.
        serve("My Course/01.mp4", finished = true, updatedAt = "2030-01-02T00:00:00Z")

        val marked = sync.reconcileCatalogRelpaths(listOf("My%20Course/01.mp4"))

        assertEquals(0, marked)
        assertFalse(remoteWatch.isFinished("My%20Course/01.mp4"))
    }

    @Test
    fun `offline fetches nothing and marks nothing`() = runBlocking {
        val offline = PlaybackSync(
            settings, api, PendingSyncStore(context), positions, remoteWatch,
            OfflineMonitor(context), rootProvider = { ROOT },
        )
        serve("course/01-intro.mp4", finished = true, updatedAt = "2030-01-02T00:00:00Z")

        val marked = offline.reconcileCatalogRelpaths(listOf("course/01-intro.mp4"))

        assertEquals(0, marked)
        assertEquals(0, api.getManyCalls)
        assertFalse(remoteWatch.isFinished("course/01-intro.mp4"))
    }

    @Test
    fun `sync disabled fetches nothing`() = runBlocking {
        settings.setSyncEnabled(false)
        serve("course/01-intro.mp4", finished = true, updatedAt = "2030-01-02T00:00:00Z")

        val marked = sync.reconcileCatalogRelpaths(listOf("course/01-intro.mp4"))

        assertEquals(0, marked)
        assertEquals(0, api.getManyCalls)
    }

    @Test
    fun `empty and blank relpaths fetch nothing`() = runBlocking {
        val marked = sync.reconcileCatalogRelpaths(listOf("", "  ", "/", "//"))

        assertEquals(0, marked)
        assertEquals(0, api.getManyCalls)
    }

    @Test
    fun `the reconcile is pull-only - nothing is ever pushed`() = runBlocking {
        serve("course/01-intro.mp4", finished = true, updatedAt = "2030-01-02T00:00:00Z")

        sync.reconcileCatalogRelpaths(listOf("course/01-intro.mp4"))

        assertTrue(api.puts.isEmpty())
    }

    @Test
    fun `a successful finished push marks the store at once`() = runBlocking {
        val uri = "$ROOT/document/root%2Fcourse%2F01-intro.mp4"
        sync.push(uri, positionMs = 0L, speed = 1f, durationMs = 10L, finished = true)

        assertTrue(remoteWatch.isFinished("course/01-intro.mp4"))
    }

    @Test
    fun `an in-progress push does not mark the store`() = runBlocking {
        val uri = "$ROOT/document/root%2Fcourse%2F02-next.mp4"
        sync.push(uri, positionMs = 5000L, speed = 1f, durationMs = 10L, finished = false)

        assertFalse(remoteWatch.isFinished("course/02-next.mp4"))
    }

    @Test
    fun `duplicate catalog relpaths dedupe to one query entry`() = runBlocking {
        serve("course/01-intro.mp4", finished = true, updatedAt = "2030-01-02T00:00:00Z")

        sync.reconcileCatalogRelpaths(listOf("course/01-intro.mp4", "course/01-intro.mp4"))

        assertEquals(listOf("course/01-intro.mp4"), api.lastQuery)
    }

    private companion object {
        const val ROOT = "content://docs/tree/root"
    }
}
