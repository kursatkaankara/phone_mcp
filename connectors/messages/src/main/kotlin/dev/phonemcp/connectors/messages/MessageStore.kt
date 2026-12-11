package dev.phonemcp.connectors.messages

import android.content.ContentResolver
import android.database.Cursor
import android.net.Uri
import android.provider.Telephony
import dev.phonemcp.core.util.PhoneNumbers
import dev.phonemcp.core.util.TextMatching
import dev.phonemcp.core.util.TimeExpressions

/**
 * Read access to the system SMS/MMS store (the Telephony provider). Google Messages, as the
 * default SMS app, keeps all SMS/MMS there. All functions block: call them off the main thread.
 */
internal class MessageStore(
    private val resolver: ContentResolver,
    private val contacts: ContactResolver,
) {
    internal data class ThreadInfo(
        val id: Long,
        val dateMillis: Long,
        val messageCount: Int,
        val addresses: List<String>,
        val snippet: String?,
    )

    internal data class Filter(
        val query: String? = null,
        val threadIds: Set<Long>? = null,
        val direction: Direction = Direction.ANY,
        val unreadOnly: Boolean = false,
        val sinceMillis: Long? = null,
        val untilMillis: Long? = null,
        val limit: Int = 20,
    )

    // ---------------------------------------------------------------- threads

    fun threads(): List<ThreadInfo> = try {
        threadsFromProvider()
    } catch (e: Exception) {
        // Some OEM builds do not support the conversations?simple=true view.
        threadsByScanning()
    }

    private fun threadsFromProvider(): List<ThreadInfo> {
        val canonical = HashMap<Long, String>()
        resolver.query(CANONICAL_ADDRESSES_URI, arrayOf("_id", "address"), null, null, null)?.use { c ->
            while (c.moveToNext()) canonical[c.getLong(0)] = c.getString(1).orEmpty()
        }
        val projection = arrayOf("_id", "date", "message_count", "recipient_ids", "snippet")
        val cursor = resolver.query(CONVERSATIONS_URI, projection, null, null, "date DESC")
            ?: throw IllegalStateException("Conversations query returned null")
        return cursor.use { c ->
            buildList {
                while (c.moveToNext()) {
                    val count = c.getInt(2)
                    if (count <= 0) continue
                    val addresses = c.getString(3).orEmpty().split(' ')
                        .mapNotNull { it.trim().toLongOrNull() }
                        .mapNotNull { canonical[it] }
                        .filter { it.isNotBlank() }
                    add(ThreadInfo(c.getLong(0), c.getLong(1), count, addresses, c.getString(4)))
                }
            }
        }
    }

    private fun threadsByScanning(): List<ThreadInfo> {
        data class Acc(var date: Long, var count: Int, val addresses: LinkedHashSet<String>, var snippet: String?)

        val acc = LinkedHashMap<Long, Acc>()
        resolver.query(SMS_URI, arrayOf("thread_id", "address", "date", "body"), "type != 3", null, "date DESC")?.use { c ->
            var scanned = 0
            while (c.moveToNext() && scanned++ < SCAN_LIMIT) {
                val entry = acc.getOrPut(c.getLong(0)) { Acc(c.getLong(2), 0, LinkedHashSet(), c.getString(3)) }
                entry.count++
                c.getString(1)?.takeIf { it.isNotBlank() }?.let { entry.addresses += it }
            }
        }
        resolver.query(MMS_URI, arrayOf("_id", "thread_id", "date", "msg_box"), "m_type != 130", null, "date DESC")?.use { c ->
            var scanned = 0
            while (c.moveToNext() && scanned++ < MMS_SCAN_LIMIT) {
                val date = c.getLong(2) * 1000
                val entry = acc.getOrPut(c.getLong(1)) { Acc(date, 0, LinkedHashSet(), null) }
                entry.count++
                if (date > entry.date) entry.date = date
                if (entry.addresses.isEmpty()) entry.addresses += mmsAddresses(c.getLong(0), c.getInt(3) == BOX_INBOX)
            }
        }
        return acc.map { (id, a) -> ThreadInfo(id, a.date, a.count, a.addresses.toList(), a.snippet) }
            .sortedByDescending { it.dateMillis }
    }

    /** Unread incoming messages per thread. */
    fun unreadCounts(): Map<Long, Int> {
        val counts = HashMap<Long, Int>()
        resolver.query(SMS_URI, arrayOf("thread_id"), "read = 0 AND type = 1", null, null)?.use { c ->
            while (c.moveToNext()) {
                val thread = c.getLong(0)
                counts[thread] = (counts[thread] ?: 0) + 1
            }
        }
        resolver.query(MMS_URI, arrayOf("thread_id"), "read = 0 AND msg_box = 1 AND m_type != 130", null, null)?.use { c ->
            while (c.moveToNext()) {
                val thread = c.getLong(0)
                counts[thread] = (counts[thread] ?: 0) + 1
            }
        }
        return counts
    }

    /**
     * Threads that belong to [contact]: a phone number, an alphanumeric sender id (e.g. "AKBANK")
     * or a contact name. Exact number / sender matches win over partial and name matches.
     */
    fun resolveThreads(contact: String, threads: List<ThreadInfo> = threads()): List<ThreadInfo> {
        val exact = threads.filter { t -> t.addresses.any { PhoneNumbers.matches(it, contact) } }
        if (exact.isNotEmpty()) return exact
        val contactNumbers = contacts.search(contact, limit = 20).flatMap { m -> m.numbers.map { it.number } }
        return threads.filter { t ->
            t.addresses.any { address ->
                PhoneNumbers.partialMatch(address, contact) || contactNumbers.any { PhoneNumbers.matches(it, address) }
            }
        }
    }

    fun participants(thread: ThreadInfo): List<Participant> =
        thread.addresses.map { Participant(it, contacts.nameFor(it)) }

    // ---------------------------------------------------------------- messages

    /** Messages of one thread, newest first, strictly older than [beforeMillis]. */
    fun threadMessages(threadId: Long, limit: Int, beforeMillis: Long?): List<MessageItem> =
        search(Filter(threadIds = setOf(threadId), untilMillis = beforeMillis, limit = limit))

    /** Messages matching [filter], newest first. */
    fun search(filter: Filter): List<MessageItem> {
        if (filter.threadIds != null && filter.threadIds.isEmpty()) return emptyList()
        val needle = filter.query?.let(TextMatching::normalize)?.takeIf { it.isNotEmpty() }
        val sms = searchSms(filter, needle)
        val mms = searchMms(filter, needle)
        return (sms + mms).sortedByDescending { it.dateMillis }.take(filter.limit).withContactNames()
    }

    private fun searchSms(filter: Filter, needle: String?): List<MessageItem> {
        val where = mutableListOf<String>()
        val args = mutableListOf<String>()
        when (filter.direction) {
            Direction.ANY -> where += "type != 3"
            Direction.INCOMING -> where += "type = 1"
            Direction.OUTGOING -> where += "type IN (2, 4, 5, 6)"
        }
        if (filter.unreadOnly) where += "read = 0 AND type = 1"
        filter.sinceMillis?.let { where += "date >= ?"; args += it.toString() }
        filter.untilMillis?.let { where += "date < ?"; args += it.toString() }
        filter.threadIds?.let { ids -> where += "thread_id IN (${ids.joinToString(",")})" }

        val out = ArrayList<MessageItem>()
        resolver.query(SMS_URI, SMS_PROJECTION, where.joinToString(" AND "), args.toTypedArray(), "date DESC")?.use { c ->
            var scanned = 0
            while (out.size < filter.limit && scanned++ < SCAN_LIMIT && c.moveToNext()) {
                val body = c.getString(SMS_BODY).orEmpty()
                if (needle != null && !TextMatching.containsNormalized(body, needle)) continue
                out += smsItem(c)
            }
        }
        return out
    }

    private fun searchMms(filter: Filter, needle: String?): List<MessageItem> {
        val where = mutableListOf("m_type != 130")
        val args = mutableListOf<String>()
        when (filter.direction) {
            Direction.ANY -> where += "msg_box != 3"
            Direction.INCOMING -> where += "msg_box = 1"
            Direction.OUTGOING -> where += "msg_box IN (2, 4, 5)"
        }
        if (filter.unreadOnly) where += "read = 0 AND msg_box = 1"
        // MMS dates are stored in seconds.
        filter.sinceMillis?.let { where += "date >= ?"; args += Math.floorDiv(it + 999, 1000L).toString() }
        filter.untilMillis?.let { where += "date < ?"; args += (Math.floorDiv(it - 1, 1000L) + 1).toString() }
        filter.threadIds?.let { ids -> where += "thread_id IN (${ids.joinToString(",")})" }
        if (needle != null) {
            // Match on the text parts first instead of loading every MMS with its parts.
            val ids = mmsIdsContaining(needle)
            if (ids.isEmpty()) return emptyList()
            where += "_id IN (${ids.joinToString(",")})"
        }

        val out = ArrayList<MessageItem>()
        resolver.query(MMS_URI, MMS_PROJECTION, where.joinToString(" AND "), args.toTypedArray(), "date DESC")?.use { c ->
            var scanned = 0
            while (out.size < filter.limit && scanned++ < MMS_SCAN_LIMIT && c.moveToNext()) out += mmsItem(c)
        }
        return out
    }

    private fun mmsIdsContaining(needle: String): Set<Long> {
        val ids = HashSet<Long>()
        runCatching {
            resolver.query(MMS_PART_URI, arrayOf("mid", "text"), "ct = 'text/plain'", null, null)?.use { c ->
                var scanned = 0
                while (ids.size < MAX_MMS_MATCHES && scanned++ < SCAN_LIMIT && c.moveToNext()) {
                    val text = c.getString(1) ?: continue
                    if (TextMatching.containsNormalized(text, needle)) ids += c.getLong(0)
                }
            }
        }
        return ids
    }

    /** Highest SMS and MMS row ids, used as a watermark for new messages. */
    fun latestIds(): Pair<Long, Long> = maxId(SMS_URI) to maxId(MMS_URI)

    /** Incoming messages stored after the given watermark, newest first. */
    fun incomingAfter(smsId: Long, mmsId: Long, limit: Int = 50): List<MessageItem> {
        val out = ArrayList<MessageItem>()
        resolver.query(SMS_URI, SMS_PROJECTION, "_id > ? AND type = 1", arrayOf(smsId.toString()), "date DESC")?.use { c ->
            while (out.size < limit && c.moveToNext()) out += smsItem(c)
        }
        resolver.query(MMS_URI, MMS_PROJECTION, "_id > ? AND msg_box = 1 AND m_type != 130", arrayOf(mmsId.toString()), "date DESC")
            ?.use { c -> while (out.size < limit && c.moveToNext()) out += mmsItem(c) }
        return out.sortedByDescending { it.dateMillis }.withContactNames()
    }

    private fun maxId(uri: Uri): Long =
        resolver.query(uri, arrayOf("_id"), null, null, "_id DESC")?.use { c -> if (c.moveToFirst()) c.getLong(0) else 0L } ?: 0L

    // ---------------------------------------------------------------- attachments

    class Attachment(val contentType: String, val name: String?, val bytes: ByteArray)

    fun attachment(mmsId: Long, partId: Long, maxBytes: Int): Attachment? {
        var contentType: String? = null
        var name: String? = null
        resolver.query(Uri.parse("content://mms/$mmsId/part"), arrayOf("_id", "ct", "name", "fn", "cl"), null, null, null)?.use { c ->
            while (c.moveToNext()) {
                if (c.getLong(0) == partId) {
                    contentType = c.getString(1)
                    name = c.getString(2) ?: c.getString(3) ?: c.getString(4)
                }
            }
        }
        val type = contentType ?: return null
        val bytes = resolver.openInputStream(Uri.parse("content://mms/part/$partId"))?.use { input ->
            val data = input.readNBytesCompat(maxBytes + 1)
            if (data.size > maxBytes) throw IllegalStateException("Attachment is larger than ${maxBytes / 1_000_000} MB")
            data
        } ?: return null
        return Attachment(type, name, bytes)
    }

    // ---------------------------------------------------------------- row mapping

    private fun smsItem(c: Cursor): MessageItem {
        val type = c.getInt(SMS_TYPE)
        val date = c.getLong(SMS_DATE)
        return MessageItem(
            id = "sms:${c.getLong(SMS_ID)}",
            threadId = c.getLong(SMS_THREAD),
            direction = if (type == 1) "incoming" else "outgoing",
            address = c.getString(SMS_ADDRESS).orEmpty(),
            date = TimeExpressions.format(date),
            read = c.getInt(SMS_READ) != 0,
            status = when (type) {
                1 -> "received"
                2 -> "sent"
                3 -> "draft"
                4 -> "sending"
                5 -> "failed"
                6 -> "queued"
                else -> "unknown"
            },
            text = c.getString(SMS_BODY).orEmpty(),
            dateMillis = date,
        )
    }

    private fun mmsItem(c: Cursor): MessageItem {
        val id = c.getLong(MMS_ID)
        val box = c.getInt(MMS_BOX)
        val incoming = box == BOX_INBOX
        val date = c.getLong(MMS_DATE) * 1000
        val parts = mmsParts(id)
        return MessageItem(
            id = "mms:$id",
            threadId = c.getLong(MMS_THREAD),
            direction = if (incoming) "incoming" else "outgoing",
            address = mmsAddresses(id, incoming).joinToString(", "),
            date = TimeExpressions.format(date),
            read = c.getInt(MMS_READ) != 0,
            status = when (box) {
                1 -> "received"
                2 -> "sent"
                3 -> "draft"
                4 -> "sending"
                5 -> "failed"
                else -> "unknown"
            },
            text = parts.text,
            subject = c.getString(MMS_SUBJECT)?.takeIf { it.isNotBlank() },
            attachments = parts.attachments.ifEmpty { null },
            dateMillis = date,
        )
    }

    private class MmsParts(val text: String, val attachments: List<AttachmentInfo>)

    private fun mmsParts(mmsId: Long): MmsParts {
        val texts = mutableListOf<String>()
        val attachments = mutableListOf<AttachmentInfo>()
        resolver.query(Uri.parse("content://mms/$mmsId/part"), arrayOf("_id", "ct", "text", "_data", "name", "fn", "cl"), null, null, null)
            ?.use { c ->
                while (c.moveToNext()) {
                    val partId = c.getLong(0)
                    val type = c.getString(1).orEmpty().lowercase()
                    when {
                        type == "application/smil" -> Unit
                        type == "text/plain" -> {
                            val inline = c.getString(2)
                            val text = if (inline == null && c.getString(3) != null) readPartText(partId) else inline
                            text?.takeIf { it.isNotBlank() }?.let(texts::add)
                        }
                        else -> attachments += AttachmentInfo(partId, type, c.getString(4) ?: c.getString(5) ?: c.getString(6))
                    }
                }
            }
        return MmsParts(texts.joinToString("\n"), attachments)
    }

    private fun readPartText(partId: Long): String? = runCatching {
        resolver.openInputStream(Uri.parse("content://mms/part/$partId"))?.use { it.readNBytesCompat(MAX_TEXT_PART).decodeToString() }
    }.getOrNull()

    /** Sender (incoming) or recipients (outgoing) of an MMS. */
    private fun mmsAddresses(mmsId: Long, incoming: Boolean): List<String> {
        val wanted = if (incoming) setOf(PDU_FROM) else setOf(PDU_TO, PDU_CC, PDU_BCC)
        val result = LinkedHashSet<String>()
        resolver.query(Uri.parse("content://mms/$mmsId/addr"), arrayOf("address", "type"), null, null, null)?.use { c ->
            while (c.moveToNext()) {
                val address = c.getString(0) ?: continue
                if (c.getInt(1) in wanted && address.isNotBlank() && address != INSERT_ADDRESS_TOKEN) result += address
            }
        }
        return result.toList()
    }

    private fun List<MessageItem>.withContactNames(): List<MessageItem> = map { item ->
        val name = item.address.split(", ").mapNotNull { contacts.nameFor(it) }.joinToString(", ").ifEmpty { null }
        if (name == null) item else item.copy(contactName = name)
    }

    private companion object {
        val SMS_URI: Uri = Telephony.Sms.CONTENT_URI
        val MMS_URI: Uri = Telephony.Mms.CONTENT_URI
        val CONVERSATIONS_URI: Uri = Uri.parse("content://mms-sms/conversations?simple=true")
        val CANONICAL_ADDRESSES_URI: Uri = Uri.parse("content://mms-sms/canonical-addresses")
        val MMS_PART_URI: Uri = Uri.parse("content://mms/part")

        val SMS_PROJECTION = arrayOf("_id", "thread_id", "address", "date", "type", "read", "body")
        const val SMS_ID = 0
        const val SMS_THREAD = 1
        const val SMS_ADDRESS = 2
        const val SMS_DATE = 3
        const val SMS_TYPE = 4
        const val SMS_READ = 5
        const val SMS_BODY = 6

        val MMS_PROJECTION = arrayOf("_id", "thread_id", "date", "msg_box", "read", "sub")
        const val MMS_ID = 0
        const val MMS_THREAD = 1
        const val MMS_DATE = 2
        const val MMS_BOX = 3
        const val MMS_READ = 4
        const val MMS_SUBJECT = 5

        const val BOX_INBOX = 1
        const val PDU_FROM = 137
        const val PDU_TO = 151
        const val PDU_CC = 130
        const val PDU_BCC = 129
        const val INSERT_ADDRESS_TOKEN = "insert-address-token"

        /** Upper bound of rows examined per query, keeps worst case latency bounded. */
        const val SCAN_LIMIT = 50_000
        const val MMS_SCAN_LIMIT = 3_000
        const val MAX_TEXT_PART = 64 * 1024
        const val MAX_MMS_MATCHES = 2_000
    }
}

/** InputStream.readNBytes is API 33+, so read manually. */
internal fun java.io.InputStream.readNBytesCompat(max: Int): ByteArray {
    val out = java.io.ByteArrayOutputStream()
    val buffer = ByteArray(16 * 1024)
    var total = 0
    while (total < max) {
        val read = read(buffer, 0, minOf(buffer.size, max - total))
        if (read < 0) break
        out.write(buffer, 0, read)
        total += read
    }
    return out.toByteArray()
}
