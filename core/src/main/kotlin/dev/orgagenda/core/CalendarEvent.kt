package dev.orgagenda.core

import java.time.LocalTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

data class CalendarEvent(
    val begin: Long,
    val end: Long?,
    val allDay: Boolean,
    val recurrence: String?,
)

private val hourMinute = DateTimeFormatter.ofPattern("H:mm")

fun Stamp.calendarEvent(zone: ZoneId): CalendarEvent {
    require(kind == "SCHEDULED" || kind == "DEADLINE")
    val last = end ?: date
    require(!last.isBefore(date))
    val rule =
        repeat
            ?.takeUnless { repeatFromCompletion }
            ?.let {
                val (unit, count) =
                    when {
                        it.years > 0 -> "YEARLY" to it.years
                        it.months > 0 -> "MONTHLY" to it.months
                        it.days % 7 == 0 -> "WEEKLY" to it.days / 7
                        else -> "DAILY" to it.days
                    }
                "FREQ=$unit;INTERVAL=$count"
            }
    if (time == null) {
        // Calendar editors can interpret all-day extras in UTC or in local time.
        // Keep each instant inside the intended date in both interpretations.
        val start =
            maxOf(
                date.atStartOfDay(zone).toInstant(),
                date.atStartOfDay(ZoneOffset.UTC).toInstant(),
            )
        val end =
            if (last == date) null
            else {
                val tomorrow = last.plusDays(1)
                minOf(
                        tomorrow.atStartOfDay(zone).toInstant(),
                        tomorrow.atStartOfDay(ZoneOffset.UTC).toInstant(),
                    )
                    .minusMillis(1)
                    .toEpochMilli()
            }
        return CalendarEvent(start.toEpochMilli(), end, true, rule)
    }
    val start = date.atTime(LocalTime.parse(time.substringBefore('-'), hourMinute)).atZone(zone)
    val finishTime = endTime ?: time.substringAfter('-', "").ifEmpty { null }
    val finish =
        when {
            finishTime != null ->
                last.atTime(LocalTime.parse(finishTime, hourMinute)).atZone(zone).let {
                    if (last == date && it < start) it.plusDays(1) else it
                }
            end != null && last > date -> last.plusDays(1).atStartOfDay(zone)
            else -> start.plusHours(1)
        }
    return CalendarEvent(
        start.toInstant().toEpochMilli(),
        finish.toInstant().toEpochMilli(),
        false,
        rule,
    )
}
