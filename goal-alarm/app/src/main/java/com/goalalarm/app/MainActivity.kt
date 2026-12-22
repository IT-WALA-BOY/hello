package com.goalalarm.app

import android.Manifest
import android.annotation.SuppressLint
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.text.format.DateUtils
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.delay

class Need(val title: String, val why: String, val fix: () -> Unit)

data class HomeState(
    val goal: String, val enabled: Boolean, val schedule: Schedule, val nextAt: Long,
    val history: List<Session>, val needs: List<Need>, val reps: Int = SessionMachine.DEFAULT_REPS,
)

class MainActivity : ComponentActivity() {
    private var state by mutableStateOf<HomeState?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        AlarmService.createChannel(this)
        setContent {
            AppTheme {
                state?.let { s ->
                    MainScreen(
                        s,
                        onSave = { goal, schedule, reps ->
                            Store.get(this).also { it.goal = goal; it.reps = reps; it.schedule = schedule; it.enabled = true }
                            Scheduler.scheduleNextSlot(this)
                            refresh()
                        },
                        onEnabled = { on ->
                            Store.get(this).enabled = on
                            Scheduler.scheduleNextSlot(this)
                            refresh()
                        },
                        onTest = { Scheduler.scheduleTest(this, 10_000) },
                        refresh = ::refresh,
                    )
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        if (Live.machine != null) startActivity(Intent(this, AlarmActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        else Scheduler.restore(this)
        refresh()
    }

    private fun refresh() {
        val s = Store.get(this)
        state = HomeState(s.goal, s.enabled, s.schedule, s.nextAt, s.history(), needs(), s.reps)
    }

    private fun open(action: String, withPackage: Boolean = true) {
        val pkg = Uri.parse("package:$packageName")
        try {
            startActivity(if (withPackage) Intent(action, pkg) else Intent(action))
        } catch (e: android.content.ActivityNotFoundException) {
            startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, pkg))
        }
    }

    @SuppressLint("BatteryLife")
    private fun needs() = buildList {
        val notes = getSystemService(NotificationManager::class.java)
        if (!notes.areNotificationsEnabled()) add(Need("Allow notifications", "Without this, the alarm rings but nothing shows on your screen.") {
            if (Build.VERSION.SDK_INT >= 33 && !getPreferences(Context.MODE_PRIVATE).getBoolean("asked", false)) {
                getPreferences(Context.MODE_PRIVATE).edit().putBoolean("asked", true).apply()
                requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
            } else startActivity(
                Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, packageName)
            )
        })
        else if ((notes.getNotificationChannel(AlarmService.CHANNEL)?.importance ?: 4) < NotificationManager.IMPORTANCE_HIGH) add(
            Need("Turn alarm pop-ups back on", "Set Goal alarms to Alert and allow pop-ups.") {
                startActivity(Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS)
                    .putExtra(Settings.EXTRA_APP_PACKAGE, packageName).putExtra(Settings.EXTRA_CHANNEL_ID, AlarmService.CHANNEL))
            })
        if (Build.VERSION.SDK_INT >= 31 && !Scheduler.canSchedule(this@MainActivity)) add(
            Need("Allow alarms", "Without this nothing can ring.") { open(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM) })
        if (Build.VERSION.SDK_INT >= 34 && !notes.canUseFullScreenIntent()) add(
            Need("Allow full screen alarms", "Shows the alarm over your lock screen.") {
                open(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT)
            })
        if (!Settings.canDrawOverlays(this@MainActivity)) add(
            Need("Let it appear on top", "Opens the pop-up even while you use another app.") {
                open(Settings.ACTION_MANAGE_OVERLAY_PERMISSION)
            })
        if (!getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(packageName)) add(
            Need("Turn off battery saving for this app", "Stops Samsung from putting the alarm to sleep.") {
                open(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS)
            })
    }
}

@Composable
fun MainScreen(
    s: HomeState, onSave: (String, Schedule, Int) -> Unit, onEnabled: (Boolean) -> Unit,
    onTest: () -> Unit, refresh: () -> Unit,
) {
    var screen by remember { mutableStateOf("home") }
    var skipped by remember { mutableStateOf(emptySet<String>()) }
    val need = s.needs.firstOrNull { it.title !in skipped }
    BackHandler(enabled = screen != "home") { screen = "home" }
    when {
        s.goal.isBlank() || screen == "edit" -> Edit(s) { g, sch, reps -> onSave(g, sch, reps); screen = "home" }
        need != null -> Permission(need) { skipped = skipped + need.title }
        screen == "history" -> History(s.history) { screen = "home" }
        else -> Home(s, onEnabled, onTest, refresh, { screen = "edit" }, { screen = "history" })
    }
}

@Composable
private fun muted() = MaterialTheme.colorScheme.onSurfaceVariant

@Composable
private fun Permission(need: Need, skip: () -> Unit) = Column(Modifier.fillMaxSize().padding(24.dp)) {
    Column(Modifier.weight(1f), Arrangement.Center) {
        Text("Make sure it always shows up", color = muted())
        Text(need.title, Modifier.padding(vertical = 12.dp), fontSize = 32.sp, lineHeight = 40.sp, fontWeight = FontWeight.Bold)
        Text(need.why, color = muted())
    }
    BigButton("Allow", onClick = need.fix)
    TextButton(skip, Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text("Not now") }
}

@Composable
private fun Home(
    s: HomeState, onEnabled: (Boolean) -> Unit, onTest: () -> Unit, refresh: () -> Unit,
    edit: () -> Unit, history: () -> Unit,
) {
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    var testAt by remember { mutableLongStateOf(0L) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(1000)
            now = System.currentTimeMillis()
            if (s.nextAt in 1 until now) refresh()
        }
    }
    val zone = ZoneId.systemDefault()
    val done = s.history.filter { it.status == Phase.COMPLETED.name }
    val today = done.count { Instant.ofEpochMilli(it.finishedAt).atZone(zone).toLocalDate() == LocalDate.now() }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Goal Alarm", Modifier.weight(1f), color = muted())
            Switch(s.enabled, onEnabled)
        }
        Spacer(Modifier.height(24.dp))
        Text(s.goal, fontSize = 32.sp, lineHeight = 40.sp, fontWeight = FontWeight.Bold)
        TextButton(edit, contentPadding = PaddingValues(0.dp)) { Text("Edit goal, times and typing") }
        Spacer(Modifier.height(20.dp))
        if (s.enabled && s.nextAt > 0) {
            val left = (s.nextAt - now).coerceAtLeast(0) / 1000
            Text("Next alarm in", color = muted())
            Text(
                "%d:%02d:%02d".format(left / 3600, left / 60 % 60, left % 60),
                fontSize = 52.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary,
            )
        } else Text("Alarms are off", fontSize = 24.sp, color = muted())
        Spacer(Modifier.height(20.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(32.dp)) {
            Stat("$today", "done today")
            Stat("${streak(done.map { it.finishedAt }, LocalDate.now(), zone)}", "day streak")
        }
        if (s.needs.isNotEmpty()) {
            Spacer(Modifier.height(28.dp))
            Text("Finish setup so it always rings", fontWeight = FontWeight.SemiBold, fontSize = 18.sp)
            s.needs.forEach { n ->
                Surface(n.fix, Modifier.fillMaxWidth().padding(top = 8.dp), shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant) {
                    Column(Modifier.padding(16.dp)) {
                        Text(n.title, color = MaterialTheme.colorScheme.onSurface, fontWeight = FontWeight.Medium)
                        Text(n.why, color = muted(), fontSize = 14.sp)
                    }
                }
            }
        }
        Spacer(Modifier.height(28.dp))
        val wait = (testAt - now + 999) / 1000
        OutlinedButton(
            { now = System.currentTimeMillis(); testAt = now + 10_000; onTest() },
            Modifier.fillMaxWidth().heightIn(min = 52.dp), enabled = wait <= 0, shape = RoundedCornerShape(16.dp),
        ) { Text(if (wait > 0) "Rings in $wait. Lock your phone." else "Test the alarm in 10 seconds") }
        TextButton(history, Modifier.fillMaxWidth()) { Text("History") }
    }
}

@Composable
private fun Stat(value: String, label: String) = Column {
    Text(value, fontSize = 26.sp, fontWeight = FontWeight.Bold)
    Text(label, color = muted(), fontSize = 14.sp)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Edit(s: HomeState, save: (String, Schedule, Int) -> Unit) {
    var goal by remember { mutableStateOf(s.goal) }
    var sch by remember { mutableStateOf(s.schedule) }
    var reps by remember { mutableIntStateOf(s.reps) }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp)) {
        Text("What's your goal?", fontSize = 32.sp, fontWeight = FontWeight.Bold)
        Text("Write it as if you already have it. You'll type this every time.", Modifier.padding(top = 8.dp), color = muted())
        OutlinedTextField(
            goal, { goal = it.replace('\n', ' ').take(GoalText.MAX_CHARS) },
            Modifier.fillMaxWidth().padding(top = 20.dp), minLines = 3,
            placeholder = { Text("I run a \$20k a month studio") },
            supportingText = { Text("At least ${GoalText.MIN_WORDS} words. ${goal.length}/${GoalText.MAX_CHARS}") },
        )
        Spacer(Modifier.height(20.dp))
        Stepper("First alarm", time(sch.startMin)) { sch = sch.copy(startMin = (sch.startMin + it * 30 + 1440) % 1440) }
        Stepper("No alarms after", time(sch.endMin)) { sch = sch.copy(endMin = (sch.endMin + it * 30 + 1440) % 1440) }
        Stepper("Type it to turn off", if (reps == 1) "1 time" else "$reps times") {
            reps = (reps + it).coerceIn(1, SessionMachine.MAX_REPS)
        }
        Text("Ring every", Modifier.padding(top = 12.dp))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(1, 2, 3, 4).forEach { h ->
                FilterChip(sch.intervalMin == h * 60, { sch = sch.copy(intervalMin = h * 60) }, { Text(if (h == 1) "1 hour" else "$h hours") })
            }
        }
        Text("Rings at " + sch.slots().joinToString(", ") { time(it) }, Modifier.padding(vertical = 16.dp), color = muted())
        BigButton("Save and turn on", GoalText.isValid(goal)) { save(goal.trim(), sch, reps) }
    }
}

@Composable
private fun Stepper(label: String, value: String, step: (Int) -> Unit) =
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f))
        TextButton({ step(-1) }) { Text("−", fontSize = 24.sp) }
        Text(value, fontWeight = FontWeight.SemiBold)
        TextButton({ step(1) }) { Text("+", fontSize = 24.sp) }
    }

private fun time(min: Int): String {
    val h = min / 60 % 24
    return "%d:%02d %s".format(if (h % 12 == 0) 12 else h % 12, min % 60, if (h < 12) "am" else "pm")
}

@Composable
private fun History(items: List<Session>, back: () -> Unit) = Column(Modifier.fillMaxSize().padding(24.dp)) {
    TextButton(back, contentPadding = PaddingValues(0.dp)) { Text("Back") }
    Text("History", fontSize = 32.sp, fontWeight = FontWeight.Bold)
    if (items.isEmpty()) Text("Your sessions show up here after the first alarm.", Modifier.padding(top = 12.dp), color = muted())
    LazyColumn(Modifier.padding(top = 12.dp)) {
        items(items) { i ->
            Row(Modifier.fillMaxWidth().padding(vertical = 12.dp)) {
                Text(DateUtils.formatDateTime(androidx.compose.ui.platform.LocalContext.current, i.scheduledAt,
                    DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_TIME or DateUtils.FORMAT_ABBREV_ALL), Modifier.weight(1f))
                val ok = i.status == Phase.COMPLETED.name
                Text(if (ok) "Done, ${i.reps}x" else i.status.lowercase().replaceFirstChar { it.uppercase() },
                    color = if (ok) MaterialTheme.colorScheme.primary else muted())
            }
        }
    }
}
