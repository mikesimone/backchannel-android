package org.thoughtcrime.securesms.components.settings.app.chats

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.View
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.fragment.app.viewModels
import androidx.lifecycle.Lifecycle
import androidx.navigation.fragment.findNavController
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import org.signal.appsettings.chats.ChatsSettingsEvents
import org.signal.appsettings.chats.ChatsSettingsState
import org.signal.appsettings.routes.AppSettingsNavigationEvent
import org.signal.appsettings.routes.AppSettingsRoute
import org.signal.appsettings.routes.AppSettingsRouter
import org.signal.core.ui.compose.ComposeFragment
import org.signal.core.ui.compose.Dividers
import org.signal.core.ui.compose.Rows
import org.signal.core.ui.compose.Texts
import org.signal.core.util.collectFlowOnViewLifecycle
import org.thoughtcrime.securesms.R
import org.thoughtcrime.securesms.util.navigation.safeNavigate

/**
 * Fragment host for [ChatsSettingsEntry] until app settings moves to Nav3. Only translates routes into the nav graph.
 */
class ChatsSettingsFragment : ComposeFragment() {

  private val appSettingsRouter by viewModels<AppSettingsRouter>()

  override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
    super.onViewCreated(view, savedInstanceState)

    collectFlowOnViewLifecycle(appSettingsRouter.events, Lifecycle.State.RESUMED) { event ->
      when (event) {
        AppSettingsNavigationEvent.NavigateBack -> requireActivity().onBackPressedDispatcher.onBackPressed()
        is AppSettingsNavigationEvent.NavigateToScreen -> navigateToScreen(event.route)
      }
    }
  }

  private fun navigateToScreen(route: AppSettingsRoute) {
    when (route) {
      AppSettingsRoute.ChatFoldersRoute.ChatFolders -> findNavController().safeNavigate(R.id.action_chatsSettingsFragment_to_chatFoldersFragment)
      else -> error("Unexpected route: ${route.javaClass.name}")
    }
  }

  @Composable
  override fun FragmentContent() {
    ChatsSettingsEntry(parentEventEmitter = appSettingsRouter::onEvent)
  }
}

/**
 * BACKCHANNEL: Backchannel's rows on the chats settings screen. [org.signal.appsettings.chats.ChatsSettingsScreen] lives in
 * a feature module that cannot see the app's strings or net.mikesimone.backchannel, so [ChatsSettingsEntry] passes these in.
 * Goes after "Keep muted chats archived" and ends with the "Received media" section.
 */
internal fun LazyListScope.backchannelGeneralItems(
  state: ChatsSettingsState,
  onEvent: (ChatsSettingsEvents) -> Unit
) {
  // BACKCHANNEL: only Signal can verify signal.me / signal.group links for an app, so Android 12+
  // opens them in the browser until the user allows them for Backchannel in system settings.
  if (Build.VERSION.SDK_INT >= 31) {
    item {
      val context = LocalContext.current
      Rows.TextRow(
        text = stringResource(R.string.ChatsSettingsFragment__open_signal_links),
        label = stringResource(R.string.ChatsSettingsFragment__open_signal_links_summary),
        onClick = {
          context.startActivity(Intent(Settings.ACTION_APP_OPEN_BY_DEFAULT_SETTINGS, Uri.parse("package:" + context.packageName)))
        }
      )
    }
  }

  // BACKCHANNEL: contacts hidden from Backchannel's contact lists and pickers
  item {
    val context = LocalContext.current
    var hiddenSummary by remember { mutableStateOf(net.mikesimone.backchannel.HiddenContacts.summary(context)) }
    Rows.TextRow(
      text = stringResource(R.string.HiddenContacts__title),
      label = hiddenSummary,
      onClick = { net.mikesimone.backchannel.HiddenContacts.showManager(context) { hiddenSummary = it } }
    )
  }

  // BACKCHANNEL: away message for 1:1 chats
  item {
    val context = LocalContext.current
    var autoReplySummary by remember { mutableStateOf(net.mikesimone.backchannel.AutoReply.summary(context)) }
    Rows.TextRow(
      text = stringResource(R.string.AutoReply__title),
      label = autoReplySummary,
      onClick = { net.mikesimone.backchannel.AutoReply.edit(context) { autoReplySummary = it } }
    )
  }

  // BACKCHANNEL: formatting bar over the message box (on by default)
  item {
    val context = LocalContext.current
    var showFormatBar by remember { mutableStateOf(net.mikesimone.backchannel.FormatBar.isEnabled(context)) }
    Rows.ToggleRow(
      text = stringResource(R.string.FormatBar__setting),
      label = stringResource(R.string.FormatBar__setting_summary),
      checked = showFormatBar,
      onCheckChanged = {
        net.mikesimone.backchannel.FormatBar.setEnabled(context, it)
        showFormatBar = it
      }
    )
  }

  // BACKCHANNEL: hide group updates caused by regular members. Each group can override this in its chat settings.
  item {
    val context = LocalContext.current
    var hideGroupUpdates by remember { mutableStateOf(net.mikesimone.backchannel.GroupUpdateFilter.isEnabledForAll(context)) }
    Rows.ToggleRow(
      text = stringResource(R.string.GroupUpdateFilter__hide_all),
      label = stringResource(R.string.GroupUpdateFilter__hide_all_summary),
      checked = hideGroupUpdates,
      onCheckChanged = {
        net.mikesimone.backchannel.GroupUpdateFilter.setEnabledForAll(context, it)
        hideGroupUpdates = it
      }
    )
  }

  // BACKCHANNEL: transcribe incoming voice messages on this phone and show the text under them
  item {
    val context = LocalContext.current
    var autoTranscribe by remember { mutableStateOf(net.mikesimone.backchannel.VoiceTranscripts.isAutoEnabled(context)) }
    Rows.ToggleRow(
      text = stringResource(R.string.VoiceTranscripts__auto),
      label = stringResource(R.string.VoiceTranscripts__auto_summary),
      checked = autoTranscribe,
      onCheckChanged = {
        net.mikesimone.backchannel.VoiceTranscripts.setAutoEnabled(context, it)
        autoTranscribe = it
      }
    )
  }

  // BACKCHANNEL: Backchannel's own speech model: its status, and delete it to free the space
  item {
    val context = LocalContext.current
    var modelStatus by remember { mutableStateOf(net.mikesimone.backchannel.SpeechModel.status(context)) }
    DisposableEffect(Unit) {
      val listener = { modelStatus = net.mikesimone.backchannel.SpeechModel.status(context) }
      net.mikesimone.backchannel.SpeechModel.addChangeListener(listener)
      onDispose { net.mikesimone.backchannel.SpeechModel.removeChangeListener(listener) }
    }
    Rows.TextRow(
      text = stringResource(R.string.SpeechModel__settings_title),
      label = modelStatus,
      onClick = { net.mikesimone.backchannel.SpeechModel.manage(context) }
    )
  }

  item {
    Dividers.Default()
  }

  // BACKCHANNEL: received photos and videos. Each chat can override these in its chat settings.
  item {
    Texts.SectionHeader(stringResource(R.string.ChatsSettingsFragment__received_media))
  }

  item {
    Rows.ToggleRow(
      text = stringResource(R.string.MediaBlur__blur_all),
      label = stringResource(R.string.MediaBlur__blur_all_summary),
      checked = state.blurMedia,
      onCheckChanged = { onEvent(ChatsSettingsEvents.BlurMediaChanged(it)) }
    )
  }

  item {
    Rows.ToggleRow(
      text = stringResource(R.string.AutoSaveMedia__save_all),
      label = stringResource(R.string.AutoSaveMedia__save_all_summary),
      checked = state.autoSaveMedia,
      onCheckChanged = { onEvent(ChatsSettingsEvents.AutoSaveMediaChanged(it)) }
    )
  }
}

/**
 * BACKCHANNEL: one skin tone for every emoji. Goes in the keyboard section, between "Use system emoji" and "Send with enter".
 */
internal fun LazyListScope.backchannelKeyboardItems(
  state: ChatsSettingsState,
  onEvent: (ChatsSettingsEvents) -> Unit
) {
  item {
    val context = LocalContext.current
    Rows.TextRow(
      text = stringResource(R.string.ChatsSettingsFragment__default_skin_tone),
      label = skinToneLabels(context)[state.defaultSkinTone],
      enabled = state.isRegisteredAndUpToDate(),
      onClick = {
        MaterialAlertDialogBuilder(context)
          .setTitle(R.string.ChatsSettingsFragment__default_skin_tone)
          .setSingleChoiceItems(skinToneLabels(context), state.defaultSkinTone) { dialog, which ->
            onEvent(ChatsSettingsEvents.DefaultSkinToneChanged(which))
            dialog.dismiss()
          }
          .setNegativeButton(android.R.string.cancel, null)
          .show()
      }
    )
  }
}

/** BACKCHANNEL: labels for the default skin tone, in [org.thoughtcrime.securesms.components.emoji.SkinTone] order. */
private fun skinToneLabels(context: Context): Array<String> {
  return arrayOf(
    "👋 " + context.getString(R.string.ChatsSettingsFragment__skin_tone_default),
    "👋🏻 " + context.getString(R.string.ChatsSettingsFragment__skin_tone_light),
    "👋🏼 " + context.getString(R.string.ChatsSettingsFragment__skin_tone_medium_light),
    "👋🏽 " + context.getString(R.string.ChatsSettingsFragment__skin_tone_medium),
    "👋🏾 " + context.getString(R.string.ChatsSettingsFragment__skin_tone_medium_dark),
    "👋🏿 " + context.getString(R.string.ChatsSettingsFragment__skin_tone_dark)
  )
}
