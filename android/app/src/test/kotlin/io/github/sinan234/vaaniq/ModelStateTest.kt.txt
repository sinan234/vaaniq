package io.github.sinan234.vaaniq

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

public class ModelStateTest {
    @Test public fun percentIsStableAndClamped() {
        assertEquals(0, DownloadProgress.percent(0L, 100L))
        assertEquals(50, DownloadProgress.percent(50L, 100L))
        assertEquals(100, DownloadProgress.percent(200L, 100L))
    }
    @Test public fun progressThrottledNoFlicker() {
        assertFalse(DownloadProgress.shouldEmit(10, 1000L, 10, 2000L))
        assertFalse(DownloadProgress.shouldEmit(10, 1000L, 11, 1100L))
        assertTrue(DownloadProgress.shouldEmit(10, 1000L, 11, 1300L))
        assertTrue(DownloadProgress.shouldEmit(99, 1000L, 100, 1001L))
    }
}
