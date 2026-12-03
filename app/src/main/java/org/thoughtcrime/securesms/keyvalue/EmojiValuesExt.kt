/*
 * Copyright 2026 Signal Messenger, LLC
 * SPDX-License-Identifier: AGPL-3.0-only
 */

package org.thoughtcrime.securesms.keyvalue

import androidx.annotation.WorkerThread
import org.signal.emoji.EmojiUtil
import org.signal.storage.keyvalue.EmojiValues
import org.thoughtcrime.securesms.components.emoji.SkinTone

/**
 * The emoji the user has selected as their default reactions. Any stored reaction that's unreadable is replaced with the default for its slot.
 * For the unfiltered list, see [EmojiValues.rawReactions].
 */
val EmojiValues.reactions: List<String>
  get() {
    val raw = rawReactions
    return EmojiValues.DEFAULT_REACTIONS_LIST.mapIndexed { i, default ->
      if (raw.size > i && EmojiUtil.isEmoji(raw[i])) {
        raw[i]
      } else {
        default
      }
    }
  }

fun EmojiValues.setPreferredVariation(emoji: String) {
  setPreferredVariation(EmojiUtil.getCanonicalRepresentation(emoji), emoji)
}

fun EmojiValues.getPreferredVariation(emoji: String): String {
  return getPreferredVariationOrDefaultTone(EmojiUtil.getCanonicalRepresentation(emoji), emoji)
}

/**
 * BACKCHANNEL: the user's choice for [canonical]; with no choice, [emoji] in the default skin tone from
 * Settings > Chats when [emoji] is the plain (canonical) form.
 */
fun EmojiValues.getPreferredVariationOrDefaultTone(canonical: String, emoji: String): String {
  getStoredVariation(canonical)?.let { return it }
  return if (emoji == canonical) SkinTone.forEmoji(emoji, defaultSkinTone) else emoji
}

/** BACKCHANNEL: sets the default skin tone and drops every per-emoji tone choice. See [SkinTone]. */
@WorkerThread
fun EmojiValues.setDefaultSkinTone(tone: Int) {
  setDefaultSkinTone(tone, SkinTone.tonedEmoji())
}
