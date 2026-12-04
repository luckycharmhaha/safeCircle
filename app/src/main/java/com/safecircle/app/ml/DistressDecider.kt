package com.safecircle.app.ml

/** What the detector heard: a label to show the user and the model score behind it. */
data class Detection(val label: String, val score: Float)

/**
 * Turns per-frame model outputs into alarms. Pure Kotlin (no Android), so it is unit-tested.
 *
 * Two independent signals, each with temporal smoothing ([required] hits in the last [window]
 * frames), so one short noise does not fire. The window is the same "2 of 4" rule the
 * notebook used when it measured the model, so the phone behaves as evaluated.
 *  - **Scream:** our own classifier's probability ≥ [screamThreshold].
 *  - **Glass / gunshot:** YAMNet's own class score ≥ [soundThreshold] (our model was not
 *    trained for these, so YAMNet keeps doing that job).
 */
class DistressDecider(
    private val screamThreshold: Float = SCREAM_THRESHOLD,
    private val soundThreshold: Float = SOUND_THRESHOLD,
    private val window: Int = WINDOW,
    private val required: Int = REQUIRED_HITS,
) {
    private val screamHits = ArrayDeque<Boolean>()
    private val soundHits = ArrayDeque<Boolean>()

    /** Feed one frame. [soundScores] = YAMNet score per sound label. Returns a detection or null. */
    fun update(screamProb: Float, soundScores: Map<String, Float>): Detection? {
        val scream = screamProb >= screamThreshold
        val sound = soundScores.filterValues { it >= soundThreshold }.maxByOrNull { it.value }

        push(screamHits, scream)
        push(soundHits, sound != null)

        val result = when {
            scream && screamHits.count { it } >= required -> Detection(SCREAM_LABEL, screamProb)
            sound != null && soundHits.count { it } >= required -> Detection(sound.key, sound.value)
            else -> null
        }
        if (result != null) reset()
        return result
    }

    fun reset() {
        screamHits.clear()
        soundHits.clear()
    }

    private fun push(q: ArrayDeque<Boolean>, hit: Boolean) {
        q.addLast(hit)
        if (q.size > window) q.removeFirst()
    }

    companion object {
        /**
         * Chosen on the validation set (ml/scream_detector.ipynb): favour recall, because a missed
         * scream costs far more than a false alarm, and the 10 s cancel countdown makes a false
         * alarm cheap. Test set at 0.93: precision 0.81, recall 0.84.
         */
        const val SCREAM_THRESHOLD = 0.93f
        const val SOUND_THRESHOLD = 0.35f
        const val WINDOW = 4
        const val REQUIRED_HITS = 2
        const val SCREAM_LABEL = "Scream"

        /** YAMNet (AudioSet) class names, exact spelling, still handled by YAMNet's scores. */
        val SOUND_LABELS = setOf("Glass", "Shatter", "Smash, crash", "Gunshot, gunfire")
    }
}
