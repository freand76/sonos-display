package se.sonosdisplay

import org.junit.Assert.assertEquals
import org.junit.Test

/** The order the cover folder's images are shown in. */
class ImageOrderTest {

    private val names = listOf("c.jpg", "A.jpg", "b.png")

    @Test
    fun startsWithTheFirstByName() {
        assertEquals(listOf("A.jpg", "b.png", "c.jpg"), IdleCovers.inNameOrder(names, null))
    }

    @Test
    fun goesOnAfterTheLastShownAndWrapsAround() {
        assertEquals(listOf("c.jpg", "A.jpg", "b.png"), IdleCovers.inNameOrder(names, "b.png"))
        assertEquals(listOf("A.jpg", "b.png", "c.jpg"), IdleCovers.inNameOrder(names, "c.jpg"))
    }

    @Test
    fun keepsItsPlaceWhenTheLastShownIsGone() {
        assertEquals(listOf("c.jpg", "A.jpg", "b.png"), IdleCovers.inNameOrder(names, "bb.jpg"))
    }
}
