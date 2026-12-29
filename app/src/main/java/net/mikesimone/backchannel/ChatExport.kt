package net.mikesimone.backchannel

import android.content.Context
import android.net.Uri
import android.webkit.MimeTypeMap
import android.widget.Toast
import androidx.annotation.WorkerThread
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import org.signal.core.models.recipients.RecipientId
import org.signal.core.util.ThreadUtil
import org.signal.core.util.concurrent.SignalExecutors
import org.signal.core.util.logging.Log
import org.thoughtcrime.securesms.R
import org.thoughtcrime.securesms.attachments.DatabaseAttachment
import org.thoughtcrime.securesms.database.MessageTable
import org.thoughtcrime.securesms.database.SignalDatabase
import org.thoughtcrime.securesms.database.model.MessageRecord
import org.thoughtcrime.securesms.database.model.MmsMessageRecord
import org.thoughtcrime.securesms.database.model.ReactionRecord
import org.thoughtcrime.securesms.mms.PartAuthority
import org.thoughtcrime.securesms.recipients.Recipient
import org.thoughtcrime.securesms.util.MediaUtil
import java.io.BufferedWriter
import java.io.File
import java.io.OutputStream
import java.io.OutputStreamWriter
import java.io.Writer
import java.text.DateFormat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Export chat (Backchannel, Mike 2026-12-29): save one chat as a readable file, entirely on the phone.
 * Nothing is sent anywhere; the file goes where the person picks with the system "save as" picker.
 *
 * - HTML with photos: a zip with index.html (inline CSS, light and dark) and media/ with the attachments.
 * - Plain text: one .txt file; attachments are listed by name.
 *
 * Every message in the thread, oldest first: time, sender, body (Backchannel markers stripped), quote,
 * reactions, attachments. Group updates and other system messages get a short line when they have a
 * description. View-once media and deleted messages are noted, never their content.
 */
object ChatExport {

  private val TAG = Log.tag(ChatExport::class.java)

  enum class Format(val mimeType: String, val extension: String) {
    HTML_ZIP("application/zip", "zip"),
    TEXT("text/plain", "txt")
  }

  private const val PAGE_SIZE = 500L
  private val BIDI_ISOLATES = Regex("[\u2066-\u2069]")
  private val UNSAFE_FILE_CHARS = Regex("[\\\\/:*?\"<>|\\p{Cntrl}]")

  /** Asks HTML or text, then calls [onChosen] on the main thread. */
  fun chooseFormat(context: Context, onChosen: (Format) -> Unit) {
    MaterialAlertDialogBuilder(context)
      .setTitle(R.string.ChatExport__title)
      .setItems(arrayOf(context.getString(R.string.ChatExport__html), context.getString(R.string.ChatExport__text))) { _, which ->
        onChosen(if (which == 0) Format.HTML_ZIP else Format.TEXT)
      }
      .setNegativeButton(android.R.string.cancel, null)
      .show()
  }

  /** "<chat name> <yyyy-mm-dd>.zip" / ".txt". Call off the main thread if the name may not be loaded (groups). */
  fun defaultFileName(context: Context, recipient: Recipient, format: Format): String {
    val name = chatName(context, recipient).replace(UNSAFE_FILE_CHARS, "_").trim().ifEmpty { "Chat" }.take(80)
    val date = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())
    return "$name $date.${format.extension}"
  }

  /** Writes the export to [target] off the main thread, with a toast at the start and at the end. */
  fun export(context: Context, recipientId: RecipientId, format: Format, target: Uri) {
    val app = context.applicationContext
    Toast.makeText(app, R.string.ChatExport__exporting, Toast.LENGTH_SHORT).show()
    SignalExecutors.BOUNDED.execute {
      synchronized(nameCache) { nameCache.clear() }
      val ok = try {
        val recipient = Recipient.resolved(recipientId)
        val threadId = SignalDatabase.threads.getThreadIdFor(recipientId)
        val output = app.contentResolver.openOutputStream(target, "wt") ?: throw java.io.IOException("No output stream for $target")
        output.use {
          when (format) {
            Format.TEXT -> writeText(app, recipient, threadId, it)
            Format.HTML_ZIP -> writeHtmlZip(app, recipient, threadId, it)
          }
        }
        true
      } catch (e: Exception) {
        Log.w(TAG, "Export failed", e)
        false
      }
      ThreadUtil.runOnMain {
        Toast.makeText(app, if (ok) R.string.ChatExport__done else R.string.ChatExport__failed, Toast.LENGTH_LONG).show()
      }
    }
  }

  // ---- Reading the chat ----

  private class Item(
    val record: MessageRecord,
    val attachments: List<DatabaseAttachment>,
    val reactions: List<ReactionRecord>
  )

  /** Every message in the thread, oldest first, in pages, with its attachments and reactions. */
  @WorkerThread
  private fun forEachItem(threadId: Long?, block: (Item) -> Unit) {
    if (threadId == null) return
    var offset = 0L
    while (true) {
      val records: List<MessageRecord> = MessageTable.mmsReaderFor(SignalDatabase.messages.getConversation(threadId, offset, PAGE_SIZE, "ASC")).use { reader ->
        reader.filterNotNull()
      }
      if (records.isEmpty()) return
      val ids = records.map { it.id }
      val attachments = SignalDatabase.attachments.getAttachmentsForMessages(ids)
      val reactions = SignalDatabase.reactions.getReactionsForMessages(ids)
      for (record in records) {
        block(Item(record, attachments[record.id].orEmpty().filterNot { it.quote }, reactions[record.id].orEmpty()))
      }
      if (records.size < PAGE_SIZE) return
      offset += records.size
    }
  }

  private fun clean(text: CharSequence?): String = if (text == null) "" else BIDI_ISOLATES.replace(SendSilently.stripMarkers(text.toString()), "")

  private fun chatName(context: Context, recipient: Recipient): String = clean(recipient.getDisplayName(context))

  private val nameCache = HashMap<RecipientId, String>()

  private fun nameOf(context: Context, id: RecipientId): String = synchronized(nameCache) {
    nameCache.getOrPut(id) {
      val recipient = Recipient.resolved(id)
      if (recipient.isSelf) selfName(context) else clean(recipient.getDisplayName(context))
    }
  }

  private fun selfName(context: Context): String {
    val name = if (Recipient.isSelfSet) Recipient.self().profileName.toString() else ""
    return name.ifBlank { context.getString(R.string.ChatExport__you) }
  }

  private fun senderName(context: Context, record: MessageRecord): String =
    if (record.isOutgoing) selfName(context) else nameOf(context, record.fromRecipient.id)

  /** A short line for a group update or other system message, or null to skip it. */
  private fun updateLine(context: Context, record: MessageRecord): String? = try {
    record.getUpdateDisplayBody(context, null)?.spannable?.toString()?.let { clean(it) }?.takeIf { it.isNotBlank() }
  } catch (e: Exception) {
    Log.w(TAG, "No description for update ${record.id}", e)
    null
  }

  /** The body, with a long message's full text from its attachment when there is one. */
  private fun bodyOf(context: Context, record: MessageRecord, attachments: List<DatabaseAttachment>): String {
    val longText = attachments.firstOrNull { it.contentType == MediaUtil.LONG_TEXT }
    if (longText != null && longText.hasData) {
      try {
        val full = PartAuthority.getAttachmentStream(context, longText.uri ?: return clean(record.body)).use { it.readBytes().toString(Charsets.UTF_8) }
        if (full.isNotBlank()) return clean(full)
      } catch (e: Exception) {
        Log.w(TAG, "Couldn't read long text ${longText.attachmentId}", e)
      }
    }
    return clean(record.body)
  }

  private fun quoteLine(context: Context, record: MessageRecord): String? {
    val quote = (record as? MmsMessageRecord)?.quote ?: return null
    val text = clean(quote.displayText).replace('\n', ' ').take(200)
    val shown = text.ifBlank { context.getString(R.string.ChatExport__attachment) }
    return "${nameOf(context, quote.author)}: $shown"
  }

  private fun reactionsLine(context: Context, reactions: List<ReactionRecord>): String? {
    if (reactions.isEmpty()) return null
    return reactions.sortedBy { it.dateReceived }.joinToString(", ") { "${it.emoji} ${nameOf(context, it.author)}" }
  }

  private fun attachmentName(attachment: DatabaseAttachment): String {
    attachment.fileName?.takeIf { it.isNotBlank() }?.let { return it }
    val ext = attachment.contentType?.let { MimeTypeMap.getSingleton().getExtensionFromMimeType(it) }
    val kind = when {
      attachment.isSticker -> "sticker"
      attachment.voiceNote -> "voice-note"
      MediaUtil.isImageType(attachment.contentType) -> "image"
      MediaUtil.isVideoType(attachment.contentType) -> "video"
      MediaUtil.isAudioType(attachment.contentType) -> "audio"
      else -> "file"
    }
    return if (ext != null) "$kind-${attachment.attachmentId.id}.$ext" else "$kind-${attachment.attachmentId.id}"
  }

  private fun shownAttachments(attachments: List<DatabaseAttachment>) = attachments.filter { it.contentType != MediaUtil.LONG_TEXT }

  private fun timeFormat(): DateFormat = DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT)

  // ---- Plain text ----

  @WorkerThread
  private fun writeText(context: Context, recipient: Recipient, threadId: Long?, output: OutputStream) {
    val out = BufferedWriter(OutputStreamWriter(output, Charsets.UTF_8))
    val time = timeFormat()
    out.write(chatName(context, recipient))
    out.write("\n")
    out.write(context.getString(R.string.ChatExport__exported_on, time.format(Date())))
    out.write("\n\n")

    forEachItem(threadId) { item ->
      val record = item.record
      val stamp = time.format(Date(record.dateSent))
      if (record.isUpdate) {
        val line = updateLine(context, record) ?: return@forEachItem
        out.write("[$stamp] — $line\n\n")
        return@forEachItem
      }

      out.write("[$stamp] ${senderName(context, record)}:\n")
      when {
        record.isRemoteDelete -> out.write(context.getString(R.string.ChatExport__deleted) + "\n")
        record.isViewOnce -> out.write(context.getString(R.string.ChatExport__view_once) + "\n")
        else -> {
          quoteLine(context, record)?.let { out.write("> $it\n") }
          val body = bodyOf(context, record, item.attachments)
          if (body.isNotEmpty()) out.write(body + "\n")
          for (attachment in shownAttachments(item.attachments)) {
            out.write(context.getString(R.string.ChatExport__attached, attachmentName(attachment)) + "\n")
          }
        }
      }
      reactionsLine(context, item.reactions)?.let { out.write(context.getString(R.string.ChatExport__reactions, it) + "\n") }
      out.write("\n")
    }
    out.flush()
  }

  // ---- HTML with photos (zip) ----

  @WorkerThread
  private fun writeHtmlZip(context: Context, recipient: Recipient, threadId: Long?, output: OutputStream) {
    val htmlFile = File.createTempFile("chat-export", ".html", context.cacheDir)
    try {
      ZipOutputStream(output.buffered()).use { zip ->
        val usedNames = HashSet<String>()
        BufferedWriter(OutputStreamWriter(htmlFile.outputStream(), Charsets.UTF_8)).use { html ->
          writeHtml(context, recipient, threadId, html) { attachment -> copyMedia(context, zip, attachment, usedNames) }
        }
        zip.putNextEntry(ZipEntry("index.html"))
        htmlFile.inputStream().use { it.copyTo(zip) }
        zip.closeEntry()
      }
    } finally {
      htmlFile.delete()
    }
  }

  /** Copies an attachment into media/ and returns its path in the zip, or null when it isn't on the phone. */
  private fun copyMedia(context: Context, zip: ZipOutputStream, attachment: DatabaseAttachment, usedNames: MutableSet<String>): String? {
    val uri = attachment.uri ?: return null
    if (!attachment.hasData) return null
    val base = attachmentName(attachment).replace(UNSAFE_FILE_CHARS, "_").take(100)
    var path = "media/$base"
    if (!usedNames.add(path)) {
      path = "media/${attachment.attachmentId.id}-$base"
      usedNames.add(path)
    }
    return try {
      PartAuthority.getAttachmentStream(context, uri).use { input ->
        zip.putNextEntry(ZipEntry(path))
        input.copyTo(zip)
        zip.closeEntry()
      }
      path
    } catch (e: Exception) {
      Log.w(TAG, "Couldn't copy attachment ${attachment.attachmentId}", e)
      null
    }
  }

  private fun esc(text: String): String {
    val sb = StringBuilder(text.length + 16)
    for (c in text) {
      when (c) {
        '&' -> sb.append("&amp;")
        '<' -> sb.append("&lt;")
        '>' -> sb.append("&gt;")
        '"' -> sb.append("&quot;")
        '\'' -> sb.append("&#39;")
        else -> sb.append(c)
      }
    }
    return sb.toString()
  }

  /** A path in the zip as an href: each segment percent-encoded. */
  private fun href(path: String): String = path.split('/').joinToString("/") { Uri.encode(it) }

  private const val CSS = """
:root { color-scheme: light dark; --bg: #ffffff; --fg: #1b1b1d; --muted: #6b6b70; --bubble: #eef0f3; --mine: #dce8ff; --quote: #c8ccd3; }
@media (prefers-color-scheme: dark) { :root { --bg: #121214; --fg: #e8e8ea; --muted: #9a9aa0; --bubble: #232327; --mine: #1f3354; --quote: #45474d; } }
body { background: var(--bg); color: var(--fg); font: 15px/1.45 system-ui, -apple-system, "Segoe UI", Roboto, sans-serif; margin: 0 auto; max-width: 760px; padding: 16px; }
h1 { font-size: 1.4em; margin: 0 0 4px; }
.sub { color: var(--muted); margin: 0 0 20px; font-size: .9em; }
.msg { background: var(--bubble); border-radius: 12px; padding: 8px 12px; margin: 8px 0; }
.msg.mine { background: var(--mine); }
.meta { color: var(--muted); font-size: .82em; margin-bottom: 2px; }
.meta b { color: var(--fg); font-weight: 600; }
.body { white-space: pre-wrap; overflow-wrap: anywhere; }
.quote { border-left: 3px solid var(--quote); padding-left: 8px; margin: 4px 0; color: var(--muted); font-size: .92em; }
.note { color: var(--muted); font-style: italic; }
.update { color: var(--muted); text-align: center; font-size: .85em; margin: 10px 0; }
.reactions { color: var(--muted); font-size: .85em; margin-top: 4px; }
.att img, .att video { max-width: 100%; max-height: 480px; border-radius: 8px; display: block; margin-top: 6px; }
.att a { color: inherit; }
"""

  @WorkerThread
  private fun writeHtml(context: Context, recipient: Recipient, threadId: Long?, out: Writer, copy: (DatabaseAttachment) -> String?) {
    val time = timeFormat()
    val title = esc(chatName(context, recipient))
    out.write("<!DOCTYPE html>\n<html><head><meta charset=\"utf-8\"><meta name=\"viewport\" content=\"width=device-width, initial-scale=1\">")
    out.write("<title>$title</title><style>$CSS</style></head><body>\n")
    out.write("<h1>$title</h1><p class=\"sub\">${esc(context.getString(R.string.ChatExport__exported_on, time.format(Date())))}</p>\n")

    forEachItem(threadId) { item ->
      val record = item.record
      val stamp = esc(time.format(Date(record.dateSent)))
      if (record.isUpdate) {
        val line = updateLine(context, record) ?: return@forEachItem
        out.write("<div class=\"update\">$stamp · ${esc(line)}</div>\n")
        return@forEachItem
      }

      out.write("<div class=\"msg${if (record.isOutgoing) " mine" else ""}\"><div class=\"meta\"><b>${esc(senderName(context, record))}</b> · $stamp</div>")
      when {
        record.isRemoteDelete -> out.write("<div class=\"note\">${esc(context.getString(R.string.ChatExport__deleted))}</div>")
        record.isViewOnce -> out.write("<div class=\"note\">${esc(context.getString(R.string.ChatExport__view_once))}</div>")
        else -> {
          quoteLine(context, record)?.let { out.write("<div class=\"quote\">${esc(it)}</div>") }
          val body = bodyOf(context, record, item.attachments)
          if (body.isNotEmpty()) out.write("<div class=\"body\">${esc(body)}</div>")
          for (attachment in shownAttachments(item.attachments)) {
            val name = attachmentName(attachment)
            val path = copy(attachment)
            out.write("<div class=\"att\">")
            when {
              path == null -> out.write("<span class=\"note\">${esc(context.getString(R.string.ChatExport__not_on_phone, name))}</span>")
              MediaUtil.isImageType(attachment.contentType) -> out.write("<a href=\"${esc(href(path))}\"><img src=\"${esc(href(path))}\" alt=\"${esc(name)}\" loading=\"lazy\"></a>")
              MediaUtil.isVideoType(attachment.contentType) -> out.write("<video controls preload=\"none\" src=\"${esc(href(path))}\"></video><a href=\"${esc(href(path))}\">${esc(name)}</a>")
              MediaUtil.isAudioType(attachment.contentType) -> out.write("<audio controls preload=\"none\" src=\"${esc(href(path))}\"></audio> <a href=\"${esc(href(path))}\">${esc(name)}</a>")
              else -> out.write("<a href=\"${esc(href(path))}\">${esc(name)}</a>")
            }
            out.write("</div>")
          }
        }
      }
      reactionsLine(context, item.reactions)?.let { out.write("<div class=\"reactions\">${esc(it)}</div>") }
      out.write("</div>\n")
    }
    out.write("</body></html>\n")
  }
}
