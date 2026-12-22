package com.goalalarm.app

import android.content.Intent
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalTextToolbar
import androidx.compose.ui.platform.TextToolbar
import androidx.compose.ui.platform.TextToolbarStatus
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.util.Date
import kotlinx.coroutines.delay

class AlarmActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        setContent {
            BackHandler(enabled = Live.machine != null) {} // Back is not a way out.
            val snap by Live.ui.collectAsState()
            AppTheme { snap?.let { AlarmScreen(it, nextAlarmText()) { finishAndRemoveTask() } } }
        }
    }

    override fun onStart() {
        super.onStart()
        if (Live.ui.value == null) { // Reopened after the process died: nothing to show here.
            startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            finishAndRemoveTask()
        }
    }

    private fun nextAlarmText(): String? = Store.get(this).nextAt.takeIf { it > 0 }
        ?.let { "Next alarm at " + android.text.format.DateFormat.getTimeFormat(this).format(Date(it)) }

    override fun onStop() {
        super.onStop()
        if (isChangingConfigurations) return
        if (Live.machine == null) finishAndRemoveTask() else Live.act { leave(it) }
    }
}

@Composable
fun AlarmScreen(s: Snapshot, next: String?, close: () -> Unit) {
    Column(Modifier.fillMaxSize().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        when (s.phase) {
            Phase.RINGING -> Ringing(s)
            Phase.TYPING -> if (s.reps >= s.target) Typed(s) else Typing(s)
            else -> Finished(s, next, close)
        }
    }
}

@Composable
private fun ColumnScope.Ringing(s: Snapshot) {
    Column(
        Modifier.weight(1f).verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(s.goal, fontSize = 34.sp, lineHeight = 42.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
        Spacer(Modifier.height(20.dp))
        Text(
            if (s.reps > 0) "${s.target - s.reps} more to go." else "Type it. See yourself already having it.",
            color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center,
        )
    }
    BigButton(if (s.reps > 0) "Keep going" else "Type my goal") { Live.act { start(it) } }
    Spacer(Modifier.height(8.dp))
    EmergencyExit()
}

@Composable
private fun EmergencyExit() {
    var held by remember { mutableStateOf(false) }
    var left by remember { mutableIntStateOf(10) }
    LaunchedEffect(held) {
        left = 10
        if (held) {
            while (left > 0) { delay(1000); left-- }
            Live.act { skip() }
        }
    }
    Box(
        Modifier.fillMaxWidth().heightIn(min = 48.dp).pointerInput(Unit) {
            awaitEachGesture {
                awaitFirstDown()
                held = true
                waitForUpOrCancellation()
                held = false
            }
        },
        contentAlignment = Alignment.Center,
    ) {
        Text(
            if (held) "Keep holding: $left" else "Emergency: hold 10 seconds to skip",
            color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 14.sp,
        )
    }
}

private object NoToolbar : TextToolbar {
    override val status = TextToolbarStatus.Hidden
    override fun hide() = Unit
    override fun showMenu(
        rect: Rect, onCopyRequested: (() -> Unit)?, onPasteRequested: (() -> Unit)?,
        onCutRequested: (() -> Unit)?, onSelectAllRequested: (() -> Unit)?,
    ) = Unit
}

@Composable
private fun ColumnScope.Typing(s: Snapshot) {
    var text by remember { mutableStateOf(TextFieldValue()) }
    var pasted by remember { mutableStateOf(false) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }

    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Bottom) {
        Text("${s.reps} of ${s.target}", Modifier.weight(1f), fontSize = 48.sp, fontWeight = FontWeight.Bold)
        Text("typed", fontSize = 20.sp, color = MaterialTheme.colorScheme.primary)
    }
    LinearProgressIndicator(
        progress = { s.reps.toFloat() / s.target },
        modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp),
    )
    Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
        Text(s.goal, fontSize = 22.sp, lineHeight = 30.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(16.dp))
        CompositionLocalProvider(LocalTextToolbar provides NoToolbar) {
            OutlinedTextField(
                value = text,
                onValueChange = { new ->
                    if (GoalText.isPaste(text.text, new.text)) {
                        pasted = true
                    } else {
                        if (new.text != text.text) { pasted = false; Live.act { input(it) } }
                        if (GoalText.matches(new.text, s.goal)) {
                            text = TextFieldValue()
                            Live.act { rep(it) }
                        } else text = new
                    }
                },
                modifier = Modifier.fillMaxWidth().focusRequester(focus).testTag("goal"),
                label = { Text("Type your goal") },
                textStyle = LocalTextStyle.current.copy(fontSize = 22.sp, lineHeight = 30.sp),
                keyboardOptions = KeyboardOptions(autoCorrectEnabled = false),
                minLines = 2,
            )
        }
        Text(
            when {
                pasted -> "No pasting. Type it word by word."
                else -> "It clears each time you get it right. Stop for 20 seconds and the alarm rings again."
            },
            Modifier.padding(top = 8.dp), fontSize = 14.sp,
            color = if (pasted) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun ColumnScope.Typed(s: Snapshot) {
    Column(Modifier.weight(1f), Arrangement.Center, Alignment.CenterHorizontally) {
        Text(s.goal, fontSize = 34.sp, lineHeight = 42.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
        Spacer(Modifier.height(20.dp))
        Text(
            if (s.target == 1) "Typed once. You're done." else "Typed ${s.target} times. You're done.",
            color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center,
        )
    }
    BigButton("OK, turn off alarm") { Live.act { confirm() } }
}

@Composable
private fun ColumnScope.Finished(s: Snapshot, next: String?, close: () -> Unit) {
    val (title, body) = when (s.phase) {
        Phase.COMPLETED -> "Alarm off" to "Hold the picture for a moment: you already have it."
        Phase.RETRY_LATER -> "Not started" to "It will ring once more in 10 minutes."
        Phase.SKIPPED -> "Skipped" to "Logged as skipped."
        else -> "Missed" to "No session this time."
    }
    Column(Modifier.weight(1f), Arrangement.Center, Alignment.CenterHorizontally) {
        Text(title, fontSize = 34.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
        Spacer(Modifier.height(12.dp))
        Text(body, textAlign = TextAlign.Center, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (s.isTest) Text("This was a test, so it isn't in your history.", Modifier.padding(top = 12.dp), textAlign = TextAlign.Center)
        else if (next != null) Text(next, Modifier.padding(top = 12.dp))
    }
    BigButton("Close", onClick = close)
}
