package io.github.sinan234.vaaniq

import android.content.Intent
import android.speech.RecognitionService
import android.speech.SpeechRecognizer

/**
 * Recognition endpoint required by the assistant role. Vaaniq's own
 * session uses the on-device recognizer directly; external callers get
 * an honest error instead of a fake transcript.
 */
public class VaaniqRecognitionService : RecognitionService() {
    override fun onStartListening(recognizerIntent: Intent?, listener: Callback?) {
        listener?.error(SpeechRecognizer.ERROR_CLIENT)
    }

    override fun onCancel(listener: Callback?) = Unit

    override fun onStopListening(listener: Callback?) = Unit
}
