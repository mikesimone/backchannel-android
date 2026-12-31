package org.thoughtcrime.securesms.conversation.mutiselect.forward

import androidx.lifecycle.LiveData
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.reactivex.rxjava3.disposables.CompositeDisposable
import io.reactivex.rxjava3.kotlin.plusAssign
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import org.thoughtcrime.securesms.contacts.paged.ContactSearchKey
import org.thoughtcrime.securesms.keyvalue.SignalStore
import org.thoughtcrime.securesms.mediasend.v2.UntrustedRecords
import org.thoughtcrime.securesms.util.livedata.Store

class MultiselectForwardViewModel(
  private val args: MultiselectForwardFragmentArgs,
  private val identityChangesSince: Long = System.currentTimeMillis()
) : ViewModel() {

  private val store = Store(
    MultiselectForwardState(
      storySendRequirements = args.storySendRequirements
    )
  )

  val state: LiveData<MultiselectForwardState> = store.stateLiveData
  val snapshot: MultiselectForwardState get() = store.state

  // BACKCHANNEL: every photo, video and file in the forward; any can be left out while something is left to send
  private val allForwardMedia = args.multiShareArgs.flatMap { it.media }

  // BACKCHANNEL: forwarding one message puts its text in the box to edit; "Send as one message" does the same with the joined text
  private enum class EditMode { ADD, SINGLE, COMBINED }

  private val singleEditable: Boolean = !args.forceDisableAddMessage &&
    args.multiShareArgs.size == 1 &&
    args.multiShareArgs[0].let { !it.draftText.isNullOrEmpty() && it.poll == null && !it.isTextStory && it.stickerLocator == null }

  private var editMode: EditMode = if (singleEditable) EditMode.SINGLE else EditMode.ADD
  private var editText: net.mikesimone.backchannel.ForwardEdit.Text =
    if (singleEditable) net.mikesimone.backchannel.ForwardEdit.Text.of(args.multiShareArgs[0]) else net.mikesimone.backchannel.ForwardEdit.Text()
  private var wordsBeforeCombine: net.mikesimone.backchannel.ForwardEdit.Text = net.mikesimone.backchannel.ForwardEdit.Text()

  private val internalBottomBarState = MutableStateFlow(
    MultiselectForwardBottomBarState(
      sendButtonColors = args.sendButtonColors,
      isSendButtonVisible = !args.selectSingleRecipient,
      forwardMedia = allForwardMedia,
      combineAvailable = net.mikesimone.backchannel.ForwardCombine.isAvailable(args.multiShareArgs),
      message = editText.text,
      messageMentions = editText.mentions.map { it.start until it.start + it.length }
    )
  )

  val bottomBarState: StateFlow<MultiselectForwardBottomBarState> = internalBottomBarState

  private val disposables = CompositeDisposable()

  init {
    if (args.multiShareArgs.isNotEmpty()) {
      disposables += MultiselectForwardRepository.checkAllSelectedMediaCanBeSentToStories(args.multiShareArgs).subscribe { sendRequirements ->
        store.update { it.copy(storySendRequirements = sendRequirements) }
      }
    }
    refreshContent()
  }

  override fun onCleared() {
    disposables.clear()
  }

  fun setSendEnabled(isSendEnabled: Boolean) {
    internalBottomBarState.update { it.copy(isSendButtonEnabled = isSendEnabled) }
  }

  fun setShareSelection(selection: List<MultiselectForwardBottomBarState.SelectedContact>) {
    internalBottomBarState.update { it.copy(selection = selection) }
  }

  fun setAddMessageVisible(isAddMessageVisible: Boolean) {
    internalBottomBarState.update { it.copy(isAddMessageVisible = isAddMessageVisible) }
  }

  fun removeMedia(media: org.signal.core.models.media.Media) {
    if (!internalBottomBarState.value.canRemoveMedia) return
    internalBottomBarState.update { state -> state.copy(forwardMedia = state.forwardMedia.filterNot { it.uri == media.uri }) }
    refreshContent()
  }

  fun setCombine(combine: Boolean) {
    val on = combine && internalBottomBarState.value.combineAvailable
    if (on == internalBottomBarState.value.combine) return
    if (!args.forceDisableAddMessage) {
      if (on) {
        // the joined text goes in the box; anything already typed stays in front of it
        wordsBeforeCombine = editText
        val joined = net.mikesimone.backchannel.ForwardCombine.joinedText(keptArgs().sortedBy { it.timestamp })
        editText = when {
          editText.text.isBlank() -> joined
          joined.text.isEmpty() -> editText
          else -> {
            val prefix = editText.text + "\n\n"
            net.mikesimone.backchannel.ForwardEdit.Text(
              text = prefix + joined.text,
              original = joined.original.map { org.thoughtcrime.securesms.database.model.Mention(it.recipientId, it.start + prefix.length, it.length) },
              added = editText.added,
              ranges = joined.ranges.map { it.copy(start = it.start + prefix.length) }
            )
          }
        }
        editMode = EditMode.COMBINED
      } else {
        editText = wordsBeforeCombine
        editMode = if (singleEditable) EditMode.SINGLE else EditMode.ADD
      }
    }
    internalBottomBarState.update { it.copy(combine = on) }
    publishText(external = true)
  }

  /** The forward's messages as they'll be sent, for counting them. */
  fun argsToSend(): List<org.thoughtcrime.securesms.sharing.MultiShareArgs> = itemsToSend().map { it.args }

  /** How many messages each chat will get. */
  fun messageCount(): Int {
    val sending = argsToSend()
    val separate = editMode == EditMode.ADD && editText.text.isNotEmpty() && net.mikesimone.backchannel.ForwardCaption.target(sending) < 0
    return sending.size + if (separate) 1 else 0
  }

  /**
   * The forward as it will be sent: the edited text in place of the forwarded one, files left out in
   * the bar dropped, and with "Send as one message" the rest joined in sent order.
   */
  private fun itemsToSend(): List<net.mikesimone.backchannel.ForwardEdit.Item> {
    val items: List<net.mikesimone.backchannel.ForwardEdit.Item> = when (editMode) {
      EditMode.SINGLE -> {
        keptArgs(listOf(withEditedText(args.multiShareArgs[0]))).map { net.mikesimone.backchannel.ForwardEdit.Item(it, editable = true, added = editText.added) }
      }

      EditMode.COMBINED -> {
        val (combined, joinedIndex) = net.mikesimone.backchannel.ForwardCombine.combineIndexed(keptArgs(args.multiShareArgs).sortedBy { it.timestamp }, editText)
        // with files left out, only one joinable message may be left: the box's text goes on that one
        val textIndex = if (joinedIndex >= 0) joinedIndex else combined.indexOfFirst { net.mikesimone.backchannel.ForwardCombine.canJoin(it) }
        combined.mapIndexed { i, arg ->
          when {
            i != textIndex -> net.mikesimone.backchannel.ForwardEdit.Item(arg)
            joinedIndex >= 0 -> net.mikesimone.backchannel.ForwardEdit.Item(arg, editable = true, added = editText.added)
            else -> net.mikesimone.backchannel.ForwardEdit.Item(withEditedText(arg), editable = true, added = editText.added)
          }
        }
      }

      EditMode.ADD -> {
        val kept = keptArgs(args.multiShareArgs)
        val sending = if (internalBottomBarState.value.combine) net.mikesimone.backchannel.ForwardCombine.combine(kept.sortedBy { it.timestamp }) else kept
        sending.map { net.mikesimone.backchannel.ForwardEdit.Item(it) }
      }
    }
    return items.filterNot { net.mikesimone.backchannel.ForwardEdit.isEmpty(it.args) && it.args.linkPreview == null }
  }

  /** [arg] with the box's text, mentions and styles as its text. */
  private fun withEditedText(arg: org.thoughtcrime.securesms.sharing.MultiShareArgs): org.thoughtcrime.securesms.sharing.MultiShareArgs {
    return net.mikesimone.backchannel.ForwardEdit.keepPreview(arg.buildUpon(), arg, editText.text)
      .withDraftText(editText.text.ifEmpty { null })
      .withMentions(if (editText.text.isEmpty()) emptyList() else editText.mentions)
      .withBodyRanges(if (editText.text.isEmpty()) null else editText.bodyRanges)
      .build()
  }

  private fun keptArgs(source: List<org.thoughtcrime.securesms.sharing.MultiShareArgs> = args.multiShareArgs): List<org.thoughtcrime.securesms.sharing.MultiShareArgs> {
    if (allForwardMedia.isEmpty()) return source
    val keep = internalBottomBarState.value.forwardMedia.map { it.uri }.toSet()
    return source.mapNotNull { arg ->
      if (arg.media.isEmpty()) {
        arg
      } else {
        val left = arg.media.filter { it.uri in keep }
        when {
          left.size == arg.media.size -> arg
          left.isEmpty() && arg.draftText.isNullOrEmpty() -> null
          else -> arg.buildUpon().withMedia(left).withStickerLocator(if (left.isEmpty()) null else arg.stickerLocator).withDataUri(if (left.isEmpty()) null else arg.dataUri).build()
        }
      }
    }
  }

  fun setMessage(message: String) {
    editText = editText.edited(message)
    publishText(external = false)
  }

  fun insertMention(recipientId: org.signal.core.models.recipients.RecipientId, name: String, start: Int, end: Int) {
    if (start < 0 || end > editText.text.length || start > end) return
    editText = editText.withMention(start, end, recipientId, name)
    publishText(external = false)
  }

  /** [external]: the text changed other than by typing in the box, so the box takes it over. */
  private fun publishText(external: Boolean) {
    internalBottomBarState.update {
      it.copy(
        message = editText.text,
        messageMentions = editText.mentions.map { m -> m.start until m.start + m.length },
        messageVersion = if (external) it.messageVersion + 1 else it.messageVersion
      )
    }
    refreshContent()
  }

  private fun refreshContent() {
    val items = itemsToSend()
    val hasContent = items.isNotEmpty() || (editMode == EditMode.ADD && editText.text.isNotBlank())
    // a file can be left out as long as something else would still be sent
    val keptMedia = internalBottomBarState.value.forwardMedia.size
    val textLeft = when (editMode) {
      EditMode.ADD -> editText.text.isNotBlank() || args.multiShareArgs.any { !it.draftText.isNullOrBlank() || it.media.isEmpty() }
      else -> editText.text.isNotBlank() || args.multiShareArgs.any { it.media.isEmpty() }
    }
    internalBottomBarState.update { it.copy(hasContent = hasContent, canRemoveMedia = keptMedia > 1 || (keptMedia == 1 && textLeft)) }
  }

  private var mentionJob: kotlinx.coroutines.Job? = null

  /** BACKCHANNEL: the chats chosen so far; "@" offers the members of all their groups. */
  fun setMentionDestinations(recipientIds: List<org.signal.core.models.recipients.RecipientId>) {
    mentionJob?.cancel()
    if (recipientIds.isEmpty()) {
      internalBottomBarState.update { it.copy(mentionCandidates = emptyList()) }
      return
    }
    mentionJob = viewModelScope.launch(Dispatchers.IO) {
      val candidates = MultiselectForwardRepository.mentionCandidates(recipientIds)
      ensureActive()
      internalBottomBarState.update { it.copy(mentionCandidates = candidates) }
    }
  }

  /** BACKCHANNEL: when the forward is scheduled, the time it goes out; -1 sends now. */
  var scheduledDate: Long = -1L
    private set

  /** BACKCHANNEL: chats left out of a scheduled forward because they can't take scheduled messages, by name. */
  @Volatile
  var skippedForSchedule: List<String> = emptyList()
    private set

  /** BACKCHANNEL: the schedule menu over a long-pressed Send. */
  fun setScheduleMenuVisible(visible: Boolean) {
    internalBottomBarState.update { it.copy(isScheduleMenuVisible = visible) }
  }

  /** BACKCHANNEL: scheduling needs every message to be one a chat can hold as scheduled (no polls) and no story among the chats. */
  fun canSchedule(selectedContacts: Set<ContactSearchKey>): Boolean {
    val toStory = selectedContacts.any { it is ContactSearchKey.RecipientSearchKey && it.isStory }
    return !toStory && args.multiShareArgs.isNotEmpty() && !args.forceSelectionOnly && args.multiShareArgs.none { it.poll != null }
  }

  fun send(selectedContacts: Set<ContactSearchKey>, scheduledDate: Long) {
    this.scheduledDate = scheduledDate
    send(selectedContacts)
  }

  fun send(selectedContacts: Set<ContactSearchKey>) {
    if (SignalStore.tooltips.showMultiForwardDialog()) {
      SignalStore.tooltips.markMultiForwardDialogSeen()
      store.update { it.copy(stage = MultiselectForwardState.Stage.FirstConfirmation) }
    } else {
      store.update { it.copy(stage = MultiselectForwardState.Stage.LoadingIdentities) }
      UntrustedRecords.checkForBadIdentityRecords(selectedContacts.filterIsInstance(ContactSearchKey.RecipientSearchKey::class.java).toSet(), identityChangesSince) { identityRecords ->
        if (identityRecords.isEmpty()) {
          performSend(selectedContacts)
        } else {
          store.update { state ->
            state.copy(
              stage = MultiselectForwardState.Stage.SafetyConfirmation(
                identityRecords,
                selectedContacts.filterIsInstance<ContactSearchKey.RecipientSearchKey>()
              )
            )
          }
        }
      }
    }
  }

  fun confirmFirstSend(selectedContacts: Set<ContactSearchKey>) {
    send(selectedContacts)
  }

  fun confirmSafetySend(selectedContacts: Set<ContactSearchKey>) {
    send(selectedContacts)
  }

  fun cancelSend() {
    scheduledDate = -1L
    store.update { it.copy(stage = MultiselectForwardState.Stage.Selection) }
  }

  private fun performSend(selectedContacts: Set<ContactSearchKey>) {
    store.update { it.copy(stage = MultiselectForwardState.Stage.SendPending) }
    if (args.multiShareArgs.isEmpty() || args.forceSelectionOnly) {
      store.update { it.copy(stage = MultiselectForwardState.Stage.SelectionConfirmed(selectedContacts)) }
    } else {
      MultiselectForwardRepository.send(
        additionalMessage = if (editMode == EditMode.ADD) editText.text else "",
        additionalMentions = if (editMode == EditMode.ADD) editText.added else emptyList(),
        items = itemsToSend(),
        shareContacts = selectedContacts,
        MultiselectForwardRepository.MultiselectForwardResultHandlers(
          onAllMessageSentSuccessfully = { store.update { it.copy(stage = MultiselectForwardState.Stage.Success) } },
          onAllMessagesFailed = { store.update { it.copy(stage = MultiselectForwardState.Stage.AllFailed) } },
          onSomeMessagesFailed = { store.update { it.copy(stage = MultiselectForwardState.Stage.SomeFailed) } },
          onSkippedForSchedule = { skippedForSchedule = it }
        ),
        scheduledDate = scheduledDate
      )
    }
  }
}
