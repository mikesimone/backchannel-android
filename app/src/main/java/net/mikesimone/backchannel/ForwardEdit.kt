package net.mikesimone.backchannel

import android.net.Uri
import androidx.annotation.WorkerThread
import org.signal.core.models.recipients.RecipientId
import org.thoughtcrime.securesms.contacts.paged.ContactSearchKey
import org.thoughtcrime.securesms.database.model.Mention
import org.thoughtcrime.securesms.database.model.databaseprotos.BodyRangeList
import org.thoughtcrime.securesms.recipients.Recipient
import org.thoughtcrime.securesms.sharing.MultiShareArgs

/**
 * The forward sheet's message box works like Share's (Mike 2026-12-29):
 *
 * - Forwarding one message (or several with "Send as one message") puts its text in the box,
 *   ready to edit. What's in the box is what gets sent, with the original's mentions and
 *   bold/italic kept where the text around them wasn't changed.
 * - Typing "@" offers the members of every chosen group; picking one makes a mention.
 * - A mention added in this forward goes, as a mention, to each chosen group that person is in.
 *   In every other chat their name is left out of the text. Mentions that came with the
 *   original message keep Signal's behavior (plain "@Name" in chats the person isn't in).
 */
object ForwardEdit {

  /** One change to the text: [removed] characters at [start] replaced by [inserted] new ones. */
  data class Change(val start: Int, val removed: Int, val inserted: Int) {
    val end: Int get() = start + removed
    val delta: Int get() = inserted - removed

    companion object {
      /** The single change that turns [old] into [new], or null when they're equal. */
      @JvmStatic
      fun between(old: String, new: String): Change? {
        if (old == new) return null
        val max = minOf(old.length, new.length)
        var prefix = 0
        while (prefix < max && old[prefix] == new[prefix]) prefix++
        var suffix = 0
        while (suffix < max - prefix && old[old.length - 1 - suffix] == new[new.length - 1 - suffix]) suffix++
        return Change(prefix, old.length - prefix - suffix, new.length - prefix - suffix)
      }
    }
  }

  /** [mention] after [change]; null when the change touched it. */
  @JvmStatic
  fun move(mention: Mention, change: Change): Mention? {
    val start = mention.start
    val end = start + mention.length
    return when {
      end <= change.start -> mention
      start >= change.end -> Mention(mention.recipientId, start + change.delta, mention.length)
      else -> null
    }
  }

  /** A style range after [change]: text typed inside it takes its style; null when all of it was replaced. */
  @JvmStatic
  fun move(range: BodyRangeList.BodyRange, change: Change): BodyRangeList.BodyRange? {
    val start = range.start
    val end = start + range.length
    if (end <= change.start) return range
    if (start >= change.end) return range.copy(start = start + change.delta)
    val newStart = if (start < change.start) start else change.start + change.inserted
    val newEnd = if (end > change.end) end + change.delta else change.start + change.inserted
    return if (newEnd <= newStart) null else range.copy(start = newStart, length = newEnd - newStart)
  }

  /** The text in the forward sheet's box. [original] mentions came with the forwarded message; [added] were made here. */
  data class Text(
    val text: String = "",
    val original: List<Mention> = emptyList(),
    val added: List<Mention> = emptyList(),
    val ranges: List<BodyRangeList.BodyRange> = emptyList()
  ) {
    val mentions: List<Mention> get() = (original + added).sortedBy { it.start }

    val bodyRanges: BodyRangeList? get() = if (ranges.isEmpty()) null else BodyRangeList(ranges = ranges)

    fun edited(newText: String): Text {
      val change = Change.between(text, newText) ?: return this
      return apply(newText, change)
    }

    /** Replaces [start, end) (the "@query" being typed) with a mention of [name]. */
    fun withMention(start: Int, end: Int, recipientId: RecipientId, name: String): Text {
      val (newText, _) = ForwardEdit.insertMention(text, start, end, name)
      val inserted = newText.length - (text.length - (end - start))
      val moved = apply(newText, Change(start, end - start, inserted))
      return moved.copy(added = (moved.added + Mention(recipientId, start, name.length + 1)).sortedBy { it.start })
    }

    private fun apply(newText: String, change: Change): Text {
      return Text(
        text = newText,
        original = original.mapNotNull { ForwardEdit.move(it, change) },
        added = added.mapNotNull { ForwardEdit.move(it, change) },
        ranges = ranges.mapNotNull { ForwardEdit.move(it, change) }
      )
    }

    companion object {
      @JvmStatic
      fun of(arg: MultiShareArgs): Text = Text(
        text = arg.draftText.orEmpty(),
        original = arg.mentions,
        ranges = arg.bodyRanges?.ranges.orEmpty()
      )
    }
  }

  /**
   * [text] with [start, end) replaced by "@name" and a space after it (unless one is already
   * there), and where the cursor goes: just past that space.
   */
  @JvmStatic
  fun insertMention(text: String, start: Int, end: Int, name: String): Pair<String, Int> {
    val spaceFollows = end < text.length && text[end] == ' '
    val insert = if (spaceFollows) "@$name" else "@$name "
    val newText = text.substring(0, start) + insert + text.substring(end)
    return newText to (start + insert.length + if (spaceFollows) 1 else 0)
  }

  /** The "@query" being typed at [cursor]: where its "@" is, and what follows it. Null when the cursor isn't in one. */
  @JvmStatic
  fun mentionQuery(text: String, cursor: Int): Pair<Int, String>? {
    if (cursor < 1 || cursor > text.length) return null
    var i = cursor - 1
    while (i >= 0) {
      val c = text[i]
      if (c == '@') {
        if (i > 0 && text[i - 1].isLetterOrDigit()) return null
        return i to text.substring(i + 1, cursor)
      }
      if (c.isWhitespace()) return null
      i--
    }
    return null
  }

  /** Where the word the cursor is in ends, so picking a name replaces all of "@que|ry". */
  @JvmStatic
  fun tokenEnd(text: String, cursor: Int): Int {
    var end = cursor
    while (end < text.length && !text[end].isWhitespace()) end++
    return end
  }

  /** True when [name] fits what's typed after "@": the whole name or any of its words starts with it. */
  @JvmStatic
  fun nameMatches(name: String, query: String): Boolean {
    if (query.isEmpty()) return true
    return name.startsWith(query, ignoreCase = true) ||
      name.split(' ').any { it.startsWith(query, ignoreCase = true) }
  }

  /**
   * [text] with each mention in [remove] taken out along with one space next to it, and
   * [keep] mentions and [ranges] moved to match.
   */
  @JvmStatic
  fun strip(
    text: String,
    keep: List<Mention>,
    ranges: List<BodyRangeList.BodyRange>,
    remove: List<Mention>
  ): Triple<String, List<Mention>, List<BodyRangeList.BodyRange>> {
    var newText = text
    var newKeep = keep
    var newRanges = ranges
    for (mention in remove.sortedByDescending { it.start }) {
      var start = mention.start
      var end = start + mention.length
      if (start < 0 || end > newText.length) continue
      if (end < newText.length && newText[end] == ' ') {
        end++
      } else if (start > 0 && newText[start - 1] == ' ') {
        start--
      }
      val change = Change(start, end - start, 0)
      newText = newText.removeRange(start, end)
      newKeep = newKeep.mapNotNull { move(it, change) }
      newRanges = newRanges.mapNotNull { move(it, change) }
    }
    if (newText.isBlank()) return Triple("", emptyList(), emptyList())
    return Triple(newText, newKeep, newRanges)
  }

  /** A message to forward, and the mentions made in this forward that are left out where that person isn't a member. */
  data class Item(
    val args: MultiShareArgs,
    val editable: Boolean = false,
    val added: List<Mention> = emptyList()
  )

  /** True when [arg] would send nothing at all. */
  @JvmStatic
  fun isEmpty(arg: MultiShareArgs): Boolean {
    return arg.draftText.isNullOrBlank() &&
      arg.media.isEmpty() &&
      (arg.dataUri == null || arg.dataUri == Uri.EMPTY) &&
      arg.stickerLocator == null &&
      arg.sharedContacts.isEmpty() &&
      arg.poll == null
  }

  /** Drops [arg]'s link preview when [text] is empty, or its link was in the text and isn't in [text] any more. */
  @JvmStatic
  fun keepPreview(builder: MultiShareArgs.Builder, arg: MultiShareArgs, text: String): MultiShareArgs.Builder {
    val preview = arg.linkPreview ?: return builder
    val removed = text.isBlank() || (arg.draftText.orEmpty().contains(preview.url) && !text.contains(preview.url))
    return builder.withLinkPreview(if (removed) null else preview)
  }

  /**
   * [arg] split by destination so each chat gets the [added] mentions of its own members, and
   * their names are left out everywhere else. One piece per distinct set of names left out.
   */
  @JvmStatic
  @WorkerThread
  fun forDestinations(arg: MultiShareArgs, added: List<Mention>): List<MultiShareArgs> {
    if (added.isEmpty() || arg.draftText.isNullOrEmpty()) return listOf(arg)

    val byRemoved: Map<List<Mention>, List<ContactSearchKey.RecipientSearchKey>> = arg.recipientSearchKeys.groupBy { key ->
      if (key.isStory) {
        added
      } else {
        val valid = ForwardMentions.validFor(Recipient.resolved(key.recipientId), added).toSet()
        added.filterNot { it in valid }
      }
    }

    return byRemoved.mapNotNull { (remove, keys) ->
      val destinations: Set<ContactSearchKey> = keys.toSet<ContactSearchKey>()
      if (remove.isEmpty()) {
        arg.buildUpon(destinations).build()
      } else {
        val removeSet = remove.toSet()
        val (text, mentions, ranges) = strip(
          text = arg.draftText.orEmpty(),
          keep = arg.mentions.filterNot { it in removeSet },
          ranges = arg.bodyRanges?.ranges.orEmpty(),
          remove = remove
        )
        val piece = keepPreview(arg.buildUpon(destinations), arg, text)
          .withDraftText(text.ifEmpty { null })
          .withMentions(mentions)
          .withBodyRanges(if (ranges.isEmpty()) null else BodyRangeList(ranges = ranges))
          .build()
        if (isEmpty(piece)) null else piece
      }
    }
  }
}
