package com.goalalarm.app

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.MediaPlayer
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.os.VibrationAttributes
import android.os.VibrationEffect
import android.os.Vibrator
import android.provider.Settings
import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow

data class Snapshot(val goal: String, val phase: Phase, val reps: Int, val target: Int, val isTest: Boolean)

/** The one running session, shared by the service and the alarm screen. Main thread only. */
object Live {
    var machine: SessionMachine? = null
    val ui = MutableStateFlow<Snapshot?>(null)
    var onChange: (() -> Unit)? = null

    fun publish() { machine?.let { ui.value = Snapshot(it.goal, it.phase, it.reps, it.target, it.isTest) } }

    fun act(block: SessionMachine.(Long) -> Unit) {
        val m = machine ?: return
        m.block(SystemClock.elapsedRealtime())
        publish()
        onChange?.invoke()
    }
}

class AlarmService : Service() {
    private val handler = Handler(Looper.getMainLooper())
    private var player: MediaPlayer? = null
    private var wake: PowerManager.WakeLock? = null
    private var scheduledAt = 0L
    private var sounding = false
    private var lastPhase: Phase? = null
    private var savedVolume = -1
    private var ticks = 0
    private val notes by lazy { getSystemService(NotificationManager::class.java) }
    private val audio by lazy { getSystemService(AudioManager::class.java) }
    @Suppress("DEPRECATION")
    private val vibrator by lazy { getSystemService(Context.VIBRATOR_SERVICE) as Vibrator }

    private val ticker = object : Runnable {
        override fun run() {
            val m = Live.machine ?: return
            m.tick(SystemClock.elapsedRealtime(), audio.mode != AudioManager.MODE_NORMAL)
            Live.publish()
            apply()
            if (Live.machine != null) handler.postDelayed(this, 200)
        }
    }

    override fun onBind(intent: Intent?) = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_SKIP) {
            if (Live.machine != null) Live.act { skip() }
            else {
                Store.get(this).liveSince = 0
                stopSelf()
            }
            return START_NOT_STICKY
        }
        createChannel(this)
        startForeground(NOTE_ID, note(Phase.RINGING), ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
        if (Live.machine != null) return START_STICKY // Already ringing; one session at a time.

        val store = Store.get(this)
        val test = intent?.getBooleanExtra(Scheduler.EXTRA_TEST, false) ?: false
        // A null intent means Android restarted us after killing the process mid-session.
        if (store.goal.isBlank() || (intent == null && store.liveSince == 0L)) {
            stopSelf()
            return START_NOT_STICKY
        }
        scheduledAt = intent?.getLongExtra(EXTRA_AT, 0L) ?: store.liveSince
        if (!test) store.liveSince = scheduledAt
        savedVolume = audio.getStreamVolume(AudioManager.STREAM_ALARM)
        wake = getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "goalalarm:session").apply { acquire(60 * 60_000L) }
        Live.machine = SessionMachine(
            store.goal, store.reps, intent?.getIntExtra(EXTRA_ATTEMPT, 0) ?: 1, test, SystemClock.elapsedRealtime()
        )
        Live.onChange = ::apply
        Live.publish()
        handler.post(ticker)
        return START_STICKY
    }

    /** Brings sound, notification and stored state in line with the session. */
    private fun apply() {
        val m = Live.machine ?: return
        if (m.phase.finished) return finish(m)
        val shouldSound = m.phase == Phase.RINGING && !m.inCall
        if (shouldSound) keepLoud()
        if (shouldSound != sounding) if (shouldSound) startSound() else stopSound()
        val lost = m.phase == Phase.RINGING && ++ticks % 25 == 0 && notes.activeNotifications.none { it.id == NOTE_ID }
        if (lost) notes.notify(NOTE_ID, note(m.phase)) // Swiped away while still ringing.
        if (m.phase != lastPhase) {
            lastPhase = m.phase
            notes.notify(NOTE_ID, note(m.phase))
            if (m.phase == Phase.RINGING && Settings.canDrawOverlays(this)) {
                startActivity(Intent(this, AlarmActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
        }
    }

    private fun finish(m: SessionMachine) {
        val store = Store.get(this)
        val now = System.currentTimeMillis()
        if (!m.isTest) {
            store.liveSince = 0
            if (m.phase == Phase.RETRY_LATER) Scheduler.scheduleAt(this, now + SessionMachine.RETRY_MS, 1)
            else store.record(Session(scheduledAt, now, m.reps, m.phase.name))
        }
        Live.publish()
        Live.machine = null
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun startSound() {
        sounding = true
        val attrs = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build()
        try {
            player = MediaPlayer.create(this, R.raw.alarm, attrs, audio.generateAudioSessionId())
                ?.apply { isLooping = true; start() }
        } catch (e: RuntimeException) {
            Log.e("GoalAlarm", "Alarm sound failed, vibrating only", e)
        }
        val wave = VibrationEffect.createWaveform(longArrayOf(0, 600, 400), 0)
        if (Build.VERSION.SDK_INT >= 33) {
            vibrator.vibrate(wave, VibrationAttributes.createForUsage(VibrationAttributes.USAGE_ALARM))
        } else {
            @Suppress("DEPRECATION") vibrator.vibrate(wave, attrs)
        }
    }

    private fun stopSound() {
        sounding = false
        player?.release()
        player = null
        vibrator.cancel()
    }

    /** Holds the alarm volume at 60% or more while ringing. The old level returns afterwards. */
    private fun keepLoud() {
        val floor = audio.getStreamMaxVolume(AudioManager.STREAM_ALARM) * 6 / 10
        try {
            if (audio.getStreamVolume(AudioManager.STREAM_ALARM) < floor) {
                audio.setStreamVolume(AudioManager.STREAM_ALARM, floor, 0)
            }
        } catch (e: SecurityException) {
            Log.w("GoalAlarm", "Do Not Disturb blocked the volume change", e)
        }
    }

    private fun note(phase: Phase): Notification {
        val open = PendingIntent.getActivity(
            this, 4, Intent(this, AlarmActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE,
        )
        val skip = PendingIntent.getService(
            this, 5, Intent(this, AlarmService::class.java).setAction(ACTION_SKIP), PendingIntent.FLAG_IMMUTABLE,
        )
        val ringing = phase == Phase.RINGING
        return Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_alarm)
            .setContentTitle(if (ringing) "Time to type your goal" else "Session in progress")
            .setContentText(if (ringing) "Tap to type it and turn the alarm off" else "Keep typing to turn the alarm off")
            .setCategory(Notification.CATEGORY_ALARM)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setOngoing(true)
            .setOnlyAlertOnce(!ringing)
            .setContentIntent(open)
            .apply {
                if (ringing) {
                    setFullScreenIntent(open, true)
                    addAction(Notification.Action.Builder(null, "Turn off now", skip).build())
                    addAction(Notification.Action.Builder(null, "Type goal", open).build())
                }
                if (Build.VERSION.SDK_INT >= 31) setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
            }
            .build()
    }

    override fun onDestroy() {
        handler.removeCallbacks(ticker)
        stopSound()
        if (savedVolume >= 0) try {
            audio.setStreamVolume(AudioManager.STREAM_ALARM, savedVolume, 0)
        } catch (e: SecurityException) {
            Log.w("GoalAlarm", "Could not restore alarm volume", e)
        }
        wake?.let { if (it.isHeld) it.release() }
        Live.machine = null
        Live.onChange = null
        super.onDestroy()
    }

    companion object {
        const val EXTRA_ATTEMPT = "attempt"
        const val EXTRA_AT = "at"
        const val ACTION_SKIP = "com.goalalarm.app.SKIP"
        const val CHANNEL = "alarm_popup"
        private const val NOTE_ID = 1

        fun createChannel(ctx: Context) {
            val notes = ctx.getSystemService(NotificationManager::class.java)
            notes.deleteNotificationChannel("alarm") // v1.0 channel, too quiet to pop up reliably.
            notes.createNotificationChannel(
                NotificationChannel(CHANNEL, "Goal alarms", NotificationManager.IMPORTANCE_HIGH).apply {
                    setSound(null, null) // The service plays the alarm itself.
                    enableVibration(true)
                    lockscreenVisibility = Notification.VISIBILITY_PUBLIC
                }
            )
        }
    }
}
