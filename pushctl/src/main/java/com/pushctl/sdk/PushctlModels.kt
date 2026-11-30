package com.pushctl.sdk

import android.app.Notification
import android.net.Uri
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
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
    fun toJson(): JSONObject = JSONObject(payload)

    val channelId: String? get() = toJson().stringOrNull("channel_id")
    val tag: String? get() = toJson().stringOrNull("tag")
    val id: Int? get() = toJson().intOrNull("id")
    val subtitle: String? get() = toJson().stringOrNull("subtitle")
    val icon: String? get() = toJson().stringOrNull("icon")
    val largeIcon: String? get() = toJson().stringOrNull("large_icon")
    val color: String? get() = toJson().stringOrNull("color")
    val sound: String? get() = toJson().stringOrNull("sound")
    val notificationCount: Int? get() = toJson().intOrNull("notification_count")
    val notificationPriority: String? get() = toJson().stringOrNull("notification_priority")
    val visibility: String? get() = toJson().stringOrNull("visibility")

    override fun equals(other: Any?): Boolean = other is PushctlAndroidNotificationOptions && payload == other.payload

    override fun hashCode(): Int = payload.hashCode()
}

data class PushctlNotificationButton @JvmOverloads constructor(
    val id: String,
    val text: String,
    val icon: String? = null,
    val url: String? = null,
    val opensApp: Boolean = true,
    val input: PushctlNotificationTextInput? = null,
    val authenticationRequired: Boolean = false,
)

data class PushctlNotificationTextInput @JvmOverloads constructor(
    val placeholder: String? = null,
    val buttonText: String? = null,
)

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
