package net.mikesimone.backchannel

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/**
 * The Read aloud button on a message notification (Backchannel, Mike 2026-12-02). The words to
 * speak are put on the button when the notification is built, and only when the notification
 * itself is allowed to show message text (privacy setting, screen lock, locked chats).
 */
class ReadAloudReceiver : BroadcastReceiver() {

  companion object {
    const val ACTION = "net.mikesimone.backchannel.READ_ALOUD"
    const val EXTRA_TEXT = "text"
  }

  override fun onReceive(context: Context, intent: Intent) {
    val text = intent.getStringExtra(EXTRA_TEXT)?.takeIf { it.isNotBlank() } ?: return
    ReadAloud.speakText(context.applicationContext, text, interactive = false)
  }
}
