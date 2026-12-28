package com.connor.devqueuemanager.data

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.fail
import org.junit.Test
import java.io.File
import java.security.MessageDigest
import java.security.cert.CertificateException
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate

/** The composite trust: a chain the bundled Let's Encrypt roots anchor
 *  must validate beside the system store, and an unrelated self-signed
 *  chain must still fail. The real bundled roots are pinned by their
 *  SHA-256 fingerprints, which were verified against the chain
 *  tools.connorrhodes.com actually presents before this shipped. */
class AppTrustTest {

    private val testResources = File("src/test/resources/trust")

    private fun pem(name: String): ByteArray =
        File(testResources, name).readBytes()

    private fun certs(vararg pems: ByteArray): Array<X509Certificate> {
        val factory = CertificateFactory.getInstance("X.509")
        return pems.map { factory.generateCertificate(it.inputStream()) as X509Certificate }
            .toTypedArray()
    }

    /** The composite under test: the JVM system store plus the given roots. */
    private fun composite(rootPems: List<ByteArray>) =
        AppTrust.Composite(AppTrust.systemTrustManager(),
                           AppTrust.trustManagerFor(AppTrust.keyStoreOf(rootPems)))

    @Test
    fun chainAnchoredAtBundledRootValidates() {
        val tm = composite(listOf(pem("test_root.pem")))
        // The leaf signed by the bundled root: the system store rejects
        // this chain, the bundled root accepts it.
        tm.checkServerTrusted(certs(pem("test_leaf.pem"), pem("test_root.pem")), "RSA")
    }

    @Test
    fun unrelatedSelfSignedChainStillFails() {
        val tm = composite(listOf(pem("test_root.pem")))
        try {
            tm.checkServerTrusted(certs(pem("unrelated_selfsigned.pem")), "RSA")
            fail("expected the unrelated self-signed chain to be rejected")
        } catch (expected: CertificateException) {
        }
    }

    @Test
    fun systemStoreStaysInTheChain() {
        val tm = composite(listOf(pem("test_root.pem")))
        // A certificate the system store anchors (a real system root)
        // keeps validating through the system leg, with the bundled
        // roots attached.
        tm.checkServerTrusted(arrayOf(AppTrust.systemTrustManager().acceptedIssuers.first()), "RSA")
    }

    @Test
    fun bundledRootsAreTheVerifiedFingerprints() {
        val bundled = certs(
            pemOfRes("src/main/res/raw/isrg_root_x2.pem"),
            pemOfRes("src/main/res/raw/isrg_root_ye.pem"),
        )
        assertEquals("CN=ISRG Root X2,O=Internet Security Research Group,C=US",
                     bundled[0].subjectX500Principal.getName())
        assertEquals("CN=Root YE,O=ISRG,C=US",
                     bundled[1].subjectX500Principal.getName())
        assertArrayEquals(
            "isrg_root_x2.pem",
            fingerprint("69:72:9B:8E:15:A8:6E:FC:17:7A:57:AF:B7:17:1D:FC:64:AD:D2:8C:2F:CA:8C:F1:50:7E:34:45:3C:CB:14:70"),
            sha256(bundled[0]),
        )
        assertArrayEquals(
            "isrg_root_ye.pem",
            fingerprint("E1:4F:FC:AD:5B:00:25:73:10:06:CA:A4:3A:12:1A:22:D8:E9:70:0F:4F:B9:CF:85:2F:02:A7:08:AA:5D:56:66"),
            sha256(bundled[1]),
        )
    }

    @Test
    fun installWithoutRootsIsANoOp() {
        val builder = okhttp3.OkHttpClient.Builder()
        assertSame(builder, AppTrust.install(builder, emptyList()))
    }

    private fun pemOfRes(relativePath: String): ByteArray =
        File(relativePath).readBytes()

    private fun sha256(cert: X509Certificate): ByteArray =
        MessageDigest.getInstance("SHA-256").digest(cert.encoded)

    private fun fingerprint(colonHex: String): ByteArray =
        colonHex.split(":").map { it.toInt(16).toByte() }.toByteArray()
}
