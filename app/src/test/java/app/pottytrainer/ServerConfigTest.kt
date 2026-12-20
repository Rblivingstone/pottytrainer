package app.pottytrainer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ServerConfigTest {
    @Test fun normalizes() {
        assertEquals("https://potty.example.com", ServerConfig.normalizeUrl(" potty.example.com/ "))
        assertEquals("https://potty.example.com/api", ServerConfig.normalizeUrl("https://potty.example.com/api/"))
        assertEquals("", ServerConfig.normalizeUrl("  "))
    }

    @Test fun onlyHttpsIsValid() {
        assertTrue(ServerConfig.isValidUrl("https://potty.example.com"))
        assertTrue(ServerConfig.isValidUrl("https://potty.example.com:8443/x"))
        assertFalse(ServerConfig.isValidUrl("http://potty.example.com"))
        assertFalse(ServerConfig.isValidUrl("https://bad host"))
    }
}
