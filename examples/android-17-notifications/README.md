# Android 17 notification styles

Use [Android17NotificationCustomizer.java](Android17NotificationCustomizer.java) in an Android app to render Pushctl's metric, semantic text, and segmented progress options. The example uses the public AndroidX `NotificationCompat` APIs on the builder Pushctl already prepares. The original channel, replacement tag, notification ID, and action intents stay in place.

## App setup

Compile the host app with Android SDK 37 or later and use AndroidX Core 1.19.1 or later. Core 1.19.1 requires Android Gradle Plugin 9.1.0 at minimum. Use a plugin version that supports the app's compile SDK, such as AGP 9.3 for API 37. Pushctl Android and Capacitor consumers that skip this example keep their existing dependencies and build configuration.

```kotlin
dependencies {
    implementation("com.pushctl:pushctl-android:0.5.2")
    implementation("androidx.core:core:1.19.1")
}
```

Copy the Java file into the Android app and change its package if needed. Register it in your native `Application.onCreate`, before handling incoming messages. Capacitor apps use the same native registration. If the app already has a customizer, invoke the adapter's methods from the matching hooks in your customizer.

```kotlin
Pushctl.setNotificationCustomizer(Android17NotificationCustomizer(this))
```

## Metric and semantic text options

The `options.android` object below renders a metric card on Android 17 or later. Send a normal `body` so older OS versions and apps without the customizer still show the essential information. For semantic text, Pushctl can derive the fallback body by joining the text fragments when no body is supplied.

```json
{
  "title": "Order arriving",
  "body": "On time · 2.5 km away",
  "tag": "order-42",
  "id": 42,
  "channel_id": "orders",
  "live_update": { "event": "start" },
  "semantic_text": [
    { "text": "On time", "semantic_style": "safe" },
    { "text": " · 2.5 km away" }
  ],
  "style": {
    "type": "metric",
    "metrics": [
      { "label": "Distance", "value_type": "decimal", "value": 2.5, "unit": "km", "max_fraction_digits": 1 },
      { "label": "Status", "value_type": "text", "value": "On time", "semantic_style": "safe" }
    ],
    "critical_metric": 0
  }
}
```

Send one to three metrics. `critical_metric` is a zero-based index, defaults to the first metric, and accepts `-1` to disable the critical metric. Android decides whether the critical metric appears in the status-bar chip. Semantic styles are `unspecified`, `info`, `safe`, `caution`, and `danger`. Semantic text applies to the notification's content text on Android 17.

| `value_type` | `value` and optional settings |
| --- | --- |
| `integer` | 32-bit integer, optional `unit` |
| `decimal` | Finite number representable as a float, optional `unit`, `min_fraction_digits`, and `max_fraction_digits` |
| `text` | String, optional `unit` |
| `date` | ISO local date such as `2026-11-30`, optional `format` of `automatic`, `long_date`, or `short_date` |
| `time` | ISO local time such as `17:30` |
| `timer`, `stopwatch` | RFC 3339 instant, optional `format` of `adaptive` or `chronometer`. A timer counts down to the instant. A stopwatch counts up from the instant. |
| `paused_timer`, `paused_stopwatch` | Nonnegative integer milliseconds, optional `format` of `adaptive` or `chronometer` |

## Segmented progress

Use `style.type: "progress"` with `progress.max`, `progress.current`, and optional `progress.indeterminate`. Add positive-length `style.segments` whose lengths sum to `progress.max`. Specify `style.points` with positions from 1 through that maximum. Each segment or point can carry `id`, `color`, and `semantic_style`.

```json
{
  "progress": { "max": 100, "current": 75 },
  "style": {
    "type": "progress",
    "segments": [
      { "id": 1, "length": 60, "color": "#2E7D32", "semantic_style": "safe" },
      { "id": 2, "length": 40, "color": "#1565C0", "semantic_style": "info" }
    ],
    "points": [{ "id": 3, "position": 60, "semantic_style": "caution" }],
    "styled_by_progress": true
  }
}
```

Optional `tracker_icon`, `start_icon`, and `end_icon` values refer to bundled drawable or mipmap names. Android 16 can render the segments, points, and explicit colors. Android 17 can also apply semantic styles. Older devices keep the SDK's basic progress bar and normal text. Live Update promotion remains subject to the device's eligibility rules and the user's settings.

## Action appearance and media semantics

On Android 17, set a button's `android.emphasis_hint` to `auto`, `primary`, or `secondary` and `android.style_hint` to `auto`, `text_only`, `icon_and_text`, or `icon_only`. Use `android.semantic_action` values `play`, `pause`, or `stop` for media controls. These options work on SDK-created buttons. Android decides how to present the action and supplies the built-in actions of native call-style notifications.

The action customizer receives the builder after Pushctl has attached the button's pending intent and inline reply. Older devices still show the action and deliver the same callback. [Android notification action builder](https://developer.android.com/reference/android/app/Notification.Action.Builder)

[Android 17 notification features](https://developer.android.com/about/versions/17/features) · [MetricStyle](https://developer.android.com/reference/androidx/core/app/NotificationCompat.MetricStyle) · [ProgressStyle](https://developer.android.com/reference/androidx/core/app/NotificationCompat.ProgressStyle)
