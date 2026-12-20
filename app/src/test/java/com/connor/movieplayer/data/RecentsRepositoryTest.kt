package com.connor.movieplayer.data

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.connor.movieplayer.net.ServerRecent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import kotlinx.coroutines.runBlocking
import java.io.File
import java.time.Instant

/**
 * Finished videos stay out of Recents while their store entries survive
 * (search, the library and the dimmed folder rows still find them): a
 * finished marker hides the entry, a rewatch past the resume threshold
 * brings it back, and a finished server snapshot hides unless an in-progress
 * position says the rewatch is live elsewhere.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35])
class RecentsRepositoryTest {

    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val recents = RecentStore(context)
    private val positions = PositionStore(context)

    private val dir = createTempDir("recents-test")
    private fun onDeviceUri(name: String): String =
        FileRoots.uriFor(File(dir, name).apply { createNewFile() }.absolutePath).toString()

    private class FakeSync : RecentSyncSource {
        var server: List<ServerRecent> = emptyList()
        val uriFor = mutableMapOf<String, String>()
        val relpathOf = mutableMapOf<String, String>()
        override suspend fun recent(limit: Int): List<ServerRecent> = server
        override fun uriForRelpath(relpath: String): String? = uriFor[relpath]
        override fun relpath(uri: String): String? = relpathOf[uri]
    }

    private fun repo(sync: FakeSync, catalog: Set<String> = emptySet()) =
        RecentsRepository(context, recents, positions, sync, catalogRelpaths = { catalog })

    /** The merged (local + server) list; [RecentsRepository.load] suspends. */
    private fun merged(repo: RecentsRepository) = runBlocking { repo.load() }

    /** The cached local-only list; [RecentsRepository.loadLocal] suspends. */
    private fun local(repo: RecentsRepository) = runBlocking { repo.loadLocal() }

    private fun serverRecent(
        relpath: String,
        positionMs: Long,
        finished: Boolean,
    ) = ServerRecent(
        relpath = relpath,
        positionMs = positionMs,
        durationMs = 0L,
        updatedAt = Instant.parse("2026-12-20T10:00:00Z").toString(),
        finished = finished,
    )

    @Test
    fun `finished video leaves recents but its store entry survives`() {
        val a = onDeviceUri("a.mp4")
        val b = onDeviceUri("b.mp4")
        recents.record(a, "a.mp4")
        recents.record(b, "b.mp4")
        positions.markFinished(a)
        val repo = repo(FakeSync())

        assertEquals(listOf("b.mp4"), local(repo).map { it.title })
        assertEquals(listOf("b.mp4"), merged(repo).map { it.title })
        // The store keeps it: search and the library still find the file.
        assertEquals(setOf(a, b), recents.all().map { it.uri }.toSet())
    }

    @Test
    fun `rewatching past the resume threshold brings it back`() {
        val a = onDeviceUri("a.mp4")
        recents.record(a, "a.mp4")
        positions.markFinished(a)
        positions.set(a, 60_000L)
        val repo = repo(FakeSync())

        val shown = local(repo)
        assertEquals(listOf("a.mp4"), shown.map { it.title })
        assertEquals(60_000L, shown.single().positionMs)
    }

    @Test
    fun `finished server snapshot hides unless a rewatch is in progress`() {
        val a = onDeviceUri("a.mp4")
        val sync = FakeSync().apply {
            uriFor["a.mp4"] = a
            relpathOf[a] = "a.mp4"
            server = listOf(serverRecent("a.mp4", positionMs = 0L, finished = true))
        }

        assertTrue(merged(repo(sync)).isEmpty())

        // Sticky-ever-finished flag with an in-progress position: the rewatch
        // is live on another device, so Continue Watching keeps offering it.
        sync.server = listOf(serverRecent("a.mp4", positionMs = 5_000L, finished = true))
        assertEquals(listOf("a.mp4"), merged(repo(sync)).map { it.title })
    }

    @Test
    fun `finished undownloaded catalog video stays out of continue watching`() {
        val gone = FileRoots.uriFor(File(dir, "not-downloaded.mp4").absolutePath).toString()
        val sync = FakeSync().apply {
            uriFor["a.mp4"] = gone
            relpathOf[gone] = "a.mp4"
            server = listOf(serverRecent("a.mp4", positionMs = 0L, finished = true))
        }

        // In the catalog (so it would be offered undownloaded), but finished.
        assertTrue(merged(repo(sync, catalog = setOf("a.mp4"))).isEmpty())
        // The same snapshot in progress keeps its Continue Watching slot.
        sync.server = listOf(serverRecent("a.mp4", positionMs = 5_000L, finished = false))
        assertEquals(listOf("a.mp4"), merged(repo(sync, catalog = setOf("a.mp4"))).map { it.title })
    }

    @Test
    fun `finished marker wins over an in-progress server position until lifted`() {
        val a = onDeviceUri("a.mp4")
        recents.record(a, "a.mp4")
        positions.markFinished(a)
        val sync = FakeSync().apply {
            uriFor["a.mp4"] = a
            relpathOf[a] = "a.mp4"
            server = listOf(serverRecent("a.mp4", positionMs = 5_000L, finished = true))
        }
        val repo = repo(sync)

        assertTrue(merged(repo).isEmpty())
        positions.set(a, 60_000L)
        assertEquals(listOf("a.mp4"), merged(repo).map { it.title })
    }
}
