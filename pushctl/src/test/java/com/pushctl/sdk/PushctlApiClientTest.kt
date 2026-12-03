package com.pushctl.sdk

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.IOException

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class PushctlApiClientTest {
    private val context get() = RuntimeEnvironment.getApplication()
    private lateinit var store: PushctlStore

    @Before
    fun clearStore() {
        context.getSharedPreferences("com.pushctl.sdk", 0).edit().clear().commit()
        store = PushctlStore(context)
    }

    @Test
    fun `a rejected event does not block the events behind it`() {
        enqueue("rejected", "accepted")
        val sent = mutableListOf<String>()
        client { _, _, body ->
            val id = body.getString("event_id")
            sent += id
            if (id == "rejected") throw PushctlException(422, "{\"message\":\"invalid\"}")
        }.flushEvents()

        assertEquals(listOf("rejected", "accepted"), sent)
        assertEquals(0, store.queuedEvents().length())
    }

    @Test
    fun `an unreachable API keeps the queue for a later attempt`() {
        enqueue("first", "second")
        client { _, _, _ -> throw IOException("Connection refused") }.flushEvents()

        assertEquals(2, store.queuedEvents().length())
    }

    @Test
    fun `server and rate limit errors are retried`() {
        listOf(401, 403, 408, 429, 500, 502, 503).forEach {
            assertFalse("HTTP $it", PushctlApiClient.isPermanentFailure(PushctlException(it, "")))
        }
        listOf(400, 404, 409, 413, 422).forEach {
            assertTrue("HTTP $it", PushctlApiClient.isPermanentFailure(PushctlException(it, "")))
        }
        assertFalse(PushctlApiClient.isPermanentFailure(IOException("timeout")))
    }

    @Test
    fun `the queue is bounded and drops the oldest events`() {
        repeat(510) { enqueue("event-$it") }

        val events = store.queuedEvents()
        assertEquals(500, events.length())
        assertEquals("event-10", events.getJSONObject(0).getString("event_id"))
        assertEquals("event-509", events.getJSONObject(499).getString("event_id"))
    }

    @Test
    fun `an event is queued once`() {
        enqueue("same", "same")

        assertEquals(1, store.queuedEvents().length())
    }

    private fun enqueue(vararg ids: String) = ids.forEach { store.enqueueEvent(JSONObject().put("event_id", it)) }

    private fun client(transport: PushctlTransport) = PushctlApiClient(
        context,
        PushctlConfiguration("push_test_key", "https://api.pushctl.test/api/v1"),
        store,
        transport = transport,
    )
}
