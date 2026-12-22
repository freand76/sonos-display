package se.sonosdisplay

import org.junit.Assert.assertEquals
import org.junit.Test

class AlbumThumbsTest {
    private val mb = 1024 * 1024L

    @Test
    fun `covers take at most half of a small memory limit`() {
        assertEquals((48 * mb).toInt(), AlbumThumbs.memoryBytes(96 * mb))
    }

    @Test
    fun `covers take no more than 64 MB when there is plenty`() {
        assertEquals((64 * mb).toInt(), AlbumThumbs.memoryBytes(384 * mb))
        assertEquals((64 * mb).toInt(), AlbumThumbs.memoryBytes(Long.MAX_VALUE))
    }
}
