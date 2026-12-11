package com.safecircle.app.ml

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.tensorflow.lite.Interpreter
import java.io.FileInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.MappedByteBuffer
import java.nio.channels.FileChannel

/**
 * On-device distress-sound detection. Audio never leaves the phone.
 *
 * One TFLite model (`safecircle_audio.tflite`, built in ml/scream_detector.ipynb):
 *   input  : 15,600 samples of 16 kHz mono audio (0.975 s, values -1..1)
 *   outputs: YAMNet's 521 class scores + our own scream probability.
 * YAMNet is Google's pre-trained AudioSet model, used frozen as a feature extractor; the scream
 * classifier head on top of its embeddings is ours (trained and evaluated in the notebook).
 *
 * We run one frame every 0.48 s (YAMNet's own hop, the same spacing the notebook evaluated)
 * and hand the outputs to [DistressDecider], which applies the threshold and smoothing.
 */
class ScreamDetector(
    private val context: Context,
    private val onDetected: (label: String, score: Float) -> Unit,
) {
    private var record: AudioRecord? = null
    private var job: Job? = null
    private val decider = DistressDecider()

    /** Caller must hold RECORD_AUDIO. Returns false if the model or microphone failed to start. */
    @SuppressLint("MissingPermission")
    fun start(scope: CoroutineScope): Boolean {
        if (job?.isActive == true) return true
        decider.reset()
        var interp: Interpreter? = null
        var rec: AudioRecord? = null
        return try {
            interp = Interpreter(loadModel(), Interpreter.Options().setNumThreads(2))

            // Outputs are found by size (521 vs 1), not by order: the converter does not promise an order.
            val outIndexOf = (0 until interp.outputTensorCount).associateBy { interp.getOutputTensor(it).numElements() }
            val scoresIdx = outIndexOf.getValue(NUM_CLASSES)
            val probIdx = outIndexOf.getValue(1)
            val labels = context.assets.open(LABELS_FILE).bufferedReader().readLines()
            val soundIdx = labels.withIndex()
                .filter { it.value in DistressDecider.SOUND_LABELS }
                .associate { it.value to it.index }
            // Debug log only: the voice-like classes that get confused with screams.
            val voiceIdx = VOICE_LOG_LABELS.associateWith { labels.indexOf(it) }.filterValues { it >= 0 }
            if (Log.isLoggable(TAG, Log.VERBOSE)) Log.v(TAG, "COLUMNS,prob,dbfs,${voiceIdx.keys.joinToString(",")}")

            val minBuf = AudioRecord.getMinBufferSize(SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_FLOAT)
            rec = AudioRecord(
                MediaRecorder.AudioSource.VOICE_RECOGNITION,  // no automatic gain control: keeps loud screams loud
                SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_FLOAT,
                maxOf(minBuf, WINDOW_SAMPLES * Float.SIZE_BYTES * 2),
            )
            check(rec.state == AudioRecord.STATE_INITIALIZED) { "AudioRecord failed to initialise" }
            record = rec
            rec.startRecording()

            val loopInterp: Interpreter = interp
            val loopRec: AudioRecord = rec
            job = scope.launch(Dispatchers.IO) {
                val window = FloatArray(WINDOW_SAMPLES)   // sliding 0.975 s of audio, newest at the end
                val hop = FloatArray(HOP_SAMPLES)
                val input = ByteBuffer.allocateDirect(WINDOW_SAMPLES * 4).order(ByteOrder.nativeOrder())
                val scoresBuf = ByteBuffer.allocateDirect(NUM_CLASSES * 4).order(ByteOrder.nativeOrder())
                val probBuf = ByteBuffer.allocateDirect(4).order(ByteOrder.nativeOrder())
                try {
                    while (isActive) {
                        if (!readFully(loopRec, hop)) break
                        System.arraycopy(window, HOP_SAMPLES, window, 0, WINDOW_SAMPLES - HOP_SAMPLES)
                        System.arraycopy(hop, 0, window, WINDOW_SAMPLES - HOP_SAMPLES, HOP_SAMPLES)

                        input.rewind(); input.asFloatBuffer().put(window)
                        scoresBuf.rewind(); probBuf.rewind()
                        loopInterp.runForMultipleInputsOutputs(arrayOf(input), mapOf(scoresIdx to scoresBuf, probIdx to probBuf))

                        scoresBuf.rewind(); probBuf.rewind()
                        val scores = scoresBuf.asFloatBuffer()
                        val prob = probBuf.asFloatBuffer().get(0)
                        val sounds = soundIdx.mapValues { scores.get(it.value) }
                        if (Log.isLoggable(TAG, Log.VERBOSE)) {
                            val top = (0 until NUM_CLASSES).sortedByDescending { scores.get(it) }.take(3)
                                .joinToString { "${labels[it]}=%.2f".format(scores.get(it)) }
                            // One machine-readable line per frame, for tuning the false-alarm rules.
                            val voice = voiceIdx.entries.joinToString(",") { "%.2f".format(scores.get(it.value)) }
                            Log.v(TAG, "F,%.3f,%.1f,%s top=[%s]".format(prob, Audio.dbfs(window), voice, top))
                        }

                        decider.update(prob, sounds)?.let { onDetected(it.label, it.score) }
                    }
                } catch (e: Exception) {
                    Log.e(TAG, "Scream detection stopped", e)
                } finally {
                    release(loopRec, loopInterp)  // only this run's objects, even if a new run has started
                }
            }
            true
        } catch (e: Exception) {
            Log.e(TAG, "Could not start scream detection", e)
            release(rec, interp)
            record = null
            false
        }
    }

    /** Stops listening. The loop wakes up (record.stop() unblocks read) and frees everything. */
    fun stop() {
        job?.cancel(); job = null
        runCatching { record?.stop() }
        record = null
    }

    /** Fills [buf] with audio; false if the microphone stopped or failed. */
    private fun readFully(rec: AudioRecord, buf: FloatArray): Boolean {
        var n = 0
        while (n < buf.size) {
            val r = rec.read(buf, n, buf.size - n, AudioRecord.READ_BLOCKING)
            if (r <= 0) return false
            n += r
        }
        return true
    }

    private fun release(rec: AudioRecord?, interp: Interpreter?) {
        runCatching { rec?.stop() }
        runCatching { rec?.release() }
        runCatching { interp?.close() }
    }

    private fun loadModel(): MappedByteBuffer = context.assets.openFd(MODEL_FILE).use { fd ->
        FileInputStream(fd.fileDescriptor).channel.use {
            it.map(FileChannel.MapMode.READ_ONLY, fd.startOffset, fd.declaredLength)
        }
    }

    companion object {
        private const val TAG = "ScreamDetector"
        const val MODEL_FILE = "safecircle_audio.tflite"
        const val LABELS_FILE = "yamnet_labels.txt"
        private const val SAMPLE_RATE = 16_000
        private const val WINDOW_SAMPLES = 15_600  // 0.975 s: exactly one YAMNet frame
        private const val HOP_SAMPLES = 7_680      // 0.48 s: YAMNet's frame spacing
        private const val NUM_CLASSES = 521
        private val VOICE_LOG_LABELS = listOf(
            "Screaming", "Shout", "Yell", "Children shouting", "Speech", "Conversation",
            "Laughter", "Crying, sobbing", "Wail, moan", "Singing", "Music", "Television",
        )
    }
}
