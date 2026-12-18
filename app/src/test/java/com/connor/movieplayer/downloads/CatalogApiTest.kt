package com.connor.movieplayer.downloads

import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.IOException

@RunWith(RobolectricTestRunner::class)
class CatalogApiTest {
    private lateinit var server: MockWebServer
    private lateinit var api: CatalogApi

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        val base = server.url("/").toString().trimEnd('/')
        api = CatalogApi(config = { CatalogConfig(base, "test-key") })
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    @Test
    fun fetchCatalogParsesAndAuthenticates() = runBlocking {
        server.enqueue(
            MockResponse().setBody(
                """{"items":[{"relpath":"Shows/Example.mp4","size":10,
                   "durationMs":1000,"thumbnail":true}]}"""
            )
        )
        val items = api.fetchCatalog()
        assertEquals(1, items.size)
        assertEquals("Shows/Example.mp4", items[0].relpath)
        val request = server.takeRequest()
        assertEquals("/api/catalog", request.path)
        assertEquals("Bearer test-key", request.getHeader("Authorization"))
        assertEquals("test-key", request.getHeader("X-Api-Key"))
    }

    @Test
    fun fetchCatalogFailureThrowsRawStatus() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(500).setStatus("HTTP/1.1 500 Broken"))
        try {
            api.fetchCatalog()
            fail("expected IOException")
        } catch (e: IOException) {
            assertTrue(e.message!!.contains("500"))
        }
    }

    @Test
    fun downloadResumesWithRange() {
        server.enqueue(
            MockResponse()
                .setResponseCode(206)
                .setHeader("Content-Range", "bytes 4-9/10")
                .setBody("56789")
        )
        api.openDownload("Shows/Example.mp4", offset = 4).use { stream ->
            assertFalse(stream.restarted)
            assertEquals(10L, stream.totalSize)
            assertEquals("56789", stream.body.readBytes().decodeToString())
        }
        val request = server.takeRequest()
        assertEquals("bytes=4-", request.getHeader("Range"))
        assertTrue(request.path!!.startsWith("/api/download?relpath="))
    }

    @Test
    fun downloadRestartedWhenRangeIgnored() {
        server.enqueue(MockResponse().setBody("0123456789"))
        api.openDownload("Example.mp4", offset = 4).use { stream ->
            assertTrue(stream.restarted)
            assertEquals(10L, stream.totalSize)
        }
    }

    @Test
    fun deleteTreatsMissingAsDone() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(404))
        api.deleteFile("gone.mp4")
        val request = server.takeRequest()
        assertEquals("DELETE", request.method)
        assertTrue(request.path!!.startsWith("/api/file?relpath="))
    }

    @Test
    fun thumbnailMissingIsNull() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(404))
        assertNull(api.fetchThumbnail("none.mp4"))
    }
}
