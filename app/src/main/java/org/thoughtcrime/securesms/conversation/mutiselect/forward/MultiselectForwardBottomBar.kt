/*
 * Copyright 2026 Signal Messenger, LLC
 * SPDX-License-Identifier: AGPL-3.0-only
 */

package org.thoughtcrime.securesms.conversation.mutiselect.forward

import androidx.compose.foundation.background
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
import org.signal.core.ui.compose.TextFields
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
        if (state.forwardMedia.isNotEmpty()) {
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
            verticalAlignment = Alignment.CenterVertically,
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

// BACKCHANNEL: the photos and videos being forwarded, each with an X to leave it out (at least one stays)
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
        GlideImage(
          model = DecryptableUri(media.uri),
          scaleType = GlideImageScaleType.CENTER_CROP,
          modifier = Modifier
            .size(60.dp)
            .clip(RoundedCornerShape(8.dp))
        )
        if (state.forwardMedia.size > 1) {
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

@Composable
private fun AddMessage(
  state: MultiselectForwardBottomBarState,
  events: (MultiselectForwardBottomBarEvent) -> Unit,
  modifier: Modifier = Modifier
) {
  TextFields.TextField(
    value = state.message,
    onValueChange = { events(MultiselectForwardBottomBarEvent.AddMessageUpdate(it)) },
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
    ),
    modifier = modifier
  )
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

  IconButtons.IconButton(
    enabled = state.isSendButtonEnabled,
    onClick = { events(MultiselectForwardBottomBarEvent.SendClick) },
    modifier = modifier,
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
