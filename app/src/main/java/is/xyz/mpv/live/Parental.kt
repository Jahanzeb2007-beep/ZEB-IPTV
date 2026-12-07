package `is`.xyz.mpv.live

import android.content.Context
import androidx.preference.PreferenceManager
import java.security.MessageDigest
import java.security.SecureRandom

/**
 * Parental control: a PIN and a "Kids mode".
 * Kids mode hides channels whose name or category looks adult (built-in words + the user's own words)
 * and asks for the PIN before anything that adds content or changes settings.
 * The PIN is stored only as a salted SHA-256 hash.
 */
class Parental(ctx: Context) {
    private val prefs = PreferenceManager.getDefaultSharedPreferences(ctx)

    private var cachedWords: String? = null
    private var cachedRegex: List<Regex> = emptyList()

    fun hasPin(): Boolean = !(prefs.getString(K_PIN, "") ?: "").isEmpty()

    /** Kids mode only counts when a PIN exists (otherwise a child could just switch it off). */
    fun isKids(): Boolean = hasPin() && prefs.getBoolean(K_KIDS, false)

    fun setKids(on: Boolean) {
        prefs.edit().putBoolean(K_KIDS, on).apply()
    }

    fun setPin(pin: String) {
        val salt = ByteArray(8)
        SecureRandom().nextBytes(salt)
        val s = hex(salt)
        prefs.edit().putString(K_PIN, s + ":" + hash(s, pin)).apply()
    }

    fun removePin() {
        prefs.edit().remove(K_PIN).putBoolean(K_KIDS, false).apply()
    }

    fun check(pin: String): Boolean {
        val stored = prefs.getString(K_PIN, "") ?: ""
        val i = stored.indexOf(':')
        if (i <= 0) return false
        return hash(stored.substring(0, i), pin) == stored.substring(i + 1)
    }

    fun customWords(): String = prefs.getString(K_WORDS, "") ?: ""

    fun setCustomWords(s: String) {
        prefs.edit().putString(K_WORDS, s.trim()).apply()
    }

    /** False = hide this channel in Kids mode. */
    fun allowed(c: Channel): Boolean {
        val rx = regexes()
        if (rx.isEmpty()) return true
        val text = c.name + " " + c.group
        for (r in rx) if (r.containsMatchIn(text)) return false
        return true
    }

    private fun regexes(): List<Regex> {
        val custom = customWords()
        if (cachedWords == custom) return cachedRegex
        val words = ArrayList<String>(DEFAULT_WORDS)
        for (w in custom.split(',', ';', '\n')) {
            val t = w.trim()
            if (t.length >= 2) words.add(t)
        }
        cachedRegex = words.map {
            Regex("(?<![\\p{L}\\p{N}])" + Regex.escape(it) + "(?![\\p{L}\\p{N}])", RegexOption.IGNORE_CASE)
        }
        cachedWords = custom
        return cachedRegex
    }

    private fun hash(salt: String, pin: String): String =
        hex(MessageDigest.getInstance("SHA-256").digest((salt + pin).toByteArray(Charsets.UTF_8)))

    private fun hex(b: ByteArray): String = b.joinToString("") { "%02x".format(it) }

    companion object {
        private const val K_PIN = "nz_pin"
        private const val K_KIDS = "nz_kids"
        private const val K_WORDS = "nz_block_words"
        private val DEFAULT_WORDS = listOf(
            "adult", "adults", "xxx", "18+", "porn", "sex", "sexy", "erotic", "erotica",
            "playboy", "nude", "nudes", "hustler", "brazzers", "x-rated", "hentai", "milf"
        )
    }
}
