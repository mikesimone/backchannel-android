package net.mikesimone.backchannel

import android.app.Activity
import android.text.Editable
import android.text.TextWatcher
import android.text.format.DateFormat
import android.view.Menu
import android.view.View
import android.view.ViewGroup
import android.widget.ArrayAdapter
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.TextView
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import org.signal.core.util.concurrent.SignalExecutors
import org.signal.core.util.logging.Log
import org.thoughtcrime.securesms.R
import org.thoughtcrime.securesms.database.MessageTable
import org.thoughtcrime.securesms.database.MessageTypes
import org.thoughtcrime.securesms.database.SignalDatabase
import org.thoughtcrime.securesms.database.model.MessageRecord
import org.thoughtcrime.securesms.database.model.MmsMessageRecord
import org.thoughtcrime.securesms.database.withAttachments
import org.thoughtcrime.securesms.recipients.Recipient
import org.signal.core.models.recipients.RecipientId
import org.signal.core.ui.util.ViewUtil
import org.signal.core.util.ThreadUtil
import java.util.Date

/**
 * In-chat filter (Backchannel, Mike 2026-12-29; much requested on Signal's forum and r/signal):
 *
 *  - "Jump to date" in the chat's menu opens Signal's own jump-to-date calendar (until now only
 *    reachable from the search bar) and scrolls to the first message of that day.
 *  - "Messages from…" in a group's menu: pick a person (everyone who has written in this chat, with
 *    how many messages), see only their messages, newest first, optionally narrowed by a word, and
 *    tap one to jump to it in the chat.
 *
 * Everything is read from the local database; nothing is sent.
 */
object ChatFilter {

  private val TAG = Log.tag(ChatFilter::class.java)

  /** Most messages listed for one person; the list says when it shows only the newest ones. */
  private const val LIMIT = 1000

  /** Adds the two menu items to the conversation's overflow menu. */
  @JvmStatic
  fun addMenuItems(menu: Menu, recipient: Recipient) {
    if (recipient.isReleaseNotes) return
    menu.add(Menu.NONE, R.id.backchannel_menu_jump_to_date, Menu.NONE, R.string.ChatFilter__jump_to_date)
    if (recipient.isGroup) {
      menu.add(Menu.NONE, R.id.backchannel_menu_messages_from, Menu.NONE, R.string.ChatFilter__messages_from)
    }
  }

  /** The shared WHERE for messages shown in a chat (no stories, scheduled, edited-away or deleted ones, no updates). */
  private fun visibleWhere(threadId: Long): String {
    val t = MessageTable.TYPE
    return "${MessageTable.THREAD_ID} = $threadId AND ${MessageTable.STORY_TYPE} = 0 AND ${MessageTable.PARENT_STORY_ID} <= 0 " +
      "AND ${MessageTable.SCHEDULED_DATE} = -1 AND ${MessageTable.LATEST_REVISION_ID} IS NULL AND ${MessageTable.DELETED_BY} IS NULL " +
      "AND ($t & ${MessageTypes.GROUP_UPDATE_BIT}) = 0 AND ($t & ${MessageTypes.EXPIRATION_TIMER_UPDATE_BIT}) = 0 " +
      "AND ($t & ${MessageTypes.BASE_TYPE_MASK}) NOT IN (${MessageTypes.PROFILE_CHANGE_TYPE}, ${MessageTypes.GROUP_CALL_TYPE})"
  }

  /** "Messages from…": pick a person, then list their messages. [jump] scrolls the open chat to a message id. */
  @JvmStatic
  fun showMessagesFrom(activity: Activity, threadId: Long, jump: (Long) -> Unit) {
    SignalExecutors.BOUNDED.execute {
      val senders: List<Pair<RecipientId, Int>> = try {
        SignalDatabase.rawDatabase.rawQuery(
          "SELECT ${MessageTable.FROM_RECIPIENT_ID}, COUNT(*) FROM ${MessageTable.TABLE_NAME} WHERE ${visibleWhere(threadId)} " +
            "GROUP BY ${MessageTable.FROM_RECIPIENT_ID} ORDER BY COUNT(*) DESC",
          null
        ).use { cursor ->
          buildList { while (cursor.moveToNext()) add(RecipientId.from(cursor.getLong(0)) to cursor.getInt(1)) }
        }
      } catch (e: Exception) {
        Log.w(TAG, "Couldn't list who wrote in this chat", e)
        emptyList()
      }
      val selfId = Recipient.self().id
      val names = senders.map { (id, count) ->
        val name = if (id == selfId) activity.getString(R.string.ChatFilter__you) else Recipient.resolved(id).getDisplayName(activity)
        "$name ($count)"
      }

      ThreadUtil.runOnMain {
        if (activity.isFinishing || activity.isDestroyed) return@runOnMain
        if (senders.isEmpty()) {
          MaterialAlertDialogBuilder(activity).setMessage(R.string.ChatFilter__nobody).setPositiveButton(android.R.string.ok, null).show()
          return@runOnMain
        }
        MaterialAlertDialogBuilder(activity)
          .setTitle(R.string.ChatFilter__pick_person)
          .setItems(names.toTypedArray()) { _, which ->
            val (id, _) = senders[which]
            showPersonMessages(activity, threadId, id, names[which].substringBeforeLast(" ("), jump)
          }
          .setNegativeButton(android.R.string.cancel, null)
          .show()
      }
    }
  }

  private class Row(val messageId: Long, val title: String, val text: String)

  private fun showPersonMessages(activity: Activity, threadId: Long, sender: RecipientId, name: String, jump: (Long) -> Unit) {
    SignalExecutors.BOUNDED.execute {
      var total = 0
      val rows: List<Row> = try {
        val ids = SignalDatabase.rawDatabase.rawQuery(
          "SELECT ${MessageTable.ID} FROM ${MessageTable.TABLE_NAME} WHERE ${visibleWhere(threadId)} AND ${MessageTable.FROM_RECIPIENT_ID} = ${sender.toLong()} " +
            "ORDER BY ${MessageTable.DATE_RECEIVED} DESC LIMIT $LIMIT",
          null
        ).use { cursor -> buildList { while (cursor.moveToNext()) add(cursor.getLong(0)) } }
        total = ids.size
        if (ids.isEmpty()) {
          emptyList()
        } else {
          SignalDatabase.messages.getMessages(ids).use { reader -> reader.mapNotNull { it } }
            .withAttachments()
            .filter { !it.isUpdate && !isHiddenMarker(it.body) }
            .sortedByDescending { it.dateReceived }
            .map { record -> Row(record.id, formatDate(activity, record.dateReceived), preview(activity, record)) }
        }
      } catch (e: Exception) {
        Log.w(TAG, "Couldn't list that person's messages", e)
        emptyList()
      }

      ThreadUtil.runOnMain {
        if (activity.isFinishing || activity.isDestroyed) return@runOnMain
        showList(activity, activity.getString(R.string.ChatFilter__messages_by, name), rows, total >= LIMIT, jump)
      }
    }
  }

  private fun showList(activity: Activity, title: String, rows: List<Row>, capped: Boolean, jump: (Long) -> Unit) {
    val pad = ViewUtil.dpToPx(20)
    val layout = LinearLayout(activity).apply {
      orientation = LinearLayout.VERTICAL
      setPadding(pad, ViewUtil.dpToPx(8), pad, 0)
    }
    val filter = EditText(activity).apply {
      hint = activity.getString(R.string.ChatFilter__filter_hint)
      isSingleLine = true
    }
    val note = TextView(activity).apply {
      setPadding(0, ViewUtil.dpToPx(8), 0, ViewUtil.dpToPx(4))
      visibility = View.GONE
    }
    val list = ListView(activity)

    var shown: List<Row> = rows
    val adapter = object : ArrayAdapter<Row>(activity, android.R.layout.simple_list_item_2, android.R.id.text1, ArrayList(rows)) {
      override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
        val view = super.getView(position, convertView, parent)
        val row = getItem(position)!!
        view.findViewById<TextView>(android.R.id.text1).text = row.text
        view.findViewById<TextView>(android.R.id.text1).maxLines = 3
        view.findViewById<TextView>(android.R.id.text2).text = row.title
        return view
      }
    }
    list.adapter = adapter

    fun refresh() {
      val query = filter.text.toString().trim()
      shown = if (query.isEmpty()) rows else rows.filter { it.text.contains(query, ignoreCase = true) }
      adapter.clear()
      adapter.addAll(shown)
      note.visibility = View.VISIBLE
      note.text = when {
        rows.isEmpty() -> activity.getString(R.string.ChatFilter__none)
        shown.isEmpty() -> activity.getString(R.string.ChatFilter__none_matching)
        capped -> activity.getString(R.string.ChatFilter__showing_newest, LIMIT)
        else -> ""
      }
      if (note.text.isEmpty()) note.visibility = View.GONE
    }

    filter.addTextChangedListener(object : TextWatcher {
      override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
      override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
      override fun afterTextChanged(s: Editable?) = refresh()
    })

    layout.addView(filter, LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
    layout.addView(note, LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
    layout.addView(list, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, ViewUtil.dpToPx(420)))
    refresh()

    val dialog = MaterialAlertDialogBuilder(activity)
      .setTitle(title)
      .setView(layout)
      .setNegativeButton(R.string.ChatFilter__close, null)
      .show()

    list.setOnItemClickListener { _, _, position, _ ->
      val row = shown.getOrNull(position) ?: return@setOnItemClickListener
      dialog.dismiss()
      jump(row.messageId)
    }
  }

  /** Group background and chat background sync messages are hidden from the chat, so leave them out here too. */
  private fun isHiddenMarker(body: String?): Boolean {
    return body != null && (body.endsWith(GroupBackground.MARKER) || body.endsWith(ChatBackgroundSync.MARKER))
  }

  private fun formatDate(activity: Activity, timestamp: Long): String {
    val date = Date(timestamp)
    return "${DateFormat.getMediumDateFormat(activity).format(date)} ${DateFormat.getTimeFormat(activity).format(date)}"
  }

  private fun preview(activity: Activity, record: MessageRecord): String {
    // Invisible Backchannel markers (U+2060..U+2064) go; a mention's placeholder becomes "@".
    val body = record.body.orEmpty().replace(Regex("[\u2060-\u2064]"), "").replace('\uFFFC', '@').trim()
    val mms = record as? MmsMessageRecord
    val media: String? = when {
      mms == null -> null
      mms.isViewOnce -> activity.getString(R.string.ChatFilter__view_once)
      mms.poll != null -> activity.getString(R.string.ChatFilter__poll) + (mms.poll?.question?.let { ": $it" } ?: "")
      else -> {
        val slides = mms.slideDeck.slides
        when {
          slides.isEmpty() -> null
          slides.size > 1 -> activity.getString(R.string.ChatFilter__attachments, slides.size)
          else -> {
            val slide = slides[0]
            when {
              slide.hasSticker() -> activity.getString(R.string.ChatFilter__sticker)
              slide.isVideoGif -> activity.getString(R.string.ChatFilter__gif)
              slide.hasVideo() -> activity.getString(R.string.ChatFilter__video)
              slide.hasImage() -> activity.getString(R.string.ChatFilter__photo)
              slide.hasAudio() -> activity.getString(if (slide.asAttachment().voiceNote) R.string.ChatFilter__voice else R.string.ChatFilter__audio)
              else -> activity.getString(R.string.ChatFilter__file)
            }
          }
        }
      }
    }
    return when {
      media != null && body.isNotEmpty() -> "[$media] $body"
      media != null -> "[$media]"
      else -> body
    }
  }
}
