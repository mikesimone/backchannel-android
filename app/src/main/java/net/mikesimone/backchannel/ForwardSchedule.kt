package net.mikesimone.backchannel

import androidx.annotation.WorkerThread
import org.thoughtcrime.securesms.conversation.ScheduleMessageContextMenu
import org.thoughtcrime.securesms.recipients.Recipient

/**
 * Scheduled send on forwards (Mike 2026-12-31): long-press Send in the forward sheet for the same
 * times as a chat's Send button, or "Pick Date & Time" for Signal's own picker. Each chosen chat
 * gets the forward as ordinary scheduled messages, so they show in that chat's scheduled list and
 * can be sent now, rescheduled or deleted there. Signal can't schedule stories or polls
 * (MultiselectForwardViewModel.canSchedule), and some chats can't take scheduled messages ([canSchedule]).
 */
object ForwardSchedule {

  /** A time picked from the menu that opens Signal's date and time picker instead. */
  const val PICK_TIME = -1L

  /** The menu's times, soonest first, then [PICK_TIME] last (next to the Send button). */
  @JvmStatic
  fun menuTimes(now: Long = System.currentTimeMillis()): List<Long> {
    return ScheduleMessageContextMenu.getNextScheduleTimes(now).filter { it > 0 }.sorted() + PICK_TIME
  }

  /** Whether [recipient]'s chat takes scheduled messages (Signal's release notes, left groups and SMS chats don't). */
  @JvmStatic
  @WorkerThread
  fun canSchedule(recipient: Recipient): Boolean {
    return !recipient.isReleaseNotes &&
      !recipient.isMmsGroup &&
      !recipient.email.isPresent &&
      !(recipient.isGroup && !recipient.isActiveGroup)
  }
}
