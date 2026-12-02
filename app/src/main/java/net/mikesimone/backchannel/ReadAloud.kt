package net.mikesimone.backchannel

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.widget.Toast
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import org.signal.core.util.logging.Log
import org.thoughtcrime.securesms.R
import org.thoughtcrime.securesms.conversation.ConversationMessage
import org.thoughtcrime.securesms.database.model.MessageRecord
import java.util.Locale

/**
 * "Read this to me" (Backchannel, Mike 2026-12-02): reads a message out loud with whatever
 * text-to-speech voice the phone already has, so you can hear a message while driving.
 * Incoming messages start with the sender's name. Nothing leaves the phone: Android's own
 * speech engine does the work. If the phone has no speech engine, or no voice for the
 * message's language, it offers to install one. Choosing Read aloud again while it's
 * speaking stops it.
 */
object ReadAloud {

  private val TAG = Log.tag(ReadAloud::class.java)
  private const val GOOGLE_TTS = "com.google.android.tts"

  private var tts: TextToSpeech? = null
  private var ready = false
  private var pending: String? = null

  @JvmStatic
  fun canRead(record: MessageRecord): Boolean {
    return !record.isUpdate && !record.isRemoteDelete && record.body.isNotBlank()
  }

  /** The words to speak: the sender's name for incoming messages, then the message itself. */
  @JvmStatic
  fun spokenText(context: Context, message: ConversationMessage): String {
    val record = message.messageRecord
    val body = message.getDisplayBody(context).toString()
      .replace('￼', ' ') // leftover mention placeholders
      .trim()
    return if (record.isOutgoing) body else "${record.fromRecipient.getDisplayName(context)}: $body"
  }

  @JvmStatic
  fun speak(context: Context, message: ConversationMessage) {
    speakText(context, spokenText(context, message), interactive = true)
  }

  /**
   * Speaks [text], or stops if it's already speaking. [interactive] is true when [context] is an
   * activity that can show the "install a voice" dialogs; the notification button passes false.
   */
  @JvmStatic
  fun speakText(context: Context, text: String, interactive: Boolean) {
    val engine = tts

    if (engine != null && ready && engine.isSpeaking) {
      engine.stop()
      Toast.makeText(context, R.string.ReadAloud__stopped, Toast.LENGTH_SHORT).show()
      return
    }

    this.interactive = interactive
    if (engine != null && ready) {
      say(context, engine, text)
      return
    }

    pending = text
    if (engine == null) {
      tts = TextToSpeech(context.applicationContext) { status ->
        // The engine can report back before the constructor returns; finish on the next main-loop turn.
        main.post { onInit(context, status) }
      }
    }
  }

  private var interactive = true

  private val main = android.os.Handler(android.os.Looper.getMainLooper())

  private fun onInit(context: Context, status: Int) {
    val created = tts ?: return
    if (status == TextToSpeech.SUCCESS) {
      ready = true
      pending?.let { say(context, created, it) }
    } else {
      Log.w(TAG, "No text-to-speech engine (status $status)")
      created.shutdown()
      tts = null
      offerEngine(context)
    }
    pending = null
  }

  private fun say(context: Context, engine: TextToSpeech, text: String) {
    // Use the phone's language when there's a voice for it; otherwise the engine's default voice.
    val locale = Locale.getDefault()
    val available = engine.isLanguageAvailable(locale)
    if (available == TextToSpeech.LANG_MISSING_DATA || available == TextToSpeech.LANG_NOT_SUPPORTED) {
      if (engine.voice == null) {
        offerVoiceData(context)
        return
      }
    } else {
      engine.language = locale
    }

    val params = Bundle()
    val result = engine.speak(text, TextToSpeech.QUEUE_FLUSH, params, "backchannel-read-aloud")
    if (result == TextToSpeech.ERROR) {
      offerVoiceData(context)
    } else {
      Toast.makeText(context, R.string.ReadAloud__reading, Toast.LENGTH_SHORT).show()
    }
  }

  /** No speech engine at all: offer Google's Speech Services from the Play Store. */
  private fun offerEngine(context: Context) {
    if (!interactive) {
      Toast.makeText(context, R.string.ReadAloud__no_voice_toast, Toast.LENGTH_LONG).show()
      return
    }
    MaterialAlertDialogBuilder(context)
      .setTitle(R.string.ReadAloud__no_voice_title)
      .setMessage(R.string.ReadAloud__no_engine_message)
      .setPositiveButton(R.string.ReadAloud__install) { _, _ ->
        open(context, Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=$GOOGLE_TTS")))
          || open(context, Intent(Intent.ACTION_VIEW, Uri.parse("https://play.google.com/store/apps/details?id=$GOOGLE_TTS")))
      }
      .setNegativeButton(android.R.string.cancel, null)
      .show()
  }

  /** An engine but no voice for this language: open the engine's own voice download page. */
  private fun offerVoiceData(context: Context) {
    if (!interactive) {
      Toast.makeText(context, R.string.ReadAloud__no_voice_toast, Toast.LENGTH_LONG).show()
      return
    }
    MaterialAlertDialogBuilder(context)
      .setTitle(R.string.ReadAloud__no_voice_title)
      .setMessage(R.string.ReadAloud__no_voice_message)
      .setPositiveButton(R.string.ReadAloud__install) { _, _ ->
        open(context, Intent(TextToSpeech.Engine.ACTION_INSTALL_TTS_DATA))
          || open(context, Intent("com.android.settings.TTS_SETTINGS"))
      }
      .setNegativeButton(android.R.string.cancel, null)
      .show()
  }

  private fun open(context: Context, intent: Intent): Boolean {
    return try {
      context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
      true
    } catch (e: ActivityNotFoundException) {
      false
    }
  }
}
