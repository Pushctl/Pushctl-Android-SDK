package com.pushctl.sdk

import android.app.Notification
import android.app.NotificationChannel
import android.net.Uri
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.RemoteInput
import org.json.JSONObject

enum class PushctlPermission(val apiValue: String) {
    UNKNOWN("unknown"),
    NOT_DETERMINED("not_determined"),
    AUTHORIZED("authorized"),
    DENIED("denied"),
}

enum class PushctlEventType(val apiValue: String) {
    RECEIVED("received"),
    DISPLAYED("displayed"),
    OPENED("opened"),
    DISMISSED("dismissed"),
    ACTIONED("actioned"),
}

enum class PushctlRegistrationStatus(val apiValue: String) {
    UNREGISTERED("unregistered"),
    REGISTERING("registering"),
    REGISTERED("registered"),
    FAILED("failed"),
}

data class PushctlNotification @JvmOverloads constructor(
    val notificationId: String,
    val deliveryId: String,
    val title: String?,
    val body: String?,
    val imageUrl: String?,
    val actionUrl: String?,
    val data: Map<String, String>,
    val androidOptions: PushctlAndroidNotificationOptions = PushctlAndroidNotificationOptions(),
    val buttons: List<PushctlNotificationButton> = emptyList(),
    val isBackgroundMessage: Boolean = false,
    val customData: Map<String, Any?> = data,
)

class PushctlAndroidNotificationOptions internal constructor(private val payload: String = "{}") {
    private val values by lazy { JSONObject(payload) }

    fun toJson(): JSONObject = JSONObject(payload)

    val channelId: String? get() = values.stringOrNull("channel_id")
    val tag: String? get() = values.stringOrNull("tag")
    val id: Int? get() = values.intOrNull("id")
    val subtitle: String? get() = values.stringOrNull("subtitle")
    val icon: String? get() = values.stringOrNull("icon")
    val largeIcon: String? get() = values.stringOrNull("large_icon")
    val color: String? get() = values.stringOrNull("color")
    val sound: String? get() = values.stringOrNull("sound")
    val notificationCount: Int? get() = values.intOrNull("notification_count")
    val notificationPriority: PushctlAndroidNotificationPriority?
        get() = values.stringOrNull("notification_priority")?.let { value -> PushctlAndroidNotificationPriority.entries.firstOrNull { it.apiValue == value } }
    val visibility: PushctlAndroidNotificationVisibility?
        get() = values.stringOrNull("visibility")?.let { value -> PushctlAndroidNotificationVisibility.entries.firstOrNull { it.apiValue == value } }
    val category: PushctlAndroidNotificationCategory?
        get() = values.stringOrNull("category")?.let { value -> PushctlAndroidNotificationCategory.entries.firstOrNull { it.apiValue == value } }
    val groupAlertBehavior: PushctlAndroidGroupAlertBehavior?
        get() = values.stringOrNull("group_alert_behavior")?.let { value -> PushctlAndroidGroupAlertBehavior.entries.firstOrNull { it.apiValue == value } }
    val badgeIconType: PushctlAndroidBadgeIconType?
        get() = values.stringOrNull("badge_icon_type")?.let { value -> PushctlAndroidBadgeIconType.entries.firstOrNull { it.apiValue == value } }
    val styleType: PushctlAndroidNotificationStyle?
        get() = values.optJSONObject("style")?.notificationStyle()
    val callKind: PushctlAndroidCallKind?
        get() = values.optJSONObject("style")?.callKind()
    val liveUpdateEvent: PushctlAndroidLiveUpdateEvent?
        get() = values.optJSONObject("live_update")?.liveUpdateEvent()

    override fun equals(other: Any?): Boolean = other is PushctlAndroidNotificationOptions && payload == other.payload

    override fun hashCode(): Int = payload.hashCode()
}

enum class PushctlAndroidNotificationPriority(val apiValue: String, internal val nativeValue: Int) {
    UNSPECIFIED("PRIORITY_UNSPECIFIED", NotificationCompat.PRIORITY_DEFAULT),
    MIN("PRIORITY_MIN", NotificationCompat.PRIORITY_MIN),
    LOW("PRIORITY_LOW", NotificationCompat.PRIORITY_LOW),
    DEFAULT("PRIORITY_DEFAULT", NotificationCompat.PRIORITY_DEFAULT),
    HIGH("PRIORITY_HIGH", NotificationCompat.PRIORITY_HIGH),
    MAX("PRIORITY_MAX", NotificationCompat.PRIORITY_MAX),
}

enum class PushctlAndroidNotificationVisibility(val apiValue: String, internal val nativeValue: Int?) {
    UNSPECIFIED("VISIBILITY_UNSPECIFIED", null),
    PRIVATE("PRIVATE", NotificationCompat.VISIBILITY_PRIVATE),
    PUBLIC("PUBLIC", NotificationCompat.VISIBILITY_PUBLIC),
    SECRET("SECRET", NotificationCompat.VISIBILITY_SECRET),
}

enum class PushctlAndroidGroupAlertBehavior(val apiValue: String, internal val nativeValue: Int) {
    ALL("all", NotificationCompat.GROUP_ALERT_ALL),
    SUMMARY("summary", NotificationCompat.GROUP_ALERT_SUMMARY),
    CHILDREN("children", NotificationCompat.GROUP_ALERT_CHILDREN),
}

enum class PushctlAndroidBadgeIconType(val apiValue: String, internal val nativeValue: Int) {
    NONE("none", NotificationCompat.BADGE_ICON_NONE),
    SMALL("small", NotificationCompat.BADGE_ICON_SMALL),
    LARGE("large", NotificationCompat.BADGE_ICON_LARGE),
}

enum class PushctlAndroidNotificationCategory(val apiValue: String) {
    ALARM("alarm"),
    CALL("call"),
    EMAIL("email"),
    ERROR("err"),
    EVENT("event"),
    LOCATION_SHARING("location_sharing"),
    MESSAGE("msg"),
    MISSED_CALL("missed_call"),
    NAVIGATION("navigation"),
    PROGRESS("progress"),
    PROMO("promo"),
    RECOMMENDATION("recommendation"),
    REMINDER("reminder"),
    SERVICE("service"),
    SOCIAL("social"),
    STATUS("status"),
    STOPWATCH("stopwatch"),
    TRANSPORT("transport"),
    VOICEMAIL("voicemail"),
    WORKOUT("workout"),
}

enum class PushctlAndroidNotificationStyle(val apiValue: String) {
    BIG_TEXT("big_text"),
    BIG_PICTURE("big_picture"),
    INBOX("inbox"),
    MESSAGING("messaging"),
    CALL("call"),
    PROGRESS("progress"),
    METRIC("metric"),
}

enum class PushctlAndroidCallKind(val apiValue: String) {
    INCOMING("incoming"),
    ONGOING("ongoing"),
    SCREENING("screening"),
}

enum class PushctlAndroidLiveUpdateEvent(val apiValue: String) {
    START("start"),
    UPDATE("update"),
    END("end"),
}

internal fun JSONObject.notificationStyle(): PushctlAndroidNotificationStyle? =
    stringOrNull("type")?.let { value -> PushctlAndroidNotificationStyle.entries.firstOrNull { it.apiValue == value } }

internal fun JSONObject.callKind(): PushctlAndroidCallKind? =
    stringOrNull("kind")?.let { value -> PushctlAndroidCallKind.entries.firstOrNull { it.apiValue == value } }

internal fun JSONObject.liveUpdateEvent(): PushctlAndroidLiveUpdateEvent? =
    stringOrNull("event")?.let { value -> PushctlAndroidLiveUpdateEvent.entries.firstOrNull { it.apiValue == value } }

data class PushctlNotificationButton @JvmOverloads constructor(
    val id: String,
    val text: String,
    val icon: String? = null,
    val url: String? = null,
    val opensApp: Boolean = true,
    val input: PushctlNotificationTextInput? = null,
    val authenticationRequired: Boolean = false,
    val androidOptions: PushctlAndroidNotificationActionOptions? = null,
) {
    val behavior: PushctlNotificationButtonBehavior
        get() = if (opensApp) PushctlNotificationButtonBehavior.OPEN else PushctlNotificationButtonBehavior.BACKGROUND
}

enum class PushctlNotificationButtonBehavior(val apiValue: String) {
    OPEN("open"),
    BACKGROUND("background"),
}

data class PushctlAndroidNotificationActionOptions @JvmOverloads constructor(
    val semanticAction: PushctlAndroidSemanticAction? = null,
    val allowGeneratedReplies: Boolean? = null,
    val contextual: Boolean? = null,
    val emphasisHint: PushctlAndroidActionEmphasisHint? = null,
    val styleHint: PushctlAndroidActionStyleHint? = null,
)

enum class PushctlAndroidSemanticAction(val apiValue: String, internal val nativeValue: Int?) {
    NONE("none", NotificationCompat.Action.SEMANTIC_ACTION_NONE),
    REPLY("reply", NotificationCompat.Action.SEMANTIC_ACTION_REPLY),
    MARK_AS_READ("mark_as_read", NotificationCompat.Action.SEMANTIC_ACTION_MARK_AS_READ),
    MARK_AS_UNREAD("mark_as_unread", NotificationCompat.Action.SEMANTIC_ACTION_MARK_AS_UNREAD),
    DELETE("delete", NotificationCompat.Action.SEMANTIC_ACTION_DELETE),
    ARCHIVE("archive", NotificationCompat.Action.SEMANTIC_ACTION_ARCHIVE),
    MUTE("mute", NotificationCompat.Action.SEMANTIC_ACTION_MUTE),
    UNMUTE("unmute", NotificationCompat.Action.SEMANTIC_ACTION_UNMUTE),
    THUMBS_UP("thumbs_up", NotificationCompat.Action.SEMANTIC_ACTION_THUMBS_UP),
    THUMBS_DOWN("thumbs_down", NotificationCompat.Action.SEMANTIC_ACTION_THUMBS_DOWN),
    CALL("call", NotificationCompat.Action.SEMANTIC_ACTION_CALL),
    PLAY("play", null),
    PAUSE("pause", null),
    STOP("stop", null),
}

enum class PushctlAndroidActionEmphasisHint(val apiValue: String) {
    AUTO("auto"),
    PRIMARY("primary"),
    SECONDARY("secondary"),
}

enum class PushctlAndroidActionStyleHint(val apiValue: String) {
    AUTO("auto"),
    TEXT_ONLY("text_only"),
    ICON_AND_TEXT("icon_and_text"),
    ICON_ONLY("icon_only"),
}

data class PushctlNotificationTextInput @JvmOverloads constructor(
    val placeholder: String? = null,
    val buttonText: String? = null,
    val choices: List<String> = emptyList(),
    val allowFreeFormInput: Boolean? = null,
    val editChoicesBeforeSending: PushctlEditChoicesBeforeSending? = null,
)

enum class PushctlEditChoicesBeforeSending(val apiValue: String, internal val nativeValue: Int) {
    AUTO("auto", RemoteInput.EDIT_CHOICES_BEFORE_SENDING_AUTO),
    DISABLED("disabled", RemoteInput.EDIT_CHOICES_BEFORE_SENDING_DISABLED),
    ENABLED("enabled", RemoteInput.EDIT_CHOICES_BEFORE_SENDING_ENABLED),
}

data class PushctlNotificationAction(
    val notification: PushctlNotification,
    val actionId: String,
    val inputText: String?,
    val actionUrl: String?,
    val opensApp: Boolean,
)

data class PushctlNotificationChannel @JvmOverloads constructor(
    val id: String,
    val name: String,
    val importance: Int = NotificationManagerCompat.IMPORTANCE_HIGH,
    val description: String? = null,
    val sound: Uri? = null,
    val vibrationPattern: LongArray? = null,
    val lightColor: Int? = null,
    val showBadge: Boolean = true,
    val silent: Boolean = false,
    val groupId: String? = null,
)

/** Customize a channel after Pushctl applies its defaults and before Android registers the channel. */
fun interface PushctlNotificationChannelCustomizer {
    fun customize(channel: NotificationChannel)
}

data class PushctlSubscriptionState(
    val installationId: String,
    val externalUserId: String?,
    val permission: PushctlPermission,
    val pushToken: String?,
    val registrationStatus: PushctlRegistrationStatus,
    val registrationError: String?,
) {
    val isRegistered: Boolean
        get() = registrationStatus == PushctlRegistrationStatus.REGISTERED
}

fun interface PushctlNotificationListener {
    fun onNotification(notification: PushctlNotification)
}

fun interface PushctlNotificationActionListener {
    fun onAction(action: PushctlNotificationAction)
}

fun interface PushctlNotificationCustomizer {
    fun customize(notification: PushctlNotification, builder: NotificationCompat.Builder)
}

/** Implement alongside PushctlNotificationCustomizer to customize SDK-created actions before they are built. */
fun interface PushctlNotificationActionCustomizer {
    fun customize(
        notification: PushctlNotification,
        button: PushctlNotificationButton,
        builder: NotificationCompat.Action.Builder,
    )
}

/** Operations an app can return from Google's opt-in Firebase v2 mutable notification callback. */
sealed interface PushctlFirebaseNotification {
    data class Post(val tag: String?, val id: Int, val notification: Notification) : PushctlFirebaseNotification
    data class Cancel(val tag: String?, val id: Int) : PushctlFirebaseNotification
    data object Suppress : PushctlFirebaseNotification
    data object Unhandled : PushctlFirebaseNotification
}

fun interface PushctlOperationCallback {
    fun onComplete(error: Throwable?)
}

interface PushctlRegistrationListener {
    fun onRegistered(state: PushctlSubscriptionState)
    fun onRegistrationFailed(error: Throwable)
}

class PushctlRegistrationException(message: String, cause: Throwable? = null) : IllegalStateException(message, cause)
