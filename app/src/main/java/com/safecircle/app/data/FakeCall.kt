package com.safecircle.app.data

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Someone who "calls" during a fake call. The phone's built-in text-to-speech speaks the [lines]
 * in the caller's own [voice] (a Google text-to-speech voice name, e.g. "en-in-x-end-local").
 * [pitch] and [speed] only fine-tune it (1.0 = natural): bending one voice far up or down sounds robotic.
 * Between lines the caller pauses, so it sounds like they are listening to you answer.
 */
data class Caller(
    val id: String,
    val name: String,
    val voice: String,
    val pitch: Float,
    val speed: Float,
    val lines: List<String>,
)

object FakeCallers {
    val all = listOf(
        Caller(
            "mom", "Mom", voice = "en-in-x-ena-local", pitch = 1.0f, speed = 0.95f,
            lines = listOf(
                "Hello beta? Where are you right now?",
                "Okay. It's getting late, I was getting worried.",
                "Is anyone with you?",
                "Hmm. Are you walking or did you get an auto?",
                "Okay, stay on the main road where there are people. Don't take any shortcut.",
                "Did you eat something? I've kept dinner for you.",
                "Papa was also asking about you. He said he can come and get you.",
                "How far are you now? Can you see any shop or landmark?",
                "Okay, good. Keep walking, don't stop anywhere.",
                "I'm right here, beta. Stay on the phone with me until you reach home.",
            ),
        ),
        Caller(
            "dad", "Dad", voice = "en-in-x-end-local", pitch = 0.95f, speed = 0.92f,
            lines = listOf(
                "Hello, where are you?",
                "Okay. I'm close by, I'll come and pick you up.",
                "Which side of the road are you on?",
                "Stay where people can see you. Near a shop or a light.",
                "I've just taken the car out. I'll be there in five minutes.",
                "Is your phone charged? Keep it in your hand.",
                "Hmm. Okay. Don't talk to anyone, just wait for me.",
                "There's some traffic at the signal, but I'm almost there.",
                "I can see the turn now. Two more minutes.",
                "Stay on the line. I'm coming.",
            ),
        ),
        Caller(
            "sister", "Didi", voice = "en-in-x-enc-local", pitch = 1.0f, speed = 1.05f,
            lines = listOf(
                "Hey! Where are you? I've been calling you.",
                "Okay, okay. Listen, I'm coming to get you. Don't go anywhere.",
                "Are you alone right now?",
                "Hmm. Just act normal and keep talking to me, okay?",
                "I've booked a cab, it's showing three minutes.",
                "Arre, tell me, what happened at work today?",
                "Really? Oh my god. Okay, tell me the full story when I reach.",
                "Send me your live location once, just in case.",
                "I can see the road now. Almost there.",
                "Don't cut the call. I'm right here.",
            ),
        ),
        Caller(
            "brother", "Bhaiya", voice = "en-in-x-ene-local", pitch = 1.0f, speed = 1.05f,
            lines = listOf(
                "Hello? Where are you?",
                "Send me your location. I'm leaving now.",
                "Okay, I got it. I know that place.",
                "Stay there, I'll be there in ten minutes.",
                "Is anyone bothering you? Tell me honestly.",
                "Okay. Go stand near the shop or wherever there's light.",
                "I'm on the bike, I'm coming fast.",
                "Keep talking to me till I reach. Tell me what's around you.",
                "Okay, I'm on the main road now. Five more minutes.",
                "I'm almost there. Stay on the phone.",
            ),
        ),
        Caller(
            "friend", "Priya", voice = "en-in-x-enc-local", pitch = 1.05f, speed = 1.12f,
            lines = listOf(
                "Hey, where are you? We're all waiting for you.",
                "Oh okay. I'm just around the corner, I'll meet you.",
                "Wait, are you okay? You sound a bit off.",
                "Okay, just stay on the phone, I'm walking towards you.",
                "Everyone's already here, they're asking where you are.",
                "Haha, yes, Rohan is late as usual.",
                "Which side are you coming from? The main gate?",
                "Okay, I'm near the gate now. Keep walking towards me.",
                "I think I can see you. Keep walking.",
                "Stay on the line, I'm right here.",
            ),
        ),
    )

    val default = all.first()

    fun byId(id: String?): Caller = all.firstOrNull { it.id == id } ?: default

    /** How long to wait after Fake call is tapped before the phone rings. */
    val DELAYS_SECONDS = listOf(0, 10, 30, 60)

    /** The caller pauses this long after each line (you "answer" meanwhile). */
    const val PAUSE_AFTER_LINE_MS = 4_000L

    /** An unanswered fake call stops ringing after this long, like a real missed call. */
    const val RING_TIMEOUT_MS = 30_000L

    fun delayLabel(seconds: Int) = when {
        seconds == 0 -> "Right away"
        seconds < 60 -> "In $seconds s"
        else -> "In ${seconds / 60} min"
    }

    /** "0:07", "1:23", "12:05": the call timer. */
    fun formatDuration(totalSeconds: Long): String {
        val s = totalSeconds.coerceAtLeast(0)
        return "%d:%02d".format(s / 60, s % 60)
    }
}

/** Which caller rings and after how long. Stored only on this phone. */
class FakeCallSettings(context: Context) {
    private val prefs = context.getSharedPreferences("safecircle_fake_call", Context.MODE_PRIVATE)

    private val _caller = MutableStateFlow(FakeCallers.byId(prefs.getString(KEY_CALLER, null)))
    val caller: StateFlow<Caller> = _caller.asStateFlow()

    private val _delaySeconds = MutableStateFlow(prefs.getInt(KEY_DELAY, 10))
    val delaySeconds: StateFlow<Int> = _delaySeconds.asStateFlow()

    fun setCaller(id: String) {
        prefs.edit().putString(KEY_CALLER, id).apply(); _caller.value = FakeCallers.byId(id)
    }

    fun setDelay(seconds: Int) {
        prefs.edit().putInt(KEY_DELAY, seconds).apply(); _delaySeconds.value = seconds
    }

    private companion object {
        const val KEY_CALLER = "caller"
        const val KEY_DELAY = "delay_seconds"
    }
}
