package com.goalalarm.app

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import androidx.core.content.edit

data class Session(val scheduledAt: Long, val finishedAt: Long, val reps: Int, val status: String)

/** Settings and history. Lives in device-protected storage so alarms work before the first unlock. */
class Store private constructor(ctx: Context) {
    private val prefs = ctx.getSharedPreferences("goal_alarm", Context.MODE_PRIVATE)
    private val db = object : SQLiteOpenHelper(ctx, "history.db", null, 1) {
        override fun onCreate(db: SQLiteDatabase) = db.execSQL(
            "CREATE TABLE session(id INTEGER PRIMARY KEY, scheduled_at INTEGER, finished_at INTEGER, reps INTEGER, status TEXT)"
        )
        override fun onUpgrade(db: SQLiteDatabase, old: Int, new: Int) = Unit
    }

    var goal: String
        get() = prefs.getString("goal", "")!!
        set(v) = prefs.edit(commit = true) { putString("goal", v) }
    var enabled: Boolean
        get() = prefs.getBoolean("enabled", false)
        set(v) = prefs.edit(commit = true) { putBoolean("enabled", v) }
    var schedule: Schedule
        get() = Schedule(prefs.getInt("start", 480), prefs.getInt("end", 1200), prefs.getInt("interval", 180))
        set(v) = prefs.edit(commit = true) {
            putInt("start", v.startMin); putInt("end", v.endMin); putInt("interval", v.intervalMin)
        }

    /** How many times the goal must be typed to turn the alarm off. */
    var reps: Int
        get() = prefs.getInt("reps", SessionMachine.DEFAULT_REPS)
        set(v) = prefs.edit(commit = true) { putInt("reps", v) }

    /** The alarm currently registered with the system. Attempt 1 is a retry. */
    var nextAt: Long
        get() = prefs.getLong("nextAt", 0)
        set(v) = prefs.edit(commit = true) { putLong("nextAt", v) }
    var nextAttempt: Int
        get() = prefs.getInt("nextAttempt", 0)
        set(v) = prefs.edit(commit = true) { putInt("nextAttempt", v) }

    /** Scheduled time of a session that is ringing or being typed; 0 when none. Survives process death. */
    var liveSince: Long
        get() = prefs.getLong("liveSince", 0)
        set(v) = prefs.edit(commit = true) { putLong("liveSince", v) }

    fun record(s: Session) {
        db.writableDatabase.insert("session", null, ContentValues().apply {
            put("scheduled_at", s.scheduledAt); put("finished_at", s.finishedAt)
            put("reps", s.reps); put("status", s.status)
        })
    }

    fun history(): List<Session> = db.readableDatabase.rawQuery(
        "SELECT scheduled_at, finished_at, reps, status FROM session ORDER BY id DESC", null
    ).use { c ->
        buildList { while (c.moveToNext()) add(Session(c.getLong(0), c.getLong(1), c.getInt(2), c.getString(3))) }
    }

    companion object {
        @Volatile private var instance: Store? = null
        fun get(ctx: Context): Store = instance ?: synchronized(this) {
            instance ?: Store(ctx.applicationContext.createDeviceProtectedStorageContext()).also { instance = it }
        }
    }
}
