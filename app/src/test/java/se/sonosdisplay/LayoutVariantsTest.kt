package se.sonosdisplay

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** The app finds its views by id, so a view missing from one variant of a layout crashes it there. */
class LayoutVariantsTest {
    private val res = File("src/main/res")
    private val parts = Regex("""@\+id/\w+|layout="@layout/\w+"""")

    private fun partsOf(file: File) = parts.findAll(file.readText()).map { it.value }.toSortedSet()

    @Test
    fun `layout variants hold the same views as the default layout`() {
        val variants = res.listFiles { f -> f.isDirectory && f.name.startsWith("layout-") }.orEmpty()
            .flatMap { it.listFiles().orEmpty().toList() }
        assertTrue("no layout variants found in ${res.absolutePath}", variants.isNotEmpty())
        for (variant in variants) {
            val default = File(res, "layout/${variant.name}")
            assertEquals("${variant.parentFile?.name}/${variant.name}", partsOf(default), partsOf(variant))
        }
    }
}
