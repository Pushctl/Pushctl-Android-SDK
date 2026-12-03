package com.pushctl.sdk

import android.annotation.SuppressLint
import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

@SuppressLint("ApplySharedPref")
internal class PushctlStore(context: Context) {
    private val preferences = context.getSharedPreferences("com.pushctl.sdk", Context.MODE_PRIVATE)

    val installationId: String
        get() {
            preferences.getString(INSTALLATION_ID, null)?.let { return it }
            return UUID.randomUUID().toString().also {
                preferences.edit().putString(INSTALLATION_ID, it).apply()
            }
        }

    var externalUserId: String?
        get() = preferences.getString(EXTERNAL_USER_ID, null)
        set(value) {
            preferences.edit().apply {
                if (value == null) remove(EXTERNAL_USER_ID) else putString(EXTERNAL_USER_ID, value)
            }.apply()
        }

    var pushToken: String?
        get() = preferences.getString(PUSH_TOKEN, null)
        set(value) = preferences.edit().putString(PUSH_TOKEN, value).apply()

    var providerIdentifierType: String
        get() = preferences.getString(PROVIDER_IDENTIFIER_TYPE, "fcm_fid") ?: "fcm_fid"
        set(value) = preferences.edit().putString(PROVIDER_IDENTIFIER_TYPE, value).apply()

    var permission: PushctlPermission
        get() = runCatching {
            PushctlPermission.valueOf(preferences.getString(PERMISSION, null) ?: PushctlPermission.UNKNOWN.name)
        }.getOrDefault(PushctlPermission.UNKNOWN)
        set(value) = preferences.edit().putString(PERMISSION, value.name).apply()

    var isRegistered: Boolean
        get() = preferences.getBoolean(IS_REGISTERED, false)
        set(value) = preferences.edit().putBoolean(IS_REGISTERED, value).apply()

    @Synchronized
    fun enqueueEvent(event: JSONObject) {
        val eventId = event.optString("event_id")
        val existing = queuedEvents()
        val retained = ArrayList<JSONObject>(existing.length() + 1)
        for (index in 0 until existing.length()) {
            val queued = existing.optJSONObject(index) ?: continue
            if (queued.optString("event_id") == eventId) return
            retained += queued
        }
        retained += event
        // Delivery analytics are best effort: keep a bounded backlog when the API is unreachable for a long time.
        val events = JSONArray()
        retained.drop((retained.size - MAX_QUEUED_EVENTS).coerceAtLeast(0)).forEach(events::put)
        preferences.edit().putString(EVENTS, events.toString()).apply()
    }

    @Synchronized
    fun queuedEvents(): JSONArray = runCatching {
        JSONArray(preferences.getString(EVENTS, "[]"))
    }.getOrDefault(JSONArray())

    @Synchronized
    fun removeEvents(eventIds: Set<String>) {
        if (eventIds.isEmpty()) return
        val retained = JSONArray()
        val events = queuedEvents()
        for (index in 0 until events.length()) {
            val event = events.optJSONObject(index) ?: continue
            if (event.optString("event_id") !in eventIds) retained.put(event)
        }
        preferences.edit().putString(EVENTS, retained.toString()).apply()
    }

    fun saveConfiguration(configuration: PushctlConfiguration) {
        preferences.edit()
            .putString(APPLICATION_KEY, configuration.applicationKey)
            .putString(API_URL, configuration.apiUrl.trimEnd('/'))
            .putString(CHANNEL_ID, configuration.notificationChannelId)
            .putString(CHANNEL_NAME, configuration.notificationChannelName)
            .putInt(NOTIFICATION_ICON, configuration.notificationIcon ?: 0)
            .apply()
    }

    fun loadConfiguration(): PushctlConfiguration? {
        val key = preferences.getString(APPLICATION_KEY, null) ?: return null
        return PushctlConfiguration(
            applicationKey = key,
            apiUrl = preferences.getString(API_URL, null) ?: return null,
            notificationChannelId = preferences.getString(CHANNEL_ID, "pushctl_default") ?: "pushctl_default",
            notificationChannelName = preferences.getString(CHANNEL_NAME, "Notifications") ?: "Notifications",
            notificationIcon = preferences.getInt(NOTIFICATION_ICON, 0).takeIf { it != 0 },
        )
    }

    private companion object {
        const val INSTALLATION_ID = "installation_id"
        const val EXTERNAL_USER_ID = "external_user_id"
        const val PUSH_TOKEN = "push_token"
        const val PROVIDER_IDENTIFIER_TYPE = "provider_identifier_type"
        const val PERMISSION = "permission"
        const val IS_REGISTERED = "is_registered"
        const val EVENTS = "events"
        const val APPLICATION_KEY = "application_key"
        const val API_URL = "api_url"
        const val CHANNEL_ID = "channel_id"
        const val CHANNEL_NAME = "channel_name"
        const val NOTIFICATION_ICON = "notification_icon"
        const val MAX_QUEUED_EVENTS = 500
    }
}
