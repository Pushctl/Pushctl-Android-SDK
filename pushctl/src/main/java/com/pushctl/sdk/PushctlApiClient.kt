package com.pushctl.sdk

import android.content.Context
import android.os.Build
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit
import java.util.concurrent.ScheduledFuture

/**
 * Talks to the Pushctl API without ever blocking the host app.
 *
 * Installation requests (register, login, logout) and delivery events use separate background queues, so a
 * large event backlog never delays a registration or login, and an unreachable API never delays app startup.
 */
internal class PushctlApiClient(
    context: Context,
    private val configuration: PushctlConfiguration,
    private val store: PushctlStore,
    private val installationExecutor: ScheduledExecutorService = Executors.newSingleThreadScheduledExecutor(daemonThreads("pushctl-installation")),
    private val eventExecutor: ScheduledExecutorService = Executors.newSingleThreadScheduledExecutor(daemonThreads("pushctl-events")),
    private val transport: PushctlTransport = PushctlHttpTransport(configuration),
) {
    private val applicationContext = context.applicationContext
    private val flushLock = Any()
    private var scheduledFlush: ScheduledFuture<*>? = null
    private var scheduledFlushAt = 0L
    @Volatile private var flushRetryDelayMillis = INITIAL_RETRY_DELAY_MILLIS

    fun register(token: String, completion: ((Throwable?) -> Unit)? = null) {
        installationExecutor.execute {
            val error = runCatching {
                transport.send("PUT", "installations/${store.installationId}", registrationPayload(token))
            }.exceptionOrNull()
            completion?.invoke(error)
            if (error == null) flush()
        }
    }

    fun update(fields: JSONObject, completion: ((Throwable?) -> Unit)? = null) {
        installationExecutor.execute {
            val error = runCatching {
                transport.send("PATCH", "installations/${store.installationId}", fields)
            }.exceptionOrNull()
            completion?.invoke(error)
        }
    }

    /** Runs [action] on the installation queue after [delayMillis]. */
    fun schedule(delayMillis: Long, action: () -> Unit) {
        installationExecutor.schedule(action, delayMillis, TimeUnit.MILLISECONDS)
    }

    fun report(type: PushctlEventType, notification: PushctlNotification, actionId: String? = null) {
        val eventId = if (actionId == null) {
            UUID.nameUUIDFromBytes("${store.installationId}:${notification.deliveryId}:${type.apiValue}".toByteArray(Charsets.UTF_8))
        } else {
            UUID.randomUUID()
        }
        val metadata = JSONObject().put("sdk", "android").put("sdk_version", SDK_VERSION)
        actionId?.let { metadata.put("action_id", it) }
        val event = JSONObject()
            .put("event_id", eventId.toString())
            .put("delivery_id", notification.deliveryId)
            .put("installation_id", store.installationId)
            .put("type", type.apiValue)
            .put("occurred_at", eventDateFormatter().format(Date()))
            .put("metadata", metadata)
        store.enqueueEvent(event)
        flush()
    }

    /**
     * Requests a flush of the event queue. Requests coalesce into one pending pass, and an earlier request
     * replaces a later pending retry so that a successful registration sends the backlog right away.
     */
    fun flush(delayMillis: Long = 0) {
        val runAt = System.currentTimeMillis() + delayMillis
        synchronized(flushLock) {
            val pending = scheduledFlush
            if (pending != null && !pending.isDone && scheduledFlushAt <= runAt) return
            pending?.cancel(false)
            scheduledFlushAt = runAt
            scheduledFlush = eventExecutor.schedule({
                synchronized(flushLock) { scheduledFlush = null }
                flushEvents()
            }, delayMillis, TimeUnit.MILLISECONDS)
        }
    }

    internal fun flushEvents() {
        val events = store.queuedEvents()
        val handled = mutableListOf<String>()
        try {
            for (index in 0 until events.length()) {
                val event = events.optJSONObject(index) ?: continue
                val eventId = event.optString("event_id")
                val error = runCatching { transport.send("POST", "events", event) }.exceptionOrNull()
                if (error != null && !isPermanentFailure(error)) {
                    // The API is unreachable or overloaded: keep this and later events and retry with backoff.
                    val delay = flushRetryDelayMillis
                    flushRetryDelayMillis = (delay * 2).coerceAtMost(MAX_RETRY_DELAY_MILLIS)
                    flush(delay)
                    return
                }
                // Accepted, or permanently rejected (for example a validation error): never send it again.
                handled += eventId
                if (handled.size >= REMOVAL_BATCH_SIZE) {
                    store.removeEvents(handled.toSet())
                    handled.clear()
                }
            }
            flushRetryDelayMillis = INITIAL_RETRY_DELAY_MILLIS
        } finally {
            if (handled.isNotEmpty()) store.removeEvents(handled.toSet())
        }
    }

    private fun registrationPayload(token: String): JSONObject {
        val packageInfo = applicationContext.packageManager.getPackageInfo(applicationContext.packageName, 0)
        return JSONObject()
            .put("user_id", store.externalUserId ?: JSONObject.NULL)
            .put("platform", "android")
            .put("provider", JSONObject().put("type", store.providerIdentifierType).put("identifier", token))
            .put("permission", store.permission.apiValue)
            .put("device", JSONObject()
                .put("app_version", packageInfo.versionName ?: JSONObject.NULL)
                .put("os_version", Build.VERSION.RELEASE)
                .put("model", "${Build.MANUFACTURER} ${Build.MODEL}".trim())
                .put("locale", Locale.getDefault().toLanguageTag())
                .put("capabilities", JSONArray(listOf("notification_options_v1")))
                .put("timezone", TimeZone.getDefault().id))
    }

    internal companion object {
        const val SDK_VERSION = "0.5.1"
        const val INITIAL_RETRY_DELAY_MILLIS = 30_000L
        const val MAX_RETRY_DELAY_MILLIS = 15 * 60_000L
        private const val REMOVAL_BATCH_SIZE = 25

        fun eventDateFormatter() = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'+00:00'", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("UTC")
        }

        /**
         * A permanent failure is a request the API understood and refused, so repeating it cannot succeed.
         * Network errors, timeouts, rate limits, server errors and authentication errors are retried.
         */
        fun isPermanentFailure(error: Throwable): Boolean {
            val status = (error as? PushctlException)?.statusCode ?: return false
            return status in 400..499 && status !in RETRYABLE_CLIENT_STATUSES
        }

        private val RETRYABLE_CLIENT_STATUSES = setOf(401, 403, 408, 425, 429)

        private fun daemonThreads(name: String) = java.util.concurrent.ThreadFactory { runnable ->
            Thread(runnable, name).apply { isDaemon = true }
        }
    }
}

internal fun interface PushctlTransport {
    fun send(method: String, path: String, body: JSONObject)
}

internal class PushctlHttpTransport(private val configuration: PushctlConfiguration) : PushctlTransport {
    override fun send(method: String, path: String, body: JSONObject) {
        val connection = URL("${configuration.apiUrl.trimEnd('/')}/$path").openConnection() as HttpURLConnection
        try {
            connection.requestMethod = method
            connection.connectTimeout = 5_000
            connection.readTimeout = 10_000
            connection.doOutput = true
            connection.setRequestProperty("Authorization", "Bearer ${configuration.applicationKey}")
            connection.setRequestProperty("Accept", "application/json")
            connection.setRequestProperty("Content-Type", "application/json")
            connection.setRequestProperty("User-Agent", "Pushctl-Android/${PushctlApiClient.SDK_VERSION}")
            connection.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
            val status = connection.responseCode
            if (status !in 200..299) {
                val response = connection.errorStream?.bufferedReader()?.use { it.readText() }.orEmpty()
                throw PushctlException(status, response)
            }
        } finally {
            connection.disconnect()
        }
    }
}

class PushctlException(val statusCode: Int, response: String) : RuntimeException(
    "Pushctl API request failed with HTTP $statusCode${response.takeIf(String::isNotBlank)?.let { ": $it" }.orEmpty()}",
)
