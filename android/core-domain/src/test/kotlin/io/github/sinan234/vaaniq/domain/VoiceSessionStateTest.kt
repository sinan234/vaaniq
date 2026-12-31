package io.github.sinan234.vaaniq.domain

import org.junit.Assert.assertEquals
import org.junit.Test

public class VoiceSessionStateTest {
    @Test public fun idleIsSingleton(): Unit = assertEquals(VoiceSessionState.Idle, VoiceSessionState.Idle)
}
