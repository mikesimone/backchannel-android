package net.mikesimone.backchannel

import android.app.Activity
import android.os.Bundle
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import org.thoughtcrime.securesms.R
import org.thoughtcrime.securesms.notifications.NotificationChannels
import org.signal.core.ui.R as CoreUiR

/**
 * Debug builds only: tests [ReadAloudService] without a Signal account, using a given text
 * instead of messages.
 *
 *   adb shell am start -n <package>/net.mikesimone.backchannel.ReadAloudProbeActivity --es text "Alice: on my way"
 *   adb logcat -s ReadAloudService ReadAloud
 *
 * Starts the service the way the notification button does (starting it again while it's reading
 * stops it). With --ez notify true it instead posts a notification with a Read aloud button, to
 * try from the shade or the lock screen with the app in the background.
 */
class ReadAloudProbeActivity : Activity() {
  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    val text = intent.getStringExtra("text") ?: "Read aloud test. The quick brown fox jumps over the lazy dog."
    val button = ReadAloudService.textIntent(this, text)

    if (intent.getBooleanExtra("notify", false)) {
      val notification = NotificationCompat.Builder(this, NotificationChannels.getInstance().OTHER)
        .setSmallIcon(R.drawable.ic_notification)
        .setContentTitle("Read aloud probe")
        .setContentText(text)
        .addAction(CoreUiR.drawable.symbol_speaker_24, getString(R.string.ReadAloud__menu), button)
        .build()
      try {
        NotificationManagerCompat.from(this).notify(PROBE_NOTIFICATION, notification)
      } catch (e: SecurityException) {
        org.signal.core.util.logging.Log.w(TAG, "No notification permission", e)
      }
    } else {
      button?.send()
    }
    finish()
  }

  private companion object {
    const val PROBE_NOTIFICATION = 919191
    val TAG = org.signal.core.util.logging.Log.tag(ReadAloudProbeActivity::class.java)
  }
}
