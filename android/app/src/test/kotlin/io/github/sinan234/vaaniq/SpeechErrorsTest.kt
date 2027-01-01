package io.github.sinan234.vaaniq

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

public class SpeechErrorsTest {
    @Test
    public fun error13IsHumanAndActionable() {
        val message = SpeechErrors.human(13, "en-IN")
        assertTrue(message.contains("voice pack"))
        assertFalse(message.contains("13"))
    }

    @Test
    public fun everyErrorCodeIsHuman() {
        for (code in 1..13) {
            val message = SpeechErrors.human(code, "en-IN")
            assertTrue(message.isNotBlank())
            assertFalse(message.contains("Speech error"))
        }
        assertTrue(SpeechErrors.human(999, "en-IN").isNotBlank())
    }

    @Test
    public fun exactPackMatchOnly() {
        assertTrue(SpeechErrors.isInstalled(listOf("en-IN"), "en-IN"))
        assertTrue(SpeechErrors.isInstalled(listOf("en_IN"), "en-IN"))
        assertFalse(SpeechErrors.isInstalled(listOf("en-US"), "en-IN"))
        assertFalse(SpeechErrors.isInstalled(listOf("en"), "en-IN"))
        assertEquals("en-in", SpeechErrors.normalize("en_IN"))
    }
}
