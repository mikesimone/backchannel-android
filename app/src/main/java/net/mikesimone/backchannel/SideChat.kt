package net.mikesimone.backchannel

import android.app.Activity
import android.content.Context
import android.content.DialogInterface
import android.widget.Toast
import androidx.annotation.WorkerThread
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import org.signal.core.models.ServiceId
import org.signal.core.models.recipients.RecipientId
import org.signal.core.util.Base64
import org.signal.core.util.BreakIteratorCompat
import org.signal.core.util.ThreadUtil
import org.signal.core.util.concurrent.SignalExecutors
import org.signal.core.util.logging.Log
import org.signal.remoteconfig.RemoteConfig
import org.thoughtcrime.securesms.R
import org.thoughtcrime.securesms.conversation.ConversationIntents
import org.thoughtcrime.securesms.conversation.ConversationMessage
import org.thoughtcrime.securesms.database.GroupTable
import org.thoughtcrime.securesms.database.SignalDatabase
import org.thoughtcrime.securesms.database.model.MessageRecord
import org.thoughtcrime.securesms.groups.GroupId
import org.thoughtcrime.securesms.groups.GroupManager
import org.thoughtcrime.securesms.mms.OutgoingMessage
import org.thoughtcrime.securesms.recipients.Recipient
import org.thoughtcrime.securesms.sms.MessageSender
import kotlin.time.Duration.Companion.seconds

/**
 * Side chats (Backchannel, Clarke's idea, Mike 2026-12-29): long-press a message in a group, pick some of the
 * group's members, and Backchannel makes a new Signal group "<group>: <first words>" with them. Its first
 * message quotes the original as plain text, so people on other Signal apps see a readable quote:
 *
 *   Side chat from <group name>
 *   <author>: "<message text>"
 *   bc-side:group:<base64 group id>:<sent timestamp>:<author ACI>, then the marker
 *
 * The last line is the origin reference, followed by the invisible marker (MARKERS.md). Backchannel hides
 * the reference line and the marker, and offers "Go to original message" on that message's long-press menu,
 * which opens the original group scrolled to the quoted message. A real Signal quote can't point into
 * another chat, so the reference travels in the text.
 */
object SideChat {

  private val TAG = Log.tag(SideChat::class.java)

  /** INVISIBLE SEPARATOR, INVISIBLE SEPARATOR. Same as Backchannel Web (MARKERS.md). */
  const val MARKER = "\u2063\u2063"

  private const val PREFIX = "bc-side:"
  private const val MAX_QUOTE = 300
  private const val NAME_WORDS = 4
  private val BIDI_ISOLATES = Regex("[\u2066-\u2069]")

  // ---- The marked message ----

  @JvmStatic
  fun isMarked(body: CharSequence?): Boolean = body != null && body.endsWith(MARKER)

  /** The body as shown in Backchannel: without the marker and the origin reference line. */
  @JvmStatic
  fun strip(body: String): String {
    if (!isMarked(body)) return body
    val text = body.dropLast(MARKER.length)
    val newline = text.lastIndexOf('\n')
    val lastLine = text.substring(newline + 1)
    return if (lastLine.trim().startsWith(PREFIX)) text.substring(0, maxOf(0, newline)) else text
  }

  private data class Origin(val groupId: GroupId.V2, val sentTimestamp: Long, val authorAci: ServiceId.ACI?)

  private fun originOf(body: String?): Origin? {
    if (body == null || !isMarked(body)) return null
    val line = body.dropLast(MARKER.length).substringAfterLast('\n').trim()
    if (!line.startsWith(PREFIX)) return null
    // bc-side:group:<b64>:<ts>:<aci>  (standard base64 has no ':')
    val parts = line.removePrefix(PREFIX).split(':')
    if (parts.size < 3 || parts[0] != "group") return null
    val bytes = try { Base64.decode(parts[1]) } catch (e: Exception) { return null }
    val groupId = GroupId.pushOrNull(bytes)?.takeIf { it.isV2 }?.requireV2() ?: return null
    val timestamp = parts[2].toLongOrNull() ?: return null
    val aci = parts.getOrNull(3)?.takeIf { it.isNotBlank() }?.let { ServiceId.ACI.parseOrNull(it) }
    return Origin(groupId, timestamp, aci)
  }

  @JvmStatic
  fun canGoToOriginal(record: MessageRecord): Boolean = !record.isUpdate && originOf(record.body) != null

  // ---- Starting one ----

  /** Any real message in a Signal (v2) group; not group updates or deleted messages. */
  @JvmStatic
  fun canStart(conversationRecipient: Recipient, record: MessageRecord): Boolean {
    return conversationRecipient.isPushV2Group &&
      conversationRecipient.isActiveGroup &&
      !record.isUpdate &&
      !record.isRemoteDelete &&
      !record.isViewOnce
  }

  /** Step 1: pick the people (loaded off the main thread), with the message's author ticked. */
  @JvmStatic
  fun start(activity: Activity, conversationMessage: ConversationMessage) {
    val record = conversationMessage.messageRecord
    val body = conversationMessage.getDisplayBody(activity).toString()
    val authorId = record.fromRecipient.id

    SignalExecutors.BOUNDED.execute {
      val groupRecipient = SignalDatabase.threads.getRecipientForThreadId(record.threadId)
      val groupId = groupRecipient?.groupId?.orElse(null)?.takeIf { it.isV2 }
      val members: List<Pair<Recipient, String>> = if (groupId == null) {
        emptyList()
      } else {
        SignalDatabase.groups.getGroupMembers(groupId, GroupTable.MemberSet.FULL_MEMBERS_EXCLUDING_SELF)
          .filter { !it.isSelf && !it.isBlocked && it.isRegistered }
          .map { it to it.getDisplayName(activity) }
          .sortedBy { it.second.lowercase() }
      }

      ThreadUtil.runOnMain {
        if (activity.isFinishing || activity.isDestroyed) return@runOnMain
        if (groupRecipient == null || members.isEmpty()) {
          Toast.makeText(activity, R.string.SideChat__no_members, Toast.LENGTH_SHORT).show()
          return@runOnMain
        }
        showPicker(activity, groupRecipient, record, body, authorId, members)
      }
    }
  }

  private fun showPicker(
    activity: Activity,
    groupRecipient: Recipient,
    record: MessageRecord,
    body: String,
    authorId: RecipientId,
    members: List<Pair<Recipient, String>>
  ) {
    val names = members.map { it.second }.toTypedArray<CharSequence>()
    val checked = BooleanArray(members.size) { members[it].first.id == authorId }

    val dialog = MaterialAlertDialogBuilder(activity)
      .setTitle(R.string.SideChat__pick_title)
      .setMultiChoiceItems(names, checked) { _, which, isChecked -> checked[which] = isChecked }
      .setNegativeButton(android.R.string.cancel, null)
      .setPositiveButton(R.string.SideChat__create, null)
      .create()

    dialog.setOnShowListener {
      dialog.getButton(DialogInterface.BUTTON_POSITIVE).setOnClickListener {
        val picked = members.filterIndexed { i, _ -> checked[i] }.map { it.first.id }.toSet()
        if (picked.isEmpty()) {
          Toast.makeText(activity, R.string.SideChat__pick_at_least_one, Toast.LENGTH_SHORT).show()
        } else {
          dialog.dismiss()
          create(activity, groupRecipient.id, record, body, picked)
        }
      }
    }
    dialog.show()
  }

  /** Step 2: make the group, send the quote, open the new group. */
  private fun create(activity: Activity, groupRecipientId: RecipientId, record: MessageRecord, body: String, members: Set<RecipientId>) {
    val app = activity.applicationContext
    Toast.makeText(activity, R.string.SideChat__creating, Toast.LENGTH_SHORT).show()

    SignalExecutors.UNBOUNDED.execute {
      val result = try {
        val group = Recipient.resolved(groupRecipientId)
        val groupName = clean(group.getDisplayName(app))
        val name = groupNameFor(app, groupName, body)
        val created = GroupManager.createGroup(app, members, null, name, group.expiresInSeconds)
        Log.i(TAG, "Created side chat ${created.groupRecipient.id} from $groupRecipientId with ${members.size} members")

        val newGroup = created.groupRecipient
        val message = OutgoingMessage(
          threadRecipient = newGroup,
          sentTimeMillis = System.currentTimeMillis(),
          body = quoteBody(app, group, groupName, record, body),
          expiresIn = Recipient.resolved(newGroup.id).expiresInSeconds.seconds.inWholeMilliseconds,
          isSecure = true
        )
        MessageSender.send(app, message, created.threadId, MessageSender.SendType.SIGNAL, null, null)
        created
      } catch (e: Exception) {
        Log.w(TAG, "Couldn't create the side chat", e)
        null
      }

      ThreadUtil.runOnMain {
        if (result == null) {
          Toast.makeText(app, R.string.SideChat__failed, Toast.LENGTH_LONG).show()
        } else if (!activity.isFinishing && !activity.isDestroyed) {
          activity.startActivity(ConversationIntents.createBuilderSync(activity, result.groupRecipient.id, result.threadId).build())
        }
      }
    }
  }

  /** "<group>: <first few words>", or "<group>: side chat", within Signal's group name limit. */
  private fun groupNameFor(context: Context, groupName: String, body: String): String {
    val words = flatten(body).split(' ').filter { it.isNotBlank() }.take(NAME_WORDS).joinToString(" ")
    val name = if (words.isBlank()) context.getString(R.string.SideChat__name_fallback, groupName) else "$groupName: $words"
    val breakIterator = BreakIteratorCompat.getInstance()
    breakIterator.setText(name)
    return breakIterator.take(RemoteConfig.maxGroupNameGraphemeLength).toString().trim()
  }

  @WorkerThread
  private fun quoteBody(context: Context, group: Recipient, groupName: String, record: MessageRecord, body: String): String {
    val author = if (record.isOutgoing) Recipient.self() else Recipient.resolved(record.fromRecipient.id)
    // The profile name the author shares, not a nickname or contact name only this phone knows.
    val authorName = clean(author.profileName.toString().ifBlank { author.getDisplayName(context) })

    var text = body.replace('\uFFFC', ' ').trim()
    if (text.isEmpty()) text = context.getString(R.string.SideChat__attachment)
    if (text.length > MAX_QUOTE) {
      val breakIterator = BreakIteratorCompat.getInstance()
      breakIterator.setText(text)
      text = breakIterator.take(MAX_QUOTE).toString().trimEnd() + "…"
    }

    val groupId = Base64.encodeWithPadding(group.requireGroupId().requireV2().decodedId)
    val aci = author.aci.orElse(null)?.rawUuid?.toString()?.lowercase() ?: ""
    val reference = "${PREFIX}group:$groupId:${record.dateSent}:$aci"

    return context.getString(R.string.SideChat__message_header, groupName) + "\n" +
      "$authorName: \"$text\"" + "\n" +
      reference + MARKER
  }

  // ---- Going back ----

  /** Opens the original group at the quoted message (or just the group, if the message is gone). */
  @JvmStatic
  fun goToOriginal(activity: Activity, record: MessageRecord) {
    val origin = originOf(record.body) ?: return

    SignalExecutors.BOUNDED.execute {
      val groupRecipientId = SignalDatabase.recipients.getByGroupId(origin.groupId).orElse(null)
      val threadId = groupRecipientId?.let { SignalDatabase.threads.getThreadIdFor(it) }

      var position = -1
      if (threadId != null) {
        try {
          val authorId = origin.authorAci?.let { SignalDatabase.recipients.getByAci(it).orElse(null) }
          val original = authorId?.let { SignalDatabase.messages.getMessageFor(origin.sentTimestamp, it) }
          if (original != null && original.threadId == threadId) {
            position = SignalDatabase.messages.getMessagePositionInConversation(threadId, original.dateReceived)
          }
        } catch (e: Exception) {
          Log.w(TAG, "Couldn't find the original message", e)
        }
      }

      ThreadUtil.runOnMain {
        if (activity.isFinishing || activity.isDestroyed) return@runOnMain
        if (groupRecipientId == null || threadId == null) {
          Toast.makeText(activity, R.string.SideChat__not_in_group, Toast.LENGTH_SHORT).show()
          return@runOnMain
        }
        if (position < 0) Toast.makeText(activity, R.string.SideChat__original_not_found, Toast.LENGTH_SHORT).show()
        val builder = ConversationIntents.createBuilderSync(activity, groupRecipientId, threadId)
        if (position >= 0) builder.withStartingPosition(position)
        activity.startActivity(builder.build())
      }
    }
  }

  private fun flatten(text: String): String = text.replace('\uFFFC', ' ').replace(Regex("\\s+"), " ").trim()

  private fun clean(name: String): String = flatten(name.replace(BIDI_ISOLATES, ""))
}
