package com.example.work

import java.util.Calendar

/**
 * Computes Circadian Rhythm color temperature targets based on local time of day:
 * - Morning (06:00–10:59): CT 220
 * - Midday  (11:00–15:59): CT 160
 * - Evening (16:00–19:59): CT 350
 * - Night   (20:00–05:59): CT 480
 */
object CircadianSchedule {

    const val CT_MORNING = 220
    const val CT_MIDDAY = 160
    const val CT_EVENING = 350
    const val CT_NIGHT = 480

    fun targetCtForHour(hourOfDay: Int): Int {
        val h = ((hourOfDay % 24) + 24) % 24
        return when (h) {
            in 6..10 -> CT_MORNING
            in 11..15 -> CT_MIDDAY
            in 16..19 -> CT_EVENING
            else -> CT_NIGHT
        }
    }

    fun phaseLabelForHour(hourOfDay: Int): String {
        val h = ((hourOfDay % 24) + 24) % 24
        return when (h) {
            in 6..10 -> "Morning • CT $CT_MORNING"
            in 11..15 -> "Midday • CT $CT_MIDDAY"
            in 16..19 -> "Evening • CT $CT_EVENING"
            else -> "Night • CT $CT_NIGHT"
        }
    }

    fun currentHourOfDay(): Int = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
}
