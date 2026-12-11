package dev.phonemcp.connectors.messages

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.Transient

@Serializable
internal data class Participant(
    val address: String,
    val name: String? = null,
)

@Serializable
internal data class AttachmentInfo(
    @SerialName("part_id") val partId: Long,
    @SerialName("content_type") val contentType: String,
    val name: String? = null,
)

@Serializable
internal data class MessageItem(
    /** "sms:<id>" or "mms:<id>". */
    val id: String,
    @SerialName("thread_id") val threadId: Long,
    val direction: String,
    /** Sender for incoming messages, recipient(s) for outgoing ones. */
    val address: String,
    @SerialName("contact_name") val contactName: String? = null,
    val date: String,
    val read: Boolean,
    val status: String,
    val text: String,
    val subject: String? = null,
    val attachments: List<AttachmentInfo>? = null,
    @Transient val dateMillis: Long = 0L,
)

@Serializable
internal data class ConversationSummary(
    @SerialName("thread_id") val threadId: Long,
    val participants: List<Participant>,
    val snippet: String? = null,
    @SerialName("last_message_at") val lastMessageAt: String,
    @SerialName("message_count") val messageCount: Int,
    @SerialName("unread_count") val unreadCount: Int,
)

@Serializable
internal data class ConversationList(
    val conversations: List<ConversationSummary>,
    @SerialName("total_matching") val totalMatching: Int,
    @SerialName("next_offset") val nextOffset: Int? = null,
    val note: String? = null,
)

@Serializable
internal data class ConversationMessages(
    @SerialName("thread_id") val threadId: Long,
    val participants: List<Participant>,
    /** Oldest first. */
    val messages: List<MessageItem>,
    @SerialName("has_more") val hasMore: Boolean,
    /** Pass as `before` to load older messages. */
    @SerialName("next_before") val nextBefore: Long? = null,
)

@Serializable
internal data class SearchResult(
    val count: Int,
    /** Newest first. */
    val messages: List<MessageItem>,
    val note: String? = null,
)

@Serializable
internal data class WaitResult(
    val received: Boolean,
    @SerialName("waited_seconds") val waitedSeconds: Long,
    val messages: List<MessageItem>,
)

@Serializable
internal data class SendResult(
    val status: String,
    val to: String,
    @SerialName("contact_name") val contactName: String? = null,
    val parts: Int,
    val detail: String? = null,
)

@Serializable
internal data class ContactNumber(
    val number: String,
    val type: String? = null,
)

@Serializable
internal data class ContactMatch(
    val name: String,
    val numbers: List<ContactNumber>,
)

@Serializable
internal data class ContactSearchResult(
    val contacts: List<ContactMatch>,
)

internal enum class Direction(val wire: String) {
    ANY("any"),
    INCOMING("incoming"),
    OUTGOING("outgoing"),
    ;

    companion object {
        val WIRE_VALUES = entries.map { it.wire }
        fun fromWire(value: String) = entries.first { it.wire == value }
    }
}
