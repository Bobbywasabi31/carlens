package app.carlens

import android.content.Context

/** Plain settings. The API key is not here: see [SecureStore]. */
class Prefs(context: Context) {
    private val sp = context.getSharedPreferences("carlens_prefs", Context.MODE_PRIVATE)

    var model: String
        get() = sp.getString("model", DEFAULT_MODEL) ?: DEFAULT_MODEL
        set(v) {
            sp.edit().putString("model", v).apply()
        }

    /** Fewest seconds between two scans. */
    var minIntervalSec: Int
        get() = sp.getInt("interval", 3)
        set(v) {
            sp.edit().putInt("interval", v).apply()
        }

    /** Scans allowed before scanning pauses itself. */
    var maxCalls: Int
        get() = sp.getInt("maxCalls", 150)
        set(v) {
            sp.edit().putInt("maxCalls", v).apply()
        }

    /** Hide our own tags for a moment while a frame is grabbed, so the model never reads them. */
    var hideTags: Boolean
        get() = sp.getBoolean("hideTags", true)
        set(v) {
            sp.edit().putBoolean("hideTags", v).apply()
        }

    /** The user has ticked the "screenshots are sent to Anthropic" box. */
    var consented: Boolean
        get() = sp.getBoolean("consented", false)
        set(v) {
            sp.edit().putBoolean("consented", v).apply()
        }

    companion object {
        const val DEFAULT_MODEL = "claude-haiku-5-5"
        val MODELS: List<Pair<String, String>> = listOf(
            "claude-haiku-5-5" to "Haiku 5.5 (fastest, cheapest)",
            "claude-sonnet-5-5" to "Sonnet 5.5 (more accurate)",
        )
        val INTERVALS: List<Int> = listOf(2, 3, 5, 8, 12)
        val CAPS: List<Int> = listOf(50, 100, 150, 300, 600)
    }
}
