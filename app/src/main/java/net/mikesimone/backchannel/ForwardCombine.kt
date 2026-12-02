package net.mikesimone.backchannel

import android.net.Uri
import org.thoughtcrime.securesms.database.model.Mention
import org.thoughtcrime.securesms.database.model.databaseprotos.BodyRangeList
import org.thoughtcrime.securesms.sharing.MultiShareArgs
import org.thoughtcrime.securesms.util.MediaUtil

/**
 * "Send as one message" when forwarding several messages (Mike 2026-12-02): their photos,
 * videos and text go out as a single message, in the order they were sent. Stickers, polls,
 * view-once media, text stories, files and voice notes still go on their own. Signal allows 32 attachments per message, so more than that splits into
 * messages of 32.
 */
object ForwardCombine {

  private const val MAX_ATTACHMENTS = 32
  private const val SEPARATOR = "\n\n"

  @JvmStatic
  fun canJoin(arg: MultiShareArgs): Boolean {
    return arg.stickerLocator == null && arg.poll == null && arg.sharedContacts.isEmpty() && !arg.isViewOnce && !arg.isTextStory &&
      (arg.dataUri == null || arg.dataUri == Uri.EMPTY) &&
      arg.media.all { MediaUtil.isImageOrVideoType(it.contentType) } &&
      (arg.media.isNotEmpty() || !arg.draftText.isNullOrEmpty())
  }

  /** True when there are at least two messages that could be joined. */
  @JvmStatic
  fun isAvailable(args: List<MultiShareArgs>): Boolean = args.count { canJoin(it) } >= 2

  /** [args] (already in sent order) with every joinable message folded into one, placed where the first one was. */
  @JvmStatic
  fun combine(args: List<MultiShareArgs>): List<MultiShareArgs> {
    val joinable = args.filter { canJoin(it) }
    if (joinable.size < 2) return args

    val text = StringBuilder()
    val mentions = mutableListOf<Mention>()
    val ranges = mutableListOf<BodyRangeList.BodyRange>()
    for (arg in joinable) {
      val body = arg.draftText
      if (body.isNullOrEmpty()) continue
      if (text.isNotEmpty()) text.append(SEPARATOR)
      val shift = text.length
      text.append(body)
      arg.mentions.mapTo(mentions) { Mention(it.recipientId, it.start + shift, it.length) }
      arg.bodyRanges?.ranges?.mapTo(ranges) { it.copy(start = it.start + shift) }
    }

    val media = joinable.flatMap { it.media }
    val chunks = if (media.isEmpty()) listOf(emptyList()) else media.chunked(MAX_ATTACHMENTS)
    val combined = chunks.mapIndexed { i, part ->
      val builder = joinable.first().buildUpon()
        .withMedia(part)
        .asBorderless(part.size == 1 && joinable.first().isBorderless)
        .withLinkPreview(null)
      if (i == 0) {
        builder.withDraftText(text.toString().ifEmpty { null })
          .withMentions(mentions)
          .withBodyRanges(if (ranges.isEmpty()) null else BodyRangeList(ranges = ranges))
      } else {
        builder.withDraftText(null).withMentions(emptyList()).withBodyRanges(null)
      }
      builder.build()
    }

    val firstIndex = args.indexOf(joinable.first())
    val result = mutableListOf<MultiShareArgs>()
    args.forEachIndexed { index, arg ->
      if (index == firstIndex) result += combined
      if (!canJoin(arg)) result += arg
    }
    return result
  }
}
