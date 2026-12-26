package com.aircontrolx.app

import android.app.Notification
import android.app.Person
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.os.Bundle

/**
 * Stores only the latest incoming Instagram message preview for local Smart Reply.
 * Group summaries and messages authored by the device user are ignored.
 */
class SmartReplyNotificationListener : NotificationListenerService() {
    override fun onNotificationPosted(sbn: StatusBarNotification) {
        if (sbn.packageName != "com.instagram.android") return
        if ((sbn.notification.flags and Notification.FLAG_GROUP_SUMMARY) != 0) return
        val extras: Bundle = sbn.notification.extras ?: return
        val self = extras.getParcelable("android.messagingUser") as? Person

        // Prefer the newest MessagingStyle entry that is not authored by this device user.
        val messageBundles = extras.getParcelableArray("android.messages")
        var incomingText: String? = null
        var incomingSender: String? = null
        if (messageBundles != null) {
            for (item in messageBundles.reversed()) {
                val bundle = item as? Bundle ?: continue
                val sender = bundle.getParcelable("sender_person") as? Person
                // MessagingStyle entries without a sender cannot be safely classified as incoming.
                if (sender == null) continue
                val senderName = sender.name?.toString()?.trim().orEmpty()
                val selfName = self?.name?.toString()?.trim().orEmpty()
                val isSelf = self != null &&
                    ((self.key != null && sender.key != null && sender.key == self.key) ||
                     (self.key == null && selfName.isNotBlank() && senderName.equals(selfName, ignoreCase = true)))
                if (isSelf) continue
                val body = bundle.getCharSequence("text")?.toString()?.trim().orEmpty()
                if (body.isNotBlank()) {
                    incomingText = body
                    incomingSender = senderName.ifBlank { null }
                    break
                }
            }
            // Do not fall back to android.text when MessagingStyle contains only our own
            // sent messages; that preview is commonly the user's latest reply.
            if (incomingText.isNullOrBlank()) return
        }

        val title = extras.getCharSequence("android.title")?.toString()?.trim().orEmpty()
        val fallback = extras.getCharSequence("android.bigText")?.toString()?.trim()
            ?.takeIf { it.isNotBlank() }
            ?: extras.getCharSequence("android.text")?.toString()?.trim().orEmpty()
        val text = incomingText ?: fallback
        if (text.isBlank()) return

        // Ignore common outgoing-message preview formats.
        val normalized = text.lowercase()
        if (normalized.startsWith("you:") || normalized.startsWith("you sent") ||
            normalized.startsWith("you replied")) return

        getSharedPreferences("air_smart_reply", MODE_PRIVATE).edit()
            .putString("latest_sender", incomingSender ?: title)
            .putString("latest_message", text.take(500))
            .putLong("latest_time", System.currentTimeMillis())
            .apply()
    }
}
