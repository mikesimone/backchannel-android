package net.mikesimone.backchannel

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BackupFolderGuardTest {
  private val ext = "com.android.externalstorage.documents"
  private val dl = "com.android.providers.downloads.documents"

  @Test
  fun `roots and shared folders are too broad`() {
    assertTrue(BackupFolderGuard.isTooBroadPath(ext, "primary:"))
    assertTrue(BackupFolderGuard.isTooBroadPath(ext, "primary:Download"))
    assertTrue(BackupFolderGuard.isTooBroadPath(ext, "primary:Documents/"))
    assertTrue(BackupFolderGuard.isTooBroadPath(ext, "1234-ABCD:"))
    assertTrue(BackupFolderGuard.isTooBroadPath(dl, "downloads"))
    assertTrue(BackupFolderGuard.isTooBroadPath(dl, "raw:/storage/emulated/0/Download"))
  }

  @Test
  fun `folders of their own are fine`() {
    assertFalse(BackupFolderGuard.isTooBroadPath(ext, "primary:Download/Backchannel"))
    assertFalse(BackupFolderGuard.isTooBroadPath(ext, "primary:Backchannel"))
    assertFalse(BackupFolderGuard.isTooBroadPath(ext, "1234-ABCD:Backups"))
    assertFalse(BackupFolderGuard.isTooBroadPath(dl, "raw:/storage/emulated/0/Download/Backchannel"))
    assertFalse(BackupFolderGuard.isTooBroadPath(dl, "msf:1234"))
  }
}
