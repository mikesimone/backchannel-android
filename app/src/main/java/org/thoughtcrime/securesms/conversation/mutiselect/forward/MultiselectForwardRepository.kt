package org.thoughtcrime.securesms.conversation.mutiselect.forward

import androidx.annotation.WorkerThread
import io.reactivex.rxjava3.core.Single
import net.mikesimone.backchannel.ForwardCaption
import net.mikesimone.backchannel.ForwardEdit
import net.mikesimone.backchannel.ForwardMentions
import io.reactivex.rxjava3.schedulers.Schedulers
import org.signal.core.models.recipients.RecipientId
import org.signal.core.util.concurrent.SignalExecutors
import org.signal.network.util.Preconditions
import org.thoughtcrime.securesms.contacts.paged.ContactSearchKey
import org.thoughtcrime.securesms.database.GroupTable
import org.thoughtcrime.securesms.database.SignalDatabase
import org.thoughtcrime.securesms.database.model.Mention
import org.thoughtcrime.securesms.dependencies.AppDependencies
import org.thoughtcrime.securesms.recipients.Recipient
import org.thoughtcrime.securesms.sharing.MultiShareArgs
import org.thoughtcrime.securesms.sharing.MultiShareSender
import org.thoughtcrime.securesms.stories.Stories
import java.util.Optional

object MultiselectForwardRepository {

  class MultiselectForwardResultHandlers(
    val onAllMessageSentSuccessfully: () -> Unit,
    val onSomeMessagesFailed: () -> Unit,
    val onAllMessagesFailed: () -> Unit,
    // BACKCHANNEL: scheduled forward: chats that can't take a scheduled message, by name
    val onSkippedForSchedule: (List<String>) -> Unit = {}
  )

  fun checkAllSelectedMediaCanBeSentToStories(records: List<MultiShareArgs>): Single<Stories.MediaTransform.SendRequirements> {
    Preconditions.checkArgument(records.isNotEmpty())

    if (!Stories.isFeatureEnabled()) {
      return Single.just(Stories.MediaTransform.SendRequirements.CAN_NOT_SEND)
    }

    return Single.fromCallable {
      if (records.any { !it.isValidForStories }) {
        Stories.MediaTransform.SendRequirements.CAN_NOT_SEND
      } else {
        Stories.MediaTransform.getSendRequirements(records.map { it.media }.flatten())
      }
    }.subscribeOn(Schedulers.io())
  }

  fun canSelectRecipient(recipientId: Optional<RecipientId>): Single<Boolean> {
    if (!recipientId.isPresent) {
      return Single.just(true)
    }

    return Single.fromCallable {
      val recipient = Recipient.resolved(recipientId.get())
      if (recipient.isPushV2Group) {
        val record = SignalDatabase.groups.getGroup(recipient.requireGroupId())
        !(record.isPresent && record.get().isAnnouncementGroup && !record.get().isAdmin(Recipient.self()))
      } else {
        true
      }
    }
  }

  // BACKCHANNEL: everyone in the chosen groups (not you), for the "@" list in the forward sheet
  @WorkerThread
  fun mentionCandidates(recipientIds: List<RecipientId>): List<MultiselectForwardBottomBarState.MentionCandidate> {
    val context = AppDependencies.application
    return recipientIds
      .map { Recipient.resolved(it) }
      .filter { it.isPushV2Group && it.isActiveGroup }
      .flatMap { SignalDatabase.groups.getGroupMemberIds(it.requireGroupId(), GroupTable.MemberSet.FULL_MEMBERS_EXCLUDING_SELF) }
      .distinct()
      .map { Recipient.resolved(it) }
      .filterNot { it.isSelf || it.isBlocked }
      .map { MultiselectForwardBottomBarState.MentionCandidate(it, it.getMentionDisplayName(context)) }
      .filter { it.name.isNotBlank() }
      .sortedBy { it.name.lowercase() }
  }

  fun send(
    additionalMessage: String,
    additionalMentions: List<Mention>,
    items: List<ForwardEdit.Item>,
    shareContacts: Set<ContactSearchKey>,
    resultHandlers: MultiselectForwardResultHandlers,
    scheduledDate: Long = -1
  ) {
    // BACKCHANNEL: a scheduled forward keeps its order: each message is due a millisecond after the one before
    var nextScheduled = scheduledDate
    fun sendOne(args: MultiShareArgs): MultiShareSender.MultiShareSendResultCollection {
      return if (scheduledDate == -1L) MultiShareSender.sendSync(args) else MultiShareSender.sendSync(args, nextScheduled++)
    }

    SignalExecutors.BOUNDED.execute {
      val recipientContacts: Set<ContactSearchKey> = shareContacts
        .asSequence()
        .filter { it is ContactSearchKey.RecipientSearchKey }
        .toSet()

      // BACKCHANNEL: a scheduled forward leaves out stories and chats that can't take a scheduled message
      val filteredContacts: Set<ContactSearchKey> = if (scheduledDate == -1L) {
        recipientContacts
      } else {
        val (schedulable, skipped) = recipientContacts
          .map { it as ContactSearchKey.RecipientSearchKey }
          .partition { !it.isStory && net.mikesimone.backchannel.ForwardSchedule.canSchedule(Recipient.resolved(it.recipientId)) }
        if (skipped.isNotEmpty()) {
          resultHandlers.onSkippedForSchedule(skipped.map { Recipient.resolved(it.recipientId).getShortDisplayName(AppDependencies.application) })
        }
        if (schedulable.isEmpty()) {
          resultHandlers.onAllMessagesFailed()
          return@execute
        }
        schedulable.toSet()
      }

      // BACKCHANNEL: "@Name" typed (not picked) in the box becomes a mention of a member of a chosen group
      val chatIds = filteredContacts
        .map { it as ContactSearchKey.RecipientSearchKey }
        .filterNot { it.isStory }
        .map { it.recipientId }

      val mappedItems: MutableList<ForwardEdit.Item> = items
        .map { it.copy(args = it.args.buildUpon(filteredContacts).build()) }
        .sortedBy { it.args.timestamp }
        .map { item ->
          val text = item.args.draftText
          if (!item.editable || text.isNullOrEmpty()) {
            item
          } else {
            val extra = ForwardMentions.extraTyped(item.args.mentions, ForwardMentions.find(AppDependencies.application, text, chatIds))
            if (extra.isEmpty()) {
              item
            } else {
              item.copy(
                args = item.args.buildUpon().withMentions((item.args.mentions + extra).sortedBy { it.start }).build(),
                added = item.added + extra
              )
            }
          }
        }
        .toMutableList()

      // BACKCHANNEL: typed words go on the forwarded photo or video as its caption, not as a separate message
      var separateMessage = additionalMessage
      val wordMentions: List<Mention> = if (additionalMessage.isNotEmpty()) {
        ForwardMentions.mergeTyped(additionalMentions, ForwardMentions.find(AppDependencies.application, additionalMessage, chatIds))
      } else {
        emptyList()
      }
      if (additionalMessage.isNotEmpty()) {
        val captionIndex = ForwardCaption.target(mappedItems.map { it.args })
        if (captionIndex >= 0) {
          val item = mappedItems[captionIndex]
          mappedItems[captionIndex] = item.copy(
            args = ForwardCaption.withWords(item.args, additionalMessage, wordMentions),
            added = item.added + wordMentions
          )
          separateMessage = ""
        }
      }

      // BACKCHANNEL: each chat gets the mentions of its own members; their names are left out elsewhere
      val results = mappedItems
        .flatMap { ForwardEdit.forDestinations(it.args, it.added) }
        .map { sendOne(it) }

      if (separateMessage.isNotEmpty()) {
        val additionalContacts = filteredContacts.filterNot { it is ContactSearchKey.RecipientSearchKey && it.isStory }.toSet()
        val additional = MultiShareArgs.Builder(additionalContacts)
          .withDraftText(additionalMessage)
          .withMentions(wordMentions)
          .build()

        if (additional.contactSearchKeys.isNotEmpty()) {
          val additionalResults = ForwardEdit.forDestinations(additional, wordMentions).map { sendOne(it) }

          handleResults(results + additionalResults, resultHandlers)
        } else {
          handleResults(results, resultHandlers)
        }
      } else {
        handleResults(results, resultHandlers)
      }
    }
  }

  private fun handleResults(
    results: List<MultiShareSender.MultiShareSendResultCollection>,
    resultHandlers: MultiselectForwardResultHandlers
  ) {
    if (results.any { it.containsFailures() }) {
      if (results.all { it.containsOnlyFailures() }) {
        resultHandlers.onAllMessagesFailed()
      } else {
        resultHandlers.onSomeMessagesFailed()
      }
    } else {
      resultHandlers.onAllMessageSentSuccessfully()
    }
  }
}
