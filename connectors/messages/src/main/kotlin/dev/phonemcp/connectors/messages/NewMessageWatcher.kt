package dev.phonemcp.connectors.messages

import android.content.ContentResolver
import android.database.ContentObserver
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Telephony
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Waits for incoming messages that arrive after the call starts. Combines a ContentObserver on
 * the SMS/MMS store (instant) with periodic polling (some OEMs do not notify reliably).
 */
internal class NewMessageWatcher(
    private val resolver: ContentResolver,
    private val store: MessageStore,
) {
    suspend fun await(timeoutMillis: Long, accept: (MessageItem) -> Boolean): List<MessageItem> {
        val (smsWatermark, mmsWatermark) = store.latestIds()
        val signal = Channel<Unit>(Channel.CONFLATED)
        val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) {
                signal.trySend(Unit)
            }
        }
        resolver.registerContentObserver(MMS_SMS_URI, true, observer)
        resolver.registerContentObserver(Telephony.Sms.CONTENT_URI, true, observer)
        try {
            val deadline = SystemClock.elapsedRealtime() + timeoutMillis
            var fresh: List<MessageItem> = emptyList()
            while (fresh.isEmpty()) {
                fresh = store.incomingAfter(smsWatermark, mmsWatermark).filter(accept)
                val remaining = deadline - SystemClock.elapsedRealtime()
                if (fresh.isNotEmpty() || remaining <= 0) break
                withTimeoutOrNull(minOf(remaining, POLL_INTERVAL_MS)) { signal.receive() }
            }
            return fresh
        } finally {
            resolver.unregisterContentObserver(observer)
        }
    }

    private companion object {
        val MMS_SMS_URI: Uri = Uri.parse("content://mms-sms/")
        const val POLL_INTERVAL_MS = 3_000L
    }
}
