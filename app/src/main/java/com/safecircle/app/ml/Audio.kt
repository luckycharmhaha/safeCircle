package com.safecircle.app.ml

import kotlin.math.log10
import kotlin.math.sqrt

object Audio {
    /** Lowest value [dbfs] returns (digital silence). */
    const val SILENCE_DB = -100f

    /**
     * Loudness of [samples] (values -1..1) in dBFS: 0 = the loudest the microphone can record,
     * -20 = a tenth of that, and so on. Root mean square, so a single click doesn't count much.
     */
    fun dbfs(samples: FloatArray): Float {
        if (samples.isEmpty()) return SILENCE_DB
        var sum = 0.0
        for (s in samples) sum += s * s
        val rms = sqrt(sum / samples.size)
        return if (rms <= 0.0) SILENCE_DB else maxOf(SILENCE_DB, (20 * log10(rms)).toFloat())
    }
}
