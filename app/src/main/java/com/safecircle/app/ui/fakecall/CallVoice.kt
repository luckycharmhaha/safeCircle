package com.safecircle.app.ui.fakecall

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.media.MediaPlayer
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.util.Log
import com.safecircle.app.data.Caller
import com.safecircle.app.data.FakeCallers

/**
 * The caller's side of a fake call, pausing after each line so you can "answer".
 *
 * Uses the caller's recorded clips (res/raw/fakecall_<caller>_<n>.mp3, made once with
 * tools/caller_voices.py) when the app has them: those sound like a real person. A caller without
 * clips falls back to the phone's built-in text-to-speech, which works but sounds synthetic.
 *
 * The phone is put in call mode, so the voice comes out of the earpiece like a real call
 * (hold the phone to your ear), unless [setSpeaker] is on.
 */
class CallVoice(context: Context, private val caller: Caller, private val preview: Boolean = false) {
    private val app = context.applicationContext
    private val audio = app.getSystemService(AudioManager::class.java)
    private val handler = Handler(Looper.getMainLooper())
    private val clips: List<Int> = clipsFor(app, caller)
    private var player: MediaPlayer? = null
    private var released = false

    // Text-to-speech is only started up for a caller with no clips.
    private var ready = false
    private var startWhenReady = false
    private val tts: TextToSpeech? = if (clips.isNotEmpty()) null else TextToSpeech(app) { status ->
        ready = status == TextToSpeech.SUCCESS
        if (!ready) Log.w(TAG, "Text-to-speech not available (status $status)")
        if (ready && startWhenReady) { if (preview) speakPreview() else speakScript() }
    }

    private val usage get() =
        if (preview) AudioAttributes.USAGE_MEDIA else AudioAttributes.USAGE_VOICE_COMMUNICATION

    /** Call when the call is answered. */
    fun start() {
        audio.mode = AudioManager.MODE_IN_COMMUNICATION
        setSpeaker(false)
        when {
            // A short silence first: real callers don't start talking the instant you pick up.
            clips.isNotEmpty() -> handler.postDelayed({ playClip(0) }, START_PAUSE_MS)
            ready -> speakScript()
            else -> startWhenReady = true
        }
    }

    /** "Hear voice" on the Safety screen: the caller's first line, out loud through the speaker. */
    fun startPreview() {
        when {
            clips.isNotEmpty() -> playClip(0, onlyThis = true)
            ready -> speakPreview()
            else -> startWhenReady = true
        }
    }

    /** Plays clip [i], waits [FakeCallers.PAUSE_AFTER_LINE_MS], then the next one. */
    private fun playClip(i: Int, onlyThis: Boolean = false) {
        if (released || i >= clips.size) return
        player?.release()
        player = MediaPlayer().apply {
            setAudioAttributes(
                AudioAttributes.Builder().setUsage(usage).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build()
            )
            app.resources.openRawResourceFd(clips[i]).use { setDataSource(it.fileDescriptor, it.startOffset, it.length) }
            setOnCompletionListener {
                if (!onlyThis) handler.postDelayed({ playClip(i + 1) }, FakeCallers.PAUSE_AFTER_LINE_MS)
            }
            prepare()
            start()
        }
    }

    private fun speakPreview() {
        val tts = tts ?: return
        useCallerVoice(tts)
        tts.speak(caller.lines.first(), TextToSpeech.QUEUE_FLUSH, null, "preview")
    }

    private fun speakScript() {
        val tts = tts ?: return
        useCallerVoice(tts)
        tts.playSilentUtterance(START_PAUSE_MS, TextToSpeech.QUEUE_FLUSH, "start")
        caller.lines.forEachIndexed { i, line ->
            tts.speak(line, TextToSpeech.QUEUE_ADD, null, "line$i")
            tts.playSilentUtterance(FakeCallers.PAUSE_AFTER_LINE_MS, TextToSpeech.QUEUE_ADD, "pause$i")
        }
    }

    /** The caller's own built-in voice if this phone has it, else any Indian English voice, else the default. */
    private fun useCallerVoice(tts: TextToSpeech) {
        tts.setAudioAttributes(
            AudioAttributes.Builder().setUsage(usage).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build()
        )
        val voices = runCatching { tts.voices.orEmpty() }.getOrDefault(emptySet())
        val voice = voices.firstOrNull { it.name == caller.voice }
            ?: voices.firstOrNull { it.locale.toLanguageTag() == "en-IN" && !it.isNetworkConnectionRequired }
        if (voice != null) tts.voice = voice else Log.w(TAG, "No voice ${caller.voice}, using the default")
        tts.setPitch(caller.pitch)
        tts.setSpeechRate(caller.speed)
    }

    fun setSpeaker(on: Boolean) {
        if (Build.VERSION.SDK_INT >= 31) {
            if (on) {
                audio.availableCommunicationDevices
                    .firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER }
                    ?.let { audio.setCommunicationDevice(it) }
            } else audio.clearCommunicationDevice() // back to the earpiece
        } else {
            @Suppress("DEPRECATION")
            audio.isSpeakerphoneOn = on
        }
    }

    /** Call when the call ends: stops talking and gives the phone's audio back. */
    fun release() {
        released = true
        handler.removeCallbacksAndMessages(null)
        player?.release()
        player = null
        tts?.stop()
        tts?.shutdown()
        if (preview) return // a preview never touched the call audio
        setSpeaker(false)
        audio.mode = AudioManager.MODE_NORMAL
    }

    private companion object {
        const val TAG = "FakeCall"
        const val START_PAUSE_MS = 1_500L

        /** fakecall_<caller>_0, _1, ... as long as they exist, in order. */
        @SuppressLint("DiscouragedApi") // the clip names are built from the caller id, so look them up by name
        fun clipsFor(context: Context, caller: Caller): List<Int> =
            generateSequence(0) { it + 1 }
                .map { context.resources.getIdentifier("fakecall_${caller.id}_$it", "raw", context.packageName) }
                .takeWhile { it != 0 }
                .toList()
    }
}
