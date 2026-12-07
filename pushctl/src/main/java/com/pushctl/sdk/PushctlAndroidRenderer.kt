package com.pushctl.sdk

import android.annotation.SuppressLint
import android.app.ActivityOptions
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.RemoteInput
import androidx.core.graphics.toColorInt
import com.pushctl.sdk.PushctlNotificationActionReceiver.Companion.ACTION_BUTTON
import com.pushctl.sdk.PushctlNotificationActionReceiver.Companion.ACTION_DISMISS
import com.pushctl.sdk.PushctlNotificationActionReceiver.Companion.ACTION_OPEN
import com.pushctl.sdk.PushctlNotificationActionReceiver.Companion.EXTRA_ACTION
import com.pushctl.sdk.PushctlNotificationActionReceiver.Companion.EXTRA_BUTTON_ID
import com.pushctl.sdk.PushctlNotificationActionReceiver.Companion.EXTRA_LIVE_UPDATE_GENERATION
import com.pushctl.sdk.PushctlNotificationActionReceiver.Companion.EXTRA_NOTIFICATION
import com.pushctl.sdk.PushctlNotificationActionReceiver.Companion.REPLY_KEY
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Locale

internal class PushctlAndroidRenderer(private val context: Context) {
    private val manager = NotificationManagerCompat.from(context)
    private val resources = PushctlNotificationResources(context)
    private val liveUpdates by lazy { PushctlLiveUpdateStore(context) }

    fun localize(notification: PushctlNotification): PushctlNotification {
        val options = notification.androidOptions.toJson()
        return notification.copy(
            title = resources.localizedString(options, "title") ?: notification.title,
            body = resources.localizedString(options, "body") ?: notification.body,
        )
    }

    @SuppressLint("MissingPermission")
    fun display(notification: PushctlNotification, configuration: PushctlConfiguration): Boolean =
        render(notification, configuration, post = { result ->
            try {
                manager.notify(result.tag, result.id, result.notification)
                result
            } catch (_: SecurityException) {
                PushctlFirebaseNotification.Suppress
            }
        }, cancel = { result ->
            manager.cancel(result.tag, result.id)
            result
        }) is PushctlFirebaseNotification.Post

    fun prepare(notification: PushctlNotification, configuration: PushctlConfiguration): PushctlFirebaseNotification =
        render(notification, configuration, post = { it }, cancel = { it })

    private fun render(
        notification: PushctlNotification,
        configuration: PushctlConfiguration,
        post: (PushctlFirebaseNotification.Post) -> PushctlFirebaseNotification,
        cancel: (PushctlFirebaseNotification.Cancel) -> PushctlFirebaseNotification,
    ): PushctlFirebaseNotification {
        val options = notification.androidOptions.toJson()
        val live = options.optJSONObject("live_update")
        val liveUpdate = options.isLiveUpdate()
        val (tag, id) = identity(notification)
        val event = live?.liveUpdateEvent()
        if (event == PushctlAndroidLiveUpdateEvent.END) {
            return liveUpdates.end(tag, id) { cancel(PushctlFirebaseNotification.Cancel(tag, id)) }
        }
        val generation = if (liveUpdate) {
            liveUpdates.begin(tag, id, notification.deliveryId, event == PushctlAndroidLiveUpdateEvent.START) ?: return PushctlFirebaseNotification.Suppress
        } else null

        val channelId = channelId(options, configuration)
        if (!manager.areNotificationsEnabled() || channelIsBlocked(channelId)) return PushctlFirebaseNotification.Suppress

        val encoded = PushctlPayload.encode(notification)
        val contentIntent = intent(notification, encoded, ACTION_OPEN, opensApp = true)
        val deleteIntent = intent(notification, encoded, ACTION_DISMISS, opensApp = false, liveUpdateGeneration = generation)
        val buttonIntents = notification.buttons.associate { button ->
            button.id to intent(notification, encoded, ACTION_BUTTON, button.opensApp, button)
        }
        val styles = PushctlNotificationStyles(resources)
        val styleOptions = options.optJSONObject("style")
        val selectedStyle = styles.select(notification, styleOptions, buttonIntents, liveUpdate)
        val smallIcon = resources.drawableId(options.stringOrNull("icon")) ?: configuration.notificationIcon?.takeUnless { it == 0 }
            ?: context.applicationInfo.icon.takeUnless { it == 0 } ?: android.R.drawable.ic_dialog_info
        val builder = NotificationCompat.Builder(context, channelId)
            .setSmallIcon(smallIcon)
            .setContentTitle(notification.title)
            .setContentText(notification.body)
            .setAutoCancel(!options.optBoolean("sticky") && !liveUpdate)
            .setContentIntent(contentIntent)
            .setDeleteIntent(deleteIntent)
            .setPriority(notification.androidOptions.notificationPriority?.nativeValue ?: NotificationCompat.PRIORITY_HIGH)
            .setStyle(selectedStyle)

        applyAppearance(builder, options, notification.androidOptions, liveUpdate)
        applyAlertSettings(builder, options)
        applyBubble(builder, options)
        if (liveUpdate) applyLiveUpdate(builder, live)
        val customizer = Pushctl.notificationCustomizer
        val actionCustomizer = customizer as? PushctlNotificationActionCustomizer
        val styleButtons = if (selectedStyle is NotificationCompat.CallStyle) styles.callButtonIds(styleOptions) else emptySet()
        for (button in notification.buttons) {
            if (button.id !in styleButtons) {
                builder.addAction(buildButton(notification, button, buttonIntents.getValue(button.id), smallIcon, actionCustomizer))
            }
        }
        customizer?.customize(notification, builder)
        builder.extras.putBoolean(EXTRA_PUSHCTL_NOTIFICATION, true)
        generation?.let { builder.extras.putString(EXTRA_LIVE_UPDATE_GENERATION, it) }

        val result = PushctlFirebaseNotification.Post(tag, id, builder.build())
        if (generation == null) return post(result)
        return liveUpdates.whileActive(tag, id, generation) { post(result) } ?: PushctlFirebaseNotification.Suppress
    }

    private fun channelId(options: JSONObject, configuration: PushctlConfiguration): String {
        if (Build.VERSION.SDK_INT >= 26) {
            val requested = options.stringOrNull("channel_id")
            if (requested != null && manager.getNotificationChannel(requested) != null) return requested
            if (manager.getNotificationChannel(configuration.notificationChannelId) == null) {
                Pushctl.createNotificationChannel(context, PushctlNotificationChannel(
                    configuration.notificationChannelId,
                    configuration.notificationChannelName,
                ))
            }
        }
        return configuration.notificationChannelId
    }

    private fun channelIsBlocked(id: String): Boolean {
        if (Build.VERSION.SDK_INT < 26) return false
        val channel = manager.getNotificationChannel(id) ?: return false
        return channel.importance == NotificationManager.IMPORTANCE_NONE ||
            (Build.VERSION.SDK_INT >= 28 && channel.group?.let(manager::getNotificationChannelGroup)?.isBlocked == true)
    }

    private fun applyAppearance(builder: NotificationCompat.Builder, options: JSONObject, presentation: PushctlAndroidNotificationOptions, liveUpdate: Boolean) {
        builder.setSubText(options.stringOrNull("subtitle"))
            .setTicker(options.stringOrNull("ticker"))
            .setGroup(options.stringOrNull("group"))
            .setGroupSummary(options.optBoolean("group_summary"))
            .setSortKey(options.stringOrNull("sort_key"))
            .setCategory(options.stringOrNull("category"))
            .setLocalOnly(options.optBoolean("local_only"))
            .setOngoing(options.optBoolean("ongoing", liveUpdate))
            .setOnlyAlertOnce(options.optBoolean("only_alert_once", liveUpdate))
            .setSilent(options.optBoolean("silent"))
            .setShortcutId(options.stringOrNull("shortcut_id"))
            .setSettingsText(options.stringOrNull("settings_text"))
        options.stringOrNull("color")?.let(::parseColor)?.let(builder::setColor)
        options.stringOrNull("large_icon")?.let(resources::bitmap)?.let { builder.setLargeIcon(it) }
        presentation.visibility?.nativeValue?.let(builder::setVisibility)
        presentation.groupAlertBehavior?.nativeValue?.let(builder::setGroupAlertBehavior)
        presentation.badgeIconType?.nativeValue?.let(builder::setBadgeIconType)
        options.intOrNull("notification_count")?.let(builder::setNumber)
        options.longOrNull("timeout_after_ms")?.let(builder::setTimeoutAfter)
        parseTimestamp(options.opt("event_time"))?.let { builder.setWhen(it).setShowWhen(true) }
        options.booleanOrNull("show_when")?.let(builder::setShowWhen)
        options.booleanOrNull("uses_chronometer")?.let(builder::setUsesChronometer)
        if (Build.VERSION.SDK_INT >= 24) {
            options.booleanOrNull("chronometer_count_down")?.let(builder::setChronometerCountDown)
        }
        options.booleanOrNull("colorized")?.let(builder::setColorized)
        options.booleanOrNull("allow_system_generated_contextual_actions")?.let(builder::setAllowSystemGeneratedContextualActions)
        options.optJSONObject("progress")?.let { progress ->
            builder.setProgress(progress.optInt("max"), progress.optInt("current"), progress.optBoolean("indeterminate"))
        }
    }

    private fun applyAlertSettings(builder: NotificationCompat.Builder, options: JSONObject) {
        if (Build.VERSION.SDK_INT >= 26) return
        val sound = options.stringOrNull("sound")
        val defaultSound = options.optBoolean("default_sound") || sound == "default"
        val defaultVibration = options.optBoolean("default_vibrate_timings")
        val defaultLights = options.optBoolean("default_light_settings")
        var defaults = 0
        if (defaultSound) defaults = defaults or NotificationCompat.DEFAULT_SOUND
        if (defaultVibration) defaults = defaults or NotificationCompat.DEFAULT_VIBRATE
        if (defaultLights) defaults = defaults or NotificationCompat.DEFAULT_LIGHTS
        if (defaults != 0) builder.setDefaults(defaults)
        if (!defaultSound && sound != null) resources.soundUri(sound)?.let(builder::setSound)
        if (!defaultVibration) {
            options.optJSONArray("vibrate_timings")?.strings()?.mapNotNull(::parseDuration)?.takeIf { it.isNotEmpty() }
                ?.let { builder.setVibrate(it.toLongArray()) }
        }
        if (!defaultLights) {
            options.optJSONObject("light_settings")?.let { lights ->
                val color = lights.optJSONObject("color")?.let(::parseLightColor) ?: return@let
                val on = parseDuration(lights.stringOrNull("light_on_duration")) ?: return@let
                val off = parseDuration(lights.stringOrNull("light_off_duration")) ?: return@let
                builder.setLights(color, on.coerceAtMost(Int.MAX_VALUE.toLong()).toInt(), off.coerceAtMost(Int.MAX_VALUE.toLong()).toInt())
            }
        }
    }

    private fun applyBubble(builder: NotificationCompat.Builder, options: JSONObject) {
        if (Build.VERSION.SDK_INT < 30) return
        val bubble = options.optJSONObject("bubble") ?: return
        val shortcutId = bubble.stringOrNull("shortcut_id") ?: options.stringOrNull("shortcut_id") ?: return
        val metadata = NotificationCompat.BubbleMetadata.Builder(shortcutId)
            .setDesiredHeight(bubble.optInt("desired_height"))
            .setAutoExpandBubble(bubble.optBoolean("auto_expand"))
            .setSuppressNotification(bubble.optBoolean("suppress_notification"))
            .build()
        builder.setShortcutId(shortcutId).setBubbleMetadata(metadata)
    }

    private fun applyLiveUpdate(builder: NotificationCompat.Builder, live: JSONObject?) {
        if (Build.VERSION.SDK_INT < 36) return
        // Android 16 reads these extras even when the project uses a pre-36 compile SDK.
        builder.addExtras(Bundle().apply {
            putBoolean("android.requestPromotedOngoing", true)
            live?.stringOrNull("short_critical_text")?.let { putString("android.shortCriticalText", it) }
        })
    }

    private fun buildButton(
        notification: PushctlNotification,
        button: PushctlNotificationButton,
        pendingIntent: PendingIntent,
        notificationIcon: Int,
        customizer: PushctlNotificationActionCustomizer?,
    ): NotificationCompat.Action {
        val android = button.androidOptions
        val needsIcon = android?.contextual == true || android?.styleHint == PushctlAndroidActionStyleHint.ICON_ONLY
        val icon = resources.drawableId(button.icon) ?: if (needsIcon) notificationIcon else 0
        val builder = NotificationCompat.Action.Builder(icon, button.text, pendingIntent)
            .setShowsUserInterface(button.opensApp)
            .setAuthenticationRequired(button.authenticationRequired)
        val semanticAction = android?.semanticAction?.nativeValue
            ?: if (button.input != null) NotificationCompat.Action.SEMANTIC_ACTION_REPLY else null
        semanticAction?.let(builder::setSemanticAction)
        android?.allowGeneratedReplies?.let(builder::setAllowGeneratedReplies)
        android?.contextual?.let(builder::setContextual)
        button.input?.let { input ->
            val allowFreeForm = input.allowFreeFormInput != false || input.choices.isEmpty()
            val remoteInput = RemoteInput.Builder(REPLY_KEY)
                .setLabel(input.placeholder ?: input.buttonText ?: button.text)
                .setAllowFreeFormInput(allowFreeForm)
            input.choices.takeIf(List<String>::isNotEmpty)?.let { remoteInput.setChoices(it.toTypedArray()) }
            input.editChoicesBeforeSending
                ?.takeUnless { it == PushctlEditChoicesBeforeSending.ENABLED && !allowFreeForm }
                ?.nativeValue?.let(remoteInput::setEditChoicesBeforeSending)
            builder.addRemoteInput(remoteInput.build())
        }
        customizer?.customize(notification, button, builder)
        return builder.build()
    }

    private fun intent(
        notification: PushctlNotification,
        encoded: String,
        operation: String,
        opensApp: Boolean,
        button: PushctlNotificationButton? = null,
        liveUpdateGeneration: String? = null,
    ): PendingIntent {
        val identity = Uri.Builder().scheme("pushctl").authority("notification").appendPath(notification.deliveryId)
            .appendPath(operation).apply { button?.let { appendPath(it.id) } }.build()
        val appIntent = if (opensApp) appIntent(notification, operation) else null
        val intent = appIntent ?: Intent(
            context,
            if (opensApp) PushctlNotificationOpenActivity::class.java else PushctlNotificationActionReceiver::class.java,
        ).setData(identity)
        intent.putExtra(EXTRA_ACTION, operation).putExtra(EXTRA_NOTIFICATION, encoded)
        button?.let { intent.putExtra(EXTRA_BUTTON_ID, it.id) }
        liveUpdateGeneration?.let { intent.putExtra(EXTRA_LIVE_UPDATE_GENERATION, it) }
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or when {
            button?.input == null -> PendingIntent.FLAG_IMMUTABLE
            Build.VERSION.SDK_INT >= 31 -> PendingIntent.FLAG_MUTABLE
            else -> 0
        }
        if (!opensApp) return PendingIntent.getBroadcast(context, 0, intent, flags)
        // The app's own activity carries no Pushctl data URI, so it is told apart from the other taps by its
        // identifier and request code. Otherwise FLAG_UPDATE_CURRENT would overwrite one notification's tap with another's.
        if (appIntent != null && Build.VERSION.SDK_INT >= 29) appIntent.identifier = identity.toString()
        val requestCode = if (appIntent != null) identity.toString().hashCode() else 0
        return PendingIntent.getActivity(context, requestCode, intent, flags, iconSplashScreenOptions())
    }

    /**
     * Opens the app's activity directly, without a trampoline activity in between, so a tap shows the app after a
     * single transition. A tap on the body follows the notification's `click_action` when it names an activity of
     * this app. Returns null when the app has no launcher activity; the tap then goes through the trampoline.
     */
    private fun appIntent(notification: PushctlNotification, operation: String): Intent? {
        val packageManager = context.packageManager
        val clickAction = if (operation == ACTION_OPEN) notification.androidOptions.toJson().stringOrNull("click_action") else null
        val target = clickAction?.let { Intent(it).setPackage(context.packageName) }
            ?.takeIf { it.resolveActivity(packageManager) != null }
            ?: packageManager.getLaunchIntentForPackage(context.packageName)
            ?: return null
        // SINGLE_TOP hands the tap to a running activity in onNewIntent instead of recreating it.
        return target.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
    }

    companion object {
        /**
         * Since Android 13 a launch that does not come from the launcher shows the splash screen as a plain background
         * without the app's icon. A tap that starts the app would then show an empty screen until the app draws, so the
         * tap asks for the same splash screen a launch from the launcher shows.
         */
        internal fun iconSplashScreenOptions(): Bundle? {
            if (Build.VERSION.SDK_INT < 33) return null
            return ActivityOptions.makeBasic().setSplashScreenStyle(android.window.SplashScreen.SPLASH_SCREEN_STYLE_ICON).toBundle()
        }

        /** Marks notifications that Pushctl rendered, so they can be told apart from the app's own. */
        internal const val EXTRA_PUSHCTL_NOTIFICATION = "com.pushctl.sdk.RENDERED"

        internal fun identity(notification: PushctlNotification): Pair<String?, Int> {
            val tag = notification.androidOptions.tag
            val id = notification.androidOptions.id ?: if (tag == null) notification.deliveryId.hashCode() else 0
            return tag to id
        }

    }
}

internal fun parseColor(value: String): Int? = runCatching { value.toColorInt() }.getOrNull()

private fun parseLightColor(color: JSONObject): Int {
    fun component(name: String, fallback: Double = 0.0): Int = (color.optDouble(name, fallback).coerceIn(0.0, 1.0) * 255).toInt()
    return Color.argb(component("alpha", 1.0), component("red"), component("green"), component("blue"))
}

private fun parseDuration(value: String?): Long? = value?.takeIf { it.endsWith('s') }?.dropLast(1)
    ?.toDoubleOrNull()?.takeIf { it.isFinite() && it >= 0 }?.let { (it * 1000).toLong() }

internal fun parseTimestamp(value: Any?): Long? = when (value) {
    is Number -> value.toLong()
    is String -> RFC3339.matchEntire(value)?.destructured?.let { (time, fraction, zone) ->
        val millis = fraction.padEnd(3, '0').take(3)
        val offset = if (zone == "Z") "+0000" else zone.replace(":", "")
        runCatching {
            SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSSZ", Locale.US).apply { isLenient = false }
                .parse("$time.$millis$offset")?.time
        }.getOrNull()
    }
    else -> null
}

private val RFC3339 = Regex("""(\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2})(?:\.(\d{1,9}))?(Z|[+-]\d{2}:\d{2})""")
