package app.fotela.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import uniffi.fotela_app_core.ContentHasher
import uniffi.fotela_app_core.CoreException
import uniffi.fotela_app_core.apiVersions
import uniffi.fotela_app_core.checkServerAddress

class CoreTest {
    @Test
    fun `the core answers`() {
        assertEquals(listOf(1u), apiVersions())
    }

    @Test
    fun `bytes cross into the core unchanged`() {
        val hasher = ContentHasher()
        hasher.update("abc".toByteArray())
        assertEquals("6437b3ac38465133ffb63b75273a8db548c558465d79db03fd359c6cd5bd9d85", hasher.finish())
    }

    @Test
    fun `an error of the core is an exception with its reason`() {
        checkServerAddress("http://192.168.1.10:8470")
        val refused = assertThrows(CoreException::class.java) { checkServerAddress("http://example.com") }
        assert(refused.message!!.contains("https://")) { refused.message!! }
    }
}
