package com.pushctl.sdk

import android.app.PendingIntent
import androidx.core.app.NotificationCompat
import androidx.core.app.Person
import androidx.core.graphics.drawable.IconCompat
import org.json.JSONObject

internal class PushctlNotificationStyles(private val resources: PushctlNotificationResources) {
    fun select(
        notification: PushctlNotification,
        options: JSONObject?,
        buttonIntents: Map<String, PendingIntent>,
        liveUpdate: Boolean,
    ): NotificationCompat.Style? {
        val type = options?.notificationStyle()
        return when {
            type == PushctlAndroidNotificationStyle.PROGRESS || options?.stringOrNull("type") == null && liveUpdate -> null
            type == PushctlAndroidNotificationStyle.INBOX -> inbox(requireNotNull(options))
            type == PushctlAndroidNotificationStyle.MESSAGING -> messaging(requireNotNull(options)) ?: bigText(notification, options)
            type == PushctlAndroidNotificationStyle.CALL -> call(requireNotNull(options), buttonIntents) ?: bigText(notification, options)
            type == PushctlAndroidNotificationStyle.BIG_TEXT -> bigText(notification, options)
            else -> bigPicture(notification, options) ?: bigText(notification, options)
        }
    }

    fun callButtonIds(options: JSONObject?): Set<String> = when (options?.callKind()) {
        PushctlAndroidCallKind.ONGOING -> setOfNotNull(options?.stringOrNull("hang_up_action"))
        PushctlAndroidCallKind.SCREENING -> setOfNotNull(options?.stringOrNull("hang_up_action"), options?.stringOrNull("answer_action"))
        else -> setOfNotNull(options?.stringOrNull("decline_action"), options?.stringOrNull("answer_action"))
    }

    private fun bigText(notification: PushctlNotification, options: JSONObject?) = NotificationCompat.BigTextStyle()
        .bigText(options?.stringOrNull("text") ?: notification.body)
        .setBigContentTitle(options?.stringOrNull("title"))
        .also { style -> options?.stringOrNull("summary")?.let(style::setSummaryText) }

    private fun bigPicture(notification: PushctlNotification, options: JSONObject?): NotificationCompat.BigPictureStyle? {
        val reference = options?.stringOrNull("image") ?: notification.imageUrl ?: return null
        val image = resources.bitmap(reference) ?: return null
        return NotificationCompat.BigPictureStyle().bigPicture(image)
            .setBigContentTitle(options?.stringOrNull("title"))
            .also { style -> options?.stringOrNull("summary")?.let(style::setSummaryText) }
    }

    private fun inbox(options: JSONObject) = NotificationCompat.InboxStyle()
        .setBigContentTitle(options.stringOrNull("title"))
        .also { style ->
            options.stringOrNull("summary")?.let(style::setSummaryText)
            options.optJSONArray("lines").strings().forEach(style::addLine)
        }

    private fun messaging(options: JSONObject): NotificationCompat.MessagingStyle? {
        val localPerson = person(options.optJSONObject("person")) ?: return null
        return NotificationCompat.MessagingStyle(localPerson).also { style ->
            options.stringOrNull("conversation_title")?.let(style::setConversationTitle)
            options.booleanOrNull("group_conversation")?.let(style::setGroupConversation)
            for (message in options.optJSONArray("messages").objects()) {
                val text = message.opt("text") as? String ?: continue
                val timestamp = parseTimestamp(message.opt("timestamp")) ?: continue
                style.addMessage(text, timestamp, person(message.optJSONObject("person")))
            }
        }
    }

    private fun call(options: JSONObject, buttons: Map<String, PendingIntent>): NotificationCompat.CallStyle? {
        val caller = person(options.optJSONObject("person")) ?: return null
        val answer = buttons[options.stringOrNull("answer_action")]
        val decline = buttons[options.stringOrNull("decline_action")]
        val hangUp = buttons[options.stringOrNull("hang_up_action")]
        val style = when (options.callKind()) {
            PushctlAndroidCallKind.ONGOING -> NotificationCompat.CallStyle.forOngoingCall(caller, hangUp ?: return null)
            PushctlAndroidCallKind.SCREENING -> NotificationCompat.CallStyle.forScreeningCall(caller, hangUp ?: return null, answer ?: return null)
            else -> NotificationCompat.CallStyle.forIncomingCall(caller, decline ?: return null, answer ?: return null)
        }
        return style.setIsVideo(options.optBoolean("is_video"))
            .setVerificationText(options.stringOrNull("verification_text"))
            .also {
                options.stringOrNull("verification_icon")?.let(resources::bitmap)?.let { icon -> it.setVerificationIcon(icon) }
                options.stringOrNull("answer_button_color")?.let(::parseColor)?.let(it::setAnswerButtonColorHint)
                options.stringOrNull("decline_button_color")?.let(::parseColor)?.let(it::setDeclineButtonColorHint)
            }
    }

    private fun person(options: JSONObject?): Person? {
        val name = options?.stringOrNull("name") ?: return null
        return Person.Builder().setName(name)
            .setKey(options.stringOrNull("key"))
            .setUri(options.stringOrNull("uri"))
            .setBot(options.optBoolean("bot"))
            .setImportant(options.optBoolean("important"))
            .apply { options.stringOrNull("icon")?.let(resources::bitmap)?.let { setIcon(IconCompat.createWithBitmap(it)) } }
            .build()
    }
}
