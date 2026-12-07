package com.safecircle.app.data

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Decides whether this phone shares its live location with the user's circles, and until when.
 * The home screen, the notification buttons, SosManager and GuardianService all read and change
 * this one object; GuardianService does the actual GPS work.
 *
 * Rules:
 *  - The user picks a duration (default 1 hour) or "until I stop".
 *  - An SOS overrides the timer: sharing goes on until the user taps "I'm safe".
 *  - When the timer ends only sharing stops; Guardian mode's detectors keep running.
 */
class LocationSharing {

    /** null = not sharing, [FOREVER] = until the user stops it, otherwise the end time (epoch ms). */
    private val _until = MutableStateFlow<Long?>(null)
    val until: StateFlow<Long?> = _until.asStateFlow()

    /** True from an SOS until the user marks themselves safe. */
    private val _sos = MutableStateFlow(false)
    val sos: StateFlow<Boolean> = _sos.asStateFlow()

    fun start(minutes: Int, now: Long = System.currentTimeMillis()) {
        _until.value = if (minutes == FOREVER_MINUTES) FOREVER else now + minutes * MINUTE
    }

    /** Adds time. If sharing had already ended, starts again from now. */
    fun extend(minutes: Int = EXTEND_MINUTES, now: Long = System.currentTimeMillis()) {
        _until.value = extendedUntil(_until.value, minutes, now)
    }

    fun stop() { _until.value = null }

    /** Puts back an earlier end time (used when a journey ends). Past or null = not sharing. */
    fun restore(until: Long?, now: Long = System.currentTimeMillis()) {
        _until.value = until?.takeIf { it > now }
    }

    fun setSos(on: Boolean) { _sos.value = on }

    companion object {
        const val MINUTE = 60_000L
        const val FOREVER = Long.MAX_VALUE
        const val FOREVER_MINUTES = -1
        const val DEFAULT_MINUTES = 60
        const val EXTEND_MINUTES = 30
        const val WARN_BEFORE_END_MS = 5 * MINUTE

        /** Choices shown in the "Share location for…" dialog. */
        val DURATIONS = listOf(15, 30, 60, 120, 240, 480, FOREVER_MINUTES)

        fun isSharing(until: Long?, sos: Boolean, now: Long): Boolean = sos || (until != null && until > now)

        fun extendedUntil(until: Long?, minutes: Int, now: Long): Long = when {
            until == FOREVER -> FOREVER
            until == null || until <= now -> now + minutes * MINUTE
            else -> until + minutes * MINUTE
        }

        /** "15 min", "1 hr", "1 hr 30 min", "Until I stop". */
        fun label(minutes: Int): String = when {
            minutes == FOREVER_MINUTES -> "Until I stop"
            minutes < 60 -> "$minutes min"
            minutes % 60 == 0 -> "${minutes / 60} hr"
            else -> "${minutes / 60} hr ${minutes % 60} min"
        }

        /** Time left, rounded up to whole minutes, e.g. "42 min left". */
        fun remainingText(until: Long, now: Long): String {
            val minutes = ((until - now + MINUTE - 1) / MINUTE).toInt().coerceAtLeast(0)
            return "${label(minutes)} left"
        }
    }
}
