package com.connor.movieplayer.net

import android.net.NetworkCapabilities
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowNetworkCapabilities

/**
 * The download gate classifies the network by the NOT_METERED
 * capability of the active network alone, and that is unchanged here.
 * What this pins is the evidence the classification logs: the
 * transport list, the metered flag, and the INTERNET capability, so a
 * report of a Wi-Fi connection read as cellular can be diagnosed from
 * the events export. The reported tablet runs API 24, where an
 * active VPN network advertises the underlying transport without
 * NOT_METERED (the flag reaches VPN networks only from Android 13);
 * that shape classifies as metered today, and now it will say so in
 * the export with the transports to prove what the network was.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [24])
class NetworkClassifyTest {

    private fun caps(transports: IntArray, notMetered: Boolean): NetworkCapabilities {
        // addTransportType/addCapability are hidden APIs: build the
        // capabilities object through the Robolectric shadow.
        val caps = ShadowNetworkCapabilities.newInstance()
        transports.forEach { shadowOf(caps).addTransportType(it) }
        shadowOf(caps).addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        if (notMetered) {
            shadowOf(caps).addCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
        }
        return caps
    }

    @Test
    fun plainWifiEvidence() {
        val cls = NetworkMonitor.classifyCaps(
            caps(intArrayOf(NetworkCapabilities.TRANSPORT_WIFI), notMetered = true)
        )
        assertEquals(listOf("wifi"), cls.transports)
        assertTrue(cls.notMetered)
        assertTrue(cls.internet)
        assertTrue(cls.unmetered)
    }

    @Test
    fun wifiUnderVpnMissingTheFlagIsCaptured() {
        // The reported shape: VPN over Wi-Fi on Android 7, so the active
        // network carries the Wi-Fi transport but no NOT_METERED. The
        // gate reads the flag alone and says metered; the evidence now
        // records both facts.
        val cls = NetworkMonitor.classifyCaps(
            caps(
                intArrayOf(
                    NetworkCapabilities.TRANSPORT_VPN,
                    NetworkCapabilities.TRANSPORT_WIFI,
                ),
                notMetered = false,
            )
        )
        assertEquals(listOf("wifi", "vpn"), cls.transports)
        assertFalse(cls.notMetered)
        assertTrue(cls.internet)
        assertFalse(cls.unmetered)
    }

    @Test
    fun cellularEvidence() {
        val cls = NetworkMonitor.classifyCaps(
            caps(intArrayOf(NetworkCapabilities.TRANSPORT_CELLULAR), notMetered = false)
        )
        assertEquals(listOf("cellular"), cls.transports)
        assertFalse(cls.notMetered)
        assertFalse(cls.unmetered)
    }

    @Test
    fun evidencePayloadCarriesTheFlatKeys() {
        val payload = NetworkMonitor.classifyCaps(
            caps(intArrayOf(NetworkCapabilities.TRANSPORT_WIFI), notMetered = true)
        ).evidence()
        assertTrue(payload["netActive"] == true)
        assertEquals(listOf("wifi"), payload["netTransports"])
        assertTrue(payload["netNotMetered"] == true)
        assertTrue(payload["netUnmetered"] == true)
    }
}
