package com.pushctl.sdk

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationChannelGroup
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.media.AudioAttributes
import android.util.Log
import androidx.core.app.ActivityCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.OnNewIntentProvider
import androidx.core.util.Consumer
import androidx.core.content.ContextCompat
import com.google.firebase.FirebaseApp
import com.google.firebase.messaging.FirebaseMessaging
import java.util.WeakHashMap
import java.util.concurrent.CopyOnWriteArraySet
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

object Pushctl {
    private const val PERMISSION_REQUEST_CODE = 9401
    private const val PENDING_REPORT_LIMIT = 16
    private var applicationContext: Context? = null
    private var configuration: PushctlConfiguration? = null
    private var store: PushctlStore? = null
    private var client: PushctlApiClient? = null
    private var lifecycleCallbacksRegistered = false
    private val newIntentListeners = WeakHashMap<Activity, Consumer<Intent>>()
    private val pendingReports = ArrayDeque<() -> Unit>()
    @Volatile private var startedActivityCount = 0
    private val clickListeners = PushctlInteractionListeners<PushctlNotification, PushctlNotificationListener> { listener, notification ->
        listener.onNotification(notification)
    }
    private val actionListeners = PushctlInteractionListeners<PushctlNotificationAction, PushctlNotificationActionListener> { listener, action ->
        listener.onAction(action)
    }
    private val foregroundListeners = CopyOnWriteArraySet<PushctlNotificationListener>()
    private val backgroundListeners = CopyOnWriteArraySet<PushctlNotificationListener>()
    @Volatile private var directBootListener: PushctlNotificationListener? = null
    private val registrationListeners = CopyOnWriteArraySet<PushctlRegistrationListener>()
    private val registrationTimeoutExecutor = Executors.newSingleThreadScheduledExecutor()
    @Volatile private var registrationStatus = PushctlRegistrationStatus.UNREGISTERED
    @Volatile private var lastRegistrationError: Throwable? = null
    @Volatile private var registrationGeneration = 0
    @Volatile private var registrationRetryDelayMillis = PushctlApiClient.INITIAL_RETRY_DELAY_MILLIS
    @Volatile internal var notificationCustomizer: PushctlNotificationCustomizer? = null
        private set

    @JvmStatic
    @JvmOverloads
    fun initialize(
        context: Context,
        applicationKey: String,
        apiUrl: String = "https://pushctl.com/api/v1",
    ) = initialize(context, PushctlConfiguration(applicationKey, apiUrl))

    @JvmStatic
    fun initialize(context: Context, configuration: PushctlConfiguration) {
        val appContext = context.applicationContext
        val sdkStore = PushctlStore(appContext)
        sdkStore.saveConfiguration(configuration)
        sdkStore.permission = currentPermission(appContext)
        applicationContext = appContext
        this.configuration = configuration
        store = sdkStore
        client = PushctlApiClient(appContext, configuration, sdkStore)
        registrationStatus = if (sdkStore.isRegistered) PushctlRegistrationStatus.REGISTERED else PushctlRegistrationStatus.UNREGISTERED
        lastRegistrationError = null
        registerLifecycleCallbacks(appContext)
        initializeFirebase(appContext)
        FirebaseMessaging.getInstance().register().addOnFailureListener { error ->
            Log.e(TAG, "Firebase Messaging registration failed", error)
            reportRegistrationFailure(error)
        }
        sdkStore.pushToken?.let { setPushIdentifier(it, sdkStore.providerIdentifierType) }
        val reports = synchronized(pendingReports) { pendingReports.toList().also { pendingReports.clear() } }
        reports.forEach { it() }
        client?.flush()
    }

    internal fun initializeFirebase(context: Context): FirebaseApp {
        FirebaseApp.getApps(context).firstOrNull { it.name == FirebaseApp.DEFAULT_APP_NAME }?.let { return it }

        return checkNotNull(FirebaseApp.initializeApp(context)) {
            "Firebase could not be initialized. Add android/app/google-services.json and apply com.google.gms.google-services to the app module."
        }
    }

    @JvmStatic
    fun requestPermission(activity: Activity) {
        if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(activity, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            ActivityCompat.requestPermissions(activity, arrayOf(Manifest.permission.POST_NOTIFICATIONS), PERMISSION_REQUEST_CODE)
        } else {
            syncPermission()
        }
    }

    @JvmStatic
    fun syncPermission() {
        val context = applicationContext ?: return
        val permission = currentPermission(context)
        val sdkStore = store ?: return
        if (sdkStore.permission == permission) return
        sdkStore.permission = permission
        sdkStore.pushToken?.let { setPushIdentifier(it, sdkStore.providerIdentifierType) }
    }

    @JvmStatic
    fun login(externalUserId: String, callback: PushctlOperationCallback) {
        require(externalUserId.isNotBlank()) { "externalUserId must not be blank" }
        changeExternalUserId(externalUserId, callback)
    }

    @JvmStatic
    fun logout(callback: PushctlOperationCallback) {
        changeExternalUserId(null, callback)
    }

    /**
     * Every registration request carries the saved user, so a change that cannot reach the API now is still
     * applied at the next successful registration. Only a change the API refuses is discarded.
     */
    private fun changeExternalUserId(externalUserId: String?, callback: PushctlOperationCallback) {
        val sdkStore = requireStore()
        if (!sdkStore.isRegistered) {
            sdkStore.externalUserId = externalUserId
            callback.onComplete(PushctlRegistrationException("The installation has not been registered with Pushctl yet."))
            return
        }
        val userId: Any = externalUserId ?: org.json.JSONObject.NULL
        val sdkClient = client ?: return callback.onComplete(PushctlRegistrationException("Call Pushctl.initialize() first"))
        sdkClient.update(org.json.JSONObject().put("user_id", userId)) { error ->
            if (error == null || !PushctlApiClient.isPermanentFailure(error)) sdkStore.externalUserId = externalUserId
            callback.onComplete(error)
        }
    }

    @JvmStatic
    fun subscriptionState(): PushctlSubscriptionState {
        val sdkStore = requireStore()
        return PushctlSubscriptionState(
            sdkStore.installationId,
            sdkStore.externalUserId,
            sdkStore.permission,
            sdkStore.pushToken,
            registrationStatus,
            lastRegistrationError?.localizedMessage,
        )
    }

    @JvmStatic
    fun addRegistrationListener(listener: PushctlRegistrationListener) = registrationListeners.add(listener)

    @JvmStatic
    fun removeRegistrationListener(listener: PushctlRegistrationListener) = registrationListeners.remove(listener)

    @JvmStatic
    @JvmOverloads
    fun waitForRegistration(timeoutMillis: Long = 15_000, callback: PushctlOperationCallback) {
        when (registrationStatus) {
            PushctlRegistrationStatus.REGISTERED -> {
                callback.onComplete(null)
                return
            }
            PushctlRegistrationStatus.FAILED -> {
                callback.onComplete(lastRegistrationError ?: PushctlRegistrationException("Pushctl registration failed."))
                return
            }
            else -> Unit
        }

        val completed = AtomicBoolean(false)
        val listener = object : PushctlRegistrationListener {
            override fun onRegistered(state: PushctlSubscriptionState) {
                if (completed.compareAndSet(false, true)) {
                    removeRegistrationListener(this)
                    callback.onComplete(null)
                }
            }

            override fun onRegistrationFailed(error: Throwable) {
                if (completed.compareAndSet(false, true)) {
                    removeRegistrationListener(this)
                    callback.onComplete(error)
                }
            }
        }
        addRegistrationListener(listener)
        when (registrationStatus) {
            PushctlRegistrationStatus.REGISTERED -> listener.onRegistered(subscriptionState())
            PushctlRegistrationStatus.FAILED -> listener.onRegistrationFailed(
                lastRegistrationError ?: PushctlRegistrationException("Pushctl registration failed."),
            )
            else -> Unit
        }
        registrationTimeoutExecutor.schedule({
            // A timeout only ends this wait. Registration keeps retrying and the saved state is left intact.
            if (completed.compareAndSet(false, true) && removeRegistrationListener(listener)) {
                callback.onComplete(PushctlRegistrationException("Timed out waiting for Firebase and confirmed Pushctl registration."))
            }
        }, timeoutMillis, TimeUnit.MILLISECONDS)
    }

    @JvmStatic
    fun addNotificationClickListener(listener: PushctlNotificationListener): Boolean = clickListeners.add(listener)

    @JvmStatic
    fun removeNotificationClickListener(listener: PushctlNotificationListener) = clickListeners.remove(listener)

    @JvmStatic
    fun addNotificationActionListener(listener: PushctlNotificationActionListener): Boolean = actionListeners.add(listener)

    @JvmStatic
    fun removeNotificationActionListener(listener: PushctlNotificationActionListener): Boolean = actionListeners.remove(listener)

    @JvmStatic
    fun addForegroundNotificationListener(listener: PushctlNotificationListener) = foregroundListeners.add(listener)

    @JvmStatic
    fun removeForegroundNotificationListener(listener: PushctlNotificationListener) = foregroundListeners.remove(listener)

    @JvmStatic
    fun addBackgroundMessageListener(listener: PushctlNotificationListener) = backgroundListeners.add(listener)

    @JvmStatic
    fun removeBackgroundMessageListener(listener: PushctlNotificationListener) = backgroundListeners.remove(listener)

    @JvmStatic
    fun setDirectBootMessageListener(listener: PushctlNotificationListener?) {
        directBootListener = listener
    }

    @JvmStatic
    fun setNotificationCustomizer(customizer: PushctlNotificationCustomizer?) {
        notificationCustomizer = customizer
    }

    @JvmStatic
    fun createNotificationChannel(context: Context, options: PushctlNotificationChannel) =
        createNotificationChannel(context, options, null)

    @JvmStatic
    @SuppressLint("WrongConstant")
    fun createNotificationChannel(
        context: Context,
        options: PushctlNotificationChannel,
        customizer: PushctlNotificationChannelCustomizer?,
    ) {
        if (Build.VERSION.SDK_INT < 26) return
        require(options.importance in NotificationManager.IMPORTANCE_NONE..NotificationManager.IMPORTANCE_HIGH) {
            "Notification channel importance must be between IMPORTANCE_NONE and IMPORTANCE_HIGH."
        }
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        val channel = NotificationChannel(options.id, options.name, options.importance).apply {
            description = options.description
            setShowBadge(options.showBadge)
            options.groupId?.let { group = it }
            if (options.silent) enableVibration(false) else options.vibrationPattern?.let { vibrationPattern = it }
            options.lightColor?.let {
                lightColor = it
                enableLights(true)
            }
            if (options.silent || options.sound != null) {
                val attributes = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_NOTIFICATION).build()
                setSound(options.sound.takeUnless { options.silent }, attributes)
            }
        }
        customizer?.customize(channel)
        manager.createNotificationChannel(channel)
    }

    @JvmStatic
    fun createNotificationChannelGroup(context: Context, id: String, name: String) =
        createNotificationChannelGroup(context, id, name, null)

    @JvmStatic
    fun createNotificationChannelGroup(context: Context, id: String, name: String, description: String?) {
        if (Build.VERSION.SDK_INT < 26) return
        val group = NotificationChannelGroup(id, name)
        if (Build.VERSION.SDK_INT >= 28) group.description = description
        context.getSystemService(NotificationManager::class.java)?.createNotificationChannelGroup(group)
    }

    @JvmStatic
    fun subscribeToTopic(topic: String, callback: PushctlOperationCallback) {
        FirebaseMessaging.getInstance().subscribeToTopic(topic).addOnCompleteListener { callback.onComplete(it.exception) }
    }

    @JvmStatic
    fun unsubscribeFromTopic(topic: String, callback: PushctlOperationCallback) {
        FirebaseMessaging.getInstance().unsubscribeFromTopic(topic).addOnCompleteListener { callback.onComplete(it.exception) }
    }

    @JvmStatic
    fun dismissNotification(context: Context, notification: PushctlNotification) {
        val (tag, id) = PushctlAndroidRenderer.identity(notification)
        NotificationManagerCompat.from(context).cancel(tag, id)
    }

    /**
     * Removes the Pushctl notifications shown in the notification drawer. Notifications posted by the app itself or by
     * other SDKs, and live updates that are still in progress, are left in place.
     */
    @JvmStatic
    fun clearAllNotifications(context: Context) {
        val manager = NotificationManagerCompat.from(context)
        manager.activeNotifications
            .filter {
                val extras = it.notification.extras
                extras.getBoolean(PushctlAndroidRenderer.EXTRA_PUSHCTL_NOTIFICATION) &&
                    extras.getString(PushctlNotificationActionReceiver.EXTRA_LIVE_UPDATE_GENERATION) == null
            }
            .forEach { manager.cancel(it.tag, it.id) }
    }

    internal fun bootstrap(context: Context): Boolean {
        if (applicationContext != null) return true
        val sdkStore = PushctlStore(context.applicationContext)
        val saved = sdkStore.loadConfiguration() ?: return false
        initialize(context, saved)
        return true
    }

    @Synchronized
    internal fun setPushIdentifier(identifier: String, type: String = "fcm_fid") {
        val sdkStore = store ?: return
        if (sdkStore.pushToken != identifier) sdkStore.isRegistered = false
        sdkStore.providerIdentifierType = type
        sdkStore.pushToken = identifier
        registrationRetryDelayMillis = PushctlApiClient.INITIAL_RETRY_DELAY_MILLIS
        synchronizeRegistration(sdkStore, identifier)
    }

    /**
     * Sends the installation to the API. A confirmed installation stays registered while the API is unreachable,
     * and the request is retried with backoff; only a refusal by the API marks the registration as failed.
     */
    @Synchronized
    private fun synchronizeRegistration(sdkStore: PushctlStore, identifier: String) {
        val sdkClient = client ?: return
        val generation = ++registrationGeneration
        if (!sdkStore.isRegistered) {
            registrationStatus = PushctlRegistrationStatus.REGISTERING
            lastRegistrationError = null
        }
        sdkClient.register(identifier) { error ->
            val outcome = synchronized(this) {
                if (generation != registrationGeneration || store !== sdkStore || sdkStore.pushToken != identifier) {
                    return@register
                }
                when {
                    error == null -> {
                        sdkStore.isRegistered = true
                        registrationStatus = PushctlRegistrationStatus.REGISTERED
                        lastRegistrationError = null
                        registrationRetryDelayMillis = PushctlApiClient.INITIAL_RETRY_DELAY_MILLIS
                        RegistrationOutcome.REGISTERED
                    }
                    PushctlApiClient.isPermanentFailure(error) -> {
                        sdkStore.isRegistered = false
                        registrationStatus = PushctlRegistrationStatus.FAILED
                        lastRegistrationError = error
                        RegistrationOutcome.REFUSED
                    }
                    else -> {
                        val delay = registrationRetryDelayMillis
                        registrationRetryDelayMillis = (delay * 2).coerceAtMost(PushctlApiClient.MAX_RETRY_DELAY_MILLIS)
                        sdkClient.schedule(delay) {
                            synchronized(this) {
                                if (generation == registrationGeneration && store === sdkStore && sdkStore.pushToken == identifier) {
                                    synchronizeRegistration(sdkStore, identifier)
                                }
                            }
                        }
                        if (sdkStore.isRegistered) {
                            RegistrationOutcome.KEPT
                        } else {
                            registrationStatus = PushctlRegistrationStatus.FAILED
                            lastRegistrationError = error
                            RegistrationOutcome.RETRYING
                        }
                    }
                }
            }
            when (outcome) {
                RegistrationOutcome.REGISTERED -> {
                    val state = subscriptionState()
                    registrationListeners.forEach { it.onRegistered(state) }
                }
                RegistrationOutcome.KEPT -> Log.w(TAG, "Pushctl API unavailable; keeping the confirmed registration and retrying", error)
                RegistrationOutcome.REFUSED, RegistrationOutcome.RETRYING -> {
                    val failure = checkNotNull(error)
                    if (outcome == RegistrationOutcome.RETRYING) Log.w(TAG, "Pushctl registration failed; retrying", failure)
                    registrationListeners.forEach { it.onRegistrationFailed(failure) }
                }
            }
        }
    }

    private enum class RegistrationOutcome { REGISTERED, KEPT, REFUSED, RETRYING }

    /**
     * A tap can open the app before it calls [initialize]. Its event then waits in memory and is sent once the SDK
     * is configured.
     */
    internal fun report(type: PushctlEventType, notification: PushctlNotification, actionId: String? = null) {
        client?.let { return it.report(type, notification, actionId) }
        synchronized(pendingReports) {
            if (pendingReports.size == PENDING_REPORT_LIMIT) pendingReports.removeFirst()
            pendingReports.addLast { client?.report(type, notification, actionId) }
        }
    }

    internal fun notifyClick(notification: PushctlNotification) {
        clickListeners.emit(notification)
    }

    internal fun notifyAction(action: PushctlNotificationAction) {
        report(PushctlEventType.ACTIONED, action.notification, action.actionId)
        actionListeners.emit(action)
    }

    internal fun notifyForeground(notification: PushctlNotification) {
        foregroundListeners.forEach { it.onNotification(notification) }
    }

    internal fun notifyBackground(notification: PushctlNotification) {
        backgroundListeners.forEach { it.onNotification(notification) }
    }

    internal fun notifyBeforeUnlock(notification: PushctlNotification) {
        directBootListener?.onNotification(notification)
    }

    internal val isForeground: Boolean
        get() = startedActivityCount > 0

    private fun registerLifecycleCallbacks(context: Context) {
        if (lifecycleCallbacksRegistered) return
        val application = context as? Application ?: return
        lifecycleCallbacksRegistered = true
        application.registerActivityLifecycleCallbacks(object : Application.ActivityLifecycleCallbacks {
            override fun onActivityResumed(activity: Activity) {
                syncPermission()
                handleNotificationOpen(activity.intent)
            }
            override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) {
                // A tap on a notification while the activity runs arrives in onNewIntent, not in activity.intent.
                val provider = activity as? OnNewIntentProvider ?: return
                val listener = Consumer<Intent> { handleNotificationOpen(it) }
                newIntentListeners[activity] = listener
                provider.addOnNewIntentListener(listener)
            }
            override fun onActivityStarted(activity: Activity) {
                startedActivityCount += 1
            }
            override fun onActivityPaused(activity: Activity) = Unit
            override fun onActivityStopped(activity: Activity) {
                startedActivityCount = (startedActivityCount - 1).coerceAtLeast(0)
            }
            override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
            override fun onActivityDestroyed(activity: Activity) {
                val listener = newIntentListeners.remove(activity) ?: return
                (activity as? OnNewIntentProvider)?.removeOnNewIntentListener(listener)
            }
        })
    }

    /**
     * Delivers a notification tap that opened [intent]: the body, a button that opens the app, or a notification that
     * Firebase displayed. The SDK calls it for activity launches and, on activities that provide onNewIntent
     * listeners, for new intents. Forward intents from other activities yourself. Each tap is delivered once.
     */
    @JvmStatic
    fun handleNotificationOpen(intent: Intent?) {
        if (intent == null) return
        val operation = intent.getStringExtra(PushctlNotificationActionReceiver.EXTRA_ACTION)
        if (operation != PushctlNotificationActionReceiver.ACTION_OPEN && operation != PushctlNotificationActionReceiver.ACTION_BUTTON) {
            val notification = PushctlPayload.takeFirebaseOpen(intent) ?: return
            report(PushctlEventType.OPENED, notification)
            notifyClick(notification)
            return
        }
        val notification = PushctlPayload.decode(intent.getStringExtra(PushctlNotificationActionReceiver.EXTRA_NOTIFICATION))
        val action = if (operation == PushctlNotificationActionReceiver.ACTION_BUTTON && notification != null) {
            PushctlNotificationActionReceiver.action(intent, notification)
        } else null
        intent.removeExtra(PushctlNotificationActionReceiver.EXTRA_ACTION)
        intent.removeExtra(PushctlNotificationActionReceiver.EXTRA_NOTIFICATION)
        intent.removeExtra(PushctlNotificationActionReceiver.EXTRA_BUTTON_ID)
        when {
            notification == null -> Unit
            action != null -> notifyAction(action)
            operation == PushctlNotificationActionReceiver.ACTION_OPEN -> {
                report(PushctlEventType.OPENED, notification)
                notifyClick(notification)
            }
        }
    }

    private fun requireStore(): PushctlStore = store ?: error("Call Pushctl.initialize() first")

    private fun reportRegistrationFailure(error: Throwable) {
        store?.isRegistered = false
        registrationStatus = PushctlRegistrationStatus.FAILED
        lastRegistrationError = error
        registrationListeners.forEach { it.onRegistrationFailed(error) }
    }

    private fun currentPermission(context: Context): PushctlPermission {
        if (!NotificationManagerCompat.from(context).areNotificationsEnabled()) return PushctlPermission.DENIED
        return if (Build.VERSION.SDK_INT < 33 || ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) {
            PushctlPermission.AUTHORIZED
        } else {
            PushctlPermission.NOT_DETERMINED
        }
    }

    private const val TAG = "Pushctl"
}
