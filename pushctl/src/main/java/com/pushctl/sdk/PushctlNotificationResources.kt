package com.pushctl.sdk

import android.annotation.SuppressLint
import android.content.ContentResolver
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.SystemClock
import androidx.core.content.ContextCompat
import androidx.core.graphics.drawable.toBitmap
import androidx.core.net.toUri
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL

internal class PushctlNotificationResources(private val context: Context) {
    private val imageDeadline = SystemClock.elapsedRealtime() + IMAGE_BUDGET_MS
    private val downloaded = mutableMapOf<String, Bitmap?>()

    fun drawableId(value: String?): Int? = value?.let { id(it, "drawable") ?: id(it, "mipmap") }

    fun soundUri(value: String): Uri? = id(value, "raw")?.let {
        "${ContentResolver.SCHEME_ANDROID_RESOURCE}://${context.packageName}/$it".toUri()
    }

    fun localizedString(options: JSONObject, kind: String): String? {
        val key = options.stringOrNull("${kind}_loc_key") ?: return null
        val resource = id(key, "string") ?: return null
        val arguments = options.optJSONArray("${kind}_loc_args").strings()
        return runCatching {
            if (arguments.isEmpty()) context.getString(resource) else context.getString(resource, *arguments.toTypedArray())
        }.getOrNull()
    }

    fun bitmap(value: String): Bitmap? {
        drawableId(value)?.let { id ->
            val drawable = ContextCompat.getDrawable(context, id) ?: return null
            return drawable.toBitmap(
                drawable.intrinsicWidth.coerceIn(1, MAX_IMAGE_DIMENSION),
                drawable.intrinsicHeight.coerceIn(1, MAX_IMAGE_DIMENSION),
            )
        }
        if (value in downloaded) return downloaded[value]
        return download(value).also { downloaded[value] = it }
    }

    private fun download(value: String): Bitmap? {
        if (imageDeadline <= SystemClock.elapsedRealtime() || downloaded.size >= MAX_REMOTE_IMAGES) return null
        return runCatching {
            val url = URL(value)
            if (url.protocol !in setOf("http", "https")) return null
            val connection = url.openConnection() as HttpURLConnection
            try {
                connection.connectTimeout = remainingTimeout()
                connection.readTimeout = remainingTimeout()
                if (connection.responseCode !in 200..299 || connection.contentLength > MAX_IMAGE_BYTES) return null
                val bytes = connection.inputStream.use { input ->
                    val buffer = ByteArray(8_192)
                    val output = ByteArrayOutputStream()
                    while (true) {
                        if (imageDeadline <= SystemClock.elapsedRealtime()) return null
                        val length = input.read(buffer)
                        if (length == -1) break
                        if (output.size() + length > MAX_IMAGE_BYTES) return null
                        output.write(buffer, 0, length)
                    }
                    output.toByteArray()
                }
                decodeBitmap(bytes)
            } finally {
                connection.disconnect()
            }
        }.getOrNull()
    }

    private fun remainingTimeout(): Int = (imageDeadline - SystemClock.elapsedRealtime()).coerceIn(1, 1_500).toInt()

    private fun decodeBitmap(bytes: ByteArray): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        val longestSide = maxOf(bounds.outWidth, bounds.outHeight)
        if (longestSide <= 0) return null
        var sampleSize = 1
        while (longestSide / sampleSize > MAX_IMAGE_DIMENSION) sampleSize *= 2
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sampleSize })
    }

    @SuppressLint("DiscouragedApi")
    private fun id(value: String, type: String): Int? {
        val name = value.removePrefix("@$type/").removePrefix("$type/")
        if (!RESOURCE_NAME.matches(name)) return null
        return context.resources.getIdentifier(name, type, context.packageName).takeUnless { it == 0 }
    }

    private companion object {
        val RESOURCE_NAME = Regex("[a-zA-Z][a-zA-Z0-9_]*")
        const val MAX_IMAGE_BYTES = 1_048_576
        const val MAX_IMAGE_DIMENSION = 1_024
        const val IMAGE_BUDGET_MS = 3_000
        const val MAX_REMOTE_IMAGES = 3
    }
}
