package net.mikesimone.backchannel

import android.Manifest
import android.app.PendingIntent
import android.content.Context
import android.content.pm.PackageManager
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import org.signal.core.util.PendingIntentFlags
import org.signal.core.util.logging.Log
import org.thoughtcrime.securesms.R
import org.thoughtcrime.securesms.components.settings.app.AppSettingsActivity
import org.thoughtcrime.securesms.keyvalue.SignalStore
import org.thoughtcrime.securesms.notifications.NotificationChannels
import org.thoughtcrime.securesms.util.BackupUtil

/**
 * On-device backups are ONE file that replaces the previous one (Backchannel, Mike 2027-01-01: "Each backup
 * should overwrite, and it should be a single, monolithic file").
 *
 * Signal's newer on-device format is a SignalBackups folder holding one file per attachment, so it grows by
 * dozens of files a day. Backchannel uses the single-file format instead (Environment.Backups turns the
 * folder format off, and Molly's "backups to keep" defaults to 1). Each run writes a temporary file, verifies
 * it, renames it into place and only then deletes the older one, so a failed run never leaves no backup.
 *
 * Installs that already use the folder format keep it running (they're never left without a backup) and get a
 * notification asking them to turn on the single-file backup. After its first verified backup, the folder
 * format is switched off and its SignalBackups folder deleted.
 */
object SingleFileBackups {

  private val TAG = Log.tag(SingleFileBackups::class.java)

  private const val NOTIFICATION_ID = 230

  /** Called after a single-file backup was verified and renamed into place. */
  @JvmStatic
  fun onSingleFileBackupVerified(context: Context) {
    NotificationManagerCompat.from(context).cancel(NOTIFICATION_ID)

    if (!SignalStore.backup.newLocalBackupsEnabled && SignalStore.backup.newLocalBackupsDirectory == null) {
      return
    }

    Log.i(TAG, "Single-file backup verified: turning off the folder-format backups and deleting their SignalBackups folder")
    val path = SignalStore.backup.newLocalBackupsDirectory
    SignalStore.backup.newLocalBackupsEnabled = false
    SignalStore.backup.newLocalBackupsDirectory = null
    try {
      BackupUtil.deleteUnifiedBackups(context, path)
    } catch (e: Exception) {
      Log.w(TAG, "Could not delete the old SignalBackups folder", e)
    }
  }

  /** True while this install still makes folder-format backups and hasn't switched to the single file. */
  @JvmStatic
  fun stillOnFolderFormat(): Boolean =
    SignalStore.account.isPrimaryDevice && SignalStore.backup.newLocalBackupsEnabled && !SignalStore.settings.isBackupEnabled

  /** Asks the user to turn on the single-file backup, which then replaces the folder-format one. */
  @JvmStatic
  fun nudgeIfStillOnFolderFormat(context: Context) {
    if (!stillOnFolderFormat()) return

    if (ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
      Log.w(TAG, "Still on folder-format backups, but notifications aren't allowed")
      return
    }

    val intent = PendingIntent.getActivity(context, NOTIFICATION_ID, AppSettingsActivity.backups(context), PendingIntentFlags.immutable())
    val text = context.getString(R.string.SingleFileBackups__notification_text)
    val notification = NotificationCompat.Builder(context, NotificationChannels.getInstance().BACKUPS)
      .setSmallIcon(org.signal.core.ui.R.drawable.ic_notification_backup)
      .setContentTitle(context.getString(R.string.SingleFileBackups__notification_title))
      .setContentText(text)
      .setStyle(NotificationCompat.BigTextStyle().bigText(text))
      .setContentIntent(intent)
      .setAutoCancel(true)
      .build()

    NotificationManagerCompat.from(context).notify(NOTIFICATION_ID, notification)
  }
}
