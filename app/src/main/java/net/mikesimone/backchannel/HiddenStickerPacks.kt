package net.mikesimone.backchannel

import android.content.Context
import androidx.annotation.WorkerThread
import org.signal.core.util.logging.Log
import org.thoughtcrime.securesms.database.SignalDatabase
import org.thoughtcrime.securesms.database.model.StickerPackId
import org.thoughtcrime.securesms.dependencies.AppDependencies

/**
 * Hide a sticker pack someone sent you from the sticker manager's "Stickers you received" list
 * (parity with Backchannel Web F65 / Signal Desktop's stickerPackHiding).
 *
 * Backchannel kept its own phone-only list before Signal Android could hide packs. Since the
 * Molly 8.34 merge, Signal's native hiding (sticker pack table HIDDEN, synced through storage
 * service, with Undo) does this, so the Backchannel list is only read once to move existing
 * hidden packs into Signal's store, then cleared.
 */
object HiddenStickerPacks {

  private val TAG = Log.tag(HiddenStickerPacks::class.java)

  private const val PREFS = "backchannel_hidden_sticker_packs"
  private const val KEY = "hidden"

  /**
   * Moves legacy hidden packs into Signal's native hidden state. Packs the user has installed
   * since hiding them are left alone (native hiding would uninstall them).
   */
  @JvmStatic
  @WorkerThread
  fun migrateToNativeHiding() {
    val prefs = AppDependencies.application.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    val hidden = prefs.getStringSet(KEY, null)
    if (hidden.isNullOrEmpty()) {
      return
    }

    val stickers = SignalDatabase.stickers
    var migrated = 0
    for (packId in hidden) {
      if (!stickers.isPackInstalled(packId)) {
        stickers.hidePack(StickerPackId(packId))
        migrated++
      }
    }

    prefs.edit().remove(KEY).apply()
    Log.i(TAG, "Migrated $migrated of ${hidden.size} legacy hidden sticker packs to native hiding.")
  }
}
