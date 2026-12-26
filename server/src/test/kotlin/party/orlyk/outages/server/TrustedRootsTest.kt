package party.orlyk.outages.server

import java.security.KeyStore
import java.security.MessageDigest
import java.security.cert.X509Certificate
import javax.net.ssl.TrustManagerFactory
import javax.net.ssl.X509TrustManager
import kotlin.test.Test
import kotlin.test.assertEquals

class TrustedRootsTest {
    private fun fingerprint(certificate: X509Certificate): String =
        MessageDigest.getInstance("SHA-256").digest(certificate.encoded).toHexString()

    @Test
    fun addsOneRootToThoseOfJava() {
        val factory = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm()).apply { init(null as KeyStore?) }
        val ofJava = (factory.trustManagers.single() as X509TrustManager).acceptedIssuers.map(::fingerprint).toSet()

        val certum = "fe7696573855773e37a95e7ad4d9cc96c30157c15d31765ba9b15704e1ae78fd"
        assertEquals(ofJava + certum, outboundTrustManager().acceptedIssuers.map(::fingerprint).toSet())
    }
}
