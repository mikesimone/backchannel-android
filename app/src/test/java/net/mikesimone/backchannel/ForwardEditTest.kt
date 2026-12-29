package net.mikesimone.backchannel

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.signal.core.models.recipients.RecipientId
import org.thoughtcrime.securesms.database.model.Mention
import org.thoughtcrime.securesms.database.model.databaseprotos.BodyRangeList

class ForwardEditTest {

  private val ann = RecipientId.from(1)
  private val bob = RecipientId.from(2)

  @Test
  fun changeBetween() {
    assertNull(ForwardEdit.Change.between("abc", "abc"))
    assertEquals(ForwardEdit.Change(3, 0, 2), ForwardEdit.Change.between("abc", "abcde"))
    assertEquals(ForwardEdit.Change(1, 1, 0), ForwardEdit.Change.between("abc", "ac"))
    assertEquals(ForwardEdit.Change(0, 3, 1), ForwardEdit.Change.between("abc", "x"))
  }

  @Test
  fun editingKeepsUntouchedMentions() {
    // "hi @Ann ok": the mention is at 3..7
    val text = ForwardEdit.Text(text = "hi @Ann ok", original = listOf(Mention(ann, 3, 4)))
    val typedBefore = text.edited("oh hi @Ann ok")
    assertEquals(listOf(Mention(ann, 6, 4)), typedBefore.original)
    val typedAfter = text.edited("hi @Ann ok!")
    assertEquals(listOf(Mention(ann, 3, 4)), typedAfter.original)
    val brokeIt = text.edited("hi @An ok")
    assertTrue(brokeIt.original.isEmpty())
  }

  @Test
  fun stylesFollowEdits() {
    val bold = BodyRangeList.BodyRange(start = 0, length = 5, style = BodyRangeList.BodyRange.Style.BOLD)
    val text = ForwardEdit.Text(text = "hello world", ranges = listOf(bold))
    assertEquals(6, text.edited("hel-lo world").ranges.single().length)
    assertEquals(2, text.edited("> hello world").ranges.single().start)
    assertTrue(text.edited(" world").ranges.isEmpty())
  }

  @Test
  fun pickingInsertsMention() {
    val text = ForwardEdit.Text(text = "hey @an")
    val (newText, cursor) = ForwardEdit.insertMention(text.text, 4, 7, "Ann Lee")
    assertEquals("hey @Ann Lee ", newText)
    assertEquals(newText.length, cursor)
    val picked = text.withMention(4, 7, ann, "Ann Lee")
    assertEquals(newText, picked.text)
    assertEquals(listOf(Mention(ann, 4, 8)), picked.added)
  }

  @Test
  fun queryAtCursor() {
    assertEquals(4 to "an", ForwardEdit.mentionQuery("hey @an", 7))
    assertEquals(0 to "", ForwardEdit.mentionQuery("@", 1))
    assertNull(ForwardEdit.mentionQuery("mail me@an", 10))
    assertNull(ForwardEdit.mentionQuery("hey @ann lee", 12))
    assertTrue(ForwardEdit.nameMatches("Ann Lee", "le"))
    assertTrue(!ForwardEdit.nameMatches("Ann Lee", "nn"))
  }

  @Test
  fun stripLeavesNameOut() {
    val annMention = Mention(ann, 0, 4)
    val bobMention = Mention(bob, 9, 4)
    val (text, kept, _) = ForwardEdit.strip("@Ann and @Bob, look", listOf(bobMention), emptyList(), listOf(annMention))
    assertEquals("and @Bob, look", text)
    assertEquals(listOf(Mention(bob, 4, 4)), kept)

    val (text2, kept2, _) = ForwardEdit.strip("@Ann and @Bob, look", listOf(annMention), emptyList(), listOf(bobMention))
    assertEquals("@Ann and, look", text2)
    assertEquals(listOf(annMention), kept2)

    val (text3, _, _) = ForwardEdit.strip("@Ann", emptyList(), emptyList(), listOf(annMention))
    assertEquals("", text3)
  }
}
