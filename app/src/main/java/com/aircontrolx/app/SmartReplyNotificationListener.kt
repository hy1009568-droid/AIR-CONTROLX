package com.aircontrolx.app

import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.os.Bundle

/**
 * Reads only Instagram notification previews for Smart Reply.
 * Message content stays on-device in private app preferences.
 */
class SmartReplyNotificationListener : NotificationListenerService() {
    override fun onNotificationPosted(sbn: StatusBarNotification) {
        if (sbn.packageName != "com.instagram.android") return
        val extras: Bundle = sbn.notification.extras ?: return
        val title = extras.getCharSequence("android.title")?.toString()?.trim().orEmpty()
        val text = extras.getCharSequence("android.bigText")?.toString()?.trim()
            ?.takeIf { it.isNotBlank() }
            ?: extras.getCharSequence("android.text")?.toString()?.trim().orEmpty()
        if (text.isBlank()) return

        getSharedPreferences("air_smart_reply", MODE_PRIVATE).edit()
            .putString("latest_sender", title)
            .putString("latest_message", text.take(500))
            .putLong("latest_time", System.currentTimeMillis())
            .apply()
    }
}
