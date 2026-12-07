package com.pushctl.sdk

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import com.pushctl.sdk.PushctlNotificationActionReceiver.Companion.ACTION_BUTTON
import com.pushctl.sdk.PushctlNotificationActionReceiver.Companion.EXTRA_ACTION
import com.pushctl.sdk.PushctlNotificationActionReceiver.Companion.EXTRA_NOTIFICATION

/**
 * Opens the app for a tap when it has no launcher activity to start directly. It runs in a task of its own and stays
 * out of recents, so the app's task keeps its own activity as root.
 */
class PushctlNotificationOpenActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val notification = PushctlPayload.decode(intent.getStringExtra(EXTRA_NOTIFICATION))
        val isButton = intent.getStringExtra(EXTRA_ACTION) == ACTION_BUTTON
        if (Pushctl.bootstrap(this) && notification != null) {
            if (isButton) {
                PushctlNotificationActionReceiver.action(intent, notification)?.let(Pushctl::notifyAction)
            } else {
                Pushctl.handleNotificationOpen(intent)
            }
        }

        val clickAction = if (isButton) null else notification?.androidOptions?.toJson()?.stringOrNull("click_action")
        val clickIntent = clickAction?.let { Intent(it).setPackage(packageName) }
        val launchIntent = clickIntent?.takeIf { it.resolveActivity(packageManager) != null }
            ?: packageManager.getLaunchIntentForPackage(packageName)
        launchIntent?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)?.let {
            startActivity(it, PushctlAndroidRenderer.iconSplashScreenOptions())
        }
        finish()
    }
}
