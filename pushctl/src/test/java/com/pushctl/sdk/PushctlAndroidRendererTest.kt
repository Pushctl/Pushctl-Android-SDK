package com.pushctl.sdk

import android.app.Notification
import android.app.NotificationManager
import com.google.firebase.messaging.RemoteMessage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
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
