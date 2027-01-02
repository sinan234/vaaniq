package io.github.sinan234.vaaniq

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent as AndroidIntent
import android.net.Uri
import android.util.Log
import androidx.core.net.toUri

/**
 * Typed-action execution on Android. Call = ACTION_DIAL (user presses call;
 * no CALL_PHONE permission). SMS/email = compose drafts, never auto-send.
 */
public class AndroidActionExecutor(
    private val context: Context,
    private val data: VaaniqData,
) : ActionExecutor {
    private val contacts: AndroidActionContacts = AndroidActionContacts(context)
    private val tasks: AndroidActionTasks = AndroidActionTasks(context, data, contacts)
    private val system: AndroidActionSystem = AndroidActionSystem(context)

    override fun execute(intent: Intent): ExecResult = when (intent) {
        is Intent.OpenGmail ->
            if (openGmail(context)) {
                ExecResult.Success("Opening Gmail. I'm still listening — tell me what to do.")
            } else {
                ExecResult.Failure("I couldn't open Gmail on this phone.")
            }
        is Intent.DraftEmail ->
            if (openGmailDraft(context, intent.to, intent.subject, intent.body)) {
                ExecResult.Success("Gmail draft open to ${intent.to}. Review it, then send when ready. I'm still listening.")
            } else {
                ExecResult.Failure("I couldn't open a mail draft on this phone.")
            }
        is Intent.CallContact -> call(intent)
        is Intent.SmsDraft -> sms(intent)
        is Intent.OpenApp -> tasks.openApp(intent)
        is Intent.ListApps -> tasks.listApps()
        is Intent.WhatsAppDraft -> tasks.whatsApp(intent)
        is Intent.SetAlarm -> tasks.alarm(intent)
        is Intent.SetTimer -> tasks.timer(intent)
        is Intent.Directions -> tasks.directions(intent)
        is Intent.Flashlight -> system.flashlight(intent)
        is Intent.Volume -> system.volume(intent)
        is Intent.WebSearch -> system.webSearch(intent)
        is Intent.ShareText -> system.share(intent)
        is Intent.AccessibilityCommand ->
            VaaniqAccessibilityService.instance?.perform(intent, data)
                ?: ExecResult.Failure(VaaniqAccessibilityService.CONSENT_MESSAGE)
        is Intent.OpenUrl ->
            if (openHttps(context, intent.url)) {
                ExecResult.Success("Opening ${intent.url.removePrefix("https://")}. I'm still listening.")
            } else {
                ExecResult.Failure("I couldn't open that link safely.")
            }
        else -> ExecResult.Failure("I can't do that action yet.")
    }

    private fun call(intent: Intent.CallContact): ExecResult {
        val who = intent.who.trim()
        if (IntentRouter.isPhoneNumber(who)) return dial(who, who)
        return when (val found = contacts.resolveContact(who)) {
            is ContactLookup.Found -> dial(found.option.number, found.option.name)
            is ContactLookup.Ambiguous -> ExecResult.Ambiguous(
                prompt = "I found ${found.options.size} people matching $who: " +
                    found.options.joinToString(", ") { it.name } + ". Which one should I call?",
                options = found.options,
                pending = intent,
            )
            ContactLookup.NoPermission -> ExecResult.Failure(
                "I need contacts permission to find $who. Allow contacts, or say the number instead.",
                needsContactsPermission = true,
            )
            ContactLookup.NotFound -> ExecResult.Failure(
                "I couldn't find $who in your contacts. Say the number, or check the name.",
            )
        }
    }

    private fun dial(number: String, label: String): ExecResult {
        val intent = AndroidIntent(AndroidIntent.ACTION_DIAL, "tel:${Uri.encode(number)}".toUri())
            .addFlags(AndroidIntent.FLAG_ACTIVITY_NEW_TASK)
        return try {
            context.startActivity(intent)
            ExecResult.Success("Dialer open for $label. Press call when ready. I'm still listening.")
        } catch (e: ActivityNotFoundException) {
            Log.w("Vaaniq", "No dialer", e)
            ExecResult.Failure("There's no dialer app on this phone.")
        } catch (e: SecurityException) {
            Log.w("Vaaniq", "Dial blocked", e)
            ExecResult.Failure("The dialer was blocked on this phone.")
        }
    }

    private fun sms(intent: Intent.SmsDraft): ExecResult {
        val who = intent.who.trim()
        if (IntentRouter.isPhoneNumber(who)) return smsTo(who, who, intent.body)
        return when (val found = contacts.resolveContact(who)) {
            is ContactLookup.Found -> smsTo(found.option.number, found.option.name, intent.body)
            is ContactLookup.Ambiguous -> ExecResult.Ambiguous(
                prompt = "I found ${found.options.size} people matching $who: " +
                    found.options.joinToString(", ") { it.name } + ". Which one should I text?",
                options = found.options,
                pending = intent,
            )
            ContactLookup.NoPermission -> ExecResult.Failure(
                "I need contacts permission to find $who. Allow contacts, or say the number instead.",
                needsContactsPermission = true,
            )
            ContactLookup.NotFound -> ExecResult.Failure(
                "I couldn't find $who in your contacts. Say the number, or check the name.",
            )
        }
    }

    private fun smsTo(number: String, label: String, body: String): ExecResult {
        val intent = AndroidIntent(AndroidIntent.ACTION_SENDTO, "smsto:${Uri.encode(number)}".toUri()).apply {
            putExtra("sms_body", body)
            addFlags(AndroidIntent.FLAG_ACTIVITY_NEW_TASK)
        }
        return try {
            context.startActivity(intent)
            ExecResult.Success("Message draft open for $label. Review it, then send when ready. I'm still listening.")
        } catch (e: ActivityNotFoundException) {
            Log.w("Vaaniq", "No SMS app", e)
            ExecResult.Failure("There's no messaging app on this phone.")
        } catch (e: SecurityException) {
            Log.w("Vaaniq", "SMS blocked", e)
            ExecResult.Failure("Messaging was blocked on this phone.")
        }
    }

}
