package sg.act.hawkeye.tts

import android.content.Context
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.util.Log
import kotlinx.coroutines.suspendCancellableCoroutine
import java.util.Locale
import java.util.UUID
import kotlin.coroutines.resume

/**
 * Android TTS wrapper — speaks Gemma responses and action confirmations.
 * Companion output: voice in, voice + action out. No screen overlay needed.
 */
class SpeechOutput(context: Context) {

    private var tts: TextToSpeech? = null
    private var ready = false

    // TextToSpeech init is async — calls made before the engine reports SUCCESS
    // would otherwise be silently dropped (e.g. the "Hawkeye active" announcement
    // right after the companion starts). Buffer them and flush once ready.
    private val pending = mutableListOf<Pair<String, Int>>()

    init {
        tts = TextToSpeech(context) { status ->
            if (status == TextToSpeech.SUCCESS) {
                tts?.language = Locale.US
                tts?.setSpeechRate(1.1f)
                tts?.setPitch(1.0f)
                synchronized(pending) {
                    ready = true
                    pending.forEach { (text, mode) ->
                        tts?.speak(text, mode, null, UUID.randomUUID().toString())
                    }
                    pending.clear()
                }
                Log.i(TAG, "TTS ready")
            } else {
                Log.e(TAG, "TTS init failed: $status")
            }
        }
    }

    /** Speak immediately, interrupting any current speech. */
    fun speak(text: String) {
        synchronized(pending) {
            if (!ready) { pending.add(text to TextToSpeech.QUEUE_FLUSH); return }
        }
        tts?.speak(text, TextToSpeech.QUEUE_FLUSH, null, UUID.randomUUID().toString())
    }

    /** Queue speech after current utterance finishes. */
    fun queue(text: String) {
        synchronized(pending) {
            if (!ready) { pending.add(text to TextToSpeech.QUEUE_ADD); return }
        }
        tts?.speak(text, TextToSpeech.QUEUE_ADD, null, UUID.randomUUID().toString())
    }

    /** Suspend until the utterance finishes — useful for sequenced feedback. */
    suspend fun speakAndWait(text: String) = suspendCancellableCoroutine { cont ->
        if (!ready) { cont.resume(Unit); return@suspendCancellableCoroutine }
        val id = UUID.randomUUID().toString()
        tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) = Unit
            override fun onDone(utteranceId: String?) { if (utteranceId == id) cont.resume(Unit) }
            override fun onError(utteranceId: String?) { if (utteranceId == id) cont.resume(Unit) }
        })
        tts?.speak(text, TextToSpeech.QUEUE_FLUSH, null, id)
    }

    fun stop() = tts?.stop()

    fun release() {
        tts?.stop()
        tts?.shutdown()
        tts = null
        ready = false
    }

    companion object {
        private const val TAG = "SpeechOutput"
    }
}
