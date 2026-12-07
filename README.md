# Pushctl Android SDK

Native Android push notifications with automatic installation registration and delivery analytics.

Create a **Client** token in Pushctl for the mobile app. Never embed a Full or Server token.

## Install

The SDK is published to Maven Central. Make sure `google()` and `mavenCentral()` are present in your dependency repositories, then configure Firebase in the app as usual.

```kotlin
dependencies {
    implementation("com.pushctl:pushctl-android:0.5.3")
}
```

Initialize once from your `Application` class:

```kotlin
class App : Application() {
    override fun onCreate() {
        super.onCreate()
        Pushctl.initialize(this, "push_live_your_mobile_key")
    }
}
```

Ask for permission from an Activity when the timing is right:

```kotlin
Pushctl.requestPermission(this)
```

Pushctl never blocks app startup. Registration, login and delivery events run in the background, and the SDK keeps working when the Pushctl API is unavailable:

- A confirmed installation stays registered while the API is unreachable. Registration is retried with backoff.
- Delivery events are queued (up to 500) and sent once the API is reachable again. An event the API rejects is dropped instead of holding up the queue.

Don't wait for registration during startup. Use `waitForRegistration` only for work that needs a confirmed installation, such as disabling another notification provider:

```kotlin
Pushctl.waitForRegistration { error ->
    if (error == null) {
        // Pushctl.subscriptionState().isRegistered is now true.
    } else {
        Log.w("Pushctl", "Not registered yet", error)
    }
}
```

Registration changes are also available as listener callbacks. Associate the installation with your signed-in user. The callback receives an error when the API could not confirm the change. Pushctl keeps the user locally and applies it at the next successful registration, unless the API refused it, so the app can continue:

```kotlin
Pushctl.login(user.id) { error ->
    if (error != null) Log.w("Pushctl", "Login not confirmed yet", error)
}
Pushctl.logout { error ->
    if (error != null) Log.w("Pushctl", "Logout not confirmed yet", error)
}
```

Handle notification opens:

```kotlin
Pushctl.addNotificationClickListener { notification ->
    notification.actionUrl?.let(router::open)
}
```

A tap opens your launcher activity directly, or the activity that the notification's `click_action` names. A running activity receives it in `onNewIntent`. Pushctl reads the tap from activities that extend `ComponentActivity`, such as `AppCompatActivity`. From other activities, forward the intent in `onCreate` and `onNewIntent` to `Pushctl.handleNotificationOpen(intent)`. A tap that arrives before `initialize` reaches the listener right away. Its delivery event is sent after `initialize`.

### Action buttons and background messages

Register action listeners from `Application.onCreate` so they are available when Android launches the process for a background action. The body tap still uses `addNotificationClickListener`. Each button reports its own `actionId` and can include `inputText` and `actionUrl`. Inline text input requires Android 7.0 or later.

Use `notification.buttons` to inspect the button definitions. Each button's `behavior` is a `PushctlNotificationButtonBehavior` value.

```kotlin
Pushctl.addNotificationActionListener { event ->
    when (event.actionId) {
        "view_order" -> event.actionUrl?.let(router::open)
        "reply" -> enqueueOrderReply(event.notification.data["order_id"], event.inputText)
    }
}

Pushctl.addBackgroundMessageListener { notification ->
    enqueueSync(notification.data)
}
```

For a background action, enqueue longer work from the native callback. For an inline reply, update or dismiss the notification once the app processes the text. `Pushctl.dismissNotification(context, event.notification)` dismisses an SDK-rendered notification using its original ID and tag.

`Pushctl.clearAllNotifications(context)` removes every notification Pushctl rendered from the notification drawer, for example when the app opens. Notifications posted by the app itself or by other SDKs, and live updates that are still in progress, are left in place. Notifications rendered by SDK versions before 0.5.1 are not recognized.

Use the button's `android` object to set `semantic_action`, `allow_generated_replies`, and `contextual`. A contextual action uses the notification's icon if the button has no available icon. For an inline reply, add `input.choices` to offer predefined text and set `input.allow_free_form_input` to `false` for a choice-only reply. Set `input.edit_choices_before_sending` to `auto`, `disabled`, or `enabled`. Editing requires free-form input. The selected or edited text arrives in the same `inputText` field. Android applies these settings where supported by the device, and controls the built-in actions of native call-style notifications.

The SDK automatically tracks `received`, `displayed`, `opened`, `dismissed`, and `actioned` events. Action analytics include the button ID. Reply text is available to the application callback. Events are persisted before sending and retried whenever the SDK starts, registers, or queues another event.

### Android-only notification options

Register channels before sending a notification that selects one by ID. On Android 8.0 or later, the channel and the user's settings control sound, vibration, lights, and notification importance. Older versions support per-notification sound, vibration, lights, and display priority.

```kotlin
Pushctl.createNotificationChannelGroup(this, "commerce", "Commerce", "Order and shipment alerts")
Pushctl.createNotificationChannel(this, PushctlNotificationChannel(
    id = "orders",
    name = "Orders",
    importance = NotificationManager.IMPORTANCE_DEFAULT,
    groupId = "commerce",
)) { channel ->
    channel.enableVibration(true)
}

Pushctl.setNotificationCustomizer { notification, builder ->
    if (notification.data["kind"] == "quiet_order_update") builder.setOnlyAlertOnce(true)
}
```

The channel customizer runs on Android 8.0 and later after Pushctl applies its defaults and before registration. It receives the native `NotificationChannel`. Check the Android version before using newer methods, such as conversation binding on Android 11 or vibration effects on Android 15. Android preserves applicable existing channel behavior and user settings when you register the same ID again. Group descriptions appear on Android 9 and later. [Android channel registration](https://developer.android.com/develop/ui/views/notifications/channels)

The SDK renderer supports localized Android string resources, small and large icons, images, accent color, badges, tags and IDs, grouping, visibility, expanded layouts, conversations, shortcut-based bubbles, calls, progress, and ongoing updates. Use a stable tag or ID for a Live Update. Eligible Android 16 QPR1 or later devices can promote an ongoing update, and earlier versions show ordinary ongoing progress. The OS controls promotion and conversation eligibility. The native customization hook can add app-specific layouts and intents. It runs while the notification is built, including when a push arrives in the background.

Use `live_update.event` values `start`, `update`, and `end` over the lifetime of a Live Update. Give each activity its own tag or ID to keep messages isolated if delivery is delayed. Pushctl remembers a tray dismissal or an end across app launches and ignores later updates for that tag and ID. When intentionally reusing that identity for a fresh activity, send a new `start`.

The notification model exposes presentation details through `androidOptions`, `buttons`, and `isBackgroundMessage`. Use the enum properties on `androidOptions` to inspect priority, visibility, category, group alert behavior, badge icon type, style, call kind, and Live Update event. Omitted or unrecognized values return `null`. `androidOptions.toJson()` returns a copy of the full Android presentation object.

`data` contains Firebase's string-valued custom data. On sends that preserve JSON types, `customData` also contains numbers, booleans, nulls, arrays, and objects, with literal strings kept as strings. It includes custom keys that share a name with a notification display field, such as `title`. Both are available in notification and button callbacks.

For metric cards, semantic text, and segmented progress, see the [Android 17 notification customizer example](examples/android-17-notifications/README.md). Apps opt into the newer AndroidX APIs while keeping the SDK's existing actions and older-device fallback.

An explicit FCM notification payload can be shown directly by Firebase while the app is in the background. Pushctl can consume its tracking data when the resulting intent reaches your activity. For custom activity routing, forward the intent to `Pushctl.handleNotificationOpen(intent)`. SDK-rendered buttons, display customization, and receive analytics depend on the SDK receiving the push before it is posted.

Use `Pushctl.subscribeToTopic` and `Pushctl.unsubscribeFromTopic` for FCM topic membership. Direct Boot is an opt-in native integration. Follow [Firebase's Direct Boot setup](https://firebase.google.com/docs/cloud-messaging/customize-messages/android-direct-boot), make your application and the Pushctl messaging service Direct Boot aware, and register `Pushctl.setDirectBootMessageListener` from code that can run before unlock. This listener receives the message before credential-protected storage is available. The standard SDK renderer and analytics initialize after unlock.

### Firebase AndroidConfigV2 preview

The normal SDK uses the stable Firebase Messaging dependency and can receive Firebase's legacy-compatible delivery. To own the v2 mutable notification and background sync callbacks, follow [Firebase's preview setup](https://firebase.google.com/docs/cloud-messaging/send/v2-api). Install the preview in the app and explicitly select `com.google.firebase:firebase-messaging:26.1.0-eap01`, which requires Android API 24 or later. Register your service for `com.google.firebase.MESSAGING_EVENT` and remove the default `com.pushctl.sdk.PushctlFirebaseMessagingService` entry using `tools:node="remove"` in the app manifest.

```kotlin
import com.google.firebase.messaging.NotificationResponse
import com.google.firebase.messaging.RemoteMessage
import com.pushctl.sdk.PushctlFirebaseMessagingService
import com.pushctl.sdk.PushctlFirebaseNotification

class AppMessagingService : PushctlFirebaseMessagingService() {
    override fun onNotificationReceived(message: RemoteMessage): NotificationResponse {
        return when (val result = preparePushctlFirebaseNotification(message)) {
            is PushctlFirebaseNotification.Post -> NotificationResponse.create(result.tag, result.id, result.notification)
            is PushctlFirebaseNotification.Cancel -> NotificationResponse.createCancel(result.tag, result.id)
            PushctlFirebaseNotification.Suppress -> NotificationResponse.suppress()
            // This example uses Pushctl for all mutable v2 messages. Handle other providers here if needed.
            PushctlFirebaseNotification.Unhandled -> NotificationResponse.suppress()
        }
    }

    override fun onBackgroundSyncReceived(message: RemoteMessage) {
        if (!handlePushctlFirebaseBackgroundSync(message)) handleOtherBackgroundMessage(message)
    }

    private fun handleOtherBackgroundMessage(message: RemoteMessage) {
        // Route your app's other background payloads here.
    }
}
```

The adapter prepares an Android notification for Firebase, including SDK buttons and tracking intents. Firebase owns the post or cancellation in these callbacks. The adapter records a receipt when it processes a tracked message, and button or open analytics can follow from the user's interaction. A prepared result does not confirm that Firebase displayed it. Direct FCM sends without Pushctl metadata use the app's `Unhandled` path. Use standard Firebase preview fallback with those sends when a client-side mutation is unnecessary.

For self-hosting or local development, pass your API root as the third argument:

```kotlin
Pushctl.initialize(this, key, "https://push.example.com/api/v1")
```

The host app must apply the Google Services plugin and include its Firebase `google-services.json`. No custom `FirebaseMessagingService` is required.

## Releasing

Push a semantic-version tag to publish the package to GitHub Packages and, when its signing and Central Portal secrets are configured, Maven Central. The workflow also creates a GitHub release:

```shell
git tag v0.5.3
git push origin v0.5.3
```
