package se.sonosdisplay

import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.core.content.FileProvider
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.KeyStore
import java.security.cert.CertificateException
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocketFactory
import javax.net.ssl.TrustManagerFactory
import javax.net.ssl.X509TrustManager

/** A release of the app on GitHub. */
data class Release(val version: String, val apkUrl: String, val apkBytes: Long)

/**
 * Updates the app from its GitHub releases, when asked in the settings:
 * finds the latest release, downloads its APK, checks it is this app,
 * newer and signed with the same key, and hands it to Android's installer,
 * which asks before installing. Blocking calls; use a background thread.
 */
class Updater(private val context: Context) {

    /** This app as installed, with its signatures. */
    @Suppress("DEPRECATION")
    private val installed: PackageInfo =
        context.packageManager.getPackageInfo(context.packageName, PackageManager.GET_SIGNATURES)

    /** The installed version's name, e.g. "1.2.1". */
    val currentVersion: String get() = installed.versionName.orEmpty()

    /** Where the update is downloaded: shared storage, which the installer can read. */
    private val dir: File
        get() = File(context.getExternalFilesDir(null) ?: throw IOException("no storage for the download"), "update")

    /** Deletes a downloaded update, once installed or no longer wanted. */
    fun cleanUp() {
        context.getExternalFilesDir(null)?.let { File(it, "update").deleteRecursively() }
    }

    /** The latest release; throws [IOException] when GitHub cannot be asked. */
    fun latest(): Release {
        val json = fetch(LATEST_URL) { it.inputStream.bufferedReader().readText() }
        return parseRelease(json) ?: throw IOException("the latest release has no APK")
    }

    /**
     * Downloads [release]'s APK, calling [onProgress] with the percentage
     * done, and checks it. Returns the file, or throws [IOException].
     */
    fun download(release: Release, onProgress: (Int) -> Unit): File {
        dir.deleteRecursively()
        dir.mkdirs()
        val file = File(dir, "SonosDisplay-${release.version}.apk")
        fetch(release.apkUrl) { conn ->
            val total = conn.contentLength.toLong().takeIf { it > 0 } ?: release.apkBytes
            conn.inputStream.use { input ->
                file.outputStream().use { output ->
                    val buffer = ByteArray(64 * 1024)
                    var done = 0L
                    var shown = -1
                    while (true) {
                        val n = input.read(buffer)
                        if (n < 0) break
                        output.write(buffer, 0, n)
                        done += n
                        val percent = if (total > 0) (done * 100 / total).toInt() else 0
                        if (percent != shown) {
                            shown = percent
                            onProgress(percent)
                        }
                    }
                }
            }
        }
        check(file)
        return file
    }

    /** Opens Android's installer for [apk], which asks before installing it over this app. */
    fun install(apk: File) {
        val uri = if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N) {
            Uri.fromFile(apk)
        } else {
            FileProvider.getUriForFile(context, "${context.packageName}.updates", apk)
        }
        @Suppress("DEPRECATION")
        val intent = Intent(Intent.ACTION_INSTALL_PACKAGE)
            .setDataAndType(uri, APK_TYPE)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
        context.startActivity(intent)
    }

    /** Throws [IOException] unless [apk] is this app, newer than the installed one and signed with its key. */
    @Suppress("DEPRECATION")
    private fun check(apk: File) {
        val info = context.packageManager.getPackageArchiveInfo(apk.path, PackageManager.GET_SIGNATURES)
            ?: throw IOException("the download is not an app")
        if (info.packageName != context.packageName) throw IOException("the download is another app")
        if (info.versionCode <= installed.versionCode) throw IOException("the download is not newer")
        val signed = info.signatures?.toSet().orEmpty()
        if (signed.isEmpty() || signed != installed.signatures?.toSet()) {
            throw IOException("the download is not signed with this app's key")
        }
    }

    /** Reads [url] with [read], closing the connection after. */
    private fun <T> fetch(url: String, read: (HttpURLConnection) -> T): T {
        val conn = open(url)
        try {
            return read(conn)
        } finally {
            conn.disconnect()
        }
    }

    /** An HTTPS connection to [url], following redirects with the same trust. */
    private fun open(url: String): HttpURLConnection {
        var target = url
        repeat(MAX_REDIRECTS) {
            val conn = URL(target).openConnection() as HttpsURLConnection
            conn.sslSocketFactory = socketFactory
            conn.instanceFollowRedirects = false
            conn.connectTimeout = TIMEOUT_MS
            conn.readTimeout = TIMEOUT_MS
            conn.setRequestProperty("User-Agent", "SonosDisplay")
            conn.setRequestProperty("Accept", "application/vnd.github+json, application/octet-stream")
            when (val code = conn.responseCode) {
                in 200..299 -> return conn
                in 300..399 -> {
                    target = conn.getHeaderField("Location") ?: throw IOException("redirect without a target")
                    conn.disconnect()
                    if (!target.startsWith("https://")) throw IOException("redirect away from HTTPS")
                }
                else -> {
                    conn.disconnect()
                    throw IOException("GitHub answered $code")
                }
            }
        }
        throw IOException("too many redirects")
    }

    /**
     * Trusts the system's certificates and also ISRG Root X1, which GitHub's
     * downloads rely on and Android before 7.1 does not have.
     */
    private val socketFactory: SSLSocketFactory by lazy {
        val root = context.resources.openRawResource(R.raw.isrg_root_x1).use {
            CertificateFactory.getInstance("X.509").generateCertificate(it) as X509Certificate
        }
        val trust = AddedRootTrust(trustManager(null), trustManager(root))
        SSLContext.getInstance("TLS").apply { init(null, arrayOf(trust), null) }.socketFactory
    }

    /** Trusts the system's certificates, then [extra]'s root as well. */
    private class AddedRootTrust(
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

    companion object {
        private const val LATEST_URL = "https://api.github.com/repos/freand76/sonos-display/releases/latest"
        private const val APK_TYPE = "application/vnd.android.package-archive"
        private const val MAX_REDIRECTS = 5
        private const val TIMEOUT_MS = 20_000

        /** The trust in [root] alone, or the system's with null. */
        private fun trustManager(root: X509Certificate?): X509TrustManager {
            val store = root?.let {
                KeyStore.getInstance(KeyStore.getDefaultType()).apply {
                    load(null, null)
                    setCertificateEntry("root", it)
                }
            }
            val factory = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm())
            factory.init(store)
            return factory.trustManagers.filterIsInstance<X509TrustManager>().first()
        }

        /** The release in GitHub's answer for a release, or null when it has no APK. */
        fun parseRelease(json: String): Release? {
            val release = JSONObject(json)
            val assets = release.optJSONArray("assets") ?: return null
            for (i in 0 until assets.length()) {
                val asset = assets.getJSONObject(i)
                if (asset.optString("name").endsWith(".apk")) {
                    return Release(
                        version = release.optString("tag_name").removePrefix("v"),
                        apkUrl = asset.getString("browser_download_url"),
                        apkBytes = asset.optLong("size"),
                    )
                }
            }
            return null
        }

        /**
         * True when version [candidate] is newer than [current]. Versions are
         * compared by their numbers; a build with a suffix, such as
         * "1.2.1-dev", comes before its release, and one without numbers,
         * such as "dev", before every release.
         */
        fun isNewer(candidate: String, current: String): Boolean {
            val a = numbers(candidate) ?: return false
            val b = numbers(current) ?: return true
            for (i in 0 until maxOf(a.size, b.size)) {
                val x = a.getOrElse(i) { 0 }
                val y = b.getOrElse(i) { 0 }
                if (x != y) return x > y
            }
            return suffixed(current) && !suffixed(candidate)
        }

        private fun numbers(version: String): List<Int>? =
            Regex("""^\d+(\.\d+)*""").find(version)?.value?.split('.')?.map { it.toInt() }

        private fun suffixed(version: String) = Regex("""^\d+(\.\d+)*$""").find(version) == null
    }
}
