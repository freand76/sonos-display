package se.sonosdisplay

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.Date

class ExtraRootsTest {

    private val pem = File("src/main/res/raw/extra_roots.pem").readText()
    private val roots = ExtraRoots.parse(pem)

    @Test
    fun readsEveryBundledRoot() {
        assertEquals(Regex("BEGIN CERTIFICATE").findAll(pem).count(), roots.size)
        assertTrue(roots.any { it.subjectX500Principal.name.contains("CN=ISRG Root X1") })
    }

    @Test
    fun bundlesOnlyValidRootCertificates() {
        val now = Date()
        for (root in roots) {
            val name = root.subjectX500Principal.name
            assertEquals("$name is self-issued", root.subjectX500Principal, root.issuerX500Principal)
            root.verify(root.publicKey)
            assertTrue("$name is a CA", root.basicConstraints >= 0)
            assertTrue("$name has expired", root.notAfter.after(now))
        }
    }

    @Test
    fun makesASocketFactory() {
        ExtraRoots.socketFactory(roots)
    }
}
