/*
 * Copyright 2026 Signal Messenger, LLC
 * SPDX-License-Identifier: AGPL-3.0-only
 */

package org.thoughtcrime.securesms.conversation.mutiselect.forward

import org.signal.core.models.media.Media

sealed interface MultiselectForwardBottomBarEvent {
  data class AddMessageUpdate(val message: String) : MultiselectForwardBottomBarEvent
  data object SendClick : MultiselectForwardBottomBarEvent

  // BACKCHANNEL: long-press send to schedule the forward
  data object ScheduleClick : MultiselectForwardBottomBarEvent

  // BACKCHANNEL: leave one photo or video out of the forward
  data class RemoveMedia(val media: Media) : MultiselectForwardBottomBarEvent

  // BACKCHANNEL: "@" in the message box: [start, end) becomes a mention of [recipientId]
  data class InsertMention(val recipientId: org.signal.core.models.recipients.RecipientId, val name: String, val start: Int, val end: Int) : MultiselectForwardBottomBarEvent

  // BACKCHANNEL: send the forwarded messages as one message
  data class SetCombine(val combine: Boolean) : MultiselectForwardBottomBarEvent
}
