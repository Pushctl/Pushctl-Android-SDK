package com.pushctl.sdk

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.app.RemoteInput

class PushctlNotificationActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (!Pushctl.bootstrap(context)) return
        val notification = PushctlPayload.decode(intent.getStringExtra(EXTRA_NOTIFICATION)) ?: return
        when (intent.getStringExtra(EXTRA_ACTION)) {
            ACTION_OPEN -> {
                Pushctl.report(PushctlEventType.OPENED, notification)
                Pushctl.notifyClick(notification)
            }
            ACTION_DISMISS -> Pushctl.report(PushctlEventType.DISMISSED, notification)
            ACTION_BUTTON -> action(intent, notification)?.let(Pushctl::notifyAction)
        }
    }

    companion object {
        internal fun action(intent: Intent, notification: PushctlNotification): PushctlNotificationAction? {
            val actionId = intent.getStringExtra(EXTRA_BUTTON_ID) ?: return null
            val button = notification.buttons.firstOrNull { it.id == actionId } ?: return null
            val inputText = button.input?.let {
                RemoteInput.getResultsFromIntent(intent)?.getCharSequence(REPLY_KEY)?.toString()
            }
            return PushctlNotificationAction(notification, actionId, inputText, button.url, button.opensApp)
        }

        const val EXTRA_ACTION = "com.pushctl.sdk.ACTION"
        const val EXTRA_NOTIFICATION = "com.pushctl.sdk.NOTIFICATION"
        internal const val EXTRA_BUTTON_ID = "com.pushctl.sdk.BUTTON_ID"
        internal const val REPLY_KEY = "com.pushctl.sdk.REPLY"
        const val ACTION_OPEN = "open"
        const val ACTION_DISMISS = "dismiss"
        internal const val ACTION_BUTTON = "button"
    }
}
