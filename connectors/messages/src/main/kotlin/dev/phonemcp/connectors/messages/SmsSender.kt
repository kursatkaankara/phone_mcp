package dev.phonemcp.connectors.messages

import android.app.Activity
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.telephony.SmsManager
import androidx.core.content.ContextCompat
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.withTimeoutOrNull
import java.util.UUID

/** Sends SMS through [SmsManager] and waits for the radio to report the result of every part. */
internal class SmsSender(private val context: Context) {

    class Outcome(val parts: Int, val resultCodes: List<Int>) {
        val confirmed: Boolean get() = resultCodes.size == parts
        val succeeded: Boolean get() = confirmed && resultCodes.all { it == Activity.RESULT_OK }
        val firstError: Int? get() = resultCodes.firstOrNull { it != Activity.RESULT_OK }
    }

    suspend fun send(destination: String, text: String, timeoutMillis: Long = 60_000L): Outcome {
        val smsManager: SmsManager = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            context.getSystemService(SmsManager::class.java)
                ?: throw IllegalStateException("SMS is not available on this device")
        } else {
            @Suppress("DEPRECATION")
            SmsManager.getDefault()
        }
        val parts = smsManager.divideMessage(text)
        val action = "${context.packageName}.SMS_SENT.${UUID.randomUUID()}"
        val results = Channel<Int>(Channel.UNLIMITED)
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                results.trySend(resultCode)
            }
        }
        ContextCompat.registerReceiver(context, receiver, IntentFilter(action), ContextCompat.RECEIVER_NOT_EXPORTED)
        try {
            val sentIntents = ArrayList<PendingIntent>(parts.size)
            for (index in parts.indices) {
                val intent = Intent(action).setPackage(context.packageName).putExtra("part", index)
                sentIntents += PendingIntent.getBroadcast(
                    context,
                    index,
                    intent,
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_ONE_SHOT,
                )!!
            }
            if (parts.size <= 1) {
                smsManager.sendTextMessage(destination, null, text, sentIntents.firstOrNull(), null)
            } else {
                smsManager.sendMultipartTextMessage(destination, null, parts, sentIntents, null)
            }
            val codes = mutableListOf<Int>()
            withTimeoutOrNull(timeoutMillis) {
                repeat(maxOf(parts.size, 1)) { codes += results.receive() }
            }
            return Outcome(maxOf(parts.size, 1), codes)
        } finally {
            runCatching { context.unregisterReceiver(receiver) }
        }
    }

    companion object {
        fun describe(code: Int): String = when (code) {
            Activity.RESULT_OK -> "ok"
            SmsManager.RESULT_ERROR_GENERIC_FAILURE -> "generic failure"
            SmsManager.RESULT_ERROR_RADIO_OFF -> "radio off (airplane mode?)"
            SmsManager.RESULT_ERROR_NULL_PDU -> "invalid message (null PDU)"
            SmsManager.RESULT_ERROR_NO_SERVICE -> "no cellular service"
            SmsManager.RESULT_ERROR_LIMIT_EXCEEDED -> "sending limit exceeded"
            SmsManager.RESULT_ERROR_SHORT_CODE_NOT_ALLOWED -> "short code not allowed by user"
            SmsManager.RESULT_ERROR_SHORT_CODE_NEVER_ALLOWED -> "short code blocked by user"
            else -> "error code $code"
        }
    }
}
