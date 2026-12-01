package com.pushctl.sdk

import android.content.Intent
import android.graphics.Color
import com.google.firebase.messaging.RemoteMessage
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener

internal object PushctlPayload {
    fun parse(data: Map<String, String>): PushctlNotification? {
        val metadata = data["_push"].jsonObjectOrNull() ?: return null

        val notificationId = metadata.stringOrNull("notification_id") ?: return null
        val deliveryId = metadata.stringOrNull("delivery_id") ?: return null
        val options = data["_push_options"].jsonObjectOrNull()
        val android = options?.optJSONObject("android")
        val rawData = data.filterKeys { it !in SDK_KEYS }
        val encodedKeys = metadata.optJSONArray("data_json_keys").strings().toSet()
        val customData = rawData.mapValues { (key, value) ->
            if (key in encodedKeys) {
                runCatching { JSONTokener(value).nextValue().customValue() }.getOrElse { value }
            } else value
        } + metadata.optJSONObject("data_content_overrides")?.customData().orEmpty()

        return PushctlNotification(
            notificationId = notificationId,
            deliveryId = deliveryId,
            title = (android?.opt("title") as? String) ?: data["title"],
            body = (android?.opt("body") as? String) ?: data["body"],
            imageUrl = android?.stringOrNull("image") ?: data["image_url"],
            actionUrl = data["action_url"],
            data = rawData,
            androidOptions = PushctlAndroidNotificationOptions(android?.toString() ?: "{}"),
            buttons = parseButtons(android?.optJSONArray("buttons") ?: options?.optJSONArray("buttons")),
            isBackgroundMessage = options?.optBoolean("background") == true,
            customData = customData,
        )
    }

    fun encode(notification: PushctlNotification): String = JSONObject()
        .put("notification_id", notification.notificationId)
        .put("delivery_id", notification.deliveryId)
        .put("title", notification.title)
        .put("body", notification.body)
        .put("image_url", notification.imageUrl)
        .put("action_url", notification.actionUrl)
        .put("data", JSONObject(notification.data))
        .put("custom_data", notification.customData.takeUnless { it == notification.data }?.let(::JSONObject))
        .put("android", notification.androidOptions.toJson())
        .put("buttons", JSONArray(notification.buttons.map(::encodeButton)))
        .put("background", notification.isBackgroundMessage)
        .toString()

    fun withFirebaseNotification(notification: PushctlNotification, firebase: RemoteMessage.Notification): PushctlNotification {
        val android = notification.androidOptions.toJson()
        fun add(key: String, value: Any?) {
            if (value != null && !android.has(key)) android.put(key, value)
        }

        add("title_loc_key", firebase.titleLocalizationKey)
        add("title_loc_args", firebase.titleLocalizationArgs?.let { JSONArray(it.toList()) })
        add("body_loc_key", firebase.bodyLocalizationKey)
        add("body_loc_args", firebase.bodyLocalizationArgs?.let { JSONArray(it.toList()) })
        add("icon", firebase.icon)
        add("sound", firebase.sound)
        add("tag", firebase.tag)
        add("color", firebase.color)
        add("click_action", firebase.clickAction)
        add("channel_id", firebase.channelId)
        add("ticker", firebase.ticker)
        add("sticky", firebase.sticky)
        add("local_only", firebase.localOnly)
        add("default_sound", firebase.defaultSound)
        add("default_vibrate_timings", firebase.defaultVibrateSettings)
        add("default_light_settings", firebase.defaultLightSettings)
        add("notification_priority", firebase.notificationPriority?.let { priorities.getOrNull(it + 2)?.apiValue })
        add("visibility", firebase.visibility?.let { visibilities.getOrNull(it + 1)?.apiValue })
        add("notification_count", firebase.notificationCount)
        add("event_time", firebase.eventTime)
        add("vibrate_timings", firebase.vibrateTimings?.let { times -> JSONArray(times.map(::duration)) })
        add("light_settings", firebase.lightSettings?.takeIf { it.size == 3 }?.let { lights ->
            val color = lights[0]
            JSONObject()
                .put("color", JSONObject()
                    .put("red", Color.red(color) / 255.0)
                    .put("green", Color.green(color) / 255.0)
                    .put("blue", Color.blue(color) / 255.0)
                    .put("alpha", Color.alpha(color) / 255.0))
                .put("light_on_duration", duration(lights[1].toLong()))
                .put("light_off_duration", duration(lights[2].toLong()))
        })
        return notification.copy(
            title = firebase.title ?: notification.title,
            body = firebase.body ?: notification.body,
            imageUrl = firebase.imageUrl?.toString() ?: notification.imageUrl,
            actionUrl = notification.actionUrl ?: firebase.link?.toString(),
            androidOptions = PushctlAndroidNotificationOptions(android.toString()),
        )
    }

    fun decode(value: String?): PushctlNotification? {
        val json = value.jsonObjectOrNull() ?: return null
        val notificationId = json.stringOrNull("notification_id") ?: return null
        val deliveryId = json.stringOrNull("delivery_id") ?: return null
        val data = json.optJSONObject("data")?.let { rawData ->
            rawData.keys().asSequence().associateWith { key -> rawData.optString(key) }
        }.orEmpty()
        return PushctlNotification(
            notificationId = notificationId,
            deliveryId = deliveryId,
            title = json.opt("title") as? String,
            body = json.opt("body") as? String,
            imageUrl = json.stringOrNull("image_url"),
            actionUrl = json.stringOrNull("action_url"),
            data = data,
            androidOptions = PushctlAndroidNotificationOptions(json.optJSONObject("android")?.toString() ?: "{}"),
            buttons = parseButtons(json.optJSONArray("buttons")),
            isBackgroundMessage = json.optBoolean("background"),
            customData = json.optJSONObject("custom_data")?.customData() ?: data,
        )
    }

    fun takeFirebaseOpen(intent: Intent): PushctlNotification? {
        val extras = intent.extras ?: return null
        if (!extras.containsKey("_push")) return null
        val data = extras.keySet().mapNotNull { key ->
            if (key.startsWith("google.") || key.startsWith("gcm.")) null
            else extras.getString(key)?.let { key to it }
        }.toMap()
        val notification = parse(data) ?: return null
        intent.removeExtra("_push")
        intent.removeExtra("_push_options")
        return notification
    }

    private fun parseButtons(buttons: JSONArray?): List<PushctlNotificationButton> = buttons.objects().mapNotNull { button ->
        PushctlNotificationButton(
            id = button.stringOrNull("id") ?: return@mapNotNull null,
            text = button.stringOrNull("text") ?: return@mapNotNull null,
            icon = button.stringOrNull("icon"),
            url = button.stringOrNull("url"),
            opensApp = button.stringOrNull("behavior") != PushctlNotificationButtonBehavior.BACKGROUND.apiValue,
            input = button.optJSONObject("input")?.let { input ->
                PushctlNotificationTextInput(
                    placeholder = input.stringOrNull("placeholder"),
                    buttonText = input.stringOrNull("button_text"),
                    choices = input.optJSONArray("choices").strings(),
                    allowFreeFormInput = input.booleanOrNull("allow_free_form_input"),
                    editChoicesBeforeSending = PushctlEditChoicesBeforeSending.entries.firstOrNull {
                        it.apiValue == input.stringOrNull("edit_choices_before_sending")
                    },
                )
            },
            authenticationRequired = button.optBoolean("authentication_required"),
            androidOptions = button.optJSONObject("android")?.let { options ->
                PushctlAndroidNotificationActionOptions(
                    semanticAction = PushctlAndroidSemanticAction.entries.firstOrNull {
                        it.apiValue == options.stringOrNull("semantic_action")
                    },
                    allowGeneratedReplies = options.booleanOrNull("allow_generated_replies"),
                    contextual = options.booleanOrNull("contextual"),
                    emphasisHint = PushctlAndroidActionEmphasisHint.entries.firstOrNull {
                        it.apiValue == options.stringOrNull("emphasis_hint")
                    },
                    styleHint = PushctlAndroidActionStyleHint.entries.firstOrNull {
                        it.apiValue == options.stringOrNull("style_hint")
                    },
                )
            },
        )
    }.distinctBy { it.id }

    private fun encodeButton(button: PushctlNotificationButton) = JSONObject()
        .put("id", button.id)
        .put("text", button.text)
        .put("icon", button.icon)
        .put("url", button.url)
        .put("behavior", button.behavior.apiValue)
        .put("authentication_required", button.authenticationRequired)
        .put("input", button.input?.let { input ->
            JSONObject()
                .put("placeholder", input.placeholder)
                .put("button_text", input.buttonText)
                .put("choices", input.choices.takeIf(List<String>::isNotEmpty)?.let { JSONArray(it) })
                .put("allow_free_form_input", input.allowFreeFormInput)
                .put("edit_choices_before_sending", input.editChoicesBeforeSending?.apiValue)
        })
        .put("android", button.androidOptions?.let { options ->
            JSONObject()
                .put("semantic_action", options.semanticAction?.apiValue)
                .put("allow_generated_replies", options.allowGeneratedReplies)
                .put("contextual", options.contextual)
                .put("emphasis_hint", options.emphasisHint?.apiValue)
                .put("style_hint", options.styleHint?.apiValue)
        })

    private val SDK_KEYS = setOf("_push", "_push_options", "title", "body", "image_url", "action_url")
    private val priorities = listOf(
        PushctlAndroidNotificationPriority.MIN,
        PushctlAndroidNotificationPriority.LOW,
        PushctlAndroidNotificationPriority.DEFAULT,
        PushctlAndroidNotificationPriority.HIGH,
        PushctlAndroidNotificationPriority.MAX,
    )
    private val visibilities = listOf(
        PushctlAndroidNotificationVisibility.SECRET,
        PushctlAndroidNotificationVisibility.PRIVATE,
        PushctlAndroidNotificationVisibility.PUBLIC,
    )

    private fun duration(milliseconds: Long): String = "${milliseconds / 1000.0}s"
}

private fun JSONObject.customData(): Map<String, Any?> =
    keys().asSequence().associateWith { key -> opt(key).customValue() }

private fun Any?.customValue(): Any? = when (this) {
    null, JSONObject.NULL -> null
    is JSONObject -> customData()
    is JSONArray -> (0 until length()).map { index -> opt(index).customValue() }
    else -> this
}

internal fun String?.jsonObjectOrNull(): JSONObject? = this?.let { runCatching { JSONObject(it) }.getOrNull() }

internal fun JSONObject.stringOrNull(key: String): String? = (opt(key) as? String)?.takeIf(String::isNotBlank)

internal fun JSONObject.intOrNull(key: String): Int? = (opt(key) as? Number)?.toInt()

internal fun JSONObject.longOrNull(key: String): Long? = (opt(key) as? Number)?.toLong()

internal fun JSONObject.booleanOrNull(key: String): Boolean? = opt(key) as? Boolean

internal fun JSONArray?.objects(): List<JSONObject> = if (this == null) emptyList() else (0 until length()).mapNotNull(::optJSONObject)

internal fun JSONArray?.strings(): List<String> = if (this == null) emptyList() else (0 until length()).mapNotNull { opt(it) as? String }
