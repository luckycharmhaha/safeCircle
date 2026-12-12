package com.safecircle.app.data

/** One battery reading: [percent] 0-100, and whether a charger is plugged in. */
data class BatteryState(val percent: Int, val charging: Boolean)

/** What to do after a new battery reading. */
enum class BatteryAction {
    /** Tell only the user: "Battery 20%. Your circle will be told at 10%." */
    WARN_SELF,

    /** Tell the circle (with the last location), and the user that the circle was told. */
    WARN_CIRCLE,
}

object BatteryRules {
    /** The user gets a warning at this level. */
    const val SELF_WARN_PERCENT = 20

    /** The circle is told at this level (only while the user is sharing their location). */
    const val CIRCLE_WARN_PERCENT = 10

    /** Warnings only repeat after the phone has been charged above this level. */
    const val RESET_ABOVE_PERCENT = 30

    /**
     * A member whose dot went quiet with this much battery or less (and no charger)
     * probably has a dead phone: the map says "Phone likely died" instead of just "5 min ago".
     */
    const val LIKELY_DEAD_PERCENT = 5
}

/**
 * Decides when to warn about a low battery. Each warning is given once; after charging above
 * [BatteryRules.RESET_ABOVE_PERCENT] they can come again. No warnings while charging.
 * Plain Kotlin, no Android, so it can be unit-tested (see BatteryWatchTest).
 */
class BatteryWatch {
    private var selfWarned = false
    private var circleWarned = false

    /** [sharing]: the circle can only be told while the user shares their location with it. */
    fun update(state: BatteryState, sharing: Boolean): BatteryAction? {
        if (state.percent > BatteryRules.RESET_ABOVE_PERCENT) {
            selfWarned = false
            circleWarned = false
        }
        if (state.charging) return null
        if (sharing && !circleWarned && state.percent <= BatteryRules.CIRCLE_WARN_PERCENT) {
            circleWarned = true
            selfWarned = true // the circle warning also tells the user, so no separate 20% one after it
            return BatteryAction.WARN_CIRCLE
        }
        if (!selfWarned && state.percent <= BatteryRules.SELF_WARN_PERCENT) {
            selfWarned = true
            return BatteryAction.WARN_SELF
        }
        return null
    }
}
