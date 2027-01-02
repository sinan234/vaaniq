package io.github.sinan234.vaaniq

import android.content.Intent
import android.os.Bundle
import android.service.voice.VoiceInteractionService
import android.service.voice.VoiceInteractionSession
import android.service.voice.VoiceInteractionSessionService

/**
 * Assistant-role entry (P5): when the user chooses Vaaniq as the default
 * assistant, the system gesture/long-press lands here and opens Vaaniq
 * listening. No hotword claim — hardware hotword stays OEM-privileged.
 */
public class VaaniqAssistantService : VoiceInteractionService() {
    override fun onReady() {
        super.onReady()
    }
}

public class VaaniqAssistantSessionService : VoiceInteractionSessionService() {
    override fun onNewSession(args: Bundle?): VoiceInteractionSession =
        VaaniqAssistantSession(this)
}

public class VaaniqAssistantSession(
    service: VaaniqAssistantSessionService,
) : VoiceInteractionSession(service) {
    override fun onShow(args: Bundle?, showFlags: Int) {
        super.onShow(args, showFlags)
        val intent = Intent(context, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            .putExtra(EXTRA_START_LISTENING, true)
        context.startActivity(intent)
        finish()
    }

    public companion object {
        public const val EXTRA_START_LISTENING: String = "vaaniq.startListening"
    }
}
