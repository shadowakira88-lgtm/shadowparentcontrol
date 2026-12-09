package com.shadowparent.core

import java.util.Calendar

data class Effective(
    val locked: Boolean,
    val reason: Reason,
    /** When the current state ends (unlock time ends / schedule ends). 0 = unknown/never. */
    val untilMs: Long = 0L,
    val schedule: Schedule? = null
)

/**
 * The single source of truth for "is this child locked right now?".
 * Order: parent instant command > scheduled lock windows > purchased/granted time > default locked.
 */
object Policy {

    fun effective(c: Child, now: Long): Effective {
        if (c.command == Command.LOCKED) return Effective(true, Reason.PARENT_LOCK)
        if (c.command == Command.UNLOCKED) return Effective(false, Reason.PARENT_UNLOCK)
        if (c.command == Command.APPLOCK) return Effective(true, Reason.APP_LOCK)
        if (c.tasks.any { it.mode == TaskMode.UNLOCK && (it.status == "open" || it.status == "done") }) {
            return Effective(true, Reason.TASK)
        }
        val sch = activeSchedule(c.schedules, now)
        if (sch != null) return Effective(true, Reason.SCHEDULE, scheduleEnd(sch, now), sch)
        if (now < c.unlockUntil) return Effective(false, Reason.TIME_LEFT, c.unlockUntil)
        return Effective(true, Reason.NO_TIME)
    }

    fun activeSchedule(list: List<Schedule>, now: Long): Schedule? {
        val cal = Calendar.getInstance().apply { timeInMillis = now }
        val dow = cal.get(Calendar.DAY_OF_WEEK)
        val prev = if (dow == 1) 7 else dow - 1
        val m = cal.get(Calendar.HOUR_OF_DAY) * 60 + cal.get(Calendar.MINUTE)
        return list.firstOrNull { s ->
            if (!s.enabled) {
                false
            } else if (s.startMin <= s.endMin) {
                dow in s.days && m >= s.startMin && m < s.endMin
            } else {
                // crosses midnight, e.g. 21:30 -> 06:30
                (dow in s.days && m >= s.startMin) || (prev in s.days && m < s.endMin)
            }
        }
    }

    fun scheduleEnd(s: Schedule, now: Long): Long {
        val cal = Calendar.getInstance().apply {
            timeInMillis = now
            set(Calendar.HOUR_OF_DAY, s.endMin / 60)
            set(Calendar.MINUTE, s.endMin % 60)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }
        if (cal.timeInMillis <= now) cal.add(Calendar.DAY_OF_YEAR, 1)
        return cal.timeInMillis
    }

    /** Next occurrence of hour:minute (today if still ahead, otherwise tomorrow). */
    fun nextOccurrence(hour: Int, minute: Int, now: Long): Long {
        val cal = Calendar.getInstance().apply {
            timeInMillis = now
            set(Calendar.HOUR_OF_DAY, hour)
            set(Calendar.MINUTE, minute)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }
        if (cal.timeInMillis <= now) cal.add(Calendar.DAY_OF_YEAR, 1)
        return cal.timeInMillis
    }
}
