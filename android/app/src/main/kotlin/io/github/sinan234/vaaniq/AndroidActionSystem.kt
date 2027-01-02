package io.github.sinan234.vaaniq

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent as AndroidIntent
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.net.Uri
import android.util.Log
import androidx.core.net.toUri

/** System task intents (P3): search/share/flashlight/volume. */
internal class AndroidActionSystem(private val context: Context) {
    internal fun webSearch(intent: Intent.WebSearch): ExecResult = startSystem(
        AndroidIntent(
            AndroidIntent.ACTION_VIEW,
            "https://duckduckgo.com/?q=${Uri.encode(intent.query)}".toUri(),
        ),
        "Search results for ${intent.query} are open. I'm still listening.",
        "I couldn't open search on this phone.",
    )

    internal fun share(intent: Intent.ShareText): ExecResult = startSystem(
        AndroidIntent.createChooser(
            AndroidIntent(AndroidIntent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(AndroidIntent.EXTRA_TEXT, intent.text)
            },
            "Share",
        ),
        "Share sheet open. Pick where it goes. I'm still listening.",
        "I couldn't open sharing on this phone.",
    )

    @Suppress("TooGenericExceptionCaught") // OEM camera services throw arbitrary runtime exceptions
    internal fun flashlight(intent: Intent.Flashlight): ExecResult = try {
        val manager = context.getSystemService(CameraManager::class.java)
        val cameraId = manager.cameraIdList.firstOrNull {
            manager.getCameraCharacteristics(it)
                .get(android.hardware.camera2.CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
        } ?: return ExecResult.Failure("This phone has no flashlight I can use.")
        manager.setTorchMode(cameraId, intent.on)
        ExecResult.Success(if (intent.on) "Flashlight is on." else "Flashlight is off.")
    } catch (e: Exception) {
        Log.w("Vaaniq", "Torch failed", e)
        ExecResult.Failure("I couldn't change the flashlight.")
    }

    internal fun volume(intent: Intent.Volume): ExecResult {
        val audio = context.getSystemService(AudioManager::class.java)
        val adjusted = audio != null && adjustVolume(audio, intent.direction)
        return if (adjusted) {
            ExecResult.Success("Volume ${intent.direction}.")
        } else {
            ExecResult.Failure("I couldn't change the volume.")
        }
    }

    /** True when [direction] is known and was applied to the music stream. */
    private fun adjustVolume(audio: AudioManager, direction: String): Boolean {
        val stream = AudioManager.STREAM_MUSIC
        return when (direction) {
            "up" -> {
                audio.adjustStreamVolume(stream, AudioManager.ADJUST_RAISE, 0)
                true
            }
            "down" -> {
                audio.adjustStreamVolume(stream, AudioManager.ADJUST_LOWER, 0)
                true
            }
            "mute" -> {
                audio.adjustStreamVolume(stream, AudioManager.ADJUST_MUTE, 0)
                true
            }
            "unmute" -> {
                audio.adjustStreamVolume(stream, AudioManager.ADJUST_UNMUTE, 0)
                true
            }
            "max" -> {
                audio.setStreamVolume(stream, audio.getStreamMaxVolume(stream), 0)
                true
            }
            else -> false
        }
    }

    private fun startSystem(
        intent: AndroidIntent,
        success: String,
        failure: String,
    ): ExecResult = try {
        context.startActivity(intent.addFlags(AndroidIntent.FLAG_ACTIVITY_NEW_TASK))
        ExecResult.Success(success)
    } catch (e: ActivityNotFoundException) {
        Log.w("Vaaniq", "No app for task intent", e)
        ExecResult.Failure(failure)
    } catch (e: SecurityException) {
        Log.w("Vaaniq", "Task intent blocked", e)
        ExecResult.Failure(failure)
    }
}
