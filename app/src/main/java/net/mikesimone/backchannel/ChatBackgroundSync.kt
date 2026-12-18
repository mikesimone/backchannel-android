package net.mikesimone.backchannel

import android.content.Context
import org.signal.core.models.database.AttachmentId
import org.signal.core.models.recipients.RecipientId
import org.signal.core.util.Base64
import org.signal.core.util.concurrent.SignalExecutors
import org.signal.core.util.logging.Log
import org.thoughtcrime.securesms.R
import org.thoughtcrime.securesms.database.SignalDatabase
import org.thoughtcrime.securesms.dependencies.AppDependencies
import org.thoughtcrime.securesms.groups.GroupId
import org.thoughtcrime.securesms.mms.OutgoingMessage
import org.thoughtcrime.securesms.mms.PartAuthority
import org.thoughtcrime.securesms.mms.SlideFactory
import org.thoughtcrime.securesms.recipients.Recipient
import org.thoughtcrime.securesms.sms.MessageSender
import org.thoughtcrime.securesms.util.MediaUtil
import org.thoughtcrime.securesms.wallpaper.ChatWallpaper
import org.thoughtcrime.securesms.wallpaper.UriChatWallpaper
import org.thoughtcrime.securesms.wallpaper.WallpaperStorage
import org.signal.core.models.ServiceId

/**
 * Chat background sync (Backchannel, Mike 2026-12-11): a background you set for one chat on
 * Backchannel Web or Android shows up on your other Backchannel devices too.
 *
 * It travels as a Note to Self message, which Signal already copies to all your devices:
 * text "Chat background (Backchannel)", a line naming the chat, then the marker (MARKERS.md).
 *
 *   bc-bg:group:<base64 of the 32-byte group id>   or   bc-bg:aci:<ACI uuid, lowercase>
 *
 * With one photo it sets that chat's background; with no photo it removes it. Devices that get
 * it apply it as your own background for that chat and delete the message; the sender deletes
 * its own copy once it has gone out. Only messages from your own account count (Note to Self
 * sync), so nobody else can change your backgrounds this way. Built-in colors and gradients
 * don't exist on Web, so choosing one here sends a removal there.
 */
object ChatBackgroundSync {

  private val TAG = Log.tag(ChatBackgroundSync::class.java)

  /** INVISIBLE SEPARATOR, WORD JOINER. Same as Backchannel Web (MARKERS.md). */
  const val MARKER = "⁣⁠"

  private const val PREFIX = "bc-bg:"
  private const val SENT_WAIT_MS = 120_000L

  @JvmStatic
  fun isMarked(body: CharSequence?): Boolean = body != null && body.endsWith(MARKER)

  // ---- Sending: you changed a chat's background on this device ----

  /** This chat's own photo background, if it has one. Read before a change, to tell whether the photo changed. */
  @JvmStatic
  fun ownPhoto(recipientId: RecipientId): android.net.Uri? =
    (Recipient.resolved(recipientId).takeIf { it.hasOwnWallpaper }?.wallpaper as? UriChatWallpaper)?.uri

  /** Called after a chat's own wallpaper was saved here by you (not by a sync or a group admin). */
  @JvmStatic
  fun onLocalChange(context: Context, recipientId: RecipientId, wallpaper: ChatWallpaper?, before: android.net.Uri?) {
    val app = context.applicationContext
    if ((wallpaper as? UriChatWallpaper)?.uri == before) return // same photo (or still none): only dimming or a preset changed
    SignalExecutors.BOUNDED.execute {
      try {
        val target = Recipient.resolved(recipientId)
        if (target.isSelf) return@execute
        val key = keyFor(target) ?: return@execute
        val self = Recipient.self()
        val uri = (wallpaper as? UriChatWallpaper)?.uri
        val attachments = if (uri != null) {
          // Wallpapers are stored as WebP; send a real JPEG so Signal Desktop (Backchannel Web) takes it as a photo.
          val bitmap = PartAuthority.getAttachmentStream(app, uri).use { android.graphics.BitmapFactory.decodeStream(it) }
            ?: throw java.io.IOException("Couldn't read the wallpaper")
          val jpeg = java.io.ByteArrayOutputStream().also { bitmap.compress(android.graphics.Bitmap.CompressFormat.JPEG, 90, it) }.toByteArray()
          bitmap.recycle()
          val blob = AppDependencies.blobs.forData(jpeg).withMimeType(MediaUtil.IMAGE_JPEG).createForSingleSessionOnDisk(app)
          val slide = SlideFactory.getSlide(app, MediaUtil.IMAGE_JPEG, blob, 0, 0, null) ?: return@execute
          listOf(slide.asAttachment())
        } else {
          emptyList()
        }
        val body = app.getString(R.string.ChatBackgroundSync__message) + "\n" + key + MARKER
        val threadId = SignalDatabase.threads.getOrCreateThreadIdFor(self)
        val message = OutgoingMessage(
          threadRecipient = self,
          sentTimeMillis = System.currentTimeMillis(),
          body = body,
          expiresIn = 0,
          isUrgent = false,
          isSecure = true,
          attachments = attachments
        )
        val messageId = MessageSender.send(app, message, threadId, MessageSender.SendType.SIGNAL, null, null)
        deleteWhenSent(messageId)
      } catch (e: Exception) {
        Log.w(TAG, "Couldn't sync the chat background", e)
      }
    }
  }

  /** The Note to Self copy is only a carrier: remove it once it has gone out (or failed). */
  private fun deleteWhenSent(messageId: Long) {
    if (messageId < 0) return
    SignalExecutors.UNBOUNDED.execute {
      val until = System.currentTimeMillis() + SENT_WAIT_MS
      while (System.currentTimeMillis() < until) {
        val record = SignalDatabase.messages.getMessageRecordOrNull(messageId) ?: return@execute
        if (!record.isPending) break
        Thread.sleep(2_000)
      }
      SignalDatabase.messages.deleteMessage(messageId)
    }
  }

  private fun keyFor(recipient: Recipient): String? {
    return if (recipient.isGroup) {
      val groupId = recipient.groupId.orElse(null)?.takeIf { it.isV2 } ?: return null
      PREFIX + "group:" + Base64.encodeWithPadding(groupId.decodedId)
    } else {
      val aci = recipient.aci.orElse(null) ?: return null
      PREFIX + "aci:" + aci.rawUuid.toString().lowercase()
    }
  }

  private fun recipientFor(body: String): RecipientId? {
    val line = body.removeSuffix(MARKER).lineSequence().map { it.trim() }.firstOrNull { it.startsWith(PREFIX) } ?: return null
    val rest = line.removePrefix(PREFIX)
    return when {
      rest.startsWith("group:") -> {
        val bytes = try { Base64.decode(rest.removePrefix("group:")) } catch (e: Exception) { return null }
        val groupId = GroupId.pushOrNull(bytes)?.takeIf { it.isV2 } ?: return null
        SignalDatabase.recipients.getByGroupId(groupId).orElse(null)
      }
      rest.startsWith("aci:") -> {
        val aci = ServiceId.ACI.parseOrNull(rest.removePrefix("aci:")) ?: return null
        SignalDatabase.recipients.getByAci(aci).orElse(null)
      }
      else -> null
    }
  }

  // ---- Receiving: a background you set on another device ----

  /** A Note to Self message from your own account. */
  private fun isOwnSync(threadId: Long): Boolean = SignalDatabase.threads.getRecipientForThreadId(threadId)?.isSelf == true

  /** A text-only sync message: you removed the background on another device. */
  @JvmStatic
  fun onSyncText(context: Context, body: String, messageId: Long, threadId: Long) {
    if (!isMarked(body)) return
    SignalExecutors.BOUNDED.execute { applySyncText(context, body, messageId, threadId) }
  }

  /** The work of [onSyncText], on the calling thread (BackgroundCatchUp keeps the order this way). */
  @JvmStatic
  fun applySyncText(context: Context, body: String, messageId: Long, threadId: Long) {
    try {
      if (!isMarked(body) || !isOwnSync(threadId)) return
      recipientFor(body)?.let { clear(context, it) }
      SignalDatabase.messages.deleteMessage(messageId)
    } catch (e: Exception) {
      Log.w(TAG, "Couldn't remove the synced chat background", e)
    }
  }

  /** A downloaded photo. Returns true when it was a synced chat background (applied, message deleted). */
  @JvmStatic
  fun onDownloaded(context: Context, messageId: Long, attachmentId: AttachmentId): Boolean {
    return try {
      val record = SignalDatabase.messages.getMessageRecordOrNull(messageId) ?: return false
      if (!record.isOutgoing || !isMarked(record.body) || !isOwnSync(record.threadId)) return false
      val target = recipientFor(record.body) ?: return false
      val attachment = SignalDatabase.attachments.getAttachment(attachmentId) ?: return false
      val uri = attachment.uri ?: return false
      if (!MediaUtil.isImageType(attachment.contentType)) return false

      PartAuthority.getAttachmentStream(context, uri).use { apply(context, target, it) }
      SignalDatabase.messages.deleteMessage(messageId)
      true
    } catch (e: Exception) {
      Log.w(TAG, "Couldn't apply the synced chat background", e)
      false
    }
  }

  /** Your own background for this chat. Written straight to the database, so it isn't sent again. */
  private fun apply(context: Context, recipientId: RecipientId, input: java.io.InputStream) {
    val old = (Recipient.resolved(recipientId).takeIf { it.hasOwnWallpaper }?.wallpaper as? UriChatWallpaper)?.uri
    val wallpaper = WallpaperStorage.save(input)
    SignalDatabase.recipients.setWallpaper(recipientId, wallpaper, false)
    GroupBackground.forgetAdminBackground(context, recipientId)
    old?.let { WallpaperStorage.onWallpaperDeselected(it) }
  }

  private fun clear(context: Context, recipientId: RecipientId) {
    val old = (Recipient.resolved(recipientId).takeIf { it.hasOwnWallpaper }?.wallpaper as? UriChatWallpaper)?.uri
    SignalDatabase.recipients.setWallpaper(recipientId, null, false)
    GroupBackground.forgetAdminBackground(context, recipientId)
    old?.let { WallpaperStorage.onWallpaperDeselected(it) }
  }
}
