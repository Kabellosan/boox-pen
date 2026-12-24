package io.github.kabellosan.penkeyboard

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Color
import android.graphics.Typeface
import android.os.BatteryManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.format.DateFormat
import android.view.Gravity
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.view.doOnLayout
import java.util.Date

/**
 * Pen Home (test): a home screen that is a sheet of paper. The time and battery
 * sit at the top; writing an app or action name runs it, as in command mode.
 * "Boox" opens Boox's own home screen (Library, Notes, Apps).
 *
 * A bare first version, to learn whether the Go 7 lets it be Home at all:
 * whether the Home button and gesture land here and whether it lasts a restart.
 */
class HomeActivity : Activity(), InkView.Listener {

    private val main = Handler(Looper.getMainLooper())
    private lateinit var recognizer: Recognizer
    private var matcher: AppMatcher? = null
    private lateinit var shortcuts: Shortcuts
    private lateinit var clock: TextView
    private lateinit var date: TextView
    private lateinit var status: TextView
    private lateinit var ink: InkView
    private lateinit var choices: LinearLayout

    private val pauseMs = 700L
    private val recognizeRunnable = Runnable { recognize() }

    // E-ink: redraw the clock once a minute, only while Home shows.
    private val tick = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = showTime()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        recognizer = Recognizer()
        recognizer.downloadAll()
        shortcuts = Shortcuts(this)

        val dp = resources.displayMetrics.density
        val pad = (20 * dp).toInt()
        clock = TextView(this).apply {
            textSize = 56f
            setTextColor(Color.BLACK)
            typeface = Typeface.create("serif", Typeface.NORMAL)
        }
        date = TextView(this).apply {
            textSize = 18f
            setTextColor(Color.BLACK)
        }
        status = TextView(this).apply {
            textSize = 18f
            setTextColor(Color.DKGRAY)
            setPadding(pad, pad / 2, pad, pad / 4)
        }
        ink = InkView(this, this)
        choices = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

        setContentView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.WHITE)
            addView(LinearLayout(this@HomeActivity).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(pad, pad, 0, 0)
                addView(LinearLayout(this@HomeActivity).apply {
                    orientation = LinearLayout.VERTICAL
                    addView(clock)
                    addView(date)
                }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
                // Always in sight: the way back to Pen Keyboard's setup.
                addView(button("Settings") { openSettings() },
                    LinearLayout.LayoutParams(WRAP_CONTENT, (56 * dp).toInt()).apply { gravity = Gravity.TOP })
            }, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
            addView(status, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
            addView(ink, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
            addView(choices, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        })
        PenButtonProbe.record(this, "Pen Home: opened")
    }

    override fun onResume() {
        super.onResume()
        // Read the app list afresh each time: apps come, go and get frozen.
        matcher = AppMatcher(this)
        registerReceiver(tick, IntentFilter(Intent.ACTION_TIME_TICK))
        showTime()
        reset()
        ink.doOnLayout { ink.startPen() }
    }

    override fun onPause() {
        main.removeCallbacks(recognizeRunnable)
        ink.stopPen()
        unregisterReceiver(tick)
        super.onPause()
    }

    override fun onDestroy() {
        recognizer.close()
        super.onDestroy()
    }

    /** Home has nowhere to go back to. */
    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {}

    private fun showTime() {
        val now = Date()
        clock.text = DateFormat.getTimeFormat(this).format(now)
        val battery = registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val level = battery?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = battery?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
        val percent = if (level >= 0 && scale > 0) "  ·  ${level * 100 / scale}%" else ""
        date.text = DateFormat.format("EEEE d MMMM", now).toString() + percent
    }

    // ── Pen events ──────────────────────────────────────────────────

    override fun onStrokeStart() {
        main.removeCallbacks(recognizeRunnable)
    }

    override fun onStrokeEnd() {
        main.removeCallbacks(recognizeRunnable)
        main.postDelayed(recognizeRunnable, pauseMs)
    }

    override fun onErase(path: Stroke, durationMs: Long) {
        main.removeCallbacks(recognizeRunnable)
        if (ink.strokes.isEmpty()) { reset(); return }
        ink.eraseAlong(path)
        if (ink.strokes.isNotEmpty()) main.postDelayed(recognizeRunnable, pauseMs)
    }

    private fun recognize() {
        val strokes = ink.strokes.toList()
        if (strokes.isEmpty()) return
        shortcuts.matchGesture(strokes)?.first?.action?.let {
            ink.clear()
            runCommand(Command(it.label(packageManager), it))
            return
        }
        val w = ink.width.toFloat()
        val h = ink.height.toFloat()
        val results = HashMap<String, List<String>>()
        for (lang in recognizer.languages) {
            recognizer.recognize(lang, strokes, w, h, "") { candidates ->
                results[lang] = candidates
                if (results.size == recognizer.languages.size) showMatches(results)
            }
        }
    }

    private fun showMatches(results: Map<String, List<String>>) {
        val lists = listOf("en", "da").mapNotNull { results[it] }
        val texts = (0 until (lists.maxOfOrNull { it.size } ?: 0))
            .flatMap { i -> lists.mapNotNull { it.getOrNull(i) } }
            .distinct()
        ink.clear()
        choices.removeAllViews()
        val read = texts.firstOrNull().orEmpty()

        if (texts.take(3).any { AppMatcher.norm(it) in BOOX_WORDS }) { openBoox(); return }
        if (texts.take(3).any { AppMatcher.norm(it) in SETTINGS_WORDS }) { openSettings(); return }

        val apps = matcher ?: AppMatcher(this).also { matcher = it }
        // Home is already here: leave the Home action out.
        val matches = Commands.match(texts, apps, packageManager).filter { it.first.action != Action.HOME }
        PenButtonProbe.record(this, "Pen Home: read \"$read\", " +
            (matches.firstOrNull()?.let { "best ${it.first.label} (${it.second})" } ?: "nothing matched"))
        if (matches.isEmpty()) {
            status.text = if (read.isEmpty()) "Couldn't read that, try again" else "\"$read\": no app or command"
            return
        }
        val sure = matches.filter { it.second >= AppMatcher.PREFIX }.map { it.first }.distinctBy { it.action }
        if (sure.size == 1) { runCommand(sure[0]); return }
        status.text = "\"$read\": pick one"
        val dp = resources.displayMetrics.density
        for ((command, _) in matches.distinctBy { it.first.action }.take(4)) {
            choices.addView(button(command.label) { runCommand(command) },
                LinearLayout.LayoutParams(MATCH_PARENT, (56 * dp).toInt()))
        }
    }

    private fun runCommand(command: Command) {
        val helper = PenButtonProbe.instance
        val action = command.action
        PenButtonProbe.record(this, "Pen Home: ${command.label}")
        when {
            action == Action.NONE || action == Action.HOME || action == Action.BACK -> reset()
            action == Action.QUICK_NOTE -> BooxTools.openQuickNote(this)
            action == Action.PEN_PAD -> startActivity(Intent(this, PenPadActivity::class.java))
            action in Action.GLOBAL -> if (helper?.globalAction(action) != true) needHelper()
            BooxTools.isTool(action) -> BooxTools.run(this, action)
            else -> action.app?.let { open(it) } ?: run { status.text = "${command.label} doesn't work from Home yet" }
        }
    }

    private fun open(component: android.content.ComponentName) {
        if (FrozenApps.isFrozen(packageManager, component.packageName)) {
            val helper = PenButtonProbe.instance
            if (helper != null) helper.unfreezeAndOpen(component)
            else status.text = "${FrozenApps.label(packageManager, component.packageName)} is frozen: write Boox and tap it there"
            return
        }
        try {
            startActivity(Action.launchIntent(component))
        } catch (e: Exception) {
            status.text = "Couldn't open that app"
        }
    }

    private fun openBoox() {
        try {
            startActivity(BooxHome.intent(this))
        } catch (e: Exception) {
            status.text = "Couldn't find Boox's home screen"
        }
    }

    private fun openSettings() {
        startActivity(Intent(this, SetupActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    private fun needHelper() {
        status.text = "That needs Pen Keyboard helper on (Accessibility settings)"
    }

    private fun reset() {
        main.removeCallbacks(recognizeRunnable)
        ink.clear()
        choices.removeAllViews()
        status.text = "Write an app name, an action, Boox or Settings"
    }

    private fun button(label: String, onClick: () -> Unit) = TextView(this).apply {
        text = label
        textSize = 20f
        gravity = Gravity.CENTER_VERTICAL
        setTextColor(Color.BLACK)
        val pad = (20 * resources.displayMetrics.density).toInt()
        setPadding(pad, 0, pad, 0)
        setBackgroundResource(android.R.drawable.list_selector_background)
        setOnClickListener { onClick() }
    }

    companion object {
        /** Written words that open Boox's own home (Library, Notes, Apps). */
        private val BOOX_WORDS = setOf("boox", "box", "library", "bibliotek", "apps")
        /** Written words that open Pen Keyboard's setup. */
        private val SETTINGS_WORDS = setOf("settings", "setup", "indstillinger", "pen keyboard", "penkeyboard", "keyboard")
    }
}
