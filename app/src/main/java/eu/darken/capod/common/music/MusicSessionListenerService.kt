package eu.darken.capod.common.music

import android.service.notification.NotificationListenerService

/**
 * Only exists so the user can grant notification access, which [MusicSessionControl] needs to reach media sessions.
 * The manifest turns off auto-binding, notifications are never delivered here or read.
 */
class MusicSessionListenerService : NotificationListenerService()
