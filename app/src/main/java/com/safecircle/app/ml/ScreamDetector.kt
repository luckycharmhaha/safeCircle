package com.safecircle.app.ml

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioRecord
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.tensorflow.lite.task.audio.classifier.AudioClassifier

/**
 * On-device distress-sound detection with Google's YAMNet model (TensorFlow Lite).
 *
 * YAMNet is a CNN trained on AudioSet that labels ~1 s of 16 kHz audio with 521 sound classes.
 * We only care about the few classes that signal danger. Audio never leaves the phone.
 *
 * To cut false alarms we use temporal smoothing: a sound must be detected in [REQUIRED_HITS]
 * of the last [WINDOW] frames, so a single loud TV scream does not fire.
 */
class ScreamDetector(
    private val context: Context,
    private val onDetected: (label: String, score: Float) -> Unit,
) {
    private var classifier: AudioClassifier? = null
    private var record: AudioRecord? = null
    private var job: Job? = null
    private val recentHits = ArrayDeque<Boolean>()

    /** Caller must hold RECORD_AUDIO. Returns false if the model or microphone failed to start. */
    @SuppressLint("MissingPermission")
    fun start(scope: CoroutineScope): Boolean {
        if (job?.isActive == true) return true
        return try {
            val options = AudioClassifier.AudioClassifierOptions.builder()
                .setMaxResults(5)
                .setScoreThreshold(0.2f)
                .build()
            val c = AudioClassifier.createFromFileAndOptions(context, MODEL_FILE, options)
            val tensor = c.createInputTensorAudio()
            val rec = c.createAudioRecord().also { it.startRecording() }
            classifier = c
            record = rec

            job = scope.launch(Dispatchers.Default) {
                while (isActive) {
                    tensor.load(rec)
                    val top = c.classify(tensor).firstOrNull()?.categories.orEmpty()
                    val hit = top.filter { it.label in DANGER_LABELS && it.score >= MIN_SCORE }
                        .maxByOrNull { it.score }

                    recentHits.addLast(hit != null)
                    if (recentHits.size > WINDOW) recentHits.removeFirst()
                    if (hit != null && recentHits.count { it } >= REQUIRED_HITS) {
                        recentHits.clear()
                        onDetected(hit.label, hit.score)
                    }
                    delay(FRAME_DELAY_MS)
                }
            }
            true
        } catch (e: Exception) {
            Log.e(TAG, "Could not start scream detection", e)
            stop()
            false
        }
    }

    fun stop() {
        job?.cancel(); job = null
        runCatching { record?.stop() }
        record?.release(); record = null
        classifier?.close(); classifier = null
        recentHits.clear()
    }

    companion object {
        private const val TAG = "ScreamDetector"
        const val MODEL_FILE = "yamnet.tflite"
        private const val MIN_SCORE = 0.35f
        private const val WINDOW = 4
        private const val REQUIRED_HITS = 2
        private const val FRAME_DELAY_MS = 500L

        /** AudioSet class names (exact spelling) that we treat as distress. */
        val DANGER_LABELS = setOf(
            "Screaming", "Shout", "Yell", "Crying, sobbing", "Wail, moan",
            "Whimper", "Glass", "Shatter", "Smash, crash", "Gunshot, gunfire",
        )
    }
}
