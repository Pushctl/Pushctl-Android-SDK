package com.pushctl.sdk

import android.app.Notification
import android.app.NotificationChannelGroup
import android.app.NotificationManager
import android.os.Bundle
import androidx.core.app.NotificationCompat
import androidx.core.app.RemoteInput
import com.google.firebase.messaging.RemoteMessage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class PushctlAndroidRendererTest {
    @Test
    fun `exposes documented presentation enums and preserves unfamiliar wire values`() {
        val options = PushctlAndroidNotificationOptions("""{
            "notification_priority":"PRIORITY_HIGH",
            "visibility":"PRIVATE",
            "category":"msg",
            "group_alert_behavior":"summary",
            "badge_icon_type":"small",
            "style":{"type":"call","kind":"incoming"},
            "live_update":{"event":"start"}
        }""")
        val futureOptions = PushctlAndroidNotificationOptions("""{"style":{"type":"future_style"}}""")

        assertEquals(PushctlAndroidNotificationPriority.HIGH, options.notificationPriority)
        assertEquals(PushctlAndroidNotificationVisibility.PRIVATE, options.visibility)
        assertEquals(PushctlAndroidNotificationCategory.MESSAGE, options.category)
        assertEquals(PushctlAndroidGroupAlertBehavior.SUMMARY, options.groupAlertBehavior)
        assertEquals(PushctlAndroidBadgeIconType.SMALL, options.badgeIconType)
        assertEquals(PushctlAndroidNotificationStyle.CALL, options.styleType)
        assertEquals(PushctlAndroidCallKind.INCOMING, options.callKind)
        assertEquals(PushctlAndroidLiveUpdateEvent.START, options.liveUpdateEvent)
        assertNull(futureOptions.styleType)
        assertEquals("future_style", futureOptions.toJson().getJSONObject("style").getString("type"))
    }

    @Test
    fun `customizes channel defaults before registering with Android`() {
        val context = RuntimeEnvironment.getApplication()
        val manager = requireNotNull(context.getSystemService(NotificationManager::class.java))
        val options = PushctlNotificationChannel("custom", "Custom", description = "Default", showBadge = false)

        Pushctl.createNotificationChannel(context, options) { channel ->
            assertNull(manager.getNotificationChannel("custom"))
            assertEquals("Default", channel.description)
            assertFalse(channel.canShowBadge())
            channel.enableVibration(true)
            channel.enableLights(true)
            channel.description = "Customized"
        }

        val registered = requireNotNull(manager.getNotificationChannel("custom"))
        assertEquals("Customized", registered.description)
        assertTrue(registered.shouldVibrate())
        assertTrue(registered.shouldShowLights())
        assertFalse(registered.canShowBadge())
    }

    @Test
    fun `registers optional channel group descriptions`() {
        val context = RuntimeEnvironment.getApplication()
        val manager = requireNotNull(context.getSystemService(NotificationManager::class.java))

        Pushctl.createNotificationChannelGroup(context, "described", "Described", "Order and shipment alerts")
        Pushctl.createNotificationChannelGroup(context, "legacy", "Legacy")

        assertEquals("Order and shipment alerts", requireNotNull(manager.getNotificationChannelGroup("described")).description)
        assertNull(requireNotNull(manager.getNotificationChannelGroup("legacy")).description)
    }

    @Test
    fun `suppresses notifications for channels in a blocked group`() {
        val context = RuntimeEnvironment.getApplication()
        val manager = requireNotNull(context.getSystemService(NotificationManager::class.java))
        shadowOf(manager).setNotificationsEnabled(true)
        val blockedGroup = NotificationChannelGroup("blocked", "Blocked")
        // Simulate the system-owned group setting in this test.
        NotificationChannelGroup::class.java.getMethod("setBlocked", Boolean::class.javaPrimitiveType)
            .invoke(blockedGroup, true)
        manager.createNotificationChannelGroup(blockedGroup)
        Pushctl.createNotificationChannelGroup(context, "allowed", "Allowed")
        Pushctl.createNotificationChannel(context, PushctlNotificationChannel("muted-group", "Muted group", groupId = "blocked"))
        Pushctl.createNotificationChannel(context, PushctlNotificationChannel("allowed-group", "Allowed group", groupId = "allowed"))
        val blocked = PushctlNotification("notification", "delivery", "Order ready", null, null, null, emptyMap(),
            androidOptions = PushctlAndroidNotificationOptions("""{"channel_id":"muted-group"}"""))
        val allowed = blocked.copy(
            androidOptions = PushctlAndroidNotificationOptions("""{"channel_id":"allowed-group"}"""),
        )
        val renderer = PushctlAndroidRenderer(context)
        val configuration = PushctlConfiguration("mobile-token")

        assertTrue(requireNotNull(manager.getNotificationChannelGroup("blocked")).isBlocked)
        assertEquals(NotificationManager.IMPORTANCE_HIGH, requireNotNull(manager.getNotificationChannel("muted-group")).importance)
        assertEquals(PushctlFirebaseNotification.Suppress, renderer.prepare(blocked, configuration))
        assertFalse(renderer.display(blocked, configuration))
        assertTrue(manager.activeNotifications.isEmpty())
        assertTrue(renderer.display(allowed, configuration))
        assertEquals("allowed-group", manager.activeNotifications.single().notification.channelId)
    }

    @Test
    fun `clears only Pushctl notifications`() {
        val context = RuntimeEnvironment.getApplication()
        val manager = requireNotNull(context.getSystemService(NotificationManager::class.java))
        shadowOf(manager).setNotificationsEnabled(true)
        val configuration = PushctlConfiguration("mobile-token")
        val notification = requireNotNull(PushctlPayload.parse(mapOf(
            "_push" to """{"notification_id":"notification","delivery_id":"clear-me"}""",
            "title" to "Order shipped",
        )))
        assertTrue(PushctlAndroidRenderer(context).display(notification, configuration))
        val appNotification = NotificationCompat.Builder(context, configuration.notificationChannelId)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle("Uploading video")
            .build()
        manager.notify("app", 7, appNotification)

        Pushctl.clearAllNotifications(context)

        val remaining = manager.activeNotifications.single()
        assertEquals("app", remaining.tag)
        assertEquals(7, remaining.id)
    }

    @Test
    fun `renders configured Android action metadata and returns the selected reply text`() {
        val context = RuntimeEnvironment.getApplication()
        val manager = requireNotNull(context.getSystemService(NotificationManager::class.java))
        shadowOf(manager).setNotificationsEnabled(true)
        val notification = requireNotNull(PushctlPayload.parse(mapOf(
            "_push" to """{"notification_id":"notification","delivery_id":"choices"}""",
            "title" to "Choose a delivery option",
            "_push_options" to """{"buttons":[
                {"id":"choose","text":"Choose","behavior":"background",
                 "android":{"semantic_action":"mark_as_read","allow_generated_replies":false,"contextual":true},
                 "input":{"choices":["Today","Tomorrow"],"allow_free_form_input":false,"edit_choices_before_sending":"disabled"}},
                {"id":"legacy","text":"Reply","input":{"allow_free_form_input":false,"edit_choices_before_sending":"enabled"}}
            ]}""",
        )))
        val prepared = PushctlAndroidRenderer(context).prepare(notification, PushctlConfiguration("mobile-token"))
            as PushctlFirebaseNotification.Post
        val (choiceAction, legacyAction) = prepared.notification.actions
        val choiceInput = choiceAction.remoteInputs.single()
        val legacyInput = legacyAction.remoteInputs.single()

        assertEquals(Notification.Action.SEMANTIC_ACTION_MARK_AS_READ, choiceAction.semanticAction)
        assertFalse(choiceAction.allowGeneratedReplies)
        assertTrue(choiceAction.isContextual)
        assertEquals(listOf("Today", "Tomorrow"), choiceInput.choices.toList())
        assertFalse(choiceInput.allowFreeFormInput)
        assertEquals(RemoteInput.EDIT_CHOICES_BEFORE_SENDING_DISABLED, choiceInput.editChoicesBeforeSending)
        assertEquals(Notification.Action.SEMANTIC_ACTION_REPLY, legacyAction.semanticAction)
        assertTrue(legacyInput.allowFreeFormInput)

        val intent = shadowOf(choiceAction.actionIntent).savedIntent
        val compatInput = RemoteInput.Builder(choiceInput.resultKey).build()
        RemoteInput.addResultsToIntent(arrayOf(compatInput), intent, Bundle().apply {
            putCharSequence(choiceInput.resultKey, "Tomorrow")
        })
        val retained = requireNotNull(PushctlPayload.decode(intent.getStringExtra(PushctlNotificationActionReceiver.EXTRA_NOTIFICATION)))
        val result = requireNotNull(PushctlNotificationActionReceiver.action(intent, retained))
        assertEquals(notification, retained)
        assertEquals("choose", result.actionId)
        assertEquals("Tomorrow", result.inputText)
    }

    @Test
    fun `action customizer receives Android 17 hints and retains the interaction intent on older devices`() {
        val context = RuntimeEnvironment.getApplication()
        val manager = requireNotNull(context.getSystemService(NotificationManager::class.java))
        shadowOf(manager).setNotificationsEnabled(true)
        val notification = requireNotNull(PushctlPayload.parse(mapOf(
            "_push" to """{"notification_id":"notification","delivery_id":"media-action"}""",
            "title" to "Playing",
            "_push_options" to """{"buttons":[
                {"id":"pause","text":"Pause","android":{"semantic_action":"pause","emphasis_hint":"primary","style_hint":"icon_only"}}
            ]}""",
        )))
        val renderer = PushctlAndroidRenderer(context)
        val configuration = PushctlConfiguration("mobile-token")
        val plain = renderer.prepare(notification, configuration) as PushctlFirebaseNotification.Post
        val originalAction = plain.notification.actions.single()
        assertEquals(Notification.Action.SEMANTIC_ACTION_NONE, originalAction.semanticAction)

        var customized = false
        Pushctl.setNotificationCustomizer(object : PushctlNotificationCustomizer, PushctlNotificationActionCustomizer {
            override fun customize(notification: PushctlNotification, builder: NotificationCompat.Builder) = Unit

            override fun customize(
                notification: PushctlNotification,
                button: PushctlNotificationButton,
                builder: NotificationCompat.Action.Builder,
            ) {
                assertEquals("media-action", notification.deliveryId)
                assertEquals(PushctlAndroidSemanticAction.PAUSE, button.androidOptions?.semanticAction)
                assertEquals(PushctlAndroidActionEmphasisHint.PRIMARY, button.androidOptions?.emphasisHint)
                assertEquals(PushctlAndroidActionStyleHint.ICON_ONLY, button.androidOptions?.styleHint)
                builder.setAllowGeneratedReplies(false)
                customized = true
            }
        })
        try {
            val prepared = renderer.prepare(notification, configuration) as PushctlFirebaseNotification.Post
            val action = prepared.notification.actions.single()
            assertTrue(customized)
            assertEquals(originalAction.actionIntent, action.actionIntent)
            assertFalse(action.allowGeneratedReplies)
            val intent = shadowOf(action.actionIntent).savedIntent
            val retained = PushctlPayload.decode(intent.getStringExtra(PushctlNotificationActionReceiver.EXTRA_NOTIFICATION))
            assertEquals(notification, retained)
        } finally {
            Pushctl.setNotificationCustomizer(null)
        }
    }

    @Test
    fun `uses registered channel and replaces visible notification under stable tag and ID`() {
        val context = RuntimeEnvironment.getApplication()
        Pushctl.createNotificationChannel(context, PushctlNotificationChannel("orders", "Orders"))
        val manager = requireNotNull(context.getSystemService(NotificationManager::class.java))
        shadowOf(manager).setNotificationsEnabled(true)
        val config = PushctlConfiguration("mobile-token")
        val options = PushctlAndroidNotificationOptions("""{
            "channel_id":"orders","tag":"order-42","id":0,"notification_count":4,"group":"orders","ongoing":true,
            "progress":{"max":100,"current":35,"indeterminate":false}
        }""".trimIndent())
        val buttons = listOf(
            PushctlNotificationButton("view", "View"),
            PushctlNotificationButton("reply", "Reply", opensApp = false, input = PushctlNotificationTextInput()),
        )
        val notification = PushctlNotification("notification-1", "delivery-1", "Queued", "Order 42", null, null,
            emptyMap(), androidOptions = options, buttons = buttons)

        val staged = PushctlAndroidRenderer(context).prepare(notification, config) as PushctlFirebaseNotification.Post
        assertEquals("order-42", staged.tag)
        assertEquals(0, staged.id)
        assertTrue(manager.activeNotifications.isEmpty())

        assertTrue(PushctlAndroidRenderer(context).display(notification, config))
        assertTrue(PushctlAndroidRenderer(context).display(notification.copy(deliveryId = "delivery-2", title = "Ready"), config))

        val displayed = manager.activeNotifications.single().notification
        assertEquals("orders", displayed.channelId)
        assertEquals("Ready", displayed.extras.getCharSequence(Notification.EXTRA_TITLE))
        assertEquals(4, displayed.number)
        assertEquals("orders", displayed.group)
        assertEquals(35, displayed.extras.getInt(Notification.EXTRA_PROGRESS))
        assertEquals(2, displayed.actions.size)
        assertNotEquals(displayed.contentIntent, displayed.actions[0].actionIntent)
        assertTrue(displayed.actions[0].actionIntent.isActivity)
        assertTrue(displayed.actions[1].actionIntent.isBroadcast)
        assertEquals(1, displayed.actions[1].remoteInputs.size)

        val end = notification.copy(androidOptions = PushctlAndroidNotificationOptions(
            """{"tag":"order-42","id":0,"live_update":{"event":"end"}}""",
        ))
        assertEquals(PushctlFirebaseNotification.Cancel("order-42", 0), PushctlAndroidRenderer(context).prepare(end, config))
        assertEquals(1, manager.activeNotifications.size)
        assertFalse(PushctlAndroidRenderer(context).display(end, config))
        assertTrue(manager.activeNotifications.isEmpty())
    }

    @Test
    fun `dismissal suppresses live updates until a fresh explicit start`() {
        val context = RuntimeEnvironment.getApplication()
        val manager = requireNotNull(context.getSystemService(NotificationManager::class.java))
        shadowOf(manager).setNotificationsEnabled(true)
        val config = PushctlConfiguration("mobile-token")
        val notification = PushctlNotification("shipment", "first", "Processing", null, null, null, emptyMap())
        fun delivery(deliveryId: String, event: String, id: Int = 0) = notification.copy(
            deliveryId = deliveryId,
            androidOptions = PushctlAndroidNotificationOptions(
                """{"tag":"shipment-42","id":$id,"live_update":{"event":"$event"}}""",
            ),
        )

        val start = delivery("start-1", "start")
        assertTrue(PushctlAndroidRenderer(context).display(start, config))
        val firstDeleteIntent = shadowOf(manager.activeNotifications.single().notification.deleteIntent).savedIntent
        assertTrue(PushctlAndroidRenderer(context).display(delivery("update-1", "update"), config))
        PushctlNotificationActionReceiver().onReceive(context, firstDeleteIntent)
        assertTrue(manager.activeNotifications.isEmpty())

        assertFalse(PushctlAndroidRenderer(context).display(delivery("update-2", "update"), config))
        assertFalse(PushctlAndroidRenderer(context).display(start, config))
        assertEquals(
            PushctlFirebaseNotification.Suppress,
            PushctlAndroidRenderer(context).prepare(delivery("update-3", "update"), config),
        )

        assertTrue(PushctlAndroidRenderer(context).display(delivery("start-2", "start"), config))
        PushctlNotificationActionReceiver().onReceive(context, firstDeleteIntent)
        assertEquals(1, manager.activeNotifications.size)
        assertTrue(PushctlAndroidRenderer(context).display(delivery("update-4", "update"), config))
        assertTrue(PushctlAndroidRenderer(context).display(delivery("another-update", "update", id = 1), config))
        assertEquals(2, manager.activeNotifications.size)

        val update = manager.activeNotifications.single { it.id == 0 }
        val lastDeleteIntent = shadowOf(update.notification.deleteIntent).savedIntent
        val ordinary = notification.copy(
            deliveryId = "finished",
            androidOptions = PushctlAndroidNotificationOptions("""{"tag":"shipment-42","id":0}"""),
        )
        assertTrue(PushctlAndroidRenderer(context).display(ordinary, config))
        PushctlNotificationActionReceiver().onReceive(context, lastDeleteIntent)
        assertEquals(2, manager.activeNotifications.size)
        assertFalse(PushctlAndroidRenderer(context).display(delivery("update-5", "update"), config))
    }

    @Test
    fun `end suppresses late live updates without blocking ordinary notifications`() {
        val context = RuntimeEnvironment.getApplication()
        val manager = requireNotNull(context.getSystemService(NotificationManager::class.java))
        shadowOf(manager).setNotificationsEnabled(true)
        val config = PushctlConfiguration("mobile-token")
        val notification = PushctlNotification("delivery", "late-update", "Processing", null, null, null, emptyMap())
        val end = notification.copy(
            deliveryId = "end",
            androidOptions = PushctlAndroidNotificationOptions(
                """{"tag":"shipment-42","live_update":{"event":"end"}}""",
            ),
        )
        val lateUpdate = notification.copy(
            androidOptions = PushctlAndroidNotificationOptions("""{"tag":"shipment-42","live_update":true}"""),
        )
        val ordinary = notification.copy(
            deliveryId = "ordinary",
            androidOptions = PushctlAndroidNotificationOptions("""{"tag":"shipment-42"}"""),
        )
        val start = notification.copy(
            deliveryId = "start",
            androidOptions = PushctlAndroidNotificationOptions("""{"tag":"shipment-42","live_update":{"event":"start"}}"""),
        )

        assertFalse(PushctlAndroidRenderer(context).display(end, config))
        assertFalse(PushctlAndroidRenderer(context).display(lateUpdate, config))
        assertTrue(PushctlAndroidRenderer(context).display(ordinary, config))
        assertTrue(PushctlAndroidRenderer(context).display(start, config))
        assertTrue(PushctlAndroidRenderer(context).display(lateUpdate.copy(deliveryId = "later-activity-update"), config))
        assertEquals(1, manager.activeNotifications.size)
    }

    @Test
    fun `buffers multiple cold start interactions for the first listener`() {
        val seen = mutableListOf<String>()
        val listeners = PushctlInteractionListeners<String, MutableList<String>> { listener, event -> listener.add(event) }
        listeners.emit("open")
        listeners.emit("reply")
        assertTrue(listeners.add(seen))
        listeners.emit("next")
        assertEquals(listOf("open", "reply", "next"), seen)
    }

    @Test
    fun `leaves untracked Firebase preview messages to the app`() {
        val service = object : PushctlFirebaseMessagingService() {
            fun prepare(message: RemoteMessage) = preparePushctlFirebaseNotification(message)
            fun sync(message: RemoteMessage) = handlePushctlFirebaseBackgroundSync(message)
        }
        val message = RemoteMessage.Builder("test-target").addData("kind", "app-specific").build()

        assertEquals(PushctlFirebaseNotification.Unhandled, service.prepare(message))
        assertFalse(service.sync(message))
    }
}
