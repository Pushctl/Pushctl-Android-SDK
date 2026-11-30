package com.pushctl.sdk

import android.os.Build
import android.os.UserManager
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage

class PushctlFirebaseMessagingService : FirebaseMessagingService() {
    override fun onRegistered(installationId: String) {
        if (isUserUnlocked() && Pushctl.bootstrap(this)) Pushctl.setPushIdentifier(installationId)
    }

    override fun onMessageReceived(message: RemoteMessage) {
        val payload = PushctlPayload.parse(message.data) ?: return
        if (!isUserUnlocked()) {
            Pushctl.notifyBeforeUnlock(payload)
            return
        }
        if (!Pushctl.bootstrap(this)) return
        val renderer = PushctlAndroidRenderer(this)
        val notification = renderer.localize(message.notification?.let { PushctlPayload.withFirebaseNotification(payload, it) } ?: payload)

        Pushctl.report(PushctlEventType.RECEIVED, notification)
        if (notification.isBackgroundMessage) {
            Pushctl.notifyBackground(notification)
            return
        }

        if (Pushctl.isForeground) Pushctl.notifyForeground(notification)
        val configuration = PushctlStore(this).loadConfiguration() ?: return
        if (renderer.display(notification, configuration)) Pushctl.report(PushctlEventType.DISPLAYED, notification)
    }

    private fun isUserUnlocked(): Boolean = Build.VERSION.SDK_INT < 24 ||
        getSystemService(UserManager::class.java)?.isUserUnlocked != false
}
