package net.mikesimone.backchannel

import android.content.Context
import org.signal.core.util.concurrent.SignalExecutors
import org.signal.core.util.logging.Log
import org.signal.core.models.database.AttachmentId
import org.thoughtcrime.securesms.database.AttachmentTable
import org.thoughtcrime.securesms.database.MessageTable
import org.thoughtcrime.securesms.database.SignalDatabase
import org.thoughtcrime.securesms.dependencies.AppDependencies
import org.thoughtcrime.securesms.jobs.AttachmentDownloadJob
import org.thoughtcrime.securesms.keyvalue.SignalStore

/**
 * Background catch-up (Backchannel, Mike 2026-12-18): a chat background set on another device, or a
 * group background an admin set, before this phone had a Backchannel version that understood it,
 * arrived as an ordinary message and was never applied. On each start, look for such marked
 * messages that are still around and apply them, oldest first, so the newest one wins. Applied
 * messages are deleted as usual, so this finds nothing once it has caught up.
 */
object BackgroundCatchUp {

  private val TAG = Log.tag(BackgroundCatchUp::class.java)

  /** Leave messages this young alone: the normal receive or send path is still handling them. */
  private const val MIN_AGE_MS = 5 * 60_000L

  @JvmStatic
  fun run(context: Context) {
    val app = context.applicationContext
    SignalExecutors.BOUNDED.execute {
      try {
        if (!SignalStore.account.isRegistered) return@execute
        catchUp(app)
      } catch (e: Exception) {
        Log.w(TAG, "Background catch-up failed", e)
      }
    }
  }

  private fun catchUp(context: Context) {
    val ids = mutableListOf<Long>()
    SignalDatabase.rawDatabase.query(
      MessageTable.TABLE_NAME,
      arrayOf(MessageTable.ID),
      "(${MessageTable.BODY} LIKE ? OR ${MessageTable.BODY} LIKE ?) AND ${MessageTable.DATE_RECEIVED} < ?",
      arrayOf("%" + ChatBackgroundSync.MARKER, "%" + GroupBackground.MARKER, (System.currentTimeMillis() - MIN_AGE_MS).toString()),
      null,
      null,
      "${MessageTable.DATE_RECEIVED} ASC"
    ).use { cursor ->
      while (cursor.moveToNext()) ids += cursor.getLong(0)
    }
    if (ids.isEmpty()) return
    Log.i(TAG, "Catching up on ${ids.size} background message(s)")

    for (messageId in ids) {
      val record = SignalDatabase.messages.getMessageRecordOrNull(messageId) ?: continue
      if (record.isPending) continue
      val body = record.body
      val attachments = SignalDatabase.attachments.getAttachmentsForMessage(messageId)

      if (attachments.isEmpty()) {
        // Text only: a removal.
        if (ChatBackgroundSync.isMarked(body) && record.isOutgoing) {
          ChatBackgroundSync.applySyncText(context, body, messageId, record.threadId)
        } else if (GroupBackground.isMarked(body) && !record.isOutgoing) {
          val group = SignalDatabase.threads.getRecipientForThreadId(record.threadId) ?: continue
          GroupBackground.applyRemoval(context, record.fromRecipient, group.groupId.orElse(null), body, messageId, record.threadId)
        }
        continue
      }

      val attachment = attachments.first()
      val id: AttachmentId = attachment.attachmentId
      if (attachment.uri != null && attachment.transferState == AttachmentTable.TRANSFER_PROGRESS_DONE) {
        if (!GroupBackground.onDownloaded(context, messageId, id)) {
          ChatBackgroundSync.onDownloaded(context, messageId, id)
        }
      } else {
        // Not downloaded yet: the download job applies it when it lands (AttachmentDownloadJob hook).
        AppDependencies.jobManager.add(AttachmentDownloadJob(messageId, id, true))
      }
    }
  }
}
