package net.mikesimone.backchannel

import android.content.Context
import org.signal.core.models.recipients.RecipientId
import org.thoughtcrime.securesms.keyvalue.SignalStore

/**
 * Reaction notifications per chat (Backchannel, Mike 2026-12-30): turn off notifications for reactions
 * in one chat (no sound, nothing in the notification bar) while its messages still notify as usual.
 * Default follows Signal's own Settings > Notifications > Reactions switch.
 */
object ReactionNotifications {

  enum class ChatSetting { DEFAULT, ON, OFF }

  private const val PREFS = "backchannel_reaction_notifications"

  @JvmStatic
  fun getChatSetting(context: Context, recipientId: RecipientId): ChatSetting =
    prefs(context).getString(recipientId.serialize(), null)?.let { runCatching { ChatSetting.valueOf(it) }.getOrNull() } ?: ChatSetting.DEFAULT

  @JvmStatic
  fun setChatSetting(context: Context, recipientId: RecipientId, setting: ChatSetting) {
    prefs(context).edit().apply {
      if (setting == ChatSetting.DEFAULT) remove(recipientId.serialize()) else putString(recipientId.serialize(), setting.name)
    }.apply()
  }

  /** Whether a reaction in this chat may notify at all. */
  @JvmStatic
  fun enabled(context: Context, recipientId: RecipientId): Boolean = when (getChatSetting(context, recipientId)) {
    ChatSetting.ON -> true
    ChatSetting.OFF -> false
    ChatSetting.DEFAULT -> SignalStore.settings.reactionNotifications
  }

  private fun prefs(context: Context) = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
}
