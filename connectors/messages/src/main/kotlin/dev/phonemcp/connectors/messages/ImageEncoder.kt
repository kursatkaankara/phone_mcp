package dev.phonemcp.connectors.messages

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import dev.phonemcp.core.server.ToolException
import java.io.ByteArrayOutputStream

/** Prepares images for vision models: passes small ones through, downsizes large ones to JPEG. */
internal object ImageEncoder {
    private const val MAX_EDGE = 1568
    private const val MAX_PASSTHROUGH_BYTES = 1_000_000
    private val SUPPORTED = setOf("image/jpeg", "image/png", "image/gif", "image/webp")

    fun forModel(bytes: ByteArray, contentType: String): Pair<ByteArray, String> {
        val type = contentType.lowercase().let { if (it == "image/jpg") "image/jpeg" else it }
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        val longest = maxOf(bounds.outWidth, bounds.outHeight)
        if (type in SUPPORTED && bytes.size <= MAX_PASSTHROUGH_BYTES && longest in 1..MAX_EDGE) return bytes to type
        if (longest <= 0) {
            if (type in SUPPORTED && bytes.size <= MAX_PASSTHROUGH_BYTES) return bytes to type
            throw ToolException("Unsupported or corrupt image ($contentType)")
        }

        var sample = 1
        while (longest / (sample * 2) >= MAX_EDGE) sample *= 2
        val decoded = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })
            ?: throw ToolException("Could not decode image ($contentType)")
        val edge = maxOf(decoded.width, decoded.height)
        val bitmap = if (edge > MAX_EDGE) {
            val factor = MAX_EDGE.toFloat() / edge
            Bitmap.createScaledBitmap(
                decoded,
                (decoded.width * factor).toInt().coerceAtLeast(1),
                (decoded.height * factor).toInt().coerceAtLeast(1),
                true,
            )
        } else {
            decoded
        }
        val out = ByteArrayOutputStream()
        bitmap.compress(Bitmap.CompressFormat.JPEG, 85, out)
        return out.toByteArray() to "image/jpeg"
    }
}
