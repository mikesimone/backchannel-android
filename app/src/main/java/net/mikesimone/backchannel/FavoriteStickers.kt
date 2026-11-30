package net.mikesimone.backchannel

import android.content.Context
import androidx.annotation.WorkerThread
import org.signal.core.util.logging.Log
import org.thoughtcrime.securesms.database.SignalDatabase
import org.thoughtcrime.securesms.stickers.preview.StickerFavoriteRepository

/**
 * Favorite stickers (Backchannel, 2026-11-16; parity with Backchannel Web F61).
 *
 * Backchannel added a phone-only Favorites tab before Signal Android had one. Since the
 * Molly 8.34 merge, Signal's own favorites (sticker table FAVORITED_AT, synced through
 * storage service) do this natively, so the Backchannel list is only read once to move
 * the user's existing favorites into Signal's store, then cleared.
 */
object FavoriteStickers {

  private val TAG = Log.tag(FavoriteStickers::class.java)

  private const val PREFS = "backchannel_favorite_stickers"
  private const val KEY = "favorites"
  private const val SEPARATOR = "\n"

  /**
   * Moves legacy Backchannel favorites into Signal's native favorites, oldest first so the
   * newest ends up first, then clears the legacy list. Stickers whose pack is gone are skipped.
   */
  @JvmStatic
  @WorkerThread
  fun migrateToNativeFavorites(context: Context) {
    val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    val stored = prefs.getString(KEY, null)
    if (stored.isNullOrBlank()) {
      return
    }

    val favorites = stored.split(SEPARATOR)
      .filter { it.isNotBlank() }
      .mapNotNull { k ->
        val i = k.lastIndexOf(':')
        val id = k.substring(i + 1).toIntOrNull()
        if (i <= 0 || id == null) null else k.substring(0, i) to id
      }

    // Clear first: setFavorite notifies sticker observers, which reload and call this again.
    prefs.edit().remove(KEY).commit()

    for ((packId, stickerId) in favorites.asReversed()) {
      val record = SignalDatabase.stickers.getSticker(packId, stickerId, false)
      if (record == null) {
        Log.w(TAG, "Legacy favorite no longer installed, skipping.")
        continue
      }
      val result = StickerFavoriteRepository.setFavorite(packId, record.packKey, stickerId, true)
      if (result == StickerFavoriteRepository.SetFavoriteResult.LIMIT_REACHED) {
        break
      }
    }

    Log.i(TAG, "Migrated ${favorites.size} legacy favorite stickers to native favorites.")
  }
}
