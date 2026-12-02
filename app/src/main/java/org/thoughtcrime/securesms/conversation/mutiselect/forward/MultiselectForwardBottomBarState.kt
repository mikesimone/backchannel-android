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
  // BACKCHANNEL: photos and videos being forwarded, when there are two or more, so some can be left out
  val forwardMedia: List<Media> = emptyList(),
  // BACKCHANNEL: "Send as one message" is offered when two or more forwarded messages can be joined
  val combineAvailable: Boolean = false,
  val combine: Boolean = false
) {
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
