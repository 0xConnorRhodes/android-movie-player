package com.connor.movieplayer.downloads

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.connor.movieplayer.data.FileRoots
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

/**
 * The two deletes behind the finish bar, against a mock catalog
 * server and a file-path library root: Remove download deletes
 * only the local copy and never calls the server, and Delete
 * everywhere posts the server delete and removes the local copy,
 * after which the refreshed catalog no longer lists the item.
 */
@RunWith(RobolectricTestRunner::class)
class CatalogStoreFinishBarTest {

    private val context = ApplicationProvider.getApplicationContext<Context>()

    @get:Rule
    val tmp = TemporaryFolder()

    private lateinit var server: MockWebServer
    private lateinit var store: CatalogStore
    private lateinit var localFile: File
    private lateinit var rootUri: String

    private val relpath = "Shows/Example.mp4"

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        val base = server.url("/").toString().trimEnd('/')
        val api = CatalogApi(
            config = { CatalogConfig(base, "movie-player", "test-pass") }
        )
        val root = tmp.newFolder("lib")
        rootUri = FileRoots.uriFor(root.absolutePath).toString()
        File(root, "Shows").mkdirs()
        localFile = File(root, relpath).apply { writeBytes(byteArrayOf(1, 2, 3)) }
        store = CatalogStore(
            context = context,
            api = api,
            roots = { listOf(rootUri) },
            downloads = { null },
            onLocalChanged = {},
        )
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    @Test
    fun removeDownloadDeletesOnlyTheLocalCopy() = runBlocking {
        assertTrue(store.removeDownload(relpath))
        assertFalse(localFile.exists())
        // No server call at all: the server copy stays.
        assertEquals(0, server.requestCount)
    }

    @Test
    fun deleteEverywhereDeletesTheServerCopyAndTheLocalCopy() = runBlocking {
        // The delete itself, then the catalog refresh that follows
        // it, in which the item is gone from the server listing.
        server.enqueue(MockResponse().setResponseCode(200))
        server.enqueue(
            MockResponse().setBody("""{"movies":[]}""")
        )
        store.deleteEverywhere(relpath)

        val delete = server.takeRequest()
        assertEquals("POST", delete.method)
        assertEquals("/api/app/delete", delete.path)
        // org.json escapes the slash in the path (Shows\/Example.mp4);
        // unescape before comparing against the plain relpath.
        assertTrue(delete.body.readUtf8().replace("\\/", "/").contains(relpath))
        assertFalse(localFile.exists())

        val refresh = server.takeRequest()
        assertEquals("/api/app/catalog", refresh.path)
        assertTrue(store.items.value.none { it.relpath == relpath })
    }
}
