package com.connor.movieplayer.net

import android.content.Context
import android.os.Build
import android.util.Log
import okhttp3.OkHttpClient
import org.conscrypt.Conscrypt
import java.io.ByteArrayInputStream
import java.security.KeyStore
import java.util.Base64
import java.security.Security
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import javax.net.ssl.SSLContext
import javax.net.ssl.TrustManagerFactory
import javax.net.ssl.X509TrustManager

private const val TAG = "TlsStack"

/**
 * The TLS stack every HTTP client in the process builds on, gated by
 * Android version: it applies only below API 29.
 *
 * Below API 29 (Android 9 and older, the tablet's Android 7) two things
 * are broken:
 *
 * 1. The platform TLS engine is a 2016-era Conscrypt that cannot
 *    complete handshakes against current edge certificates (modern
 *    ECDSA curves and signatures), so every HTTPS connection failed
 *    before any HTTP traffic. The bundled Conscrypt
 *    (org.conscrypt:conscrypt-android) carries a current engine;
 *    installed as the first security provider it serves SSLContext/TLS
 *    for the whole process.
 *
 * 2. The system root store predates the roots today's certificates
 *    chain to (for example ISRG Root X1), so even a working handshake
 *    would not trust them. The current Mozilla root CA set ships as
 *    assets/cacert.pem and is wired into every OkHttpClient as its ssl
 *    socket factory and trust manager. Provenance and the refresh
 *    procedure live in docs/bundled-ca-roots.md.
 *
 * At API 29 and above both platform pieces are current, so [install]
 * and [bundledTls] return without touching anything: the platform TLS
 * stack and root store stay exactly as they are. Nothing here weakens
 * validation on any version: the trust manager is a standard PKIX
 * manager over the bundled keystore, OkHttp's strict default hostname
 * verifier stays in place, and there is no accept-all path.
 */
object TlsStack {
    private const val ROOTS_ASSET = "cacert.pem"

    /** The gate: bundled stack below API 29 only. */
    val gateApplies: Boolean
        get() = Build.VERSION.SDK_INT < Build.VERSION_CODES.Q

    @Volatile
    internal var appContext: Context? = null

    /** Called once from App.onCreate, before anything that can open a
     *  connection. Below API 29 the Conscrypt provider is installed
     *  best effort: if it fails the platform stack stays in place and
     *  startup is unaffected. At API 29 and above this does nothing. */
    fun install(context: Context) {
        if (!gateApplies) return
        appContext = context.applicationContext
        try {
            Security.insertProviderAt(Conscrypt.newProvider(), 1)
        } catch (t: Throwable) {
            Log.w(TAG, "Conscrypt provider not installed; platform TLS stays", t)
        }
    }

    /** Standard PKIX trust manager over the bundled Mozilla root set.
     *  Internal so the unit test can pin its behavior. Not gated: it is
     *  a pure function of the asset. The PEM blocks are split here and
     *  the factory sees raw DER per certificate: the bundle carries
     *  comment headers that some CertificateFactory stream parsers skip
     *  silently, yielding an empty store. */
    internal fun bundledTrustManager(context: Context): X509TrustManager {
        val certificateFactory = CertificateFactory.getInstance("X.509")
        val keyStore = KeyStore.getInstance(KeyStore.getDefaultType()).apply { load(null) }
        context.assets.open(ROOTS_ASSET).use { raw ->
            val text = raw.bufferedReader().readText()
            val pem = Regex(
                "-----BEGIN CERTIFICATE-----([^-]+)-----END CERTIFICATE-----"
            ).findAll(text)
            pem.map { Base64.getMimeDecoder().decode(it.groupValues[1]) }
                .forEachIndexed { i, der ->
                    val cert = certificateFactory.generateCertificate(ByteArrayInputStream(der))
                    keyStore.setCertificateEntry("bundled-$i", cert)
                }
        }
        val tmf = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm())
        tmf.init(keyStore)
        return tmf.trustManagers.filterIsInstance<X509TrustManager>().first()
    }
}

/** The installed Conscrypt provider (ours at position 1, or the
 *  platform's own newer Conscrypt) drives the handshake; the bundled
 *  trust manager drives validation. Falls back to the platform engine
 *  when Conscrypt cannot start in this process (JVM tests). */
private fun socketFactory(trustManager: X509TrustManager) =
    runCatching {
        val conscrypt = Security.getProvider("Conscrypt")
        val context = if (conscrypt != null) SSLContext.getInstance("TLS", conscrypt)
        else SSLContext.getInstance("TLS")
        context.init(null, arrayOf(trustManager), null)
        context.socketFactory
    }.getOrElse {
        val context = SSLContext.getInstance("TLS")
        context.init(null, arrayOf(trustManager), null)
        context.socketFactory
    }

/** Bundled roots plus the best available engine on a client builder,
 *  below API 29 only. Per-client fallback to platform defaults (logged)
 *  so a missing or damaged bundle degrades to the status quo this
 *  replaces instead of crashing startup or trusting nothing. At API 29
 *  and above the builder is returned unchanged. Top level so client
 *  construction sites read as builder configuration. */
fun OkHttpClient.Builder.bundledTls(): OkHttpClient.Builder {
    if (!TlsStack.gateApplies) return this
    val context = TlsStack.appContext ?: return this
    val trustManager = runCatching { TlsStack.bundledTrustManager(context) }
        .onFailure { Log.w(TAG, "Bundled roots unavailable, platform trust stays: $it") }
        .getOrNull() ?: return this
    val factory = runCatching { socketFactory(trustManager) }
        .onFailure { Log.w(TAG, "TLS engine unavailable, platform factory stays: $it") }
        .getOrNull() ?: return this
    Log.i(
        TAG,
        "TLS ready: " +
            (if (Security.getProvider("Conscrypt") != null) "Conscrypt provider active, " else "platform engine, ") +
            "bundled CA roots loaded: ${trustManager.acceptedIssuers.size}",
    )
    return sslSocketFactory(factory, trustManager)
}
