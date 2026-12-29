/*
 * Copyright 2026 Signal Messenger, LLC
 * SPDX-License-Identifier: AGPL-3.0-only
 */

package org.thoughtcrime.securesms.conversation

/**
 * What the long press menu can ask for.
 */
enum class ReactionAction {
  REPLY,
  REPLY_PRIVATELY, // BACKCHANNEL
  EDIT,
  FORWARD,
  RESEND,
  DOWNLOAD,
  COPY,
  MULTISELECT,
  VIEW_INFO,
  DELETE,
  END_POLL,
  PIN_MESSAGE,
  UNPIN_MESSAGE,
  STAR_MESSAGE,
  UNSTAR_MESSAGE,
  VIEW_STICKER_PACK,
  REMIND_ME, // BACKCHANNEL
  TRANSCRIBE, // BACKCHANNEL
  TRANSLATE, // BACKCHANNEL
  READ_ALOUD, // BACKCHANNEL
  START_SIDE_CHAT, // BACKCHANNEL
  GO_TO_ORIGINAL // BACKCHANNEL
}
