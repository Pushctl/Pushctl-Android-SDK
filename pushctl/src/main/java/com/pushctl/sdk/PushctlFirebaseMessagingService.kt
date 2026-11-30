package com.pushctl.sdk

import android.os.Build
import android.os.UserManager
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage

open class PushctlFirebaseMessagingService : FirebaseMessagingService() {
    override fun onRegistered(installationId: String) {
        if (isUserUnlocked() && Pushctl.bootstrap(this)) Pushctl.setPushIdentifier(installationId)
    }

    override fun onMessageReceived(message: RemoteMessage) {
        val payload = PushctlPayload.parse(message.data) ?: return
        val renderer = PushctlAndroidRenderer(this)
        val notification = receive(message, payload, renderer) ?: return
        val configuration = PushctlStore(this).loadConfiguration() ?: return
        if (renderer.display(notification, configuration)) Pushctl.report(PushctlEventType.DISPLAYED, notification)
    }

    /** Prepare a result for Firebase to post, cancel or suppress without posting it locally. */
    protected fun preparePushctlFirebaseNotification(message: RemoteMessage): PushctlFirebaseNotification {
        val payload = PushctlPayload.parse(message.data) ?: return PushctlFirebaseNotification.Unhandled
        val renderer = PushctlAndroidRenderer(this)
        val notification = receive(message, payload, renderer) ?: return PushctlFirebaseNotification.Suppress
        val configuration = PushctlStore(this).loadConfiguration() ?: return PushctlFirebaseNotification.Suppress
        return renderer.prepare(notification, configuration)
    }

    /** Handle a recognized Firebase v2 background sync message without rendering it. */
    protected fun handlePushctlFirebaseBackgroundSync(message: RemoteMessage): Boolean {
        val payload = PushctlPayload.parse(message.data) ?: return false
        receive(message, payload.copy(isBackgroundMessage = true), PushctlAndroidRenderer(this))
        return true
    }

    private fun receive(
        message: RemoteMessage,
        payload: PushctlNotification,
        renderer: PushctlAndroidRenderer,
    ): PushctlNotification? {
        if (!isUserUnlocked()) {
            Pushctl.notifyBeforeUnlock(payload)
            return null
        }
        if (!Pushctl.bootstrap(this)) return null
        val notification = renderer.localize(message.notification?.let { PushctlPayload.withFirebaseNotification(payload, it) } ?: payload)

        Pushctl.report(PushctlEventType.RECEIVED, notification)
        if (notification.isBackgroundMessage) {
            Pushctl.notifyBackground(notification)
            return null
        }

        if (Pushctl.isForeground) Pushctl.notifyForeground(notification)
        return notification
    }

    private fun isUserUnlocked(): Boolean = Build.VERSION.SDK_INT < 24 ||
        getSystemService(UserManager::class.java)?.isUserUnlocked != false
}
