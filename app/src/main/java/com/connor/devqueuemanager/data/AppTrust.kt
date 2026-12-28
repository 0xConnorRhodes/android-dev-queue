package com.connor.devqueuemanager.data

import okhttp3.OkHttpClient
import java.io.ByteArrayInputStream
import java.net.Socket
import java.security.KeyStore
import java.security.cert.CertificateException
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLEngine
import javax.net.ssl.TrustManager
import javax.net.ssl.TrustManagerFactory
import javax.net.ssl.X509ExtendedTrustManager

/** TLS trust for the app's HTTP clients: the system store, PLUS the
 *  Let's Encrypt roots the MediaPad's API 24 (Android 7) trust store
 *  predates (ISRG Root X2 and ISRG Root YE, bundled in res/raw and
 *  fingerprint-verified against the chain the queue server actually
 *  presents). Nothing is weakened: a chain is accepted only when the
 *  system trust manager accepts it or it chains to a bundled root,
 *  and OkHttp's own hostname verification is untouched — every host
 *  that validated through the system store alone (api.z.ai included)
 *  validates exactly as before.
 *
 *  The composite MUST be an X509ExtendedTrustManager: on devices
 *  carrying a network security config, the platform's system trust
 *  manager is domain-aware and refuses the plain two-argument
 *  checkServerTrusted ("Domain specific configurations require that
 *  hostname aware checkServerTrusted ... is used"), so the system leg
 *  is reached through the hostname-aware entry points the SSL socket
 *  actually calls (found live on the MediaPad: a plain composite
 *  validated the queue chain on the bundled leg but broke api.z.ai). */
object AppTrust {

    /** Install the composite (system + bundled roots) trust onto an
     *  OkHttp builder. A no-op with no root PEMs: the system store
     *  alone then applies, the platform default. */
    fun install(builder: OkHttpClient.Builder, rootPems: List<ByteArray>): OkHttpClient.Builder {
        if (rootPems.isEmpty()) return builder
        val composite = Composite(systemTrustManager(), trustManagerFor(keyStoreOf(rootPems)))
        val context = SSLContext.getInstance("TLS")
        context.init(null, arrayOf<TrustManager>(composite), null)
        return builder.sslSocketFactory(context.socketFactory, composite)
    }

    /** Try the system store first; on failure let the bundled roots try.
     *  When both reject, the SYSTEM failure is thrown: a host the old
     *  store cannot verify still shows its familiar raw error, and the
     *  bundled roots can never widen what the system store rejects on
     *  its own merits. The socket/engine variants delegate to the same
     *  two legs so the platform's hostname-aware checks run per leg. */
    internal class Composite(
        private val system: X509ExtendedTrustManager,
        private val bundled: X509ExtendedTrustManager,
    ) : X509ExtendedTrustManager() {
        override fun checkClientTrusted(chain: Array<X509Certificate>, authType: String) =
            system.checkClientTrusted(chain, authType)

        override fun checkClientTrusted(chain: Array<X509Certificate>, authType: String,
                                        socket: Socket) =
            system.checkClientTrusted(chain, authType, socket)

        override fun checkClientTrusted(chain: Array<X509Certificate>, authType: String,
                                        engine: SSLEngine) =
            system.checkClientTrusted(chain, authType, engine)

        override fun checkServerTrusted(chain: Array<X509Certificate>, authType: String) =
            bothLegs({ system.checkServerTrusted(chain, authType) },
                     { bundled.checkServerTrusted(chain, authType) })

        override fun checkServerTrusted(chain: Array<X509Certificate>, authType: String,
                                        socket: Socket) =
            bothLegs({ system.checkServerTrusted(chain, authType, socket) },
                     { bundled.checkServerTrusted(chain, authType, socket) })

        override fun checkServerTrusted(chain: Array<X509Certificate>, authType: String,
                                        engine: SSLEngine) =
            bothLegs({ system.checkServerTrusted(chain, authType, engine) },
                     { bundled.checkServerTrusted(chain, authType, engine) })

        override fun getAcceptedIssuers(): Array<X509Certificate> =
            system.acceptedIssuers + bundled.acceptedIssuers

        private inline fun bothLegs(systemLeg: () -> Unit, bundledLeg: () -> Unit) {
            try {
                systemLeg()
            } catch (systemFailure: CertificateException) {
                try {
                    bundledLeg()
                } catch (_: CertificateException) {
                    throw systemFailure
                }
            }
        }
    }

    /** One trust manager over the default (system) store. */
    internal fun systemTrustManager(): X509ExtendedTrustManager = trustManagerFor(null)

    /** One trust manager over a keystore carrying the bundled roots. */
    internal fun keyStoreOf(rootPems: List<ByteArray>): KeyStore {
        val factory = CertificateFactory.getInstance("X.509")
        val store = KeyStore.getInstance(KeyStore.getDefaultType())
        store.load(null, null)
        rootPems.forEachIndexed { i, pem ->
            val cert = factory.generateCertificate(ByteArrayInputStream(pem)) as X509Certificate
            store.setCertificateEntry("bundled-$i", cert)
        }
        return store
    }

    internal fun trustManagerFor(store: KeyStore?): X509ExtendedTrustManager {
        val factory = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm())
        factory.init(store)
        return factory.trustManagers.filterIsInstance<X509ExtendedTrustManager>().first()
    }
}
