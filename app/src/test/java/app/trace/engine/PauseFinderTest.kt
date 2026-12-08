package app.trace.engine

import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.sin

class PauseFinderTest {
    private val rate = 16_000

    /** "Speech" (a loud tone) everywhere except a 0.6 s pause at [pauseAt] seconds. */
    private fun audio(seconds: Int, pauseAt: Double): FloatArray = FloatArray(seconds * rate) { i ->
        val t = i.toDouble() / rate
        if (t >= pauseAt && t < pauseAt + 0.6) 0.001f * sin(t * 300).toFloat() else 0.3f * sin(t * 1300).toFloat()
    }

    @Test fun cutsInsideThePause() {
        val pcm = audio(28, 23.4)
        val cut = PauseFinder.quietestCut(pcm, rate * 20, rate * 28, rate)
        val s = cut.toDouble() / rate
        assertTrue("cut at $s s", s > 23.4 && s < 24.0)
    }

    @Test fun staysInRangeWithoutAPause() {
        val pcm = FloatArray(28 * rate) { i -> 0.3f * sin(i * 0.08).toFloat() }
        val cut = PauseFinder.quietestCut(pcm, rate * 20, rate * 28, rate)
        assertTrue(cut in rate * 20..rate * 28)
    }
}
