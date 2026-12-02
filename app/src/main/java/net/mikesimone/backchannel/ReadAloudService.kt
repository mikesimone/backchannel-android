package net.mikesimone.backchannel

import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.annotation.WorkerThread
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import org.signal.core.util.PendingIntentFlags
import org.signal.core.util.concurrent.SignalExecutors
import org.signal.core.util.logging.Log
import org.thoughtcrime.securesms.R
import org.thoughtcrime.securesms.database.SignalDatabase
import org.thoughtcrime.securesms.keyvalue.SignalStore
import org.thoughtcrime.securesms.notifications.NotificationChannels
import org.thoughtcrime.securesms.notifications.NotificationIds
import org.thoughtcrime.securesms.notifications.v2.MessageNotification
import org.thoughtcrime.securesms.recipients.RecipientUtil
import org.thoughtcrime.securesms.service.KeyCachingService
import org.signal.core.ui.R as CoreUiR

/**
 * The Read aloud button on message notifications (Backchannel, Mike 2026-12-02).
 *
 * The button carries the ids of the messages its notification shows (the last [MAX_MESSAGES]).
 * Tapping it starts this short-lived foreground service (type mediaPlayback, so the app may keep
 * speaking with the screen off or the app in the background on Android 14 and later), which loads
 * those messages, checks again that they may be shown (privacy setting, app lock, locked chat,
 * message request), and reads them in order through [ReadAloud]. The service stops as soon as
 * the reading ends or fails. Tapping the button again while it's reading stops it, and so does
 * Stop on the service's own "Reading aloud" notification. Nothing is marked read and the message
 * notification stays.
 */
class ReadAloudService : Service() {

  companion object {
    private val TAG = Log.tag(ReadAloudService::class.java)

    const val MAX_MESSAGES = 10

    private const val ACTION_READ = "net.mikesimone.backchannel.READ_ALOUD"
    private const val ACTION_STOP = "net.mikesimone.backchannel.READ_ALOUD_STOP"
    private const val EXTRA_THREAD_ID = "thread_id"
    private const val EXTRA_MESSAGE_IDS = "message_ids"
    private const val EXTRA_TEXT = "text"

    /** The notification button: reads [messageIds] of [threadId], or stops if it's reading. */
    @JvmStatic
    fun readIntent(context: Context, threadId: Long, messageIds: LongArray): PendingIntent? {
      val intent = Intent(context, ReadAloudService::class.java)
        .setAction(ACTION_READ)
        // One button per notification: a story-reply notification shares the thread id.
        .setData(android.net.Uri.parse("backchannel-read-aloud:$threadId/${messageIds.lastOrNull() ?: 0}"))
        .putExtra(EXTRA_THREAD_ID, threadId)
        .putExtra(EXTRA_MESSAGE_IDS, messageIds)
      return foregroundServiceIntent(context, threadId.toInt(), intent)
    }

    /** Debug builds (ReadAloudProbeActivity): a button that reads [text] instead of messages. */
    @JvmStatic
    fun textIntent(context: Context, text: String): PendingIntent? {
      val intent = Intent(context, ReadAloudService::class.java)
        .setAction(ACTION_READ)
        .putExtra(EXTRA_TEXT, text)
      return foregroundServiceIntent(context, -2, intent)
    }

    private fun foregroundServiceIntent(context: Context, requestCode: Int, intent: Intent): PendingIntent? {
      return try {
        PendingIntent.getForegroundService(context, requestCode, intent, PendingIntentFlags.immutable() or PendingIntent.FLAG_UPDATE_CURRENT)
      } catch (e: SecurityException) {
        Log.w(TAG, "Too many pending intents device quirk: ${e.message}")
        null
      }
    }
  }

  /** True from a Read tap until the reading ends; a second tap meanwhile means stop. */
  private var reading = false

  /** Bumped on every read, so a late callback from an earlier one is ignored. */
  private var generation = 0

  override fun onBind(intent: Intent?): IBinder? = null

  override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
    // Started with startForegroundService: always go foreground first, even just to stop.
    if (!goForeground()) {
      stopSelf()
      return START_NOT_STICKY
    }

    if (intent?.action != ACTION_READ || reading) {
      Log.i(TAG, "Stop")
      ReadAloud.stop()
      end()
      return START_NOT_STICKY
    }

    reading = true
    val current = ++generation
    val text = intent.getStringExtra(EXTRA_TEXT)
    val threadId = intent.getLongExtra(EXTRA_THREAD_ID, -1)
    val messageIds = intent.getLongArrayExtra(EXTRA_MESSAGE_IDS) ?: LongArray(0)

    SignalExecutors.BOUNDED.execute {
      val texts = if (text != null) listOf(text) else loadTexts(threadId, messageIds)
      ReadAloudMain.post {
        if (current != generation || !reading) return@post
        Log.i(TAG, "Reading ${texts.size} message(s)")
        ReadAloud.speakAll(this, texts, interactive = false) {
          if (current == generation) end()
        }
      }
    }
    return START_NOT_STICKY
  }

  override fun onDestroy() {
    if (reading) {
      reading = false
      ReadAloud.stop()
    }
    super.onDestroy()
  }

  private fun end() {
    reading = false
    generation++
    ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
    stopSelf()
  }

  private fun goForeground(): Boolean {
    val stop = foregroundServiceIntent(this, -1, Intent(this, ReadAloudService::class.java).setAction(ACTION_STOP))
    val notification = NotificationCompat.Builder(this, NotificationChannels.getInstance().OTHER)
      .setSmallIcon(R.drawable.ic_notification)
      .setContentTitle(getString(R.string.ReadAloud__notification_title))
      .setContentIntent(stop)
      .addAction(CoreUiR.drawable.symbol_x_24, getString(R.string.ReadAloud__stop), stop)
      .setOngoing(true)
      .setSilent(true)
      .setCategory(NotificationCompat.CATEGORY_SERVICE)
      .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
      .build()

    return try {
      val type = if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK else 0
      ServiceCompat.startForeground(this, NotificationIds.READ_ALOUD, notification, type)
      true
    } catch (e: Exception) {
      // ForegroundServiceStartNotAllowedException and friends: nothing we can do from here.
      Log.w(TAG, "Could not start in the foreground", e)
      false
    }
  }

  /** The words for [messageIds], in order, or nothing if they may not be shown any more. */
  @WorkerThread
  private fun loadTexts(threadId: Long, messageIds: LongArray): List<String> {
    if (KeyCachingService.isLocked() || !SignalStore.settings.messageNotificationsPrivacy.isDisplayMessage) return emptyList()
    val threadRecipient = SignalDatabase.threads.getRecipientForThreadId(threadId) ?: return emptyList()
    if (ChatLock.isLocked(this, threadRecipient.id) || !RecipientUtil.isMessageRequestAccepted(threadId)) return emptyList()

    var named = false
    return messageIds.toList().takeLast(MAX_MESSAGES).mapNotNull { id ->
      val record = SignalDatabase.messages.getMessageRecordOrNull(id) ?: return@mapNotNull null
      if (record.threadId != threadId || record.isUpdate || record.isRemoteDelete) return@mapNotNull null

      val body = MessageNotification(threadRecipient, record).getPrimaryText(this)
      if (record.isOutgoing) {
        ReadAloud.spokenText(this, null, body)
      } else {
        val author = record.fromRecipient.resolve()
        // In a group, say which group once, with the first message.
        val spoken = ReadAloud.spokenText(this, author, body)
        if (threadRecipient.isGroup && !named) {
          named = true
          getString(R.string.ReadAloud__in_group, threadRecipient.getDisplayName(this)) + " " + spoken
        } else {
          spoken
        }
      }
    }
  }
}

private val ReadAloudMain = android.os.Handler(android.os.Looper.getMainLooper())
