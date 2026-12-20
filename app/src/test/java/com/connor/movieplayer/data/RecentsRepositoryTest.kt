package com.connor.movieplayer.data

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.connor.movieplayer.App
import com.connor.movieplayer.net.NetworkMonitor
import com.connor.movieplayer.net.PlaybackApi
import com.connor.movieplayer.net.ServerRecent
import com.connor.movieplayer.net.Telemetry
import com.connor.movieplayer.sync.PlaybackSync
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.io.File

/**
 * Finished videos keep out of Recents: the list is what you resume, and a
 * finished video has nothing to resume. Every finished source hides the
 * entry — this device's marker (playback here or a folder reconcile
 * adopting a newer server doc), the server row's own flag (a finish on any
 * client), and the watched store for a relpath without a local file. The
 * stores themselves are untouched, so Folders and search still list the
 * file with its watched dimming; a rewatch (a position above the resume
 * minimum) lifts the marker and the entry returns.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35])
class RecentsRepositoryTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val api = StubApi()
    private val recents = RecentStore(context)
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
        rootProvider = { FileRoots.uriFor(root.path).toString() },
    )

    private lateinit var root: File

    private fun repo(catalog: Set<String> = emptySet()) = RecentsRepository(
        context, recents, positions, sync, remoteWatch,
        catalogRelpaths = { catalog },
    )

    private class StubApi : PlaybackApi() {
        var serverRecents: List<ServerRecent> = emptyList()

        override suspend fun recent(limit: Int): List<ServerRecent> = serverRecents
    }

    private class OnlineMonitor(context: Context) : NetworkMonitor(context) {
        override fun isCurrentlyOnline() = true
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
        root = tmp.newFolder("Movies")
    }

    /** A real file under the root, recorded as played, with its uri. */
    private fun localRecent(relpath: String): String {
        val file = File(root, relpath).apply {
            parentFile.mkdirs()
            writeBytes(ByteArray(16))
        }
        val uri = FileRoots.uriFor(file.absolutePath).toString()
        recents.record(uri, file.name)
        return uri
    }

    @Test
    fun `a finished local video keeps out of recents`() = runBlocking {
        val uri = localRecent("show/01.mp4")
        positions.markFinished(uri)

        assertTrue(repo().loadLocal().isEmpty())
        assertTrue(repo().load().isEmpty())
    }

    @Test
    fun `a rewatch lifts the finished marker and the entry returns`() = runBlocking {
        val uri = localRecent("show/02.mp4")
        positions.markFinished(uri)
        assertTrue(repo().loadLocal().isEmpty())

        // Playback past the resume minimum clears the marker (PositionStore.set).
        positions.set(uri, 60_000, 100_000)

        val local = repo().loadLocal()
        assertEquals(listOf("02.mp4"), local.map { it.title })
    }

    @Test
    fun `an unfinished local video stays in recents`() = runBlocking {
        val uri = localRecent("show/03.mp4")
        positions.set(uri, 40_000, 100_000)

        val local = repo().loadLocal()
        assertEquals(listOf("03.mp4"), local.map { it.title })
        assertEquals(40_000L, local[0].positionMs)
    }

    @Test
    fun `a finished server row keeps out even when the file exists`() = runBlocking {
        localRecent("show/04.mp4")
        api.serverRecents = listOf(
            ServerRecent("show/04.mp4", 0L, 100_000L, "2030-01-02T00:00:00Z", finished = true),
        )

        assertTrue(repo().load().isEmpty())
    }

    @Test
    fun `an unfinished server row with the file on device stays`() = runBlocking {
        localRecent("show/05.mp4")
        api.serverRecents = listOf(
            ServerRecent("show/05.mp4", 30_000L, 100_000L, "2030-01-03T00:00:00Z", finished = false),
        )

        val list = repo().load()
        assertEquals(listOf("05.mp4"), list.map { it.title })
        assertTrue(list[0].downloaded)
    }

    @Test
    fun `an unfinished server row for an undownloaded catalog video stays marked as such`() = runBlocking {
        val catalog = setOf("movies/remote.mp4")
        File(root, "movies/remote.mp4").parentFile.mkdirs() // file not on device
        api.serverRecents = listOf(
            ServerRecent("movies/remote.mp4", 10_000L, 100_000L, "2030-01-04T00:00:00Z", finished = false),
        )

        val list = repo(catalog).load()
        assertEquals(listOf("remote.mp4"), list.map { it.title })
        assertFalse(list[0].downloaded)
    }

    @Test
    fun `a finished server row for an undownloaded catalog video keeps out`() = runBlocking {
        val catalog = setOf("movies/watched.mp4")
        api.serverRecents = listOf(
            ServerRecent("movies/watched.mp4", 0L, 100_000L, "2030-01-04T00:00:00Z", finished = true),
        )

        assertTrue(repo(catalog).load().isEmpty())
    }

    @Test
    fun `a watched store mark hides a recents entry with that relpath`() = runBlocking {
        // File removed from the device (store kept the entry), watched on
        // another client: the catalog reconcile marked the store.
        val file = File(root, "show/06.mp4").apply { writeBytes(ByteArray(16)) }
        val uri = FileRoots.uriFor(file.absolutePath).toString()
        recents.record(uri, file.name)
        file.delete()
        val catalog = setOf("show/06.mp4")
        remoteWatch.markFinished(listOf("show/06.mp4"))

        assertTrue(repo(catalog).loadLocal().isEmpty())
    }

    @Test
    fun `most-recent ordering is unaffected by the finished filter`() = runBlocking {
        val oldUri = localRecent("show/07.mp4")
        positions.set(oldUri, 10_000L, 100_000L)
        Thread.sleep(5)
        localRecent("show/08.mp4")

        val list = repo().loadLocal()
        assertEquals(listOf("08.mp4", "07.mp4"), list.map { it.title })
    }
}
