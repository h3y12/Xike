package com.hzy.xike

import java.io.IOException
import org.junit.Assert.*
import org.junit.Test

class AndroidUpdateTest {
    private fun release(v: String) = mapOf(v to setOf(AndroidUpdate.apkUrl(v)))

    @Test fun comparesNumbersAndRejectsUnexpectedAssets() {
        assertEquals("1.3.10", AndroidUpdate.check("1.3.5") { release("1.3.10") + release("1.3.9") })
        assertNull(AndroidUpdate.check("1.3.5") { release("1.3.5") })
        assertNull(AndroidUpdate.check("1.3.5") { release("1.3.4") })
        assertThrows(IllegalStateException::class.java) {
            AndroidUpdate.check("1.3.5") { mapOf("1.3.6" to setOf("https://example.org/file.apk")) }
        }
    }

    @Test fun threeAttemptsIncludingFirst() {
        var calls = 0
        assertThrows(IOException::class.java) {
            AndroidUpdate.check("1.3.5") { calls++; throw IOException() }
        }
        assertEquals(3, calls)
        calls = 0
        assertEquals("1.4.0", AndroidUpdate.check("1.3.5") {
            if (++calls == 1) throw IOException()
            release("1.4.0")
        })
        assertEquals(2, calls)
    }
}
