package sg.act.hawkeye.ai

import android.content.Context
import android.util.Log

/**
 * Intent classifier — routes voice commands to the right handler.
 *
 * Detection order (first match wins):
 *   LAUNCH_APP       "open dokkan", "launch maps"
 *   GO_BACK          "go back", "back", "return"
 *   GO_HOME          "go home", "home screen"
 *   OPEN_RECENTS     "recents", "recent apps"
 *   LONG_PRESS       "hold confirm", "long press skill"
 *   TAP_LABEL        "tap OK", "press start" (verb + non-empty target)
 *   TAP_CENTER       "tap", "click" (verb only — no target text)
 *   SWIPE_LEFT/RIGHT/UP/DOWN  direction word present
 *   NEEDS_CODE       calculation words
 *   STOP_APP         "stop", "shut down", "quit", "exit"
 *   NEEDS_GEMMA      everything else
 */
class IntentClassifier(private val context: Context) {

    suspend fun initialize() {
        Log.i(TAG, "IntentClassifier ready (rule-based)")
    }

    fun release() = Unit

    fun classify(command: String, scene: String): Intent {
        val lower = command.lowercase().trim()

        val intent = when {
            LAUNCH_WORDS.any { lower.startsWith(it) }      -> Intent.LAUNCH_APP

            GO_BACK_WORDS.any { lower == it
                    || lower.startsWith("$it ") }          -> Intent.GO_BACK

            GO_HOME_WORDS.any { lower == it
                    || lower.startsWith("$it ") }          -> Intent.GO_HOME

            RECENTS_WORDS.any { lower == it
                    || lower.startsWith("$it ") }          -> Intent.OPEN_RECENTS

            // Long press — check before tap so "long press OK" is not misclassified
            LONG_PRESS_WORDS.any { lower.startsWith(it) }  -> Intent.LONG_PRESS

            // Tap with a target label (verb + non-empty remainder)
            TAP_WORDS.any { lower.startsWith(it) }
                && extractAfterVerb(lower, TAP_WORDS).isNotBlank() -> Intent.TAP_LABEL

            // Bare tap/click verb with no target
            TAP_WORDS.any { lower == it.trim()
                    || lower.startsWith(it) }               -> Intent.TAP_CENTER

            // Directional swipe — direction word must be present
            containsAny(lower, SWIPE_LEFT_WORDS)            -> Intent.SWIPE_LEFT
            containsAny(lower, SWIPE_RIGHT_WORDS)           -> Intent.SWIPE_RIGHT
            containsAny(lower, SWIPE_UP_WORDS)              -> Intent.SWIPE_UP
            containsAny(lower, SWIPE_DOWN_WORDS)            -> Intent.SWIPE_DOWN

            // Generic swipe without direction → default down
            SWIPE_BASE_WORDS.any { lower.contains(it) }    -> Intent.SWIPE_DOWN

            STOP_WORDS.any { lower == it
                    || lower.startsWith("$it ") }          -> Intent.STOP_APP

            CODE_WORDS.any { lower.contains(it) }           -> Intent.NEEDS_CODE

            else                                            -> Intent.NEEDS_GEMMA
        }

        Log.d(TAG, "\"$command\" → $intent")
        return intent
    }

    // ── Extractors ────────────────────────────────────────────────────────────

    /** "open dokkan" → "dokkan" */
    fun extractAppName(command: String): String {
        val lower = command.lowercase().trim()
        return LAUNCH_WORDS.fold(lower) { acc, word ->
            if (acc.startsWith(word)) acc.removePrefix(word).trim() else acc
        }
    }

    /** "tap OK button" → "OK button",  "press start" → "start" */
    fun extractTapTarget(command: String): String =
        extractAfterVerb(command.lowercase().trim(), TAP_WORDS)

    /** "hold skill 1" → "skill 1",  "long press attack" → "attack" */
    fun extractLongPressTarget(command: String): String =
        extractAfterVerb(command.lowercase().trim(), LONG_PRESS_WORDS)

    private fun extractAfterVerb(lower: String, verbs: List<String>): String {
        val verb = verbs.sortedByDescending { it.length }
            .firstOrNull { lower.startsWith(it) } ?: return ""
        return lower.removePrefix(verb).trim()
    }

    private fun containsAny(text: String, keywords: List<String>) =
        keywords.any { text.contains(it) }

    // ── Intent enum ───────────────────────────────────────────────────────────

    enum class Intent {
        LAUNCH_APP,
        TAP_LABEL,       // tap at a specific on-screen text label
        TAP_CENTER,      // tap screen center (no target specified)
        LONG_PRESS,      // long press at a label or screen center
        SWIPE_LEFT,
        SWIPE_RIGHT,
        SWIPE_UP,
        SWIPE_DOWN,
        GO_BACK,
        GO_HOME,
        OPEN_RECENTS,
        STOP_APP,
        NEEDS_CODE,
        NEEDS_GEMMA;

        val needsGemma get() = this == NEEDS_CODE || this == NEEDS_GEMMA
        val isDirectAction get() = this in setOf(
            TAP_LABEL, TAP_CENTER, LONG_PRESS,
            SWIPE_LEFT, SWIPE_RIGHT, SWIPE_UP, SWIPE_DOWN,
            GO_BACK, GO_HOME, OPEN_RECENTS
        )
    }

    companion object {
        private const val TAG = "IntentClassifier"

        private val LAUNCH_WORDS = listOf(
            "open ", "launch ", "start ", "run ", "play ",
            "go to ", "navigate to ", "take me to "
        )

        private val TAP_WORDS = listOf(
            "tap ", "click ", "press ", "hit ", "select ",
            "confirm ", "attack ", "use ", "activate "
        )

        private val LONG_PRESS_WORDS = listOf(
            "long press ", "hold ", "press and hold ",
            "hold down ", "long tap ", "hold on "
        )

        private val GO_BACK_WORDS = listOf(
            "go back", "back", "navigate back", "return",
            "previous screen", "previous page", "press back"
        )

        private val GO_HOME_WORDS = listOf(
            "go home", "home", "home screen", "press home",
            "main screen", "go to home"
        )

        private val RECENTS_WORDS = listOf(
            "recents", "recent apps", "app switcher",
            "switch app", "recent", "open recents"
        )

        private val SWIPE_BASE_WORDS = listOf(
            "swipe", "drag", "slide", "scroll", "flick", "fling"
        )

        private val SWIPE_LEFT_WORDS = listOf(
            "swipe left", "slide left", "scroll left",
            "flick left", "drag left", "go left", "move left"
        )
        private val SWIPE_RIGHT_WORDS = listOf(
            "swipe right", "slide right", "scroll right",
            "flick right", "drag right", "go right", "move right"
        )
        private val SWIPE_UP_WORDS = listOf(
            "swipe up", "slide up", "scroll up",
            "flick up", "drag up", "go up", "move up", "pull up"
        )
        private val SWIPE_DOWN_WORDS = listOf(
            "swipe down", "slide down", "scroll down",
            "flick down", "drag down", "go down", "move down", "pull down"
        )

        private val STOP_WORDS = listOf(
            "stop", "shut down", "shutdown", "quit", "exit", "turn off", "disable"
        )

        private val CODE_WORDS = listOf(
            "calculate", "compute", "how much", "how many", "damage", "dps",
            "optimal", "best build", "efficiency", "per hour", "total", "average",
            "percentage", "stat", "formula", "multiply", "divide", "sum"
        )
    }
}
