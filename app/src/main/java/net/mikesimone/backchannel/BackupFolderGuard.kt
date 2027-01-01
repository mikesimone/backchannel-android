package net.mikesimone.backchannel

import android.net.Uri
import android.provider.DocumentsContract

/**
 * Backups must go in a folder of their own: never the top of a storage volume, of Downloads, or of
 * another standard shared folder (Mike, 2027-01-01, after a backup in the top of Downloads caused
 * trouble). A folder inside one of those, like Download/Backchannel, is fine.
 */
object BackupFolderGuard {

  private val SHARED_FOLDERS = setOf(
    "download", "downloads", "documents", "dcim", "pictures", "movies", "music", "podcasts",
    "ringtones", "alarms", "notifications", "audiobooks", "recordings", "android"
  )

  /** True when [uri] (a folder picked with the system folder picker) is too broad to hold backups. */
  @JvmStatic
  fun isTooBroad(uri: Uri?): Boolean {
    if (uri == null) return false
    val docId = try {
      if (DocumentsContract.isTreeUri(uri)) DocumentsContract.getTreeDocumentId(uri) else uri.path ?: return false
    } catch (e: IllegalArgumentException) {
      return false
    }
    return isTooBroadPath(uri.authority, docId)
  }

  /** [authority] and tree document id of a picked folder; split out for tests. */
  @JvmStatic
  fun isTooBroadPath(authority: String?, docId: String): Boolean {
    // the Downloads app's own root, and "raw:/storage/emulated/0/Download" style ids
    if (authority == "com.android.providers.downloads.documents") {
      if (docId == "downloads") return true
      if (docId.startsWith("raw:")) return isTooBroadRelative(rawRelative(docId.removePrefix("raw:")))
      return false
    }
    // "primary:Download", "primary:", "1234-ABCD:" (SD card)
    val colon = docId.indexOf(':')
    val relative = if (colon >= 0) docId.substring(colon + 1) else docId
    return isTooBroadRelative(relative)
  }

  private fun rawRelative(path: String): String {
    val m = Regex("^/storage/(emulated/\\d+|[^/]+)/?(.*)$").find(path) ?: return path.trim('/')
    return m.groupValues[2]
  }

  private fun isTooBroadRelative(relative: String): Boolean {
    val parts = relative.trim('/').split('/').filter { it.isNotEmpty() }
    return parts.isEmpty() || (parts.size == 1 && parts[0].lowercase() in SHARED_FOLDERS)
  }
}
