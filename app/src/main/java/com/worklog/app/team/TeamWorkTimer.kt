package com.worklog.app.team

import android.content.Context
import com.worklog.app.data.database.TeamJobEntity
import kotlin.math.roundToInt

/**
 * Remembers on this phone when the worker tapped "Start job", so "Finish job" can fill in the
 * hours. The time is only a suggestion on this phone and is not shared with the team.
 */
object TeamWorkTimer {
    private const val NAME = "team_work_timer"

    private fun prefs(context: Context) = context.getSharedPreferences(NAME, Context.MODE_PRIVATE)

    fun start(context: Context, jobId: String, now: Long = System.currentTimeMillis()) {
        prefs(context).edit().putLong(jobId, now).apply()
    }

    /** Start time in milliseconds, or 0 when the job was not started on this phone. */
    fun startedAt(context: Context, jobId: String): Long = prefs(context).getLong(jobId, 0L)

    fun clear(context: Context, jobId: String) {
        prefs(context).edit().remove(jobId).apply()
    }

    fun clearAll(context: Context) {
        prefs(context).edit().clear().apply()
    }
}

/** Longer than this means the worker forgot to tap Finish, so the time is not used. */
private const val MAX_TIMED_MINUTES = 16 * 60

/** Minutes between Start and Finish in steps of 15 (at least 15), or null when not usable. */
fun timedMinutes(startedAt: Long, now: Long): Int? {
    if (startedAt <= 0L || now < startedAt) return null
    val minutes = (now - startedAt) / 60_000.0
    if (minutes > MAX_TIMED_MINUTES) return null
    return ((minutes / 15.0).roundToInt() * 15).coerceAtLeast(15)
}

/** Length of the time window that the owner planned, or null when it is not complete. */
fun plannedMinutes(job: TeamJobEntity): Int? =
    if (job.startMinute >= 0 && job.endMinute > job.startMinute) job.endMinute - job.startMinute else null
