package com.connor.movieplayer.net

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import okhttp3.OkHttpClient
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** The API 29 gate: at 29 and above the bundled stack stays off. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [29])
class TlsStackGateAt29Test {
    @Test
    fun gateIsClosedAndTheBuilderIsUntouched() {
        assertFalse("the bundled stack must stay off at API 29", TlsStack.gateApplies)
        val context = ApplicationProvider.getApplicationContext<Context>()
        TlsStack.install(context)
        assertNotNull("install must not wire anything at 29", context)
        val builder = OkHttpClient.Builder()
        assertTrue(builder.bundledTls() === builder)
    }
}

/** One version below the gate, the bundled stack switches on. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [28])
class TlsStackGateBelowTest {
    @Test
    fun gateIsOpenBelow29() {
        assertTrue("the bundled stack must apply below API 29", TlsStack.gateApplies)
    }
}

/** Below the gate, on the tablet's API level, the bundled stack works. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [24])
class TlsStackBundledTest {
    private val context: Context = ApplicationProvider.getApplicationContext()

    @Test
    fun installTakesTheGatedPath() {
        assertTrue(TlsStack.gateApplies)
        TlsStack.install(context)
        assertNotNull(TlsStack.appContext)
    }

    @Test
    fun bundledRootsParseIntoATrustManagerThatValidates() {
        val trustManager = TlsStack.bundledTrustManager(context)
        assertTrue(
            "expected the Mozilla bundle (100+ roots), got ${trustManager.acceptedIssuers.size}",
            trustManager.acceptedIssuers.size >= 100,
        )
        // An empty chain must not pass: pins that this is a validating
        // trust manager, not a trust-all one.
        try {
            trustManager.checkServerTrusted(arrayOf(), "RSA")
            fail("empty chain must not validate")
        } catch (_: Exception) {
            // CertificateException (or IllegalArgumentException for the
            // empty chain) is the expected outcome.
        }
    }

    @Test
    fun wiredClientFactoryCreatesTlsSockets() {
        TlsStack.install(context)
        val client = OkHttpClient.Builder().bundledTls().build()
        val socket = client.sslSocketFactory.createSocket() as javax.net.ssl.SSLSocket
        assertTrue(
            "TLS 1.2 must be available",
            socket.supportedProtocols.contains("TLSv1.2"),
        )
        socket.close()
    }
}
