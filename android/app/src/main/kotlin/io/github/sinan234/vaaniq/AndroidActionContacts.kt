package io.github.sinan234.vaaniq

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.provider.ContactsContract
import android.util.Log
import androidx.core.content.ContextCompat

/** Outcome of resolving a spoken name against the contacts provider. */
internal sealed interface ContactLookup {
    data class Found(val option: ContactOption) : ContactLookup
    data class Ambiguous(val options: List<ContactOption>) : ContactLookup
    data object NoPermission : ContactLookup
    data object NotFound : ContactLookup
}

/**
 * Contacts-provider lookup for [AndroidActionExecutor]: permission gate,
 * provider-side filtered queries with a hard row cap, and exact/contains
 * name classification. Split out of the executor; behaviour is unchanged.
 */
internal class AndroidActionContacts(private val context: Context) {
    internal fun resolveContact(who: String): ContactLookup {
        val permitted = ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CONTACTS) ==
            PackageManager.PERMISSION_GRANTED
        return if (permitted) queryContact(who) else ContactLookup.NoPermission
    }

    private fun queryContact(who: String): ContactLookup {
        val needle = who.lowercase().trim()
        // Provider-side filtering with a hard row cap: never scan the whole
        // phone table into memory. Exact name first, then contains.
        val tokens = needle.split(" ").filter { it.length > 2 && it !in STOP_TOKENS }
        val searchTerm = tokens.maxByOrNull { it.length } ?: needle
        val collected = mutableListOf<ContactOption>()
        val matches = try {
            queryPhones(
                selection = "${ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME} = ? COLLATE NOCASE",
                args = arrayOf(who.trim()),
                into = collected,
            )
            if (collected.isEmpty()) {
                queryPhones(
                    selection = "${ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME} LIKE ? ESCAPE '\\'",
                    args = arrayOf("%" + escapeLike(searchTerm) + "%"),
                    into = collected,
                )
            }
            collected
        } catch (e: SecurityException) {
            Log.w("Vaaniq", "Contacts query blocked", e)
            null
        }
        return if (matches == null) ContactLookup.NoPermission else classifyContact(matches, who, needle)
    }

    private fun classifyContact(matches: List<ContactOption>, who: String, needle: String): ContactLookup {
        val filtered = matches.filter { nameMatches(it.name.lowercase(), needle) }
            .distinctBy { it.name.lowercase() to it.number }
        val exact = filtered.filter { it.name.equals(who, ignoreCase = true) }
        val pool = exact.ifEmpty { filtered }
        // One person with several numbers is still a choice; collapse same name+number only.
        return when {
            pool.isEmpty() -> ContactLookup.NotFound
            pool.size == 1 -> ContactLookup.Found(pool.first())
            else -> ContactLookup.Ambiguous(pool.take(MAX_CHOICES))
        }
    }

    private fun queryPhones(selection: String, args: Array<String>, into: MutableList<ContactOption>) {
        val bundle = android.os.Bundle().apply {
            putString(android.content.ContentResolver.QUERY_ARG_SQL_SELECTION, selection)
            putStringArray(android.content.ContentResolver.QUERY_ARG_SQL_SELECTION_ARGS, args)
            putInt(android.content.ContentResolver.QUERY_ARG_LIMIT, MAX_CONTACT_ROWS)
        }
        context.contentResolver.query(
            ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
            arrayOf(
                ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
                ContactsContract.CommonDataKinds.Phone.NUMBER,
            ),
            bundle, null,
        )?.use { cursor ->
            val nameIdx = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME)
            val numberIdx = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.NUMBER)
            while (cursor.moveToNext() && into.size < MAX_CONTACT_ROWS) {
                val name = cursor.getString(nameIdx)
                val number = cursor.getString(numberIdx)
                if (name != null && number != null) into.add(ContactOption(name, number))
            }
        }
    }

    private fun escapeLike(value: String): String =
        value.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_")

    private fun nameMatches(name: String, needle: String): Boolean {
        if (name.contains(needle)) return true
        // "call my brother Aman" / "call Aman Nizar" — any significant token match.
        val tokens = needle.split(" ").filter { it.length > 2 && it !in STOP_TOKENS }
        return tokens.isNotEmpty() && tokens.all { name.contains(it) }
    }

    private companion object {
        const val MAX_CONTACT_ROWS: Int = 25
        const val MAX_CHOICES: Int = 4
        val STOP_TOKENS: Set<String> = setOf("my", "the", "brother", "sister")
    }
}
