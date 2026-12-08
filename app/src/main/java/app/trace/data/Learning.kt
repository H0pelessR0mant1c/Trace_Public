package app.trace.data

import android.content.Context
import app.trace.security.SecureStore

/**
 * One place where Trace learns a word: the Fix panel, a correction you typed, or the same fix twice.
 * A learned fix is a dictionary entry (word "Rae", sounds like "Ray"), so it applies from the next
 * dictation on and shows up in Dictionary and in Memory → Learned fixes. Nothing else is kept.
 */
object Learning {
    /** Adds [corrected] (sounds like [heard]) to the dictionary. Returns false if it was already known. */
    suspend fun remember(c: Context, heard: String, corrected: String, source: String): Boolean {
        val h = heard.trim().take(64); val w = corrected.trim().take(64)
        if (w.isEmpty()) return false
        val dao = TraceData.get(c).dao
        val existing = dao.dictionaryWord(w)
        if (existing == null) {
            dao.insert(DictEntry(word = w, soundsLike = if (h.equals(w, true)) "" else h, source = source))
            return true
        }
        if (h.isEmpty() || h.equals(w, true)) return false
        val sounds = existing.soundsLike.split(',').map { it.trim() }.filter { it.isNotEmpty() }
        if (sounds.any { it.equals(h, true) }) return false
        dao.update(existing.copy(soundsLike = (sounds + h).joinToString(", ")))
        return true
    }

    /** Undo for "Learned: Ray → Rae". */
    suspend fun forget(c: Context, heard: String, corrected: String) {
        val dao = TraceData.get(c).dao
        val e = dao.dictionaryWord(corrected.trim()) ?: return
        val sounds = e.soundsLike.split(',').map { it.trim() }.filter { it.isNotEmpty() && !it.equals(heard.trim(), true) }
        if (sounds.isEmpty() && e.source != "you") dao.delete(e) else dao.update(e.copy(soundsLike = sounds.joinToString(", ")))
        SecureStore.putLong(c, key(heard, corrected), 0)
    }

    /** How many times you've made this exact fix by hand (counted in the encrypted store; just the two words). */
    fun countFix(c: Context, heard: String, corrected: String): Long {
        val k = key(heard, corrected)
        val n = SecureStore.getLong(c, k) + 1
        SecureStore.putLong(c, k, n)
        return n
    }

    private fun key(heard: String, corrected: String) = "fix|${heard.lowercase().trim()}|${corrected.trim()}"
}
