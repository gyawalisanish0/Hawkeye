package sg.act.hawkeye.voice

import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.util.Log
import sg.act.hawkeye.diagnostics.CrashLogger
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow

/**
 * Wake-word gated voice command listener.
 *
 * Passive phase: SpeechRecognizer runs in a tight loop, listening for
 * the wake phrase "Hawkeye" (or variants). Partial results are enabled so
 * activation fires as soon as the word is heard, without waiting for silence.
 *
 * Active phase: Triggered by the wake phrase or the notification "Listen" button.
 * Plays a double-beep, listens for the real command, emits it, then returns to passive.
 *
 * Inline commands ("Hawkeye open maps") are handled in onResults by stripping
 * the wake prefix before emitting — no need to say "Hawkeye" then wait.
 *
 * Must be started on the main thread (Android SpeechRecognizer requirement).
 */
class VoiceCommandListener(private val context: Context) {

    private enum class Phase { PASSIVE, ACTIVE }

    // Set while commandFlow() is active; called on main thread by the notification
    // "Listen" button to bypass wake-word detection and go straight to active mode.
    private var triggerFn: (() -> Unit)? = null

    /** Activates listening immediately, skipping the wake word. Main-thread only. */
    fun triggerListenNow() {
        triggerFn?.invoke()
    }

    fun commandFlow(): Flow<String> = callbackFlow {
        if (!SpeechRecognizer.isRecognitionAvailable(context)) {
            CrashLogger.logEvent(context, TAG, "Speech recognition not available on this device")
            close(IllegalStateException("Speech recognition not available on this device"))
            return@callbackFlow
        }

        var phase = Phase.PASSIVE
        val recognizer = SpeechRecognizer.createSpeechRecognizer(context)

        fun passiveIntent() = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            // Force English so the recognizer doesn't default to device locale (e.g. Chinese on MIUI)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, "en-US")
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, "en-US")
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 3)
            // Short silence timeout — snap back quickly if no speech
            putExtra("android.speech.extra.SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS", 1500L)
            putExtra("android.speech.extra.SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS", 1500L)
            putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, context.packageName)
        }

        fun activeIntent() = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, "en-US")
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, "en-US")
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, false)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
            putExtra("android.speech.extra.SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS", 2500L)
            putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, context.packageName)
        }

        fun activateListening() {
            if (phase == Phase.ACTIVE) return  // ignore duplicate triggers
            phase = Phase.ACTIVE
            playTone(ToneGenerator.TONE_PROP_BEEP2, 180)   // double-beep = "I'm listening"
            recognizer.startListening(activeIntent())
            Log.i(TAG, "Active listening started")
            CrashLogger.logEvent(context, TAG, "Active listening started")
        }

        triggerFn = ::activateListening

        recognizer.setRecognitionListener(object : RecognitionListener {

            // Passive only — fire on standalone wake word so we don't wait for silence
            override fun onPartialResults(partial: Bundle?) {
                if (phase != Phase.PASSIVE) return
                val text = partial
                    ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                    ?.firstOrNull()?.lowercase()?.trim() ?: return
                if (WAKE_WORDS.any { text == it }) {
                    Log.i(TAG, "Wake word spotted in partial: \"$text\"")
                    CrashLogger.logEvent(context, TAG, "Wake word spotted: \"$text\"")
                    recognizer.stopListening()
                    activateListening()
                }
            }

            override fun onResults(results: Bundle?) {
                val candidates = results
                    ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                    ?: emptyList<String>()
                val text = candidates.firstOrNull()?.trim() ?: ""

                when (phase) {
                    Phase.PASSIVE -> {
                        // Log whatever the recognizer actually heard so diagnostics can show
                        // whether speech is being captured at all vs. wake-word mismatch.
                        if (text.isNotBlank()) {
                            Log.d(TAG, "Passive heard: \"$text\"")
                            CrashLogger.logEvent(context, TAG, "Passive heard: \"${text.take(80)}\"")
                        }
                        if (containsWakeWord(text)) {
                            val command = stripWakeWord(text)
                            if (command.isNotBlank()) {
                                // Inline: "Hawkeye open maps" — no need for a second listen cycle
                                Log.i(TAG, "Inline command after wake word: \"$command\"")
                                playTone(ToneGenerator.TONE_PROP_BEEP2, 100)
                                trySend(command)
                            } else {
                                activateListening()
                            }
                        }
                        recognizer.startListening(passiveIntent())
                    }

                    Phase.ACTIVE -> {
                        val command = stripWakeWord(text)
                        if (command.isNotBlank()) {
                            Log.d(TAG, "Command: \"$command\"")
                            CrashLogger.logEvent(context, TAG, "Voice command: \"$command\"")
                            trySend(command)
                        } else {
                            Log.i(TAG, "Active listen produced no command (raw=\"$text\")")
                            CrashLogger.logEvent(context, TAG, "Active listen produced no command (raw=\"$text\")")
                        }
                        playTone(ToneGenerator.TONE_PROP_BEEP, 120)   // single beep = "done"
                        phase = Phase.PASSIVE
                        recognizer.startListening(passiveIntent())
                    }
                }
            }

            override fun onError(error: Int) {
                Log.w(TAG, "Recognition error (${phase.name}): ${errorMessage(error)}")
                // NO_MATCH/SPEECH_TIMEOUT happen continuously during passive
                // wake-word listening — only persist the actionable ones.
                if (error != SpeechRecognizer.ERROR_NO_MATCH && error != SpeechRecognizer.ERROR_SPEECH_TIMEOUT) {
                    CrashLogger.logEvent(context, TAG, "Recognition error (${phase.name}): ${errorMessage(error)}")
                }
                phase = Phase.PASSIVE
                if (error != SpeechRecognizer.ERROR_CLIENT) {
                    recognizer.startListening(passiveIntent())
                }
            }

            override fun onReadyForSpeech(params: Bundle?) = Unit
            override fun onBeginningOfSpeech() = Unit
            override fun onRmsChanged(rmsdB: Float) = Unit
            override fun onBufferReceived(buffer: ByteArray?) = Unit
            override fun onEndOfSpeech() = Unit
            override fun onEvent(eventType: Int, params: Bundle?) = Unit
        })

        recognizer.startListening(passiveIntent())
        Log.i(TAG, "Voice listener started — waiting for wake word")
        CrashLogger.logEvent(context, TAG, "Voice listener started — waiting for wake word")

        awaitClose {
            triggerFn = null
            recognizer.stopListening()
            recognizer.destroy()
            Log.i(TAG, "Voice listener stopped")
        }
    }

    // ── Wake word helpers ─────────────────────────────────────────────────────

    private fun containsWakeWord(text: String): Boolean {
        val lower = text.lowercase()
        return WAKE_WORDS.any { lower.contains(it) }
    }

    /** Strips the leading wake phrase so "Hawkeye open maps" → "open maps". */
    private fun stripWakeWord(text: String): String {
        var result = text.lowercase().trim()
        for (wake in WAKE_WORDS) {
            if (result.startsWith(wake)) {
                result = result.removePrefix(wake).trim()
                break
            }
        }
        return result
    }

    // ── Audio feedback ────────────────────────────────────────────────────────

    private fun playTone(type: Int, durationMs: Int) {
        try {
            val tg = ToneGenerator(AudioManager.STREAM_NOTIFICATION, TONE_VOLUME)
            tg.startTone(type, durationMs)
            Handler(Looper.getMainLooper()).postDelayed({ tg.release() }, (durationMs + 150).toLong())
        } catch (e: Exception) {
            Log.w(TAG, "Could not play tone", e)
        }
    }

    // ── Error decoding ────────────────────────────────────────────────────────

    private fun errorMessage(code: Int) = when (code) {
        SpeechRecognizer.ERROR_AUDIO -> "Audio error"
        SpeechRecognizer.ERROR_CLIENT -> "Client error"
        SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "Missing RECORD_AUDIO permission"
        SpeechRecognizer.ERROR_NETWORK -> "Network error"
        SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> "Network timeout"
        SpeechRecognizer.ERROR_NO_MATCH -> "No speech match"
        SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> "Recognizer busy"
        SpeechRecognizer.ERROR_SERVER -> "Server error"
        SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "Speech timeout"
        else -> "Unknown ($code)"
    }

    companion object {
        private const val TAG = "VoiceCommandListener"
        private const val TONE_VOLUME = 60  // 0–100

        /** All forms that count as the wake phrase (checked lowercase). */
        private val WAKE_WORDS = listOf(
            "hawkeye",
            "hawk eye",
            "hey hawkeye",
            "hey hawk eye",
            "ok hawkeye",
        )
    }
}
