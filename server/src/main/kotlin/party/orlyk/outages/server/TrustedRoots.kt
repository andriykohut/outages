package party.orlyk.outages.server

import java.security.KeyStore
import java.security.cert.CertificateFactory
import javax.net.ssl.TrustManagerFactory
import javax.net.ssl.X509TrustManager

/**
 * Trusts the certificate authorities that Java trusts, and "Certum Trusted Root CA", from which Запоріжжяобленерго has the
 * certificate of its site. Browsers trust that one too, but Java's own list does not have it.
 */
internal fun outboundTrustManager(): X509TrustManager {
    val certum =
        checkNotNull(Config::class.java.getResourceAsStream("/certum_trusted_root_ca.pem")).use {
            CertificateFactory.getInstance("X.509").generateCertificate(it)
        }
    val roots = KeyStore.getInstance(KeyStore.getDefaultType()).apply { load(null, null) }
    (trustManager(null).acceptedIssuers.toList() + certum).forEachIndexed { index, root ->
        roots.setCertificateEntry("root-$index", root)
    }
    return trustManager(roots)
}

/** Trusts [roots], or those of Java if it is null. */
private fun trustManager(roots: KeyStore?): X509TrustManager {
    val factory = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm()).apply { init(roots) }
    return factory.trustManagers.filterIsInstance<X509TrustManager>().single()
}
