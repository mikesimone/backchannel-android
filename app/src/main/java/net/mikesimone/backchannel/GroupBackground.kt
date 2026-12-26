package net.mikesimone.backchannel

import android.content.Context
import android.net.Uri
import android.widget.Toast
import org.signal.core.models.database.AttachmentId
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
import org.signal.core.models.recipients.RecipientId
import org.thoughtcrime.securesms.sms.MessageSender
import org.thoughtcrime.securesms.util.MediaUtil
import org.thoughtcrime.securesms.wallpaper.UriChatWallpaper
import org.thoughtcrime.securesms.wallpaper.WallpaperStorage
import kotlin.time.Duration.Companion.seconds

/**
 * Group background (Backchannel, Mike 2026-12-09): a group admin picks a picture in the group's
 * chat settings and it becomes the chat background for every Backchannel member of the group.
 *
 * It travels as an ordinary photo message whose text ends with an invisible marker (MARKERS.md),
 * so people on other Signal apps just see the photo with a note (Mike chose that). Backchannel
 * accepts it only from a group admin: it downloads the photo, makes it this group's wallpaper
 * and deletes the message, without a sound or notification. A text-only marker message from an
 * admin removes the background.
 *
 * A member's own wallpaper wins: the admin's background replaces only no wallpaper or an earlier
 * admin background (we remember which wallpaper came from an admin). In 1:1 chats Signal's own
 * Chat color & wallpaper already gives a background only you see.
 */
object GroupBackground {

  private val TAG = Log.tag(GroupBackground::class.java)

  /** INVISIBLE SEPARATOR, FUNCTION APPLICATION. Same as Backchannel Web (MARKERS.md). */
  const val MARKER = "⁣⁡"

  private const val PREFS = "backchannel_group_background"

  @JvmStatic
  fun isMarked(body: CharSequence?): Boolean = body != null && body.endsWith(MARKER)

  @JvmStatic
  fun strip(body: String): String = if (body.endsWith(MARKER)) body.dropLast(MARKER.length) else body

  /** Only a group admin may set or remove the group background. */
  @JvmStatic
  fun canSet(recipient: Recipient): Boolean {
    if (!recipient.isPushV2Group) return false
    return SignalDatabase.groups.getGroup(recipient.id).orElse(null)?.isAdmin(Recipient.self()) == true
  }

  /** True when this group's current wallpaper is one an admin set (not the member's own). */
  @JvmStatic
  fun isAdminBackground(context: Context, recipientId: RecipientId): Boolean {
    val stored = prefs(context).getString(recipientId.serialize(), null) ?: return false
    val current = (Recipient.resolved(recipientId).takeIf { it.hasOwnWallpaper }?.wallpaper as? UriChatWallpaper)?.uri
    return current != null && current.toString() == stored
  }

  /** Your own background replaced this chat's admin background (set on another of your devices). */
  @JvmStatic
  fun forgetAdminBackground(context: Context, recipientId: RecipientId) {
    prefs(context).edit().remove(recipientId.serialize()).apply()
  }

  // ---- Sending (admin) ----

  @JvmStatic
  fun send(context: Context, groupRecipient: Recipient, imageUri: Uri) {
    val app = context.applicationContext
    SignalExecutors.BOUNDED.execute {
      val ok = try {
        if (!canSet(groupRecipient)) throw IllegalStateException("Not an admin")
        val type = app.contentResolver.getType(imageUri) ?: MediaUtil.getMimeType(app, imageUri) ?: MediaUtil.IMAGE_JPEG
        if (!MediaUtil.isImageType(type)) throw IllegalArgumentException("Not a picture: $type")
        val size = PartAuthority.getAttachmentSize(app, imageUri) ?: MediaUtil.getMediaSize(app, imageUri)
        val blob = app.contentResolver.openInputStream(imageUri)!!.use { input ->
          AppDependencies.blobs.forData(input, size).withMimeType(type).createForSingleSessionOnDisk(app)
        }
        val slide = SlideFactory.getSlide(app, type, blob, 0, 0, null) ?: throw IllegalStateException("Not a picture")

        // Apply it here too (before sending, while we still have the picture). The admin just chose it, so it
        // replaces their own wallpaper for this group (Mike 2026-12-18: it silently kept the old one before).
        val ownBefore = ChatBackgroundSync.ownPhoto(groupRecipient.id).takeIf { !isAdminBackground(app, groupRecipient.id) }
        app.contentResolver.openInputStream(imageUri)!!.use { apply(app, groupRecipient.id, it, replaceOwn = true) }
        // Your own background for this group (synced to Backchannel Web) would hide the group background there,
        // so remove it on your other devices too (Mike 2026-12-26).
        if (ownBefore != null) ChatBackgroundSync.onLocalChange(app, groupRecipient.id, null, ownBefore)

        sendMessage(app, groupRecipient, app.getString(R.string.GroupBackground__message_set) + MARKER, listOf(slide.asAttachment()))
        true
      } catch (e: Exception) {
        Log.w(TAG, "Couldn't send the group background", e)
        false
      }
      toast(app, if (ok) R.string.GroupBackground__sent else R.string.GroupBackground__failed)
    }
  }

  @JvmStatic
  fun sendRemove(context: Context, groupRecipient: Recipient) {
    val app = context.applicationContext
    SignalExecutors.BOUNDED.execute {
      val ok = try {
        if (!canSet(groupRecipient)) throw IllegalStateException("Not an admin")
        clear(app, groupRecipient.id)
        sendMessage(app, groupRecipient, app.getString(R.string.GroupBackground__message_removed) + MARKER, emptyList())
        true
      } catch (e: Exception) {
        Log.w(TAG, "Couldn't remove the group background", e)
        false
      }
      toast(app, if (ok) R.string.GroupBackground__removed else R.string.GroupBackground__failed)
    }
  }

  private fun sendMessage(context: Context, groupRecipient: Recipient, body: String, attachments: List<org.thoughtcrime.securesms.attachments.Attachment>) {
    val threadId = SignalDatabase.threads.getOrCreateThreadIdFor(groupRecipient)
    val message = OutgoingMessage(
      threadRecipient = groupRecipient,
      sentTimeMillis = System.currentTimeMillis(),
      body = body,
      expiresIn = groupRecipient.expiresInSeconds.seconds.inWholeMilliseconds,
      isUrgent = false,
      isSecure = true,
      attachments = attachments
    )
    MessageSender.send(context, message, threadId, MessageSender.SendType.SIGNAL, null, null)
  }

  // ---- Receiving ----

  /** True for a group-background message from an admin of that group (anyone else's marker is ignored). */
  private fun isFromAdmin(senderId: RecipientId, groupId: GroupId?): Boolean {
    if (groupId == null) return false
    val group = SignalDatabase.groups.getGroup(groupId).orElse(null) ?: return false
    return group.isAdmin(Recipient.resolved(senderId))
  }

  /** A text-only marker message: an admin removed the background. Called after the message is stored. */
  @JvmStatic
  fun onIncomingText(context: Context, sender: Recipient, groupId: GroupId?, body: String, messageId: Long, threadId: Long) {
    if (!isMarked(body)) return
    SignalExecutors.BOUNDED.execute { applyRemoval(context, sender, groupId, body, messageId, threadId) }
  }

  /** The work of [onIncomingText], on the calling thread (BackgroundCatchUp keeps the order this way). */
  @JvmStatic
  fun applyRemoval(context: Context, sender: Recipient, groupId: GroupId?, body: String, messageId: Long, threadId: Long) {
    try {
      if (!isMarked(body) || !isFromAdmin(sender.id, groupId)) return
      val groupRecipientId = SignalDatabase.threads.getRecipientIdForThreadId(threadId) ?: return
      clear(context, groupRecipientId)
      SignalDatabase.messages.deleteMessage(messageId)
    } catch (e: Exception) {
      Log.w(TAG, "Couldn't remove the group background", e)
    }
  }

  /**
   * A downloaded photo. Returns true when it was a group background (so it isn't auto-saved to the
   * gallery): applied as the wallpaper and its message deleted.
   */
  @JvmStatic
  fun onDownloaded(context: Context, messageId: Long, attachmentId: AttachmentId): Boolean {
    return try {
      val record = SignalDatabase.messages.getMessageRecordOrNull(messageId) ?: return false
      if (record.isOutgoing || !isMarked(record.body)) return false
      val groupRecipient = SignalDatabase.threads.getRecipientForThreadId(record.threadId) ?: return false
      if (!groupRecipient.isPushV2Group || !isFromAdmin(record.fromRecipient.id, groupRecipient.groupId.orElse(null))) return false
      val attachment = SignalDatabase.attachments.getAttachment(attachmentId) ?: return false
      val uri = attachment.uri ?: return false
      if (!MediaUtil.isImageType(attachment.contentType)) return false

      PartAuthority.getAttachmentStream(context, uri).use { apply(context, groupRecipient.id, it) }
      SignalDatabase.messages.deleteMessage(messageId)
      true
    } catch (e: Exception) {
      Log.w(TAG, "Couldn't apply the group background", e)
      false
    }
  }

  /** Sets the picture as this group's wallpaper, unless the member chose their own. */
  private fun apply(context: Context, groupRecipientId: RecipientId, input: java.io.InputStream, replaceOwn: Boolean = false) {
    val recipient = Recipient.resolved(groupRecipientId)
    if (!replaceOwn && recipient.hasOwnWallpaper && !isAdminBackground(context, groupRecipientId)) {
      Log.i(TAG, "Member has their own wallpaper for this group; keeping it")
      return
    }
    val old = (recipient.takeIf { it.hasOwnWallpaper }?.wallpaper as? UriChatWallpaper)?.uri
    val wallpaper = WallpaperStorage.save(input)
    SignalDatabase.recipients.setWallpaper(groupRecipientId, wallpaper, false)
    (wallpaper as? UriChatWallpaper)?.uri?.let { prefs(context).edit().putString(groupRecipientId.serialize(), it.toString()).apply() }
    old?.let { WallpaperStorage.onWallpaperDeselected(it) }
  }

  /** Removes the admin's background (a member's own wallpaper stays). */
  private fun clear(context: Context, groupRecipientId: RecipientId) {
    if (!isAdminBackground(context, groupRecipientId)) return
    val old = (Recipient.resolved(groupRecipientId).wallpaper as? UriChatWallpaper)?.uri
    SignalDatabase.recipients.setWallpaper(groupRecipientId, null, false)
    prefs(context).edit().remove(groupRecipientId.serialize()).apply()
    old?.let { WallpaperStorage.onWallpaperDeselected(it) }
  }

  private fun toast(context: Context, text: Int) {
    org.signal.core.util.ThreadUtil.runOnMain { Toast.makeText(context, text, Toast.LENGTH_SHORT).show() }
  }

  private fun prefs(context: Context) = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
}
