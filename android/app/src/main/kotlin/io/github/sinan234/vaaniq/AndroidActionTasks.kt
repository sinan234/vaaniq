package io.github.sinan234.vaaniq

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent as AndroidIntent
import android.net.Uri
import android.provider.AlarmClock
import android.util.Log
import androidx.core.net.toUri

/**
 * Generic app catalog + Tier-2 task intents (P2/P3). Catalog comes from
 * the launcher <queries> intent, so every launcher-visible app is
 * openable by name without QUERY_ALL_PACKAGES.
 */
internal class AndroidActionTasks(
    private val context: Context,
    private val data: VaaniqData,
    private val contacts: AndroidActionContacts,
) {
    internal fun catalog(): List<AppEntry> {
        val query = AndroidIntent(AndroidIntent.ACTION_MAIN)
            .addCategory(AndroidIntent.CATEGORY_LAUNCHER)
        return context.packageManager.queryIntentActivities(query, 0)
            .map {
                AppEntry(
                    it.loadLabel(context.packageManager).toString(),
                    it.activityInfo.packageName,
                )
            }
            .distinctBy { it.packageName + "|" + it.label }
            .sortedBy { it.label.lowercase() }
    }

    internal fun openApp(intent: Intent.OpenApp): ExecResult {
        if (intent.packageName.isNotBlank()) {
            return launch(intent.packageName, intent.app)
        }
        return when (
            val match = AppMatcher.match(
                intent.app, catalog(), data.taughtAliases(), data.rememberedApps(),
            )
        ) {
            is AppMatch.Found -> launch(match.entry.packageName, match.entry.label)
            is AppMatch.Ambiguous -> ExecResult.Ambiguous(
                prompt = "Which one: " + match.options.joinToString(", ") { it.label } + "?",
                options = match.options.map { ContactOption(it.label, it.packageName) },
                pending = intent,
            )
            AppMatch.NotFound -> ExecResult.Failure(
                "I couldn't find an app called ${intent.app}. Say list apps to hear what's installed.",
            )
        }
    }

    private fun launch(packageName: String, label: String): ExecResult {
        val launch = context.packageManager.getLaunchIntentForPackage(packageName)
            ?: return ExecResult.Failure("$label isn't installed on this phone.")
        return try {
            context.startActivity(launch.addFlags(AndroidIntent.FLAG_ACTIVITY_NEW_TASK))
            ExecResult.Success("$label is open. I'm still listening.")
        } catch (e: ActivityNotFoundException) {
            Log.w("Vaaniq", "App launch failed", e)
            ExecResult.Failure("I couldn't open $label on this phone.")
        } catch (e: SecurityException) {
            Log.w("Vaaniq", "App launch blocked", e)
            ExecResult.Failure("Opening $label was blocked on this phone.")
        }
    }

    internal fun listApps(): ExecResult {
        val apps = catalog()
        if (apps.isEmpty()) return ExecResult.Failure("I can't see any apps on this phone.")
        val names = apps.take(12).joinToString(", ") { it.label }
        return ExecResult.Success(
            "You have ${apps.size} apps. For example: $names. Say open, then the app name.",
        )
    }

    internal fun whatsApp(intent: Intent.WhatsAppDraft): ExecResult {
        val who = intent.who.trim()
        if (IntentRouter.isPhoneNumber(who)) return whatsAppTo(who, who, intent.body)
        return when (val found = contacts.resolveContact(who)) {
            is ContactLookup.Found -> whatsAppTo(found.option.number, found.option.name, intent.body)
            is ContactLookup.Ambiguous -> ExecResult.Ambiguous(
                prompt = "I found ${found.options.size} people matching $who: " +
                    found.options.joinToString(", ") { it.name } + ". Which one?",
                options = found.options,
                pending = intent,
            )
            ContactLookup.NoPermission -> ExecResult.Failure(
                "I need contacts permission to find $who. Allow contacts, or say the number.",
                needsContactsPermission = true,
            )
            ContactLookup.NotFound -> ExecResult.Failure(
                "I couldn't find $who in your contacts. Say the number, or check the name.",
            )
        }
    }

    private fun whatsAppTo(number: String, label: String, body: String): ExecResult {
        val rawDigits = number.filter { it.isDigit() }
        val digits = when {
            rawDigits.length == 10 -> "91$rawDigits"
            rawDigits.length == 11 && rawDigits.startsWith("0") -> "91" + rawDigits.drop(1)
            else -> rawDigits
        }
        val uri = "https://wa.me/$digits" +
            if (body.isBlank()) "" else "?text=${Uri.encode(body)}"
        val intent = AndroidIntent(AndroidIntent.ACTION_VIEW, uri.toUri())
            .setPackage("com.whatsapp")
            .addFlags(AndroidIntent.FLAG_ACTIVITY_NEW_TASK)
        return try {
            context.startActivity(intent)
            ExecResult.Success(
                "WhatsApp chat open for $label. Review it, then tap send. I'm still listening.",
            )
        } catch (e: ActivityNotFoundException) {
            Log.w("Vaaniq", "WhatsApp not installed", e)
            ExecResult.Failure("WhatsApp isn't installed on this phone.")
        } catch (e: SecurityException) {
            Log.w("Vaaniq", "WhatsApp blocked", e)
            ExecResult.Failure("WhatsApp was blocked on this phone.")
        }
    }

    internal fun alarm(intent: Intent.SetAlarm): ExecResult = start(
        AndroidIntent(AlarmClock.ACTION_SET_ALARM)
            .putExtra(AlarmClock.EXTRA_HOUR, intent.hour)
            .putExtra(AlarmClock.EXTRA_MINUTES, intent.minute)
            .putExtra(AlarmClock.EXTRA_MESSAGE, intent.label)
            .putExtra(AlarmClock.EXTRA_SKIP_UI, true),
        "Alarm set for ${intent.hour}:${intent.minute.toString().padStart(2, '0')}.",
        "There's no clock app to set an alarm.",
    )

    internal fun timer(intent: Intent.SetTimer): ExecResult = start(
        AndroidIntent(AlarmClock.ACTION_SET_TIMER)
            .putExtra(AlarmClock.EXTRA_LENGTH, intent.seconds)
            .putExtra(AlarmClock.EXTRA_MESSAGE, intent.label)
            .putExtra(AlarmClock.EXTRA_SKIP_UI, true),
        "Timer set for ${intent.seconds} seconds.",
        "There's no clock app to set a timer.",
    )

    internal fun directions(intent: Intent.Directions): ExecResult = start(
        AndroidIntent(
            AndroidIntent.ACTION_VIEW,
            "https://www.google.com/maps/dir/?api=1&destination=${Uri.encode(intent.query)}".toUri(),
        ),
        "Directions to ${intent.query} are open. I'm still listening.",
        "I couldn't open directions on this phone.",
    )

    private fun start(intent: AndroidIntent, success: String, failure: String): ExecResult =
        try {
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
