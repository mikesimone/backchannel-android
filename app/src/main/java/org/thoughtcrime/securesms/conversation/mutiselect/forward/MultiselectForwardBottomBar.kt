/*
 * Copyright 2026 Signal Messenger, LLC
 * SPDX-License-Identifier: AGPL-3.0-only
 */

package org.thoughtcrime.securesms.conversation.mutiselect.forward

import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import org.thoughtcrime.securesms.avatar.AvatarImage
import org.thoughtcrime.securesms.util.MediaUtil
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement.spacedBy
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.draw.clip
import org.signal.core.models.media.Media
import org.signal.glide.compose.GlideImage
import org.signal.glide.compose.GlideImageScaleType
import org.signal.glide.decryptableuri.DecryptableUri
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.dimensionResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.unit.dp
import org.signal.core.models.recipients.RecipientId
import org.signal.core.ui.compose.DayNightPreviews
import org.signal.core.ui.compose.IconButtons
import org.signal.core.ui.compose.Previews
import org.signal.core.ui.compose.horizontalGutters
import org.signal.core.ui.isSplitPane
import org.thoughtcrime.securesms.R
import org.thoughtcrime.securesms.recipients.Recipient
import org.thoughtcrime.securesms.recipients.rememberRecipientField

/**
 * [MultiselectForwardBottomBar] on the host's dialog background, carrying the window insets it has to clear.
 *
 * [MultiselectForwardScreen] renders this as the screen's bottom bar. A bottom sheet cannot do the same -- its content
 * is peeked and scrollable, so the bar would scroll away with it -- and hosts this in the dialog's own container
 * instead, reporting the bar's height back through [onContentHeightChanged] so the list can pad itself out from under
 * it. The height excludes the inset padding, which the sheet accounts for on its own.
 */
@Composable
fun MultiselectForwardBottomBarSurface(
  isSplitPane: Boolean,
  state: MultiselectForwardBottomBarState,
  backgroundColor: Color,
  events: (MultiselectForwardBottomBarEvent) -> Unit,
  modifier: Modifier = Modifier,
  onContentHeightChanged: (Int) -> Unit = {}
) {
  Surface(
    color = backgroundColor,
    modifier = modifier
  ) {
    MultiselectForwardBottomBar(
      isSplitPane = isSplitPane,
      state = state,
      events = events,
      modifier = Modifier
        .fillMaxWidth()
        .imePadding()
        .navigationBarsPadding()
        .onSizeChanged { onContentHeightChanged(it.height) }
    )
  }
}

@Composable
fun MultiselectForwardBottomBar(
  isSplitPane: Boolean,
  state: MultiselectForwardBottomBarState,
  events: (MultiselectForwardBottomBarEvent) -> Unit,
  modifier: Modifier = Modifier
) {
  val gutter = dimensionResource(org.signal.core.ui.R.dimen.gutter)

  Column(
    modifier = modifier.padding(bottom = 12.dp)
  ) {
    HorizontalDivider(
      modifier = Modifier.padding(bottom = 12.dp)
    )

    Row {
      if (isSplitPane) {
        Spacer(modifier = Modifier.weight(1f))
      }

      Column(
        modifier = Modifier.weight(1f)
      ) {
        if (state.forwardMedia.size >= 2 || (state.forwardMedia.isNotEmpty() && state.canRemoveMedia)) {
          ForwardMediaStrip(state = state, events = events)
        }

        if (state.combineAvailable) {
          ForwardCombineRow(state = state, events = events)
        }

        Row(
          verticalAlignment = Alignment.CenterVertically
        ) {
          val shouldDisplayAddMessageInThisRow = state.isSendButtonVisible && !state.isAddMessageVisible
          Selection(
            state,
            modifier = Modifier
              .weight(1f)
              .heightIn(min = 44.dp)
              .padding(end = if (shouldDisplayAddMessageInThisRow) 8.dp else gutter)
          )

          if (shouldDisplayAddMessageInThisRow) {
            Send(
              state = state,
              events = events,
              modifier = Modifier.padding(end = gutter)
            )
          }
        }

        if (state.isAddMessageVisible) {
          Row(
            verticalAlignment = Alignment.Bottom, // BACKCHANNEL: the "@" list and longer text grow upward, Send stays by the box
            horizontalArrangement = spacedBy(8.dp),
            modifier = Modifier
              .heightIn(min = 44.dp)
              .horizontalGutters()
          ) {
            AddMessage(
              state = state,
              events = events,
              modifier = Modifier
                .weight(1f)
                .heightIn(min = 44.dp)
            )

            if (state.isSendButtonVisible) {
              Send(
                state = state,
                events = events
              )
            }
          }
        }
      }
    }
  }
}

// BACKCHANNEL: "Send as one message" joins the forwarded messages into one, in the order they were sent
@Composable
private fun ForwardCombineRow(
  state: MultiselectForwardBottomBarState,
  events: (MultiselectForwardBottomBarEvent) -> Unit
) {
  Row(
    verticalAlignment = Alignment.CenterVertically,
    modifier = Modifier
      .fillMaxWidth()
      .clickable { events(MultiselectForwardBottomBarEvent.SetCombine(!state.combine)) }
      .padding(horizontal = dimensionResource(org.signal.core.ui.R.dimen.gutter))
      .padding(bottom = 8.dp)
  ) {
    Text(
      text = stringResource(R.string.ForwardCombine__label),
      style = MaterialTheme.typography.bodyLarge,
      modifier = Modifier.weight(1f)
    )
    androidx.compose.material3.Switch(
      checked = state.combine,
      onCheckedChange = { events(MultiselectForwardBottomBarEvent.SetCombine(it)) }
    )
  }
}

// BACKCHANNEL: the photos, videos and files being forwarded, each with an X to leave it out (while something is left to send)
@Composable
private fun ForwardMediaStrip(
  state: MultiselectForwardBottomBarState,
  events: (MultiselectForwardBottomBarEvent) -> Unit
) {
  LazyRow(
    horizontalArrangement = spacedBy(8.dp),
    contentPadding = PaddingValues(horizontal = dimensionResource(org.signal.core.ui.R.dimen.gutter)),
    modifier = Modifier.padding(bottom = 8.dp)
  ) {
    items(items = state.forwardMedia, key = { it.uri.toString() }) { media: Media ->
      Box(modifier = Modifier.size(60.dp)) {
        if (MediaUtil.isImageOrVideoType(media.contentType)) {
          GlideImage(
            model = DecryptableUri(media.uri),
            scaleType = GlideImageScaleType.CENTER_CROP,
            modifier = Modifier
              .size(60.dp)
              .clip(RoundedCornerShape(8.dp))
          )
        } else {
          Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
            modifier = Modifier
              .size(60.dp)
              .clip(RoundedCornerShape(8.dp))
              .background(MaterialTheme.colorScheme.surfaceVariant)
              .padding(4.dp)
          ) {
            Icon(
              imageVector = ImageVector.vectorResource(if (MediaUtil.isAudioType(media.contentType)) R.drawable.symbol_headphones_outline_24 else R.drawable.symbol_file_24),
              contentDescription = null,
              tint = MaterialTheme.colorScheme.onSurfaceVariant,
              modifier = Modifier.size(20.dp)
            )
            media.fileName?.takeIf { it.isNotBlank() }?.let { fileName ->
              Text(
                text = fileName,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center
              )
            }
          }
        }
        if (state.canRemoveMedia) {
          Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
              .align(Alignment.TopEnd)
              .padding(3.dp)
              .size(22.dp)
              .clip(CircleShape)
              .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.85f))
              .clickable { events(MultiselectForwardBottomBarEvent.RemoveMedia(media)) }
          ) {
            Icon(
              imageVector = ImageVector.vectorResource(R.drawable.symbol_x_compact_bold_16),
              contentDescription = stringResource(R.string.ForwardMedia__remove),
              modifier = Modifier.size(14.dp)
            )
          }
        }
      }
    }
  }
}

@Composable
private fun Selection(
  state: MultiselectForwardBottomBarState,
  modifier: Modifier = Modifier
) {
  LazyRow(
    modifier = modifier,
    verticalAlignment = Alignment.CenterVertically
  ) {
    itemsIndexed(items = state.selection, key = { _, contact -> contact.key }) { index, contact ->
      val name by rememberDisplayName(contact)

      Text(
        text = "$name${if (index != state.selection.lastIndex) ", " else " "}",
        modifier = Modifier.padding(start = if (index == 0) dimensionResource(org.signal.core.ui.R.dimen.gutter) else 0.dp)
      )
    }
  }
}

// BACKCHANNEL: the message box keeps its own cursor so "@" can offer the members of the chosen groups, like Share
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AddMessage(
  state: MultiselectForwardBottomBarState,
  events: (MultiselectForwardBottomBarEvent) -> Unit,
  modifier: Modifier = Modifier
) {
  var value by remember { mutableStateOf(TextFieldValue(state.message, TextRange(state.message.length))) }

  // the text changed other than by typing here (the forwarded text, "Send as one message"): take it over
  LaunchedEffect(state.messageVersion) {
    if (value.text != state.message) {
      value = TextFieldValue(state.message, TextRange(state.message.length))
    }
  }

  val query: Pair<Int, String>? = if (value.selection.collapsed && state.mentionCandidates.isNotEmpty()) {
    net.mikesimone.backchannel.ForwardEdit.mentionQuery(value.text, value.selection.start)
  } else {
    null
  }
  val suggestions = remember(query, state.mentionCandidates) {
    if (query == null) emptyList() else state.mentionCandidates.filter { net.mikesimone.backchannel.ForwardEdit.nameMatches(it.name, query.second) }
  }

  val textColor = MaterialTheme.colorScheme.onSurface
  val mentionColor = MaterialTheme.colorScheme.primary
  val mentionRanges = state.messageMentions
  val highlight = remember(mentionRanges, mentionColor) {
    object : VisualTransformation {
      override fun filter(text: AnnotatedString): TransformedText {
        val styled = AnnotatedString.Builder(text)
        for (range in mentionRanges) {
          val start = range.first.coerceIn(0, text.length)
          val end = (range.last + 1).coerceIn(0, text.length)
          if (end > start) styled.addStyle(SpanStyle(color = mentionColor, fontWeight = FontWeight.Medium), start, end)
        }
        return TransformedText(styled.toAnnotatedString(), OffsetMapping.Identity)
      }
    }
  }
  val interactionSource = remember { MutableInteractionSource() }

  Column(modifier = modifier) {
    if (suggestions.isNotEmpty()) {
      Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceVariant,
        modifier = Modifier
          .fillMaxWidth()
          .padding(bottom = 8.dp)
      ) {
        LazyColumn(modifier = Modifier.heightIn(max = 220.dp)) {
          items(items = suggestions, key = { it.recipient.id.toLong() }) { candidate ->
            Row(
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = spacedBy(12.dp),
              modifier = Modifier
                .fillMaxWidth()
                .clickable {
                  val at = query!!.first
                  val end = net.mikesimone.backchannel.ForwardEdit.tokenEnd(value.text, value.selection.start)
                  val (newText, cursor) = net.mikesimone.backchannel.ForwardEdit.insertMention(value.text, at, end, candidate.name)
                  value = TextFieldValue(newText, TextRange(cursor))
                  events(MultiselectForwardBottomBarEvent.InsertMention(candidate.recipient.id, candidate.name, at, end))
                }
                .padding(horizontal = 12.dp, vertical = 8.dp)
            ) {
              AvatarImage(recipient = candidate.recipient, modifier = Modifier.size(28.dp))
              Text(
                text = candidate.name,
                style = MaterialTheme.typography.bodyLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
              )
            }
          }
        }
      }
    }

    BasicTextField(
      value = value,
      onValueChange = { newValue ->
        val changed = newValue.text != value.text
        value = newValue
        if (changed) {
          events(MultiselectForwardBottomBarEvent.AddMessageUpdate(newValue.text))
        }
      },
      textStyle = MaterialTheme.typography.bodyLarge.copy(color = textColor),
      cursorBrush = SolidColor(textColor),
      visualTransformation = highlight,
      interactionSource = interactionSource,
      maxLines = 6,
      modifier = Modifier
        .fillMaxWidth()
        .heightIn(min = 44.dp),
      decorationBox = { innerTextField ->
        TextFieldDefaults.DecorationBox(
          value = value.text,
          innerTextField = innerTextField,
          enabled = true,
          singleLine = false,
          visualTransformation = VisualTransformation.None,
          interactionSource = interactionSource,
          placeholder = {
            Text(text = stringResource(R.string.MultiselectForwardFragment__add_a_message))
          },
          shape = RoundedCornerShape(30.dp),
          colors = TextFieldDefaults.colors(
            focusedIndicatorColor = Color.Transparent,
            unfocusedIndicatorColor = Color.Transparent,
            disabledIndicatorColor = Color.Transparent,
            errorIndicatorColor = Color.Transparent
          ),
          contentPadding = PaddingValues(
            start = 16.dp,
            end = 16.dp,
            top = 10.dp,
            bottom = 10.dp
          )
        )
      }
    )
  }
}

@Composable
private fun Send(
  state: MultiselectForwardBottomBarState,
  events: (MultiselectForwardBottomBarEvent) -> Unit,
  modifier: Modifier = Modifier
) {
  val context = LocalContext.current
  val background = remember(context) { state.sendButtonColors.background.resolve(context) }
  val foreground = remember(context) { state.sendButtonColors.foreground.resolve(context) }

  // BACKCHANNEL: the schedule menu opens over a long-pressed Send, like Send in a chat
  Box(modifier = modifier) {
    IconButtons.IconButton(
      enabled = state.isSendButtonEnabled && state.hasContent, // BACKCHANNEL: nothing left to send
      onClick = { events(MultiselectForwardBottomBarEvent.SendClick) },
      onLongClick = { events(MultiselectForwardBottomBarEvent.ScheduleClick) }, // BACKCHANNEL: schedule the forward
      onLongClickLabel = stringResource(R.string.BackchannelForward__schedule),
      colors = IconButtons.iconButtonColors(
        contentColor = Color(foreground),
        containerColor = Color(background)
      )
    ) {
      Icon(
        imageVector = ImageVector.vectorResource(R.drawable.symbol_send_fill_24),
        contentDescription = stringResource(R.string.ShareActivity__send)
      )
    }

    ScheduleMenu(state = state, events = events)
  }
}

// BACKCHANNEL: the same times a chat's Send button offers, soonest first, then "Pick Date & Time"
@Composable
private fun ScheduleMenu(
  state: MultiselectForwardBottomBarState,
  events: (MultiselectForwardBottomBarEvent) -> Unit
) {
  val context = LocalContext.current
  val times = remember(state.isScheduleMenuVisible) { net.mikesimone.backchannel.ForwardSchedule.menuTimes() }

  org.signal.core.ui.compose.DropdownMenus.Menu(
    expanded = state.isScheduleMenuVisible,
    onDismissRequest = { events(MultiselectForwardBottomBarEvent.DismissScheduleMenu) },
    offsetX = 0.dp
  ) {
    times.forEach { time ->
      val isPick = time == net.mikesimone.backchannel.ForwardSchedule.PICK_TIME
      org.signal.core.ui.compose.DropdownMenus.Item(
        leadingIconResId = if (isPick) R.drawable.symbol_calendar_24 else org.thoughtcrime.securesms.conversation.ScheduleMessageContextMenu.getIconForTime(time),
        leadingIconSpacing = 4.dp,
        text = {
          Text(text = if (isPick) stringResource(R.string.ScheduledMessages_pick_time) else org.thoughtcrime.securesms.util.DateUtils.getScheduledMessageDateString(context, time))
        },
        onClick = { events(MultiselectForwardBottomBarEvent.ScheduleAt(time)) }
      )
    }
  }
}

@Composable
private fun rememberDisplayName(contact: MultiselectForwardBottomBarState.SelectedContact): State<String> = when (contact) {
  is MultiselectForwardBottomBarState.SelectedContact.KnownRecipient -> {
    val context = LocalContext.current
    if (contact.recipient.isSelf) {
      val noteToSelf = stringResource(R.string.note_to_self)
      rememberUpdatedState(noteToSelf)
    } else {
      rememberRecipientField(contact.recipient) { getShortDisplayName(context) }
    }
  }

  is MultiselectForwardBottomBarState.SelectedContact.UnknownRecipient -> rememberUpdatedState(contact.e164)
}

@DayNightPreviews
@Composable
private fun MultiselectForwardBottomBarPreview() {
  Previews.Preview {
    MultiselectForwardBottomBar(
      isSplitPane = false,
      state = rememberPreviewState(),
      events = {},
      modifier = Modifier.fillMaxWidth()
    )
  }
}

@DayNightPreviews
@Composable
private fun MultiselectForwardBottomBarPreviewWithSend() {
  Previews.Preview {
    MultiselectForwardBottomBar(
      isSplitPane = false,
      state = rememberPreviewState(
        isSendButtonVisible = true
      ),
      events = {},
      modifier = Modifier.fillMaxWidth()
    )
  }
}

@DayNightPreviews
@Composable
private fun MultiselectForwardBottomBarPreviewWithAddMessage() {
  Previews.Preview {
    MultiselectForwardBottomBar(
      isSplitPane = false,
      state = rememberPreviewState(
        isAddMessageVisible = true
      ),
      events = {},
      modifier = Modifier.fillMaxWidth()
    )
  }
}

@DayNightPreviews
@Composable
private fun MultiselectForwardBottomBarPreviewWithBoth() {
  Previews.Preview {
    MultiselectForwardBottomBar(
      isSplitPane = false,
      state = rememberPreviewState(
        isSendButtonVisible = true,
        isAddMessageVisible = true
      ),
      events = {},
      modifier = Modifier.fillMaxWidth()
    )
  }
}

@DayNightPreviews
@Composable
private fun MultiselectForwardBottomBarPreviewWithSplit() {
  Previews.Preview {
    MultiselectForwardBottomBar(
      isSplitPane = true,
      state = rememberPreviewState(
        isSendButtonVisible = true,
        isAddMessageVisible = true
      ),
      events = {},
      modifier = Modifier.fillMaxWidth()
    )
  }
}

@Composable
private fun rememberPreviewState(
  isSendButtonVisible: Boolean = false,
  isAddMessageVisible: Boolean = false
): MultiselectForwardBottomBarState {
  return remember {
    MultiselectForwardBottomBarState(
      selection = listOf(
        MultiselectForwardBottomBarState.SelectedContact.KnownRecipient(Recipient(id = RecipientId.from(1), isResolving = false, systemContactName = "Miles")),
        MultiselectForwardBottomBarState.SelectedContact.KnownRecipient(Recipient(id = RecipientId.from(2), isResolving = false, systemContactName = "Peter")),
        MultiselectForwardBottomBarState.SelectedContact.KnownRecipient(Recipient(id = RecipientId.from(3), isResolving = false, systemContactName = "May"))
      ),
      isSendButtonVisible = isSendButtonVisible,
      isAddMessageVisible = isAddMessageVisible
    )
  }
}
