package net.mikesimone.backchannel

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.AudioManager
import android.net.Uri
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.widget.Toast
import androidx.core.content.ContextCompat
import androidx.media.AudioAttributesCompat
import androidx.media.AudioFocusRequestCompat
import androidx.media.AudioManagerCompat
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import org.signal.core.util.logging.Log
import org.thoughtcrime.securesms.R
import org.thoughtcrime.securesms.conversation.ConversationMessage
import org.thoughtcrime.securesms.database.model.MessageRecord
import org.thoughtcrime.securesms.recipients.Recipient
import java.util.Locale

/**
 * "Read this to me" (Backchannel, Mike 2026-12-02): reads a message out loud with whatever
 * text-to-speech voice the phone already has, so you can hear a message while driving.
 * Incoming messages start with the sender's name. Nothing leaves the phone: Android's own
 * speech engine does the work. If the phone has no speech engine, or no voice for the
 * message's language, it offers to install one. Choosing Read aloud again while it's
 * speaking stops it.
 *
 * Two callers: the long-press menu ([speak]) and the Read aloud button on message notifications
 * ([ReadAloudService], through [speakAll] with a callback for when the speech is over). Both share
 * one engine, so either one stops the other. While speaking it holds transient audio focus that
 * lets music duck, and stops if another app takes focus (a phone call, say).
 */
object ReadAloud {

  private val TAG = Log.tag(ReadAloud::class.java)
  private const val GOOGLE_TTS = "com.google.android.tts"
  private const val UTTERANCE_PREFIX = "backchannel-read-aloud-"

  private var tts: TextToSpeech? = null
  private var ready = false
  private var interactive = true

  /** Waiting for the engine to start: what to say once it's ready. */
  private var pending: Session? = null

  /** Sessions still speaking (or queued), by id. Only touched on the main thread. */
  private val sessions = mutableMapOf<Int, Session>()
  private var nextSession = 1

  private var focusRequest: AudioFocusRequestCompat? = null
  private var appAudioManager: AudioManager? = null

  private val main = android.os.Handler(android.os.Looper.getMainLooper())

  private class Session(val id: Int, val texts: List<String>, val onFinished: (() -> Unit)?)

  @JvmStatic
  fun canRead(record: MessageRecord): Boolean {
    return !record.isUpdate && !record.isRemoteDelete && record.body.isNotBlank()
  }

  /** The words to speak: the sender's name for incoming messages, then the message itself. */
  @JvmStatic
  fun spokenText(context: Context, message: ConversationMessage): String {
    val record = message.messageRecord
    return spokenText(context, if (record.isOutgoing) null else record.fromRecipient, message.getDisplayBody(context))
  }

  /** "Name: body", or just the body for your own messages ([author] null). */
  @JvmStatic
  fun spokenText(context: Context, author: Recipient?, body: CharSequence): String {
    val clean = body.toString()
      .replace('￼', ' ') // leftover mention placeholders
      .trim()
    return if (author == null) clean else "${author.getDisplayName(context)}: $clean"
  }

  @JvmStatic
  fun speak(context: Context, message: ConversationMessage) {
    speakText(context, spokenText(context, message), interactive = true)
  }

  /**
   * Speaks [text], or stops if it's already speaking. [interactive] is true when [context] is an
   * activity that can show the "install a voice" dialogs.
   */
  @JvmStatic
  fun speakText(context: Context, text: String, interactive: Boolean) {
    if (isSpeaking()) {
      stop()
      Toast.makeText(context, R.string.ReadAloud__stopped, Toast.LENGTH_SHORT).show()
      return
    }
    speakAll(context, listOf(text), interactive, null)
  }

  /** True while something is being read, or waiting for the engine to start. Main thread. */
  @JvmStatic
  fun isSpeaking(): Boolean {
    return pending != null || sessions.isNotEmpty() || (ready && tts?.isSpeaking == true)
  }

  /**
   * Reads [texts] one after another, replacing anything being read now. [onFinished] runs on the
   * main thread exactly once: when the last one is done, or reading failed or was stopped.
   * Main thread.
   */
  @JvmStatic
  fun speakAll(context: Context, texts: List<String>, interactive: Boolean, onFinished: (() -> Unit)?) {
    val session = Session(nextSession++, texts.filter { it.isNotBlank() }, onFinished)
    if (session.texts.isEmpty()) {
      onFinished?.invoke()
      return
    }

    this.interactive = interactive
    val engine = tts
    if (engine != null && ready) {
      say(context, engine, session)
      return
    }

    pending?.let { replaced -> pending = null; replaced.onFinished?.invoke() }
    pending = session
    if (engine == null) {
      tts = TextToSpeech(context.applicationContext) { status ->
        // The engine can report back before the constructor returns; finish on the next main-loop turn.
        main.post { onInit(context, status) }
      }
    }
  }

  /** Stops reading; every waiting [speakAll] callback runs. Main thread. */
  @JvmStatic
  fun stop() {
    pending?.let { session -> pending = null; session.onFinished?.invoke() }
    if (ready) tts?.stop()
    sessions.keys.toList().forEach { finish(it) }
  }

  private fun onInit(context: Context, status: Int) {
    val created = tts ?: return
    if (status == TextToSpeech.SUCCESS) {
      ready = true
      created.setOnUtteranceProgressListener(progressListener)
      created.setAudioAttributes(
        AudioAttributes.Builder()
          .setUsage(AudioAttributes.USAGE_ASSISTANT)
          .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
          .build()
      )
      val waiting = pending
      pending = null
      waiting?.let { say(context, created, it) }
    } else {
      Log.w(TAG, "No text-to-speech engine (status $status)")
      created.shutdown()
      tts = null
      val waiting = pending
      pending = null
      offerEngine(context)
      waiting?.onFinished?.invoke()
    }
  }

  private fun say(context: Context, engine: TextToSpeech, session: Session) {
    // Use the phone's language when there's a voice for it; otherwise the engine's default voice.
    val locale = Locale.getDefault()
    val available = engine.isLanguageAvailable(locale)
    if (available == TextToSpeech.LANG_MISSING_DATA || available == TextToSpeech.LANG_NOT_SUPPORTED) {
      if (engine.voice == null) {
        offerVoiceData(context)
        session.onFinished?.invoke()
        return
      }
    } else {
      engine.language = locale
    }

    if (!requestFocus(context)) {
      Log.w(TAG, "Audio focus refused, not reading")
      session.onFinished?.invoke()
      return
    }

    // A new session replaces the old one: QUEUE_FLUSH drops its utterances, and their onStop ends it.
    sessions.keys.toList().forEach { finish(it, abandon = false) }
    sessions[session.id] = session

    var result = TextToSpeech.SUCCESS
    session.texts.forEachIndexed { index, text ->
      if (result == TextToSpeech.ERROR) return@forEachIndexed
      val mode = if (index == 0) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD
      result = engine.speak(text, mode, Bundle(), utteranceId(session.id, index))
    }

    if (result == TextToSpeech.ERROR) {
      finish(session.id)
      offerVoiceData(context)
    } else if (interactive) {
      Toast.makeText(context, R.string.ReadAloud__reading, Toast.LENGTH_SHORT).show()
    }
  }

  private fun utteranceId(session: Int, index: Int) = "$UTTERANCE_PREFIX$session-$index"

  /** Session id and index from an utterance id, or null if it isn't ours. */
  private fun parse(utteranceId: String?): Pair<Int, Int>? {
    if (utteranceId == null || !utteranceId.startsWith(UTTERANCE_PREFIX)) return null
    val parts = utteranceId.removePrefix(UTTERANCE_PREFIX).split('-')
    val session = parts.getOrNull(0)?.toIntOrNull() ?: return null
    val index = parts.getOrNull(1)?.toIntOrNull() ?: return null
    return session to index
  }

  // Called on the engine's binder thread; everything happens on the main thread.
  private val progressListener = object : UtteranceProgressListener() {
    override fun onStart(utteranceId: String?) = Unit

    override fun onDone(utteranceId: String?) {
      val (session, index) = parse(utteranceId) ?: return
      main.post {
        if (sessions[session]?.texts?.lastIndex == index) finish(session)
      }
    }

    @Deprecated("Deprecated in Java")
    override fun onError(utteranceId: String?) {
      val (session, _) = parse(utteranceId) ?: return
      main.post { finish(session) }
    }

    override fun onError(utteranceId: String?, errorCode: Int) {
      Log.w(TAG, "Speech error $errorCode")
      @Suppress("DEPRECATION")
      onError(utteranceId)
    }

    override fun onStop(utteranceId: String?, interrupted: Boolean) {
      val (session, _) = parse(utteranceId) ?: return
      main.post { finish(session) }
    }
  }

  private fun finish(session: Int, abandon: Boolean = true) {
    val ended = sessions.remove(session) ?: return
    if (abandon && sessions.isEmpty()) abandonFocus()
    ended.onFinished?.invoke()
  }

  private fun requestFocus(context: Context): Boolean {
    val audioManager = ContextCompat.getSystemService(context, AudioManager::class.java) ?: return true
    focusRequest?.let { return true }
    val request = AudioFocusRequestCompat.Builder(AudioManagerCompat.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
      .setAudioAttributes(
        AudioAttributesCompat.Builder()
          .setUsage(AudioAttributesCompat.USAGE_ASSISTANT)
          .setContentType(AudioAttributesCompat.CONTENT_TYPE_SPEECH)
          .build()
      )
      .setOnAudioFocusChangeListener({ change ->
        if (change == AudioManager.AUDIOFOCUS_LOSS || change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT) {
          Log.i(TAG, "Lost audio focus ($change), stopping")
          stop()
        }
      }, main)
      .build()
    val granted = AudioManagerCompat.requestAudioFocus(audioManager, request) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
    if (granted) focusRequest = request
    appAudioManager = audioManager
    return granted
  }

  private fun abandonFocus() {
    val request = focusRequest ?: return
    focusRequest = null
    appAudioManager?.let { AudioManagerCompat.abandonAudioFocusRequest(it, request) }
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
