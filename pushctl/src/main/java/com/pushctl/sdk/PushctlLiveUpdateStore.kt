package com.pushctl.sdk

import android.content.Context
import org.json.JSONObject

internal class PushctlLiveUpdateStore(context: Context) {
    private val preferences = context.getSharedPreferences("com.pushctl.sdk.live-updates", Context.MODE_PRIVATE)

    fun begin(tag: String?, id: Int, deliveryId: String, start: Boolean): String? = synchronized(lock) {
        val key = key(tag, id)
        val stored = preferences.getString(key, null)
        val generation = stored?.substringAfter(':')
        if (stored == null || (start && deliveryId != generation)) {
            write(key, ACTIVE, deliveryId)
            deliveryId
        } else {
            generation?.takeIf { stored.startsWith("$ACTIVE:") }
        }
    }

    fun <T> whileActive(tag: String?, id: Int, generation: String, post: () -> T): T? = synchronized(lock) {
        if (preferences.getString(key(tag, id), null) == "$ACTIVE:$generation") post() else null
    }

    fun <T> end(tag: String?, id: Int, cancel: () -> T): T = synchronized(lock) {
        val key = key(tag, id)
        val generation = preferences.getString(key, null)?.substringAfter(':').orEmpty()
        write(key, ENDED, generation)
        cancel()
    }

    fun dismiss(tag: String?, id: Int, generation: String?, deliveryId: String, cancel: () -> Unit) {
        synchronized(lock) {
            val key = key(tag, id)
            val stored = preferences.getString(key, null)
            if ((generation == null && stored == null) || (generation != null && stored == "$ACTIVE:$generation")) {
                write(key, DISMISSED, generation ?: deliveryId)
                cancel()
            }
        }
    }

    private fun write(key: String, state: String, generation: String) {
        preferences.edit().putString(key, "$state:$generation").apply()
    }

    private fun key(tag: String?, id: Int): String = if (tag == null) "$id" else "$id:$tag"

    private companion object {
        val lock = Any()
        const val ACTIVE = "active"
        const val DISMISSED = "dismissed"
        const val ENDED = "ended"
    }
}

internal fun JSONObject.isLiveUpdate(): Boolean = optBoolean("live_update") || optJSONObject("live_update") != null
