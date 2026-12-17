package app.pillion.android

import android.service.notification.NotificationListenerService

/**
 * Minimal [NotificationListenerService] required by Android's [android.media.session.MediaSessionManager]
 * so XMAX Dash can read live Spotify Now Playing metadata and send Play/Pause commands locally
 * while the phone screen is locked in the rider's pocket.
 */
class XmaxMediaNotificationListener : NotificationListenerService()
