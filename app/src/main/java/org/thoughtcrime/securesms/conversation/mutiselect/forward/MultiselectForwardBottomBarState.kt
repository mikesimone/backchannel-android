/*
 * Copyright 2026 Signal Messenger, LLC
 * SPDX-License-Identifier: AGPL-3.0-only
 */

package org.thoughtcrime.securesms.conversation.mutiselect.forward

import androidx.compose.runtime.annotation.RememberInComposition
import org.signal.core.models.media.Media
import org.thoughtcrime.securesms.color.ViewColorSet
import org.thoughtcrime.securesms.recipients.Recipient

data class MultiselectForwardBottomBarState @RememberInComposition constructor(
  val selection: List<SelectedContact> = emptyList(),
  val message: String = "",
  val sendButtonColors: ViewColorSet = ViewColorSet.PRIMARY,
  val isSendButtonEnabled: Boolean = true,
  val isSendButtonVisible: Boolean = false,
  val isAddMessageVisible: Boolean = false,
  // BACKCHANNEL: photos, videos and files being forwarded, so some can be left out
  val forwardMedia: List<Media> = emptyList(),
  // BACKCHANNEL: "Send as one message" is offered when two or more forwarded messages can be joined
  val combineAvailable: Boolean = false,
  val combine: Boolean = false,
  // BACKCHANNEL: forwarding works like sharing: the forwarded text is in the box to edit, and "@" offers group members
  val messageVersion: Int = 0,
  val messageMentions: List<IntRange> = emptyList(),
  val mentionCandidates: List<MentionCandidate> = emptyList(),
  val canRemoveMedia: Boolean = false,
  val hasContent: Boolean = true,
  // BACKCHANNEL: the schedule menu over a long-pressed Send button
  val isScheduleMenuVisible: Boolean = false
) {
  // BACKCHANNEL: someone in one of the chosen groups, by the name a mention of them shows
  data class MentionCandidate(val recipient: Recipient, val name: String)

  sealed interface SelectedContact {

    val key: String

    data class KnownRecipient(val recipient: Recipient) : SelectedContact {
      override val key: String = recipient.id.toString()
    }

    data class UnknownRecipient(val e164: String) : SelectedContact {
      override val key: String = e164
    }
  }
}
