package com.goalalarm.app

import android.app.AlarmManager
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import java.time.Duration
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ServiceController

@RunWith(RobolectricTestRunner::class)
class AlarmFlowTest {
    private val ctx: Context = ApplicationProvider.getApplicationContext()
    private lateinit var store: Store
    private var service: ServiceController<AlarmService>? = null

    @Before fun setUp() {
        org.robolectric.shadows.ShadowAlarmManager.setCanScheduleExactAlarms(true)
        Store::class.java.getDeclaredField("instance").apply { isAccessible = true }.set(null, null)
        Live.machine = null
        store = Store.get(ctx)
        store.goal = "I run a studio"
        store.enabled = true
    }
    @After fun tearDown() { service?.destroy() }

    private fun alarms() = shadowOf(ctx.getSystemService(AlarmManager::class.java)).scheduledAlarms
    private fun advance(ms: Long) = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms))

    /** Delivers the alarm to the receiver and runs the service it asks for. */
    private fun fire(test: Boolean = false) {
        AlarmReceiver().onReceive(ctx, Intent().putExtra(Scheduler.EXTRA_TEST, test))
        val i = shadowOf(ctx as android.app.Application).nextStartedService
        assertEquals(AlarmService::class.java.name, i.component!!.className)
        service = Robolectric.buildService(AlarmService::class.java, i).create().startCommand(0, 1)
        advance(300)
    }

    @Test fun completingASessionRecordsItAndKeepsTheChain() {
        Scheduler.scheduleNextSlot(ctx)
        assertNotNull(alarms().single().alarmClockInfo)
        fire()
        assertEquals("next slot is queued while ringing", 1, alarms().size)
        val note = shadowOf(ctx.getSystemService(NotificationManager::class.java)).allNotifications.single()
        assertNotNull(note.fullScreenIntent)
        assertEquals("Type goal to turn off", note.actions.single().title)
        val notes = ctx.getSystemService(NotificationManager::class.java)
        assertEquals(NotificationManager.IMPORTANCE_HIGH, notes.getNotificationChannel(note.channelId).importance)
        notes.cancelAll()
        advance(6000)
        assertEquals("a swiped notification comes back", 1, notes.activeNotifications.size)
        assertNotEquals(0L, store.liveSince)

        Live.act { start(it) }
        repeat(2) { Live.act { rep(it) } }
        Live.act { confirm() }
        assertEquals(Phase.TYPING, Live.ui.value!!.phase)
        Live.act { rep(it) }
        Live.act { confirm() }
        assertEquals(Phase.COMPLETED, Live.ui.value!!.phase)
        assertNull(Live.machine)
        assertEquals(0L, store.liveSince)
        assertEquals(listOf("COMPLETED" to 3), store.history().map { it.status to it.reps })
        assertEquals(1, alarms().size)
    }

    @Test fun ignoringRingsOnceMoreThenCountsAsMissed() {
        fire()
        advance(301_000)
        assertEquals(Phase.RETRY_LATER, Live.ui.value!!.phase)
        assertEquals(1, store.nextAttempt)
        assertTrue(store.history().isEmpty())
        service!!.destroy()
        fire()
        assertEquals("slot after the retry is a normal one", 0, store.nextAttempt)
        advance(301_000)
        assertEquals("MISSED", store.history().single().status)
    }

    @Test fun testAlarmLeavesHistoryAlone() {
        fire(test = true)
        Live.act { skip() }
        assertTrue(store.history().isEmpty())
        assertEquals(0L, store.liveSince)
    }

    @Test fun rebootDuringSessionRingsAgain() {
        store.liveSince = 123
        SystemReceiver().onReceive(ctx, Intent(Intent.ACTION_BOOT_COMPLETED))
        assertEquals(1, store.nextAttempt)
        assertTrue(store.nextAt - System.currentTimeMillis() in 1..60_000)
        assertEquals(1, alarms().size)
    }

    @Test fun turningOffCancels() {
        Scheduler.scheduleNextSlot(ctx)
        store.enabled = false
        Scheduler.scheduleNextSlot(ctx)
        assertTrue(alarms().isEmpty())
    }
}
