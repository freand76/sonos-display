package se.sonosdisplay

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdaterTest {

    @Test
    fun readsTheReleaseApk() {
        val json = """
            {"tag_name": "v1.3.0", "name": "Sonos Display 1.3.0", "assets": [
              {"name": "notes.txt", "browser_download_url": "https://example.com/notes.txt", "size": 10},
              {"name": "SonosDisplay-1.3.0.apk", "size": 2294672,
               "browser_download_url": "https://github.com/x/y/releases/download/v1.3.0/SonosDisplay-1.3.0.apk"}
            ]}
        """.trimIndent()
        assertEquals(
            Release("1.3.0", "https://github.com/x/y/releases/download/v1.3.0/SonosDisplay-1.3.0.apk", 2294672),
            Updater.parseRelease(json),
        )
    }

    @Test
    fun aReleaseWithoutApkIsNone() {
        assertNull(Updater.parseRelease("""{"tag_name": "v1.3.0", "assets": []}"""))
        assertNull(Updater.parseRelease("""{"tag_name": "v1.3.0"}"""))
    }

    @Test
    fun comparesVersionsByTheirNumbers() {
        assertTrue(Updater.isNewer("1.2.1", "1.2.0"))
        assertTrue(Updater.isNewer("1.10.0", "1.9.3"))
        assertTrue(Updater.isNewer("2.0", "1.9.9"))
        assertFalse(Updater.isNewer("1.2.1", "1.2.1"))
        assertFalse(Updater.isNewer("1.2.0", "1.2.1"))
        assertFalse(Updater.isNewer("1.2", "1.2.0"))
    }

    @Test
    fun aReleaseIsNewerThanItsDevBuild() {
        assertTrue(Updater.isNewer("1.2.1", "1.2.1-dev"))
        assertFalse(Updater.isNewer("1.2.0", "1.2.1-dev"))
        assertTrue(Updater.isNewer("1.2.1", "dev-abc1234"))
        assertFalse(Updater.isNewer("nightly", "1.2.1"))
    }
}
