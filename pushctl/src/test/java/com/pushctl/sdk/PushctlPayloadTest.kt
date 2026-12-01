package com.pushctl.sdk

import android.content.Intent
import android.os.Bundle
import androidx.core.app.RemoteInput
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class PushctlPayloadTest {
    @Test
    fun `parses backend push envelope and preserves custom data`() {
        val notification = PushctlPayload.parse(mapOf(
            "_push" to "{\"notification_id\":\"notification-1\",\"delivery_id\":\"01K2DELIVERY\"}",
            "title" to "Hello",
            "body" to "World",
            "action_url" to "myapp://inbox",
            "account_id" to "42",
        ))

        requireNotNull(notification)
        assertEquals("notification-1", notification.notificationId)
        assertEquals("01K2DELIVERY", notification.deliveryId)
        assertEquals("Hello", notification.title)
        assertEquals("42", notification.data["account_id"])
        assertEquals("42", notification.customData["account_id"])
        assertNull(notification.data["_push"])
    }

    @Test
    fun `decodes specified custom JSON values without consuming literal strings or display fields`() {
        val metadata = """{
            "notification_id":"notification-1","delivery_id":"delivery-1",
            "data_json_keys":["active","count","properties","missing"],
            "data_content_overrides":{
                "title":"Application title","body":false,"image_url":null,"action_url":[1,null]
            }
        }""".trimIndent()
        val wire = mapOf(
            "_push" to metadata,
            "title" to "Display title",
            "body" to "Display body",
            "image_url" to "https://example.test/order.png",
            "action_url" to "myapp://inbox",
            "active" to "false",
            "count" to "0",
            "properties" to """{"active":true,"values":[2.5,null,"false"]}""",
            "missing" to "null",
            "string" to "false",
        )
        val notification = requireNotNull(PushctlPayload.parse(wire))

        assertEquals("Display title", notification.title)
        assertEquals("false", notification.data["active"])
        assertEquals(false, notification.customData["active"])
        assertEquals(0, notification.customData["count"])
        assertEquals(mapOf("active" to true, "values" to listOf(2.5, null, "false")), notification.customData["properties"])
        assertTrue(notification.customData.containsKey("missing"))
        assertNull(notification.customData["missing"])
        assertEquals("false", notification.customData["string"])
        assertNull(notification.data["title"])
        assertEquals("Application title", notification.customData["title"])
        assertEquals(false, notification.customData["body"])
        assertTrue(notification.customData.containsKey("image_url"))
        assertNull(notification.customData["image_url"])
        assertEquals(listOf(1, null), notification.customData["action_url"])
        assertEquals(notification, PushctlPayload.decode(PushctlPayload.encode(notification)))

        val intent = Intent().apply { wire.forEach { (key, value) -> putExtra(key, value) } }
        assertEquals(notification, PushctlPayload.takeFirebaseOpen(intent))
    }

    @Test
    fun `ignores pushes without delivery metadata`() {
        assertNull(PushctlPayload.parse(mapOf("title" to "Not a Pushctl message")))
    }

    @Test
    fun `reads typed presentation and carries Android buttons through tap serialization`() {
        val notification = requireNotNull(PushctlPayload.parse(mapOf(
            "_push" to "{\"notification_id\":\"notification-1\",\"delivery_id\":\"delivery-1\"}",
            "title" to "Shared title",
            "_push_options" to """{
              "background":true,
              "buttons":[{"id":"shared","text":"Shared"}],
              "android":{
                "title":"Android title","notification_count":0,"tag":"order-1","id":0,"sticky":false,
                "buttons":[{"id":"reply","text":"Reply","behavior":"background","input":{"placeholder":"Message"}}]
              }
            }""".trimIndent(),
        )))

        assertEquals("Android title", notification.title)
        assertEquals("order-1", notification.androidOptions.tag)
        assertEquals(0, notification.androidOptions.id)
        assertEquals(0, notification.androidOptions.toJson().optInt("notification_count"))
        assertFalse(notification.androidOptions.toJson().optBoolean("sticky"))
        assertTrue(notification.isBackgroundMessage)
        assertEquals(listOf("reply"), notification.buttons.map { it.id })
        assertFalse(notification.buttons.single().opensApp)
        assertEquals(PushctlNotificationButtonBehavior.BACKGROUND, notification.buttons.single().behavior)
        assertEquals("Message", notification.buttons.single().input?.placeholder)
        assertNull(notification.data["_push_options"])
        assertEquals(notification, PushctlPayload.decode(PushctlPayload.encode(notification)))
    }

    @Test
    fun `takes Firebase displayed notification once and preserves application extras`() {
        val intent = Intent().putExtra("_push", "{\"notification_id\":\"notification-1\",\"delivery_id\":\"delivery-1\"}")
            .putExtra("order_id", "42")
            .putExtra("google.message_id", "firebase-id")

        val notification = requireNotNull(PushctlPayload.takeFirebaseOpen(intent))

        assertEquals(mapOf("order_id" to "42"), notification.data)
        assertEquals("42", intent.getStringExtra("order_id"))
        assertNull(PushctlPayload.takeFirebaseOpen(intent))
    }

    @Test
    fun `recognizes inline replies by stable action ID`() {
        val button = PushctlNotificationButton("reply", "Reply", url = "myapp://order/42", opensApp = false,
            input = PushctlNotificationTextInput())
        val notification = PushctlNotification("notification-1", "delivery-1", null, null, null, null, emptyMap(),
            buttons = listOf(button))
        val intent = Intent().putExtra(PushctlNotificationActionReceiver.EXTRA_BUTTON_ID, "reply")
        val remoteInput = RemoteInput.Builder(PushctlNotificationActionReceiver.REPLY_KEY).build()
        RemoteInput.addResultsToIntent(arrayOf(remoteInput), intent, Bundle().apply {
            putCharSequence(PushctlNotificationActionReceiver.REPLY_KEY, "Picked up")
        })

        val action = requireNotNull(PushctlNotificationActionReceiver.action(intent, notification))

        assertEquals("reply", action.actionId)
        assertEquals("Picked up", action.inputText)
        assertEquals("myapp://order/42", action.actionUrl)
        assertFalse(action.opensApp)
        assertNull(PushctlNotificationActionReceiver.action(intent.putExtra(PushctlNotificationActionReceiver.EXTRA_BUTTON_ID, "other"), notification))
    }
}
