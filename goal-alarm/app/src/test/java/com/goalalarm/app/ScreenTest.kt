package com.goalalarm.app

import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.ViewRootForTest
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import java.io.File
import org.junit.After
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Drives the real screens and saves pictures to app/build/screens. */
@RunWith(RobolectricTestRunner::class)
class ScreenTest {
    @get:Rule val rule = createComposeRule()
    private val goal = "I run a \$20k/month studio"

    @After fun tearDown() { Live.machine = null }

    private fun shot(name: String) {
        val f = File("build/screens/$name.png").apply { parentFile!!.mkdirs() }
        rule.waitForIdle()
        val view = (rule.onRoot().fetchSemanticsNode().root as ViewRootForTest).view
        val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        rule.runOnUiThread { view.draw(Canvas(bitmap)) }
        f.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test fun alarmFlow() {
        Live.machine = SessionMachine(goal, 3, 0, false, android.os.SystemClock.elapsedRealtime())
        Live.publish()
        rule.setContent { val s by Live.ui.collectAsState(); AppTheme { AlarmScreen(s!!, "Next alarm at 5:00 PM") {} } }
        shot("1-ringing")
        rule.onNodeWithText("Type my goal").performClick()
        val field = rule.onNodeWithTag("goal")
        field.performTextInput(goal)
        rule.onNodeWithText("No pasting. Type it word by word.").assertExists()
        assertEquals(0, Live.machine!!.reps)
        repeat(2) { goal.split(" ").forEachIndexed { i, w -> field.performTextInput(if (i == 0) w else " $w") } }
        assertEquals(2, Live.machine!!.reps)
        field.performTextInput("I")
        field.performTextInput(" run")
        shot("2-typing")
        goal.split(" ").drop(2).forEach { field.performTextInput(" $it") }
        shot("3-ok")
        rule.onNodeWithText("OK, turn off alarm").performClick()
        rule.onNodeWithText("Alarm off").assertExists()
        assertEquals(Phase.COMPLETED, Live.machine!!.phase)
    }

    @Test fun oneTapTurnsItOff() {
        Live.machine = SessionMachine(goal, 3, 0, false, android.os.SystemClock.elapsedRealtime())
        Live.publish()
        rule.setContent { val s by Live.ui.collectAsState(); AppTheme { AlarmScreen(s!!, null) {} } }
        rule.onNodeWithText("Turn off now").performClick()
        assertEquals(Phase.SKIPPED, Live.machine!!.phase)
    }

    private fun home(goal: String, needs: List<Need>) = HomeState(
        goal, true, Schedule(), System.currentTimeMillis() + 6_000_000,
        List(2) { Session(System.currentTimeMillis(), System.currentTimeMillis(), 5, "COMPLETED") }, needs,
    )

    @Test fun homeScreen() {
        rule.setContent { AppTheme { MainScreen(home(goal, listOf(Need("Let it appear on top", "Opens the pop-up even while you use another app.") {})), { _, _, _ -> }, {}, {}, {}) } }
        shot("4-permission")
        rule.onNodeWithText("Not now").performClick()
        shot("5-home")
    }

    @Test fun setupScreen() {
        var saved = ""
        var times = 0
        rule.setContent { AppTheme { MainScreen(home("", emptyList()), { g, _, n -> saved = g; times = n }, {}, {}, {}) } }
        rule.onNodeWithText("Save and turn on").assertIsNotEnabled()
        rule.onNode(hasSetTextAction()).performTextInput(goal)
        rule.onAllNodesWithText("+")[2].performScrollTo().performClick()
        shot("6-setup")
        rule.onNodeWithText("Save and turn on").performScrollTo().performClick()
        assertEquals(goal, saved)
        assertEquals(4, times)
    }
}
