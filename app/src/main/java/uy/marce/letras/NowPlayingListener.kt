package uy.marce.letras

import android.service.notification.NotificationListenerService

/** Android exige este servicio para dejarnos ver qué está sonando en Spotify. */
class NowPlayingListener : NotificationListenerService() {
    override fun onListenerConnected() {
        NowPlaying.start(this)
    }
}
