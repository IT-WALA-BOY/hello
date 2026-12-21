package com.goalalarm.app

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.util.Log
import java.time.ZonedDateTime

object Scheduler {
    const val EXTRA_TEST = "test"
    private const val REQ_MAIN = 1
    private const val REQ_TEST = 2

    private fun alarms(ctx: Context) = ctx.getSystemService(AlarmManager::class.java)

    private fun fire(ctx: Context, test: Boolean) = PendingIntent.getBroadcast(
        ctx, if (test) REQ_TEST else REQ_MAIN,
        Intent(ctx, AlarmReceiver::class.java).putExtra(EXTRA_TEST, test),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    fun canSchedule(ctx: Context) =
        Build.VERSION.SDK_INT < 31 || alarms(ctx).canScheduleExactAlarms()

    private fun set(ctx: Context, at: Long, test: Boolean) {
        if (!canSchedule(ctx)) {
            Log.w("GoalAlarm", "Exact alarm permission is off, alarm not set")
            return
        }
        val show = PendingIntent.getActivity(
            ctx, 3, Intent(ctx, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE
        )
        alarms(ctx).setAlarmClock(AlarmManager.AlarmClockInfo(at, show), fire(ctx, test))
    }

    fun scheduleNextSlot(ctx: Context) {
        val s = Store.get(ctx)
        if (!s.enabled) return cancel(ctx)
        scheduleAt(ctx, s.schedule.nextAfter(ZonedDateTime.now()).toInstant().toEpochMilli(), 0)
    }

    fun scheduleAt(ctx: Context, at: Long, attempt: Int) {
        val s = Store.get(ctx)
        s.nextAt = at
        s.nextAttempt = attempt
        set(ctx, at, test = false)
    }

    fun scheduleTest(ctx: Context, delayMs: Long) = set(ctx, System.currentTimeMillis() + delayMs, test = true)

    fun cancel(ctx: Context) {
        alarms(ctx).cancel(fire(ctx, false))
        Store.get(ctx).nextAt = 0
    }

    /** Registers alarms again after a reboot, update, clock change, or force stop. */
    fun restore(ctx: Context) {
        val s = Store.get(ctx)
        val now = System.currentTimeMillis()
        if (s.liveSince != 0L && Live.machine == null) {
            // The phone died mid-session: ring again shortly instead of letting it slip.
            s.liveSince = 0
            scheduleAt(ctx, now + 60_000, 1)
            return
        }
        if (!s.enabled) return
        if (s.nextAt in 1 until now - 60_000) {
            s.record(Session(s.nextAt, now, 0, Phase.MISSED.name))
        }
        if (s.nextAttempt == 1 && s.nextAt > now) scheduleAt(ctx, s.nextAt, 1) else scheduleNextSlot(ctx)
    }
}

class AlarmReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        val s = Store.get(ctx)
        val test = intent.getBooleanExtra(Scheduler.EXTRA_TEST, false)
        val attempt = if (test) 0 else s.nextAttempt
        val scheduledAt = if (test || s.nextAt == 0L) System.currentTimeMillis() else s.nextAt
        // Queue the following slot first, so one failure can never break the chain.
        if (!test) Scheduler.scheduleNextSlot(ctx)
        ctx.startForegroundService(
            Intent(ctx, AlarmService::class.java)
                .putExtra(Scheduler.EXTRA_TEST, test)
                .putExtra(AlarmService.EXTRA_ATTEMPT, attempt)
                .putExtra(AlarmService.EXTRA_AT, scheduledAt)
        )
    }
}

class SystemReceiver : BroadcastReceiver() {
    private val allowed = setOf(
        Intent.ACTION_LOCKED_BOOT_COMPLETED, Intent.ACTION_BOOT_COMPLETED,
        Intent.ACTION_MY_PACKAGE_REPLACED, Intent.ACTION_TIME_CHANGED, Intent.ACTION_TIMEZONE_CHANGED,
    )
    override fun onReceive(ctx: Context, intent: Intent) {
        if (intent.action in allowed) Scheduler.restore(ctx)
    }
}
