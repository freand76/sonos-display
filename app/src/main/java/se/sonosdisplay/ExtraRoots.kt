package se.sonosdisplay

import android.content.Context
import android.util.Log
import java.security.KeyStore
import java.security.cert.CertificateException
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocketFactory
import javax.net.ssl.TrustManagerFactory
import javax.net.ssl.X509TrustManager

/**
 * Root certificates trusted for HTTPS besides the system's. Android 6
 * ships none newer than 2015, while GitHub's downloads, Spotify's pages
 * and the covers of streaming services may chain to newer roots; the
 * bundle (res/raw/extra_roots.pem) holds the current roots of the large
 * public CAs. A host is checked against the system first, so a root
 * Android has is used as before.
 */
object ExtraRoots {
    private const val TAG = "ExtraRoots"

    /** Makes every HTTPS connection of the app trust the bundled roots too. */
    fun install(context: Context) {
        try {
            val pem = context.resources.openRawResource(R.raw.extra_roots).use { it.reader().readText() }
            HttpsURLConnection.setDefaultSSLSocketFactory(socketFactory(parse(pem)))
        } catch (e: Exception) {
            // Without them HTTPS works as Android alone allows; never stop the launcher.
            Log.e(TAG, "extra roots not installed", e)
        }
    }

    /** A socket factory trusting the system's roots, then [roots]. */
    fun socketFactory(roots: List<X509Certificate>): SSLSocketFactory {
        val trust = AddedRootsTrust(trustManager(null), trustManager(roots))
        return SSLContext.getInstance("TLS").apply { init(null, arrayOf(trust), null) }.socketFactory
    }

    /** The certificates in PEM text [pem]; lines outside the certificates are comments. */
    fun parse(pem: String): List<X509Certificate> {
        val factory = CertificateFactory.getInstance("X.509")
        return BLOCK.findAll(pem).map { block ->
            factory.generateCertificate(block.value.byteInputStream()) as X509Certificate
        }.toList()
    }

    private val BLOCK = Regex("-----BEGIN CERTIFICATE-----[\\s\\S]+?-----END CERTIFICATE-----")

    /** The trust in [roots] alone, or the system's with null. */
    private fun trustManager(roots: List<X509Certificate>?): X509TrustManager {
        val store = roots?.let {
            KeyStore.getInstance(KeyStore.getDefaultType()).apply {
                load(null, null)
                it.forEachIndexed { i, root -> setCertificateEntry("root$i", root) }
            }
        }
        val factory = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm())
        factory.init(store)
        return factory.trustManagers.filterIsInstance<X509TrustManager>().first()
    }

    /** Trusts the system's certificates, then [extra]'s roots as well. */
    private class AddedRootsTrust(
        private val system: X509TrustManager,
        private val extra: X509TrustManager,
    ) : X509TrustManager {
        override fun checkServerTrusted(chain: Array<X509Certificate>, authType: String) {
            try {
                system.checkServerTrusted(chain, authType)
            } catch (e: CertificateException) {
                extra.checkServerTrusted(chain, authType)
            }
        }

        override fun checkClientTrusted(chain: Array<X509Certificate>, authType: String) =
            system.checkClientTrusted(chain, authType)

        override fun getAcceptedIssuers(): Array<X509Certificate> = system.acceptedIssuers + extra.acceptedIssuers
    }
}
