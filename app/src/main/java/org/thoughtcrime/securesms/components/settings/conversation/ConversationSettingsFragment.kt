/*
 * Copyright 2026 Signal Messenger, LLC
 * SPDX-License-Identifier: AGPL-3.0-only
 */

package org.thoughtcrime.securesms.components.settings.conversation

import android.app.ActivityOptions
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.widget.Toast
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.unit.IntRect
import androidx.core.view.doOnPreDraw
import androidx.fragment.app.viewModels
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.Navigation
import androidx.navigation.fragment.navArgs
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.snackbar.Snackbar
import net.mikesimone.backchannel.AutoSaveMedia
import net.mikesimone.backchannel.ChatLock
import net.mikesimone.backchannel.ContactOverrides
import net.mikesimone.backchannel.MediaBlur
import org.signal.core.models.recipients.RecipientId
import org.signal.core.ui.compose.CollectActions
import org.signal.core.ui.compose.ComposeFragment
import org.signal.core.ui.compose.Rows
import org.signal.core.ui.permissions.Permissions
import org.signal.core.util.ThreadUtil
import org.signal.core.util.concurrent.SignalExecutors
import org.signal.core.util.getParcelableArrayListExtraCompat
import org.signal.core.util.logging.Log
import org.signal.core.util.requireParcelableCompat
import org.signal.donations.InAppPaymentType
import org.signal.uicomponents.recentmediarail.RecentMediaRailEvents
import org.thoughtcrime.securesms.AvatarPreviewActivity
import org.thoughtcrime.securesms.BlockUnblockDialog
import org.thoughtcrime.securesms.MainActivity
import org.thoughtcrime.securesms.PushContactSelectionActivity
import org.thoughtcrime.securesms.R
import org.thoughtcrime.securesms.calls.YouAreAlreadyInACallSnackbar
import org.thoughtcrime.securesms.components.settings.app.AppSettingsActivity
import org.thoughtcrime.securesms.components.settings.app.subscription.donate.CheckoutFlowActivity
import org.thoughtcrime.securesms.components.settings.conversation.group.GroupSettingsEvent
import org.thoughtcrime.securesms.components.settings.conversation.group.GroupSettingsScreen
import org.thoughtcrime.securesms.components.settings.conversation.group.GroupSettingsViewModel
import org.thoughtcrime.securesms.components.settings.conversation.individual.IndividualSettingsEvent
import org.thoughtcrime.securesms.components.settings.conversation.individual.IndividualSettingsScreen
import org.thoughtcrime.securesms.components.settings.conversation.individual.IndividualSettingsViewModel
import org.thoughtcrime.securesms.components.settings.conversation.individual.NoteToSelfSettingsScreen
import org.thoughtcrime.securesms.components.settings.conversation.individual.ReleaseNotesSettingsScreen
import org.thoughtcrime.securesms.conversation.ConversationIntents
import org.thoughtcrime.securesms.groups.GroupId
import org.thoughtcrime.securesms.groups.memberlabel.MemberLabelEducationSheet
import org.thoughtcrime.securesms.groups.ui.EndGroupDialog
import org.thoughtcrime.securesms.groups.ui.GroupErrors
import org.thoughtcrime.securesms.groups.ui.GroupLimitDialog
import org.thoughtcrime.securesms.groups.ui.LeaveGroupDialog
import org.thoughtcrime.securesms.groups.ui.MemberSearchFragment
import org.thoughtcrime.securesms.groups.ui.addmembers.AddMembersActivity
import org.thoughtcrime.securesms.groups.ui.addtogroup.AddToGroupsActivity
import org.thoughtcrime.securesms.groups.ui.invitesandrequests.ManagePendingAndRequestingMembersActivity
import org.thoughtcrime.securesms.groups.ui.managegroup.dialogs.GroupDescriptionDialog
import org.thoughtcrime.securesms.groups.ui.managegroup.dialogs.GroupInviteSentDialog
import org.thoughtcrime.securesms.groups.ui.managegroup.dialogs.GroupsLearnMoreBottomSheetDialogFragment
import org.thoughtcrime.securesms.jobs.AttachmentDownloadJob
import org.thoughtcrime.securesms.main.MainNavigationEventSink
import org.thoughtcrime.securesms.main.MainNavigationEvents
import org.thoughtcrime.securesms.mediaoverview.MediaOverviewActivity
import org.thoughtcrime.securesms.mediapreview.MediaIntentFactory
import org.thoughtcrime.securesms.mediapreview.MediaPreviewCache
import org.thoughtcrime.securesms.nicknames.NicknameActivity
import org.thoughtcrime.securesms.profiles.edit.CreateProfileActivity
import org.thoughtcrime.securesms.recipients.Recipient
import org.thoughtcrime.securesms.recipients.RecipientExporter
import org.thoughtcrime.securesms.recipients.ui.about.AboutSheet
import org.thoughtcrime.securesms.recipients.ui.bottomsheet.RecipientBottomSheetDialogFragment
import org.thoughtcrime.securesms.starred.StarredMessagesActivity
import org.thoughtcrime.securesms.stories.StoryViewerArgs
import org.thoughtcrime.securesms.stories.dialogs.StoryDialogs
import org.thoughtcrime.securesms.stories.viewer.AddToGroupStoryDelegate
import org.thoughtcrime.securesms.stories.viewer.StoryViewerActivity
import org.thoughtcrime.securesms.util.CommunicationActions
import org.thoughtcrime.securesms.util.navigation.safeNavigate
import org.thoughtcrime.securesms.verify.VerifyIdentityActivity
import org.thoughtcrime.securesms.wallpaper.ChatWallpaperActivity
import org.signal.core.ui.R as CoreUiR

private val TAG = Log.tag(ConversationSettingsFragment::class)

private const val REQUEST_CODE_VIEW_CONTACT = 1
private const val REQUEST_CODE_ADD_CONTACT = 2
private const val REQUEST_CODE_ADD_MEMBERS_TO_GROUP = 3
private const val REQUEST_CODE_RETURN_FROM_MEDIA = 4

/**
 * Entry point for conversation settings.
 *
 * Hands off to the screen matching the conversation type, and carries out the [ConversationSettingsAction]s that need an
 * Activity, FragmentManager, or the legacy nav graph.
 *
 * Hosts that want shared element enter transitions should implement [TransitionCallback].
 */
class ConversationSettingsFragment : ComposeFragment() {

  private val args: ConversationSettingsFragmentArgs by navArgs()

  private val callMessageIds: LongArray get() = args.callMessageIds ?: longArrayOf()

  private val repository: ConversationSettingsRepository by lazy { ConversationSettingsRepository(requireContext()) }

  // These are lazy, only one gets built
  private val individualViewModel: IndividualSettingsViewModel by viewModels(
    factoryProducer = { IndividualSettingsViewModel.Factory(requireNotNull(args.recipientId), args.kind, callMessageIds, repository) }
  )

  private val groupViewModel: GroupSettingsViewModel by viewModels(
    factoryProducer = { GroupSettingsViewModel.Factory(requireNotNull(args.groupId), callMessageIds, repository) }
  )

  private var transitionCallback: TransitionCallback? = null
  private var mainNavigationEventSink: MainNavigationEventSink? = null

  /** The avatar view owns the shared element transition out of this screen. */
  private var avatarView: View? = null

  private lateinit var addToGroupStoryDelegate: AddToGroupStoryDelegate
  private lateinit var nicknameLauncher: ActivityResultLauncher<NicknameActivity.Args>
  private lateinit var pickContactLauncher: ActivityResultLauncher<Void?> // BACKCHANNEL: link to phone contact
  private lateinit var pickPhotoLauncher: ActivityResultLauncher<PickVisualMediaRequest> // BACKCHANNEL: custom contact photo
  private lateinit var pickBackgroundLauncher: ActivityResultLauncher<PickVisualMediaRequest> // BACKCHANNEL: group background
  private lateinit var pickBackgroundImmichLauncher: ActivityResultLauncher<Unit> // BACKCHANNEL: group background from Immich
  private lateinit var exportZipLauncher: ActivityResultLauncher<String> // BACKCHANNEL: export chat as HTML (zip)
  private lateinit var exportTextLauncher: ActivityResultLauncher<String> // BACKCHANNEL: export chat as plain text
  private var exportRecipientId: RecipientId? = null // BACKCHANNEL: the chat being exported while the save picker is open

  /** BACKCHANNEL: Backchannel's rows read their values from its own stores, so bump this to redraw them after a change. */
  private val backchannelRefresh = mutableIntStateOf(0)

  private val navController get() = Navigation.findNavController(requireView())

  override fun onAttach(context: Context) {
    super.onAttach(context)
    transitionCallback = context as? TransitionCallback
    mainNavigationEventSink = context as? MainNavigationEventSink
  }

  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)

    nicknameLauncher = registerForActivityResult(NicknameActivity.Contract()) {
      // No result to handle -- the nickname is saved to the database, and the recipient observer picks it up
    }
    pickContactLauncher = registerForActivityResult(ActivityResultContracts.PickContact()) { uri -> if (uri != null) onContactPicked(uri) } // BACKCHANNEL
    pickPhotoLauncher = registerForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri -> if (uri != null) onContactPhotoPicked(uri) } // BACKCHANNEL
    pickBackgroundLauncher = registerForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri -> // BACKCHANNEL
      val recipient = backgroundRecipient()
      if (uri != null && recipient != null) net.mikesimone.backchannel.GroupBackground.send(requireContext(), recipient, uri)
    }
    pickBackgroundImmichLauncher = registerForActivityResult(net.mikesimone.backchannel.immich.ImmichPickerActivity.Contract) { uris -> // BACKCHANNEL
      val recipient = backgroundRecipient()
      val uri = uris.firstOrNull()
      if (uri != null && recipient != null) net.mikesimone.backchannel.GroupBackground.send(requireContext(), recipient, uri)
    }
    exportZipLauncher = registerForActivityResult(ActivityResultContracts.CreateDocument(net.mikesimone.backchannel.ChatExport.Format.HTML_ZIP.mimeType)) { uri -> // BACKCHANNEL
      onExportTargetPicked(net.mikesimone.backchannel.ChatExport.Format.HTML_ZIP, uri)
    }
    exportTextLauncher = registerForActivityResult(ActivityResultContracts.CreateDocument(net.mikesimone.backchannel.ChatExport.Format.TEXT.mimeType)) { uri -> // BACKCHANNEL
      onExportTargetPicked(net.mikesimone.backchannel.ChatExport.Format.TEXT, uri)
    }
  }

  override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
    super.onViewCreated(view, savedInstanceState)

    addToGroupStoryDelegate = AddToGroupStoryDelegate(this)

    parentFragmentManager.setFragmentResultListener(MemberLabelEducationSheet.RESULT_EDIT_MEMBER_LABEL, viewLifecycleOwner) { _, bundle ->
      val groupId = bundle.requireParcelableCompat(MemberLabelEducationSheet.KEY_GROUP_ID, GroupId.V2::class.java)
      navController.safeNavigate(ConversationSettingsFragmentDirections.actionConversationSettingsFragmentToMemberLabelFragment(groupId))
    }

    parentFragmentManager.setFragmentResultListener(AboutSheet.RESULT_EDIT_MEMBER_LABEL, viewLifecycleOwner) { _, bundle ->
      val groupId = bundle.requireParcelableCompat(AboutSheet.RESULT_GROUP_ID, GroupId.V2::class.java)
      navController.safeNavigate(ConversationSettingsFragmentDirections.actionConversationSettingsFragmentToMemberLabelFragment(groupId))
    }

    parentFragmentManager.setFragmentResultListener(MemberSearchFragment.RESULT_ADD_MEMBERS, viewLifecycleOwner) { _, _ ->
      groupViewModel.onEvent(GroupSettingsEvent.AddMembersClicked)
    }
  }

  override fun onDestroyView() {
    super.onDestroyView()
    avatarView = null
  }

  /**
   * Runs whichever of these applies to the conversation we're showing. Used to forward the things that happen to the
   * fragment -- activity results, dialog confirmations -- into the live view model's own events.
   */
  private fun dispatch(
    individual: (IndividualSettingsViewModel) -> Unit = {},
    group: (GroupSettingsViewModel) -> Unit = {}
  ) {
    if (args.kind == ConversationSettingsKind.GROUP) {
      group(groupViewModel)
    } else {
      individual(individualViewModel)
    }
  }

  @Composable
  override fun FragmentContent() {
    when (args.kind) {
      ConversationSettingsKind.INDIVIDUAL -> IndividualContent()
      ConversationSettingsKind.NOTE_TO_SELF -> NoteToSelfContent()
      ConversationSettingsKind.RELEASE_NOTES -> ReleaseNotesContent()
      ConversationSettingsKind.GROUP -> GroupContent()
    }
  }

  @Composable
  private fun IndividualContent() {
    val state by individualViewModel.state.collectAsStateWithLifecycle()

    CollectActions(individualViewModel.actions) { action -> handleAction(action) }
    NotifyWhenLoaded(state.isLoaded)

    IndividualSettingsScreen(
      state = state,
      onEvent = individualViewModel::onEvent,
      onNavigationClick = { requireActivity().onBackPressedDispatcher.onBackPressed() },
      onAvatarViewCreated = { avatarView = it },
      backchannelContactItems = { backchannelContactItems(state.recipient) }, // BACKCHANNEL
      backchannelChatItems = { backchannelChatItems(state.recipient) }, // BACKCHANNEL
      backchannelDestructiveItems = { backchannelDestructiveItems(state.recipient) } // BACKCHANNEL
    )
  }

  @Composable
  private fun NoteToSelfContent() {
    val state by individualViewModel.state.collectAsStateWithLifecycle()

    CollectActions(individualViewModel.actions) { action -> handleAction(action) }
    NotifyWhenLoaded(state.isLoaded)

    NoteToSelfSettingsScreen(
      state = state,
      onEvent = individualViewModel::onEvent,
      onNavigationClick = { requireActivity().onBackPressedDispatcher.onBackPressed() },
      onAvatarViewCreated = { avatarView = it }
    )
  }

  @Composable
  private fun ReleaseNotesContent() {
    val state by individualViewModel.state.collectAsStateWithLifecycle()

    CollectActions(individualViewModel.actions) { action -> handleAction(action) }
    NotifyWhenLoaded(state.isLoaded)

    ReleaseNotesSettingsScreen(
      state = state,
      onEvent = individualViewModel::onEvent,
      onNavigationClick = { requireActivity().onBackPressedDispatcher.onBackPressed() },
      onAvatarViewCreated = { avatarView = it }
    )
  }

  @Composable
  private fun GroupContent() {
    val state by groupViewModel.state.collectAsStateWithLifecycle()

    CollectActions(groupViewModel.actions) { action -> handleAction(action) }
    NotifyWhenLoaded(state.isLoaded)

    GroupSettingsScreen(
      state = state,
      onEvent = groupViewModel::onEvent,
      onNavigationClick = { requireActivity().onBackPressedDispatcher.onBackPressed() },
      onAvatarViewCreated = { avatarView = it },
      backchannelChatItems = { backchannelChatItems(state.recipient) } // BACKCHANNEL
    )
  }

  // BACKCHANNEL: hand-linked phone contact and your own photo for this person. Goes after the nickname row.
  private fun LazyListScope.backchannelContactItems(recipient: Recipient) {
    if (recipient == Recipient.UNKNOWN || !recipient.isIndividual || recipient.isSelf) {
      return
    }

    item {
      backchannelRefresh.intValue
      val linked = ContactOverrides.isLinked(recipient.id)
      val linkedName = ContactOverrides.linkedName(recipient.id)
      Rows.TextRow(
        text = stringResource(R.string.ContactOverrides__link_contact),
        label = if (linked) {
          stringResource(R.string.ContactOverrides__linked_to, linkedName ?: stringResource(R.string.ContactOverrides__a_contact))
        } else {
          stringResource(R.string.ContactOverrides__link_contact_summary)
        },
        icon = painterResource(CoreUiR.drawable.symbol_person_circle_24),
        onClick = { onLinkContactClicked(recipient.id) }
      )
    }

    item {
      Rows.TextRow(
        text = stringResource(R.string.ContactOverrides__contact_photo),
        label = stringResource(R.string.ContactOverrides__contact_photo_summary),
        icon = painterResource(CoreUiR.drawable.symbol_camera_24),
        onClick = { onContactPhotoClicked(recipient.id) }
      )
    }
  }

  // BACKCHANNEL: per-chat Backchannel settings. Goes after sounds & notifications.
  private fun LazyListScope.backchannelChatItems(recipient: Recipient) {
    if (recipient == Recipient.UNKNOWN || recipient.isReleaseNotes) {
      return
    }

    // BACKCHANNEL: save this chat as a readable file (HTML with photos, or plain text), on the phone only
    item {
      Rows.TextRow(
        text = stringResource(R.string.ChatExport__title),
        label = stringResource(R.string.ChatExport__summary),
        icon = painterResource(CoreUiR.drawable.symbol_share_android_24),
        onClick = { onExportChatClicked(recipient.id) }
      )
    }

    if (recipient.isSelf) {
      return
    }

    // BACKCHANNEL: lock this chat behind fingerprint or screen lock
    item {
      backchannelRefresh.intValue
      Rows.ToggleRow(
        checked = ChatLock.isLocked(requireContext(), recipient.id),
        text = stringResource(R.string.ChatLock__lock_chat),
        label = stringResource(R.string.ChatLock__lock_chat_summary),
        icon = ImageVector.vectorResource(CoreUiR.drawable.symbol_lock_24),
        onCheckChanged = { lock -> onChatLockToggled(recipient.id, lock) }
      )
    }

    // BACKCHANNEL: hide this person from Backchannel's contact lists and pickers (not a block)
    if (recipient.isIndividual) {
      item {
        backchannelRefresh.intValue
        Rows.ToggleRow(
          checked = net.mikesimone.backchannel.HiddenContacts.isHidden(requireContext(), recipient.id),
          text = stringResource(R.string.HiddenContacts__hide_from_contacts),
          label = stringResource(R.string.HiddenContacts__hide_from_contacts_summary),
          icon = ImageVector.vectorResource(CoreUiR.drawable.symbol_person_24),
          onCheckChanged = { hide ->
            net.mikesimone.backchannel.HiddenContacts.setHidden(requireContext(), recipient.id, hide)
            refreshBackchannelRows()
          }
        )
      }
    }

    // BACKCHANNEL: blur media until tapped, for this chat (overrides Settings > Chats)
    item {
      backchannelRefresh.intValue
      Rows.ToggleRow(
        checked = MediaBlur.isEnabled(requireContext(), recipient.id),
        text = stringResource(R.string.MediaBlur__blur_chat),
        label = stringResource(R.string.MediaBlur__blur_chat_summary),
        icon = ImageVector.vectorResource(CoreUiR.drawable.symbol_blur_24),
        onCheckChanged = { blur ->
          MediaBlur.setEnabled(requireContext(), recipient.id, blur)
          refreshBackchannelRows()
        }
      )
    }

    // BACKCHANNEL: save received photos and videos to the gallery, for this chat
    item {
      backchannelRefresh.intValue
      Rows.TextRow(
        text = stringResource(R.string.AutoSaveMedia__save_chat),
        label = autoSaveLabel(recipient.id),
        icon = painterResource(CoreUiR.drawable.symbol_save_android_24),
        onClick = { onAutoSaveClicked(recipient.id) }
      )
    }

    // BACKCHANNEL: reaction notifications for this chat (messages still notify)
    item {
      backchannelRefresh.intValue
      Rows.TextRow(
        text = stringResource(R.string.ReactionNotifications__title),
        label = reactionNotificationsLabel(recipient.id),
        icon = painterResource(CoreUiR.drawable.symbol_heart_24),
        onClick = { onReactionNotificationsClicked(recipient.id) }
      )
    }

    // BACKCHANNEL: group background, set by an admin for every Backchannel member
    if (recipient.isPushV2Group && net.mikesimone.backchannel.GroupBackground.canSet(recipient)) {
      item {
        backchannelRefresh.intValue
        Rows.TextRow(
          text = stringResource(R.string.GroupBackground__title),
          label = stringResource(R.string.GroupBackground__summary),
          icon = painterResource(CoreUiR.drawable.symbol_photo_24),
          onClick = { onGroupBackgroundClicked(recipient) }
        )
      }
    }

    // BACKCHANNEL: hide group updates caused by regular members, for this group (Default / Hide / Show)
    if (recipient.isPushV2Group) {
      item {
        backchannelRefresh.intValue
        Rows.TextRow(
          text = stringResource(R.string.GroupUpdateFilter__chat_title),
          label = net.mikesimone.backchannel.GroupUpdateFilter.chatSettingLabel(requireContext(), recipient.id),
          icon = painterResource(R.drawable.symbol_group_24),
          onClick = {
            net.mikesimone.backchannel.GroupUpdateFilter.showChatSettingDialog(requireContext(), recipient.id) { refreshBackchannelRows() }
          }
        )
      }
    }
  }

  // BACKCHANNEL: delete the chat and remove them from your contacts (not a block). Goes after the block row.
  private fun LazyListScope.backchannelDestructiveItems(recipient: Recipient) {
    if (recipient == Recipient.UNKNOWN || !recipient.isIndividual || recipient.isSelf || recipient.isReleaseNotes) {
      return
    }

    item {
      Rows.TextRow(
        text = stringResource(R.string.DeleteContact__delete_contact),
        icon = painterResource(CoreUiR.drawable.symbol_trash_24),
        foregroundTint = MaterialTheme.colorScheme.error,
        onClick = {
          net.mikesimone.backchannel.DeleteContact.confirm(requireContext(), recipient) { goToConversationList() }
        }
      )
    }
  }

  private fun refreshBackchannelRows() {
    backchannelRefresh.intValue++
  }

  // BACKCHANNEL: locking needs a phone screen lock; unlocking needs the fingerprint or screen lock.
  private fun onChatLockToggled(recipientId: RecipientId, lock: Boolean) {
    val context = requireContext()
    if (!ChatLock.canAuthenticate(context)) {
      Toast.makeText(context, R.string.ChatLock__needs_screen_lock, Toast.LENGTH_LONG).show()
      return
    }

    if (lock) {
      ChatLock.setLocked(context, recipientId, true)
      refreshBackchannelRows()
      return
    }

    ChatLock.authenticate(
      fragment = this,
      title = getString(R.string.ChatLock__unlock_chat),
      onSuccess = {
        ChatLock.setLocked(context, recipientId, false)
        refreshBackchannelRows()
      },
      onCancel = {}
    )
  }

  // BACKCHANNEL: reaction notifications - Default / On / Off for this chat
  private fun reactionDefaultLabel(): String =
    getString(if (org.thoughtcrime.securesms.keyvalue.SignalStore.settings.reactionNotifications) R.string.ReactionNotifications__default_on else R.string.ReactionNotifications__default_off)

  private fun reactionNotificationsLabel(recipientId: RecipientId): String =
    when (net.mikesimone.backchannel.ReactionNotifications.getChatSetting(requireContext(), recipientId)) {
      net.mikesimone.backchannel.ReactionNotifications.ChatSetting.ON -> getString(R.string.ReactionNotifications__on)
      net.mikesimone.backchannel.ReactionNotifications.ChatSetting.OFF -> getString(R.string.ReactionNotifications__off)
      net.mikesimone.backchannel.ReactionNotifications.ChatSetting.DEFAULT -> reactionDefaultLabel()
    }

  private fun onReactionNotificationsClicked(recipientId: RecipientId) {
    val context = requireContext()
    val settings = net.mikesimone.backchannel.ReactionNotifications.ChatSetting.entries.toTypedArray()
    val options = arrayOf(reactionDefaultLabel(), getString(R.string.ReactionNotifications__on), getString(R.string.ReactionNotifications__off))
    val current = settings.indexOf(net.mikesimone.backchannel.ReactionNotifications.getChatSetting(context, recipientId))
    MaterialAlertDialogBuilder(context)
      .setTitle(R.string.ReactionNotifications__title)
      .setSingleChoiceItems(options, current) { dialog, which ->
        net.mikesimone.backchannel.ReactionNotifications.setChatSetting(context, recipientId, settings[which])
        dialog.dismiss()
        refreshBackchannelRows()
      }
      .setNegativeButton(android.R.string.cancel, null)
      .show()
  }

  // BACKCHANNEL: save received photos and videos to the gallery - Default / Always / Never for this chat
  private fun autoSaveLabel(recipientId: RecipientId): String {
    val context = requireContext()
    return when (AutoSaveMedia.getChatSetting(context, recipientId)) {
      AutoSaveMedia.ChatSetting.ALWAYS -> getString(R.string.AutoSaveMedia__always)
      AutoSaveMedia.ChatSetting.NEVER -> getString(R.string.AutoSaveMedia__never)
      AutoSaveMedia.ChatSetting.DEFAULT -> getString(if (AutoSaveMedia.isEnabledForAll(context)) R.string.AutoSaveMedia__default_on else R.string.AutoSaveMedia__default_off)
    }
  }

  private fun onAutoSaveClicked(recipientId: RecipientId) {
    val context = requireContext()
    val options = arrayOf(
      getString(if (AutoSaveMedia.isEnabledForAll(context)) R.string.AutoSaveMedia__default_on else R.string.AutoSaveMedia__default_off),
      getString(R.string.AutoSaveMedia__always),
      getString(R.string.AutoSaveMedia__never)
    )
    val settings = arrayOf(AutoSaveMedia.ChatSetting.DEFAULT, AutoSaveMedia.ChatSetting.ALWAYS, AutoSaveMedia.ChatSetting.NEVER)
    val current = settings.indexOf(AutoSaveMedia.getChatSetting(context, recipientId))

    MaterialAlertDialogBuilder(context)
      .setTitle(R.string.AutoSaveMedia__save_chat)
      .setSingleChoiceItems(options, current) { dialog, which ->
        AutoSaveMedia.setChatSetting(context, recipientId, settings[which])
        dialog.dismiss()
        refreshBackchannelRows()
      }
      .setNegativeButton(android.R.string.cancel, null)
      .show()
  }

  // BACKCHANNEL: link a person to a phone contact by hand, and set your own photo for them.
  private fun runContactOverride(failMessage: Int, work: (Context) -> Boolean) {
    val context = requireContext().applicationContext
    SignalExecutors.BOUNDED.execute {
      val ok = work(context)
      ThreadUtil.runOnMain {
        if (!ok) Toast.makeText(context, failMessage, Toast.LENGTH_LONG).show()
        if (isAdded) {
          refreshBackchannelRows()
          individualViewModel.onEvent(IndividualSettingsEvent.RecipientRefreshRequested)
        }
      }
    }
  }

  private fun onContactPicked(contactUri: Uri) {
    val id = args.recipientId ?: return
    runContactOverride(R.string.ContactOverrides__couldnt_link) { ContactOverrides.link(it, id, contactUri) }
  }

  // BACKCHANNEL: group settings open with a groupId, not a recipientId (Mike 2026-12-26: the picked
  // background was never sent because this was null for every group).
  private fun backgroundRecipient(): Recipient? =
    args.recipientId?.let { Recipient.resolved(it) } ?: args.groupId?.let { Recipient.externalGroupExact(it) }

  // BACKCHANNEL: export chat - pick HTML or text, then where to save it
  private fun onExportChatClicked(recipientId: RecipientId) {
    net.mikesimone.backchannel.ChatExport.chooseFormat(requireContext()) { format ->
      val context = requireContext().applicationContext
      SignalExecutors.BOUNDED.execute {
        val name = net.mikesimone.backchannel.ChatExport.defaultFileName(context, Recipient.resolved(recipientId), format)
        ThreadUtil.runOnMain {
          if (!isAdded) return@runOnMain
          exportRecipientId = recipientId
          val launcher = if (format == net.mikesimone.backchannel.ChatExport.Format.HTML_ZIP) exportZipLauncher else exportTextLauncher
          try {
            launcher.launch(name)
          } catch (e: android.content.ActivityNotFoundException) {
            Toast.makeText(context, R.string.ChatExport__failed, Toast.LENGTH_LONG).show()
          }
        }
      }
    }
  }

  private fun onExportTargetPicked(format: net.mikesimone.backchannel.ChatExport.Format, uri: Uri?) {
    val recipientId = exportRecipientId ?: args.recipientId ?: return
    exportRecipientId = null
    if (uri != null) net.mikesimone.backchannel.ChatExport.export(requireContext(), recipientId, format, uri)
  }

  // BACKCHANNEL: pick a group background, or remove the one an admin set
  private fun onGroupBackgroundClicked(recipient: Recipient) {
    val pickPhotos = { pickBackgroundLauncher.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }
    val pick = {
      if (net.mikesimone.backchannel.immich.ImmichClient.isConnected(requireContext())) {
        MaterialAlertDialogBuilder(requireContext())
          .setTitle(R.string.GroupBackground__choose_from)
          .setItems(arrayOf(getString(R.string.GroupBackground__source_photos), getString(R.string.GroupBackground__source_immich))) { _, which ->
            if (which == 0) pickPhotos() else pickBackgroundImmichLauncher.launch(Unit)
          }
          .show()
      } else {
        pickPhotos()
      }
    }
    if (!net.mikesimone.backchannel.GroupBackground.isAdminBackground(requireContext(), recipient.id)) {
      pick()
      return
    }
    MaterialAlertDialogBuilder(requireContext())
      .setTitle(R.string.GroupBackground__title)
      .setItems(arrayOf(getString(R.string.GroupBackground__choose), getString(R.string.GroupBackground__remove))) { _, which ->
        if (which == 0) pick() else net.mikesimone.backchannel.GroupBackground.sendRemove(requireContext(), recipient)
      }
      .show()
  }

  private fun onContactPhotoPicked(imageUri: Uri) {
    val id = args.recipientId ?: return
    runContactOverride(R.string.ContactOverrides__couldnt_set_photo) { ContactOverrides.setCustomPhoto(it, id, imageUri) }
  }

  private fun onLinkContactClicked(recipientId: RecipientId) {
    if (!ContactOverrides.isLinked(recipientId)) {
      pickContactLauncher.launch(null)
      return
    }
    MaterialAlertDialogBuilder(requireContext())
      .setTitle(R.string.ContactOverrides__link_contact)
      .setItems(arrayOf(getString(R.string.ContactOverrides__link_different), getString(R.string.ContactOverrides__unlink))) { _, which ->
        if (which == 0) {
          pickContactLauncher.launch(null)
        } else {
          runContactOverride(R.string.ContactOverrides__couldnt_link) { ContactOverrides.unlink(it, recipientId); true }
        }
      }
      .show()
  }

  private fun onContactPhotoClicked(recipientId: RecipientId) {
    val request = PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
    if (!ContactOverrides.hasCustomPhoto(recipientId)) {
      pickPhotoLauncher.launch(request)
      return
    }
    MaterialAlertDialogBuilder(requireContext())
      .setTitle(R.string.ContactOverrides__contact_photo)
      .setItems(arrayOf(getString(R.string.ContactOverrides__change_photo), getString(R.string.ContactOverrides__remove_photo))) { _, which ->
        if (which == 0) {
          pickPhotoLauncher.launch(request)
        } else {
          runContactOverride(R.string.ContactOverrides__couldnt_set_photo) { ContactOverrides.clearCustomPhoto(it, recipientId); true }
        }
      }
      .show()
  }

  /**
   * Animates the media viewer up out of the rail item the user tapped. [bounds] arrive in window coordinates, since the
   * rail is Compose and has no view of its own to hand over, so they have to be moved into our root view's space first.
   */
  private fun scaleUpFromRail(bounds: IntRect): ActivityOptions? {
    if (bounds.isEmpty) {
      return null
    }

    val root = view ?: return null
    val rootLocation = IntArray(2).also { root.getLocationInWindow(it) }

    return ActivityOptions.makeScaleUpAnimation(root, bounds.left - rootLocation[0], bounds.top - rootLocation[1], bounds.width, bounds.height)
  }

  @Composable
  private fun NotifyWhenLoaded(isLoaded: Boolean) {
    LaunchedEffect(isLoaded) {
      if (isLoaded) {
        (view?.parent as? ViewGroup)?.doOnPreDraw {
          transitionCallback?.onReadyForEnterTransition()
        }
      }
    }
  }

  @Suppress("DEPRECATION")
  override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
    when (requestCode) {
      REQUEST_CODE_ADD_MEMBERS_TO_GROUP -> {
        if (data != null) {
          val selected: List<RecipientId> = requireNotNull(data.getParcelableArrayListExtraCompat(PushContactSelectionActivity.KEY_SELECTED_RECIPIENTS, RecipientId::class.java))
          groupViewModel.onEvent(GroupSettingsEvent.AddMembersSelected(selected))
        }
      }
      REQUEST_CODE_RETURN_FROM_MEDIA -> {
        dispatch(
          individual = { it.onEvent(IndividualSettingsEvent.MediaRailEvent(RecentMediaRailEvents.RefreshRequested)) },
          group = { it.onEvent(GroupSettingsEvent.MediaRailEvent(RecentMediaRailEvents.RefreshRequested)) }
        )
      }
      REQUEST_CODE_ADD_CONTACT, REQUEST_CODE_VIEW_CONTACT -> {
        individualViewModel.onEvent(IndividualSettingsEvent.RecipientRefreshRequested)
      }
    }
  }

  override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
    Permissions.onRequestPermissionsResult(this, requestCode, permissions, grantResults)
  }

  @Suppress("DEPRECATION")
  private fun handleAction(action: ConversationSettingsAction) {
    Log.d(TAG, "[Action] $action")

    when (action) {
      is ConversationSettingsAction.ShowAvatarPreview -> {
        val intent = AvatarPreviewActivity.intentFromRecipientId(requireContext(), action.recipientId)
        val transitionBundle = avatarView?.let { AvatarPreviewActivity.createTransitionBundle(requireActivity(), it) }
        startActivity(intent, transitionBundle)
      }
      is ConversationSettingsAction.ShowStoryOrAvatarDialog -> {
        val viewAvatarIntent = AvatarPreviewActivity.intentFromRecipientId(requireContext(), action.recipientId)
        val transitionBundle = avatarView?.let { AvatarPreviewActivity.createTransitionBundle(requireActivity(), it) }
        val viewStoryIntent = StoryViewerActivity.createIntent(
          requireContext(),
          StoryViewerArgs(
            recipientId = action.recipientId,
            isInHiddenStoryMode = action.isInHiddenStoryMode,
            isFromQuote = true
          )
        )

        StoryDialogs.displayStoryOrProfileImage(
          context = requireContext(),
          onViewStory = { startActivity(viewStoryIntent) },
          onViewAvatar = { startActivity(viewAvatarIntent, transitionBundle) }
        )
      }
      is ConversationSettingsAction.ShowBadgeSheet -> Unit
      is ConversationSettingsAction.ShowAboutSheet -> {
        AboutSheet.create(action.recipient).show(parentFragmentManager, null)
      }
      is ConversationSettingsAction.EditGroupProfile -> {
        startActivity(CreateProfileActivity.getIntentForGroupProfile(requireActivity(), action.groupId))
      }
      is ConversationSettingsAction.EditGroupDescription -> {
        startActivity(CreateProfileActivity.getIntentForGroupProfileWithFocusedDescription(requireActivity(), action.groupId))
      }
      is ConversationSettingsAction.ShowGroupDescriptionDialog -> {
        GroupDescriptionDialog.show(childFragmentManager, action.groupId, null, action.shouldLinkify)
      }
      ConversationSettingsAction.ShowGroupsLearnMore -> {
        GroupsLearnMoreBottomSheetDialogFragment.show(parentFragmentManager)
      }
      ConversationSettingsAction.ShowInviteFriends -> {
        startActivity(AppSettingsActivity.invite(requireContext()))
      }
      is ConversationSettingsAction.NavigateToInternalDetails -> {
        navController.safeNavigate(ConversationSettingsFragmentDirections.actionConversationSettingsFragmentToInternalDetailsSettingsFragment(action.recipientId))
      }
      is ConversationSettingsAction.OpenConversation -> {
        val builder = ConversationIntents.createBuilderSync(requireContext(), action.recipientId, action.threadId)
        startActivity(builder.withSearchOpen(action.withSearchOpen).build())

        if (action.withSearchOpen && requireActivity() !is MainNavigationEventSink) {
          requireActivity().finish()
        }
      }
      is ConversationSettingsAction.AddToGroupStory -> {
        addToGroupStoryDelegate.addToStory(action.recipientId)
      }
      is ConversationSettingsAction.StartVideoCall -> {
        CommunicationActions.startVideoCall(requireActivity(), action.recipient) {
          YouAreAlreadyInACallSnackbar.show(requireView())
        }
      }
      is ConversationSettingsAction.StartAudioCall -> {
        CommunicationActions.startVoiceCall(requireActivity(), action.recipient) {
          YouAreAlreadyInACallSnackbar.show(requireView())
        }
      }
      ConversationSettingsAction.ShowMuteUntilTimePicker -> {
        childFragmentManager.setFragmentResultListener(MuteUntilTimePickerBottomSheet.REQUEST_KEY, viewLifecycleOwner) { _, bundle ->
          val muteUntil = bundle.getLong(MuteUntilTimePickerBottomSheet.RESULT_TIMESTAMP)
          dispatch(
            individual = { it.onEvent(IndividualSettingsEvent.MuteDurationSelected(muteUntil)) },
            group = { it.onEvent(GroupSettingsEvent.MuteDurationSelected(muteUntil)) }
          )
        }
        MuteUntilTimePickerBottomSheet.show(childFragmentManager)
      }
      is ConversationSettingsAction.NavigateToDisappearingMessages -> {
        navController.safeNavigate(
          ConversationSettingsFragmentDirections.actionConversationSettingsFragmentToAppSettingsExpireTimer()
            .setInitialValue(action.initialValue)
            .setRecipientId(action.recipientId)
            .setForResultMode(false)
        )
      }
      is ConversationSettingsAction.EditNickname -> {
        nicknameLauncher.launch(NicknameActivity.Args(action.recipientId, false))
      }
      is ConversationSettingsAction.OpenChatWallpaper -> {
        startActivity(ChatWallpaperActivity.createIntent(requireContext(), action.recipientId))
      }
      is ConversationSettingsAction.NavigateToSoundsAndNotifications -> {
        val directions = ConversationSettingsFragmentDirections.actionConversationSettingsFragmentToSoundsAndNotificationsSettingsFragment(action.recipientId)
        navController.safeNavigate(directions)
      }
      is ConversationSettingsAction.OpenStarredMessages -> {
        startActivity(StarredMessagesActivity.createIntent(requireContext(), action.threadId))
      }
      is ConversationSettingsAction.ViewContact -> {
        startActivityForResult(Intent(Intent.ACTION_VIEW, action.contactUri), REQUEST_CODE_VIEW_CONTACT)
      }
      is ConversationSettingsAction.AddContact -> {
        try {
          startActivityForResult(RecipientExporter.export(action.recipient).asAddContactIntent(), REQUEST_CODE_ADD_CONTACT)
        } catch (e: ActivityNotFoundException) {
          Toast.makeText(requireContext(), R.string.ConversationSettingsFragment__contacts_app_not_found, Toast.LENGTH_SHORT).show()
        }
      }
      is ConversationSettingsAction.ShowSafetyNumber -> {
        VerifyIdentityActivity.startOrShowExchangeMessagesDialog(requireActivity(), action.identityRecord)
      }
      is ConversationSettingsAction.ShowMediaPreview -> {
        // The rail is Compose and has no drawable to hand over, so make sure the viewer doesn't try to transition out of
        // whatever some other screen left behind.
        MediaPreviewCache.drawable = null

        startActivityForResult(
          MediaIntentFactory.intentFromMediaRecord(requireContext(), action.mediaRecord, action.isLtr, allMediaInRail = true),
          REQUEST_CODE_RETURN_FROM_MEDIA,
          scaleUpFromRail(action.bounds)?.toBundle()
        )
      }
      is ConversationSettingsAction.DownloadMedia -> {
        action.mediaRecord.attachment?.let { AttachmentDownloadJob.downloadAttachmentIfNeeded(it) }
      }
      ConversationSettingsAction.ShowMediaNotSentYet -> {
        Toast.makeText(requireContext(), R.string.ConversationSettingsFragment__this_media_is_not_sent_yet, Toast.LENGTH_LONG).show()
      }
      is ConversationSettingsAction.ShowMediaOverview -> {
        startActivityForResult(MediaOverviewActivity.forThread(requireContext(), action.threadId), REQUEST_CODE_RETURN_FROM_MEDIA)
      }
      ConversationSettingsAction.OpenSupportCenter -> {
        CommunicationActions.openBrowserLink(requireContext(), getString(R.string.support_center_url))
      }
      ConversationSettingsAction.OpenContactUs -> {
        startActivity(AppSettingsActivity.help(requireContext()))
      }
      ConversationSettingsAction.OpenDonate -> {
        startActivity(CheckoutFlowActivity.createIntent(requireContext(), InAppPaymentType.ONE_TIME_DONATION))
      }
      is ConversationSettingsAction.AddToAGroup -> {
        startActivity(AddToGroupsActivity.createIntent(requireContext(), action.recipientId, action.groupMembership))
      }
      is ConversationSettingsAction.OpenGroupConversation -> {
        CommunicationActions.startConversation(requireActivity(), action.recipient, null)
        if (requireActivity() !is MainNavigationEventSink) {
          requireActivity().finish()
        }
      }
      is ConversationSettingsAction.NavigateToMemberSearch -> {
        navController.safeNavigate(
          ConversationSettingsFragmentDirections.actionConversationSettingsFragmentToMemberSearchFragment(action.groupId, action.canAdd, action.hasGroupLink)
        )
      }
      is ConversationSettingsAction.AddMembersToGroup -> {
        startActivityForResult(AddMembersActivity.createIntent(requireContext(), action), REQUEST_CODE_ADD_MEMBERS_TO_GROUP)
      }
      ConversationSettingsAction.ShowGroupHardLimitDialog -> {
        GroupLimitDialog.showHardLimitMessage(requireContext())
      }
      is ConversationSettingsAction.ShowRecipientBottomSheet -> {
        RecipientBottomSheetDialogFragment.show(parentFragmentManager, action.recipientId, action.groupId)
      }
      is ConversationSettingsAction.NavigateToMemberLabel -> {
        navController.safeNavigate(ConversationSettingsFragmentDirections.actionConversationSettingsFragmentToMemberLabelFragment(action.groupId))
      }
      ConversationSettingsAction.ShowMemberLabelPermissionError -> {
        Snackbar.make(requireView(), R.string.GroupMemberLabel__error_no_edit_permission, Snackbar.LENGTH_SHORT).show()
      }
      is ConversationSettingsAction.NavigateToShareableGroupLink -> {
        navController.safeNavigate(ConversationSettingsFragmentDirections.actionConversationSettingsFragmentToShareableGroupLinkFragment(action.groupId))
      }
      is ConversationSettingsAction.OpenRequestsAndInvites -> {
        startActivity(ManagePendingAndRequestingMembersActivity.newIntent(requireContext(), action.groupId))
      }
      is ConversationSettingsAction.NavigateToPermissions -> {
        navController.safeNavigate(ConversationSettingsFragmentDirections.actionConversationSettingsFragmentToGroupPermissionsFragment(action.groupId))
      }
      is ConversationSettingsAction.ShowLeaveGroupDialog -> {
        LeaveGroupDialog.handleLeavePushGroup(requireActivity(), action.groupId.requirePush(), null)
      }
      is ConversationSettingsAction.ShowEndGroupDialog -> {
        EndGroupDialog.show(requireActivity(), action.groupId, action.groupTitle)
      }
      is ConversationSettingsAction.ShowBlockDialog -> {
        BlockUnblockDialog.showBlockFor(requireContext(), action.recipient) {
          dispatch(
            individual = { it.onEvent(IndividualSettingsEvent.BlockConfirmed) },
            group = { it.onEvent(GroupSettingsEvent.BlockConfirmed) }
          )
        }
      }
      is ConversationSettingsAction.ShowUnblockDialog -> {
        BlockUnblockDialog.showUnblockFor(requireContext(), action.recipient) {
          dispatch(
            individual = { it.onEvent(IndividualSettingsEvent.UnblockConfirmed) },
            group = { it.onEvent(GroupSettingsEvent.UnblockConfirmed) }
          )
        }
      }
      is ConversationSettingsAction.ShowReportSpamDialog -> {
        BlockUnblockDialog.showReportSpamFor(
          requireContext(),
          action.recipient,
          {
            dispatch(
              individual = { it.onEvent(IndividualSettingsEvent.ReportSpamConfirmed) },
              group = { it.onEvent(GroupSettingsEvent.ReportSpamConfirmed) }
            )
          },
          if (action.canBlock) {
            Runnable {
              dispatch(
                individual = { it.onEvent(IndividualSettingsEvent.BlockAndReportSpamConfirmed) },
                group = { it.onEvent(GroupSettingsEvent.BlockAndReportSpamConfirmed) }
              )
            }
          } else {
            null
          }
        )
      }
      is ConversationSettingsAction.ShowBlockError -> {
        Toast.makeText(requireContext(), GroupErrors.getUserDisplayMessage(action.failureReason), Toast.LENGTH_LONG).show()
      }
      ConversationSettingsAction.ShowSpamReported -> {
        Toast.makeText(requireContext(), R.string.ConversationFragment_reported_as_spam, Toast.LENGTH_SHORT).show()
      }
      ConversationSettingsAction.ShowSpamReportedAndBlocked -> {
        Toast.makeText(requireContext(), R.string.ConversationFragment_reported_as_spam_and_blocked, Toast.LENGTH_SHORT).show()
      }
      is ConversationSettingsAction.ShowAddMembersError -> {
        Toast.makeText(requireContext(), GroupErrors.getUserDisplayMessage(action.failureReason), Toast.LENGTH_LONG).show()
      }
      is ConversationSettingsAction.ShowGroupInvitesSentDialog -> {
        if (action.invitesSentTo.isNotEmpty()) {
          GroupInviteSentDialog.show(childFragmentManager, action.invitesSentTo)
        }
      }
      is ConversationSettingsAction.ShowMembersAdded -> {
        val message = resources.getQuantityString(R.plurals.ManageGroupActivity_added, action.membersAddedCount, action.membersAddedCount)
        Snackbar.make(requireView(), message, Snackbar.LENGTH_SHORT).show()
      }
      ConversationSettingsAction.GoToConversationList -> {
        goToConversationList()
      }
    }
  }

  private fun goToConversationList() {
    val eventSink = mainNavigationEventSink
    if (eventSink != null) {
      eventSink.onEvent(MainNavigationEvents.ExitDetail)
    } else {
      startActivity(MainActivity.clearTopAndExitDetail(requireContext()))
    }
  }

  /**
   * Implemented by hosts that postpone enter transitions (for example, shared element flows).
   *
   * Called when this fragment has loaded enough UI state to safely run the postponed enter
   * transition.
   */
  interface TransitionCallback {
    fun onReadyForEnterTransition()
  }
}
