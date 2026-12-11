package dev.phonemcp.connectors.messages

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.SystemClock
import android.provider.ContactsContract
import androidx.core.content.ContextCompat
import dev.phonemcp.core.util.PhoneNumbers

/** Resolves phone numbers to contact names (when READ_CONTACTS is granted) with a small cache. */
internal class ContactResolver(private val context: Context) {
    private data class Entry(val name: String?, val at: Long)

    private val cache = object : LinkedHashMap<String, Entry>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Entry>) = size > 500
    }

    fun canRead(): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED

    fun nameFor(address: String): String? {
        if (address.isBlank() || !PhoneNumbers.looksLikePhoneNumber(address) || !canRead()) return null
        val now = SystemClock.elapsedRealtime()
        synchronized(cache) {
            cache[address]?.takeIf { now - it.at < CACHE_TTL_MS }?.let { return it.name }
        }
        val name = runCatching {
            val uri = Uri.withAppendedPath(ContactsContract.PhoneLookup.CONTENT_FILTER_URI, Uri.encode(address))
            context.contentResolver.query(uri, arrayOf(ContactsContract.PhoneLookup.DISPLAY_NAME), null, null, null)
                ?.use { cursor -> if (cursor.moveToFirst()) cursor.getString(0) else null }
        }.getOrNull()
        synchronized(cache) { cache[address] = Entry(name, now) }
        return name
    }

    /** Contacts whose name or number matches [query]. Empty when READ_CONTACTS is not granted. */
    fun search(query: String, limit: Int = 10): List<ContactMatch> {
        if (query.isBlank() || !canRead()) return emptyList()
        val uri = Uri.withAppendedPath(ContactsContract.CommonDataKinds.Phone.CONTENT_FILTER_URI, Uri.encode(query.trim()))
        val projection = arrayOf(
            ContactsContract.CommonDataKinds.Phone.CONTACT_ID,
            ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
            ContactsContract.CommonDataKinds.Phone.NUMBER,
            ContactsContract.CommonDataKinds.Phone.TYPE,
            ContactsContract.CommonDataKinds.Phone.LABEL,
        )
        val byContact = LinkedHashMap<Long, Pair<String, MutableList<ContactNumber>>>()
        runCatching {
            context.contentResolver.query(uri, projection, null, null, null)?.use { c ->
                while (c.moveToNext()) {
                    val id = c.getLong(0)
                    val name = c.getString(1) ?: continue
                    val number = c.getString(2) ?: continue
                    val type = ContactsContract.CommonDataKinds.Phone.getTypeLabel(
                        context.resources,
                        c.getInt(3),
                        c.getString(4),
                    )?.toString()
                    val entry = byContact.getOrPut(id) { name to mutableListOf() }
                    if (entry.second.none { PhoneNumbers.matches(it.number, number) }) {
                        entry.second += ContactNumber(number, type)
                    }
                }
            }
        }
        return byContact.values.take(limit).map { (name, numbers) -> ContactMatch(name, numbers) }
    }

    private companion object {
        const val CACHE_TTL_MS = 10 * 60_000L
    }
}
