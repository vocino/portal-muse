package com.vocino.embercharm

import android.Manifest
import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.text.InputType
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.View
import android.graphics.Paint
import android.media.AudioManager
import android.view.GestureDetector
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.inputmethod.EditorInfo
import android.media.ToneGenerator
import android.view.LayoutInflater
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale
import kotlin.math.sqrt

class MainActivity : Activity() {

    enum class VoiceState {
        IDLE, LISTENING, THINKING, SPEAKING, DONE,
        ERROR, MUTED, RECORDING, NIGHT, UPDATING, OFFLINE, PAIRING
    }

    private val ui = Handler(Looper.getMainLooper())
    private var state = VoiceState.IDLE
    private var demoLevel: Float? = null
    private var returnToIdle: Runnable? = null
    private var recordStartAt = 0L
    private var recordPausedAt = 0L
    private var recordTick: Runnable? = null
    private var activeCard: String? = null
    private var photoGen = 0
    private var timerEndsAt = 0L
    private var timerRemainingMs = 0L
    private var timerLabel = ""
    private var timerPaused = false
    private var timerTick: Runnable? = null
    private val tasks = mutableListOf<Pair<String, String>>()
    private var pairCode = "482916"
    private lateinit var settings: LucySettings
    private var connection = ConnectionStatus()
    private var pairLink: PairStatus? = null
    private var showToken = false
    private var speaker: Speaker? = null
    private var lucy: LucyLink? = null
    private var micFeed: MicFeed? = null
    private var lucyWake: LucyWake? = null
    private var inCall = false
    private var lastCaption = ""
    private var lucyVideo: LucyVideo? = null
    private var videoSurface: android.view.Surface? = null
    private var videoWanted = false

    private val clockTick = object : Runnable {
        override fun run() {
            tickClock()
            ui.postDelayed(this, 1000)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Desk device on mains power: the screen is the presence. Doze
        // would blank Lucy mid-day; night dimming is a visual state,
        // not screen-off.
        window.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        setContentView(R.layout.activity_main)
        settings = LucySettings(this)
        speaker = Speaker(this)
        startLucyLink()
        startMicFeed()
        startLucyWake()
        wireVideoSurface()
        hideSystemBars()
        setVolumeControlStream(android.media.AudioManager.STREAM_MUSIC)
        wireOrbGestures()
        renderIdle()
        tickClock()
        handleStateIntent(intent)
        renderConnection()
        // Cold start with no lab keys routes through setup; installs that
        // were paired before setup existed go straight home via SetupFacts.
        if (!hasLabKeys(intent)) routeSetup()
    }

    private fun wireOrbGestures() {
        val orb = findViewById<LucyOrbView>(R.id.orb)
        val taps = GestureDetector(this, object : GestureDetector.SimpleOnGestureListener() {
            override fun onDown(e: MotionEvent): Boolean {
                return true
            }
            override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
                // Tap to ask: in ambient, a tap starts the call — the
                // on-screen promise ("tap to ask") is literally true.
                // Mute lives one state away (tap while muted unmutes);
                // mid-conversation or mid-setup a tap only acknowledges.
                if (state == VoiceState.MUTED) {
                    Log.i(TAG, "lucy tapped; unmuting")
                    setState(VoiceState.IDLE)
                    orb.react()
                    Log.i(TAG, "lucy is back")
                } else if (state == VoiceState.IDLE) {
                    if (lucy?.linked == true) {
                        Log.i(TAG, "lucy tapped; starting call")
                        setState(VoiceState.LISTENING, caption = "")
                        lucy?.startCall()
                    } else {
                        Log.i(TAG, "lucy tapped; link down, muting instead")
                        setState(VoiceState.MUTED)
                    }
                } else {
                    Log.i(TAG, "lucy tapped")
                    orb.react()
                }
                return true
            }
            override fun onFling(
                e1: MotionEvent?, e2: MotionEvent,
                velocityX: Float, velocityY: Float,
            ): Boolean {
                Log.i(TAG, "lucy tumbled")
                orb.tumble()
                return true
            }
        })
        orb.setOnTouchListener { _, event -> taps.onTouchEvent(event) }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleStateIntent(intent)
    }

    override fun onResume() {
        super.onResume()
        hideSystemBars()
        ui.post(clockTick)
    }

    override fun onPause() {
        ui.removeCallbacks(clockTick)
        speaker?.stop()
        super.onPause()
    }

    override fun onDestroy() {
        stopVideoDecoder()
        videoWanted = false
        micFeed?.stop()
        micFeed = null
        lucy?.stop()
        lucy = null
        speaker?.shutdown()
        speaker = null
        super.onDestroy()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) hideSystemBars()
    }

    private fun hideSystemBars() {
        @Suppress("DEPRECATION")
        window.decorView.systemUiVisibility = (
            View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                or View.SYSTEM_UI_FLAG_FULLSCREEN
                or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                or View.SYSTEM_UI_FLAG_LAYOUT_STABLE
            )
    }

    // ---------- state lab: adb-driven states for screenshot proof ----------
    // am start -n com.vocino.embercharm/.MainActivity -e state LISTENING
    //   [-e caption ...] [-e title ...] [-e body ...] [-e steps ...]
    // Content extras stand in for future backend strings; the render path
    // is the same one the backend will call. Setup/connection extras live
    // in handleSetupExtras below; pair/tasks/card run with or without -e state.

    private fun handleStateIntent(intent: Intent?) {
        handleSetupExtras(intent)
        if (intent == null) return
        intent.getStringExtra("state")?.let { name ->
            val next = try {
                VoiceState.valueOf(name.uppercase(Locale.US))
            } catch (e: IllegalArgumentException) {
                Log.w(TAG, "unknown state $name")
                return
            }
            handleStateLab(intent, next)
        }
        intent.getStringExtra("tasks")?.let { renderTasks(it) }
        intent.getStringExtra("pair")?.let { showPairStep(it, intent) }
        if (intent.hasExtra("blink")) {
            findViewById<LucyOrbView>(R.id.orb)?.blink()
            Log.i(TAG, "lucy blinks")
        }
        if (intent.hasExtra("glance")) {
            findViewById<LucyOrbView>(R.id.orb)?.glance()
            Log.i(TAG, "lucy glances at the card")
        }
    }

    private fun handleStateLab(intent: Intent, next: VoiceState) {
        demoLevel = if (intent.hasExtra("demolevel")) {
            intent.getFloatExtra("demolevel", 0f).coerceIn(0f, 1f).also {
                Log.i(TAG, "demo level $it (screenshot layout proof; mic stays live)")
            }
        } else {
            null
        }
        val keep = intent.getStringExtra("card") == "refine"
        setState(
            next,
            caption = intent.getStringExtra("caption"),
            title = intent.getStringExtra("title"),
            body = intent.getStringExtra("body"),
            steps = intent.getStringExtra("steps"),
            action = intent.getStringExtra("action"),
            queue = intent.getStringExtra("queue"),
            progress = if (intent.hasExtra("progress")) intent.getIntExtra("progress", 0) else null,
            camera = intent.getBooleanExtra("camera", false),
            hwmuted = intent.getBooleanExtra("hwmuted", false),
            keepCard = keep,
        )
        when (intent.getStringExtra("card")) {
            "timer" -> showTimerCard(
                intent.getStringExtra("label") ?: "Timer",
                intent.getIntExtra("seconds", 60),
            )
            "recipe" -> showRecipeCard(intent)
            "facts" -> showFactsCard(intent)
            "photo" -> showPhotoCard(intent)
            "approval" -> showApprovalCard(intent)
            "refine" -> refineCard(intent)
            "clear" -> clearCard()
        }
    }

    private fun setState(
        next: VoiceState,
        caption: String? = null,
        title: String? = null,
        body: String? = null,
        steps: String? = null,
        action: String? = null,
        queue: String? = null,
        progress: Int? = null,
        camera: Boolean = false,
        hwmuted: Boolean = false,
        keepCard: Boolean = false,
        celebrateBeat: Boolean = true,
        speakAloud: Boolean = true,
    ) {
        returnToIdle?.let { ui.removeCallbacks(it) }
        returnToIdle = null
        micFeed?.framesLive = (next != VoiceState.MUTED)
        val enteringListening = next == VoiceState.LISTENING && state != VoiceState.LISTENING
        val enteringError = next == VoiceState.ERROR && state != VoiceState.ERROR
        val enteringMuted = next == VoiceState.MUTED && state != VoiceState.MUTED
        state = next
        Log.i(TAG, "state -> $next")
        syncWake()
        // Voice carries the takeaway: anything said aloud stops the
        // moment she leaves SPEAKING — mute, error, and all.
        if (next != VoiceState.SPEAKING) speaker?.stop()
        if (next != VoiceState.PAIRING) {
            pairHero(null)
            pairButtons(null, null, null, null)
            hideSetupViews()
        }

        val pill = findViewById<TextView>(R.id.statePill)
        val partial = findViewById<TextView>(R.id.partialCaption)
        val levelBar = findViewById<LevelBarView>(R.id.levelBar)
        val dim = findViewById<View>(R.id.stageDim)
        val orb = findViewById<LucyOrbView>(R.id.orb)

        val pillText = when (next) {
            VoiceState.THINKING -> "WORKING"
            VoiceState.ERROR -> "BLOCKED"
            else -> next.name
        }
        swapText(pill, pillText)
        if (findViewById<View>(R.id.videoOverlay).visibility == View.VISIBLE) {
            findViewById<TextView>(R.id.videoPill).text = "VIDEO · $pillText"
        }
        pill.setTextColor(
            if (next == VoiceState.MUTED) 0xFFDE7B7B.toInt() else 0xFFC9BFAE.toInt()
        )
        partial.visibility =
            if (next == VoiceState.LISTENING || next == VoiceState.SPEAKING) View.VISIBLE else View.GONE
        levelBar.visibility =
            if (next == VoiceState.LISTENING || next == VoiceState.SPEAKING) View.VISIBLE else View.GONE
        if (caption != null) swapText(partial, caption)

        if (next == VoiceState.LISTENING) {
            dim.visibility = View.VISIBLE
            dim.alpha = 0f
            dim.animate().alpha(1f).setDuration(300).start()
        } else {
            dim.animate().cancel()
            dim.visibility = View.GONE
        }

        orb.mode = when (next) {
            // Recording borrows the listening body: mic open, leaning
            // in, level-live. The yellow banner carries the distinction.
            VoiceState.LISTENING, VoiceState.RECORDING -> LucyOrbView.Mode.LISTENING
            VoiceState.THINKING -> LucyOrbView.Mode.THINKING
            VoiceState.SPEAKING -> LucyOrbView.Mode.SPEAKING
            VoiceState.MUTED -> LucyOrbView.Mode.MUTED
            VoiceState.ERROR, VoiceState.OFFLINE, VoiceState.NIGHT -> LucyOrbView.Mode.WITHDRAWN
            else -> LucyOrbView.Mode.IDLE
        }
        if (enteringListening) {
            orb.wake()
            Log.i(TAG, "lucy perks up")
        }
        if (enteringError) {
            orb.puzzled()
            Log.i(TAG, "lucy is puzzled")
        }
        if (enteringMuted) {
            // Muting lands instead of snapping: the settle beat plays
            // in the fresh red colors, then the orb goes still.
            orb.settle()
            Log.i(TAG, "lucy goes quiet")
        }

        val queuePill = findViewById<TextView>(R.id.queuePill)
        queuePill.visibility = if (queue.isNullOrEmpty()) View.GONE else View.VISIBLE
        queuePill.text = queue ?: ""
        val progressBar = findViewById<ProgressBar>(R.id.updateProgress)
        progressBar.visibility = if (next == VoiceState.UPDATING) View.VISIBLE else View.GONE
        if (progress != null) progressBar.progress = progress.coerceIn(0, 100)
        val recovery = findViewById<Button>(R.id.recoveryButton)
        if (next == VoiceState.ERROR || next == VoiceState.OFFLINE) {
            recovery.visibility = View.VISIBLE
            recovery.text = action ?: "Try again"
            recovery.setOnClickListener {
                Log.i(TAG, "recovery tapped; re-attempting")
                setState(VoiceState.THINKING, title = "Trying again.", body = title ?: "")
            }
        } else {
            recovery.visibility = View.GONE
        }
        findViewById<View>(R.id.nightDim).visibility =
            if (next == VoiceState.NIGHT) View.VISIBLE else View.GONE
        findViewById<TextView>(R.id.cameraPill).visibility =
            if (next == VoiceState.RECORDING && camera) View.VISIBLE else View.GONE
        renderRecording(next == VoiceState.RECORDING, camera, hwmuted)

        if (!keepCard && next != VoiceState.DONE) clearCard()
        if (next == VoiceState.DONE && activeCard != "timer" && activeCard != "recipe") clearCard()

        when (next) {
            VoiceState.IDLE -> renderIdle()
            VoiceState.LISTENING -> renderStage(title, body, null, null)
            VoiceState.THINKING -> renderStage(title, body, steps, null)
            VoiceState.SPEAKING -> {
                renderStage(title, body, null, null)
                // Call audio arrives over the link; the TTS engine only
                // voices lab-driven states, never a live turn.
                val said = caption?.takeIf { it.isNotBlank() }
                    ?: listOfNotNull(title, body).joinToString(". ").trim()
                if (speakAloud && said.isNotEmpty()) speaker?.speak(said)
            }
            VoiceState.ERROR, VoiceState.OFFLINE, VoiceState.MUTED,
            VoiceState.UPDATING, VoiceState.NIGHT -> renderStage(title, body, steps, null)
            VoiceState.PAIRING -> renderStage(title, body, steps, null)
            VoiceState.RECORDING -> renderStage(title, body, null, null)
            VoiceState.DONE -> {
                if (celebrateBeat) orb.celebrate()
                renderStage(title, body, null, doneStampText())
                returnToIdle = Runnable {
                    Log.i(TAG, "done: 60 s elapsed, returning to ambient")
                    val persist = activeCard == "timer" || activeCard == "recipe"
                    setState(VoiceState.IDLE, keepCard = persist)
                }.also { ui.postDelayed(it, 60_000) }
                Log.i(TAG, "done: returning to ambient in 60 s")
            }
        }
    }

    private fun renderRecording(on: Boolean, camera: Boolean, hwmuted: Boolean) {
        val banner = findViewById<View>(R.id.recordingBanner)
        recordTick?.let { ui.removeCallbacks(it) }
        recordTick = null
        if (!on) {
            banner.visibility = View.GONE
            return
        }
        banner.visibility = View.VISIBLE
        Log.i(TAG, "chime: record start (sound design debt)")
        val status = findViewById<TextView>(R.id.recordingStatus)
        status.text = when {
            hwmuted -> "MIC MUTED"
            camera -> "MIC + CAMERA"
            else -> "MIC"
        }
        val pause = findViewById<Button>(R.id.recordingPause)
        recordStartAt = System.currentTimeMillis()
        recordPausedAt = 0L
        pause.text = "Pause"
        pause.setOnClickListener {
            if (recordPausedAt == 0L) {
                recordPausedAt = System.currentTimeMillis()
                pause.text = "Resume"
                status.text = "PAUSED"
                Log.i(TAG, "recording paused")
            } else {
                recordStartAt += System.currentTimeMillis() - recordPausedAt
                recordPausedAt = 0L
                pause.text = "Pause"
                Log.i(TAG, "recording resumed")
            }
        }
        val timer = findViewById<TextView>(R.id.recordingTimer)
        recordTick = object : Runnable {
            override fun run() {
                if (state != VoiceState.RECORDING) return
                val end = if (recordPausedAt == 0L) System.currentTimeMillis() else recordPausedAt
                val s = (end - recordStartAt) / 1000
                timer.text = "%02d:%02d".format(s / 60, s % 60)
                ui.postDelayed(this, 500)
            }
        }.also { ui.post(it) }
    }

    // ---------- hero cards: one at a time on the stage ----------

    private fun stageCardHost(): FrameLayout = findViewById(R.id.cardStage)

    private fun clearCard() {
        // A running timer outlives its card: it keeps counting in the
        // rail. Only a dead one gets its rail text cleaned up.
        if (!timerLive()) {
            stopTimerEngine()
            setRailTimer(null)
        }
        activeCard = null
        stageCardHost().removeAllViews()
        stageCardHost().background = null
        stageCardHost().visibility = View.GONE
        findViewById<View>(R.id.stage).visibility = View.VISIBLE
    }

    private fun timerLive(): Boolean {
        return timerTick != null && System.currentTimeMillis() < timerEndsAt
    }

    private fun mountCard(layout: Int): View {
        findViewById<LucyOrbView>(R.id.orb)?.apron = false
        findViewById<LucyOrbView>(R.id.orb)?.glance()
        Log.i(TAG, "lucy glances at the card")
        val host = stageCardHost()
        host.removeAllViews()
        // Cards are sheets over the presence, never text on top of her.
        host.setBackgroundResource(R.drawable.card_sheet)
        val card = LayoutInflater.from(this).inflate(layout, host, false)
        host.addView(card)
        host.visibility = View.VISIBLE
        findViewById<View>(R.id.stage).visibility = View.GONE
        return card
    }

    private fun showTimerCard(label: String, seconds: Int) {
        activeCard = "timer"
        timerLabel = label
        val card = mountCard(R.layout.card_timer)
        card.findViewById<TextView>(R.id.timerLabel).text = label
        val pause = card.findViewById<Button>(R.id.timerPause)
        val cancel = card.findViewById<Button>(R.id.timerCancel)
        pause.text = "Pause"
        cancel.text = "Cancel"
        pause.setOnClickListener { toggleTimerPause() }
        cancel.setOnClickListener {
            Log.i(TAG, "timer cancelled: $label")
            stopTimerEngine()
            setRailTimer(null)
            clearCard()
        }
        timerTick?.let { ui.removeCallbacks(it) }
        timerEndsAt = System.currentTimeMillis() + seconds * 1000L
        timerPaused = false
        Log.i(TAG, "timer started: $label ${seconds}s")
        timerTick = object : Runnable {
            override fun run() {
                // A cancelled or replaced chain must not repaint the
                // rail: only the current tick may run.
                if (timerTick !== this) return
                if (timerPaused) return
                // The card may be showing something else; the rail and
                // the expiry beep don't care. Card views are null-safe.
                val left = timerEndsAt - System.currentTimeMillis()
                if (left <= 0) {
                    expireTimer()
                    return
                }
                paintTimer(left)
                ui.postDelayed(this, 500)
            }
        }.also { ui.post(it) }
    }

    private fun paintTimer(leftMs: Long) {
        val s = (leftMs + 500) / 1000
        val text = "%d:%02d".format(s / 60, s % 60)
        findViewById<TextView>(R.id.timerDigits)?.text = text
        setRailTimer("$timerLabel $text")
    }

    private fun toggleTimerPause() {
        if (activeCard != "timer") return
        val pause = findViewById<Button>(R.id.timerPause) ?: return
        if (timerPaused) {
            timerEndsAt = System.currentTimeMillis() + timerRemainingMs
            timerPaused = false
            pause.text = "Pause"
            Log.i(TAG, "timer resumed: $timerLabel")
            timerTick?.let { ui.post(it) }
        } else {
            timerRemainingMs = timerEndsAt - System.currentTimeMillis()
            timerPaused = true
            pause.text = "Resume"
            timerTick?.let { ui.removeCallbacks(it) }
            Log.i(TAG, "timer paused: $timerLabel")
        }
    }

    private fun expireTimer() {
        timerTick = null
        Log.i(TAG, "timer expired: $timerLabel, beeping")
        findViewById<LucyOrbView>(R.id.orb)?.celebrate()
        Log.i(TAG, "lucy celebrates the timer")
        try {
            val tone = ToneGenerator(AudioManager.STREAM_ALARM, 80)
            tone.startTone(ToneGenerator.TONE_PROP_ACK, 600)
            ui.postDelayed({ tone.release() }, 800)
        } catch (e: Exception) {
            Log.w(TAG, "beep failed: ${e.javaClass.simpleName}")
        }
        findViewById<TextView>(R.id.timerDigits)?.text = "0:00"
        findViewById<TextView>(R.id.timerLabel)?.text = "DONE — $timerLabel"
        setRailTimer("Timer done")
        findViewById<Button>(R.id.timerPause)?.visibility = View.GONE
        findViewById<Button>(R.id.timerCancel)?.apply {
            text = "Dismiss"
            setOnClickListener {
                Log.i(TAG, "timer dismissed")
                clearCard()
                setRailTimer(null)
            }
        }
    }

    private fun stopTimerEngine() {
        timerTick?.let { ui.removeCallbacks(it) }
        timerTick = null
    }

    private fun setRailTimer(text: String?) {
        findViewById<TextView>(R.id.timerPill)?.text = text ?: "No timers"
    }

    private fun showRecipeCard(intent: Intent) {
        activeCard = "recipe"
        val card = mountCard(R.layout.card_recipe)
        findViewById<LucyOrbView>(R.id.orb)?.apron = true
        Log.i(TAG, "apron on (placeholder until outfit art)")
        card.findViewById<TextView>(R.id.recipeTitle).text =
            intent.getStringExtra("title") ?: "Recipe"
        card.findViewById<TextView>(R.id.recipeTakeaway).text =
            intent.getStringExtra("takeaway") ?: ""
        card.findViewById<TextView>(R.id.recipeStepLabel).text =
            intent.getStringExtra("steplabel") ?: ""
        card.findViewById<TextView>(R.id.recipeStep).text =
            intent.getStringExtra("step") ?: ""
        card.findViewById<TextView>(R.id.recipeNext).text =
            intent.getStringExtra("next")?.let { "Next: $it" } ?: ""
        val table = card.findViewById<LinearLayout>(R.id.ingredientTable)
        val raw = intent.getStringExtra("ingredients") ?: ""
        var rows = 0
        for (item in raw.split(";")) {
            val parts = item.split("|", limit = 2)
            if (parts.size < 2) continue
            val row = LayoutInflater.from(this)
                .inflate(R.layout.ingredient_row, table, false)
            val qty = row.findViewById<TextView>(R.id.rowQty)
            val name = row.findViewById<TextView>(R.id.rowName)
            val check = row.findViewById<TextView>(R.id.rowCheck)
            qty.text = parts[0].trim()
            name.text = parts[1].trim()
            check.text = "\u2713"
            var done = false
            row.setOnClickListener {
                done = !done
                check.visibility = if (done) View.VISIBLE else View.INVISIBLE
                name.paintFlags = if (done) {
                    name.paintFlags or Paint.STRIKE_THRU_TEXT_FLAG
                } else {
                    name.paintFlags and Paint.STRIKE_THRU_TEXT_FLAG.inv()
                }
                name.alpha = if (done) 0.5f else 1f
                Log.i(TAG, "ingredient ${if (done) "checked" else "unchecked"}: ${name.text}")
                if (done) {
                    findViewById<LucyOrbView>(R.id.orb)?.react()
                    Log.i(TAG, "lucy nods")
                }
            }
            table.addView(row)
            rows++
        }
        Log.i(TAG, "recipe card: $rows ingredients")
        val timerSec = intent.getIntExtra("timersec", 0)
        val chip = card.findViewById<Button>(R.id.recipeTimerChip)
        if (timerSec > 0) {
            val label = intent.getStringExtra("timerlabel") ?: "Step timer"
            chip.visibility = View.VISIBLE
            chip.text = "Timer %d:%02d".format(timerSec / 60, timerSec % 60)
            chip.setOnClickListener {
                Log.i(TAG, "recipe inline timer tapped: $label")
                showTimerCard(label, timerSec)
            }
        }
    }

    private fun refineCard(intent: Intent) {
        // In-place content swap: same views, no re-inflate, no scroll jump.
        val host = stageCardHost()
        when (activeCard) {
            "recipe" -> {
                intent.getStringExtra("step")?.let {
                    host.findViewById<TextView>(R.id.recipeStep)?.text = it
                }
                intent.getStringExtra("next")?.let {
                    host.findViewById<TextView>(R.id.recipeNext)?.text = "Next: $it"
                }
                intent.getStringExtra("steplabel")?.let {
                    host.findViewById<TextView>(R.id.recipeStepLabel)?.text = it
                }
                Log.i(TAG, "refined in place: recipe")
            }
            "facts" -> {
                intent.getStringExtra("title")?.let {
                    host.findViewById<TextView>(R.id.factsHero)?.text = it
                }
                val values = intent.getStringExtra("kvvalues")?.split(";") ?: emptyList()
                val rows = host.findViewById<LinearLayout>(R.id.factsRows)
                if (rows != null) {
                    for (i in values.indices) {
                        val row = rows.getChildAt(i) as? ViewGroup ?: break
                        row.findViewById<TextView>(R.id.kvValue)?.text = values[i].trim()
                    }
                }
                Log.i(TAG, "refined in place: facts")
            }
            else -> Log.i(TAG, "refine ignored: no refinable card")
        }
    }

    private fun showFactsCard(intent: Intent) {
        activeCard = "facts"
        val card = mountCard(R.layout.card_facts)
        card.findViewById<TextView>(R.id.factsHero).text =
            intent.getStringExtra("title") ?: "Facts"
        card.findViewById<TextView>(R.id.factsSource).text =
            intent.getStringExtra("source") ?: ""
        val rows = card.findViewById<LinearLayout>(R.id.factsRows)
        val score = intent.getStringExtra("score") ?: ""
        if (score.isNotEmpty()) {
            addScoreHeader(rows)
            var teams = 0
            for (team in score.split(";")) {
                val parts = team.split("|", limit = 2)
                if (parts.size < 2) continue
                val quarters = parts[1].split(",").map { it.trim() }
                if (quarters.size != 4) continue
                val row = LayoutInflater.from(this)
                    .inflate(R.layout.score_row, rows, false)
                row.findViewById<TextView>(R.id.scoreTeam).text = parts[0].trim()
                row.findViewById<TextView>(R.id.scoreQ1).text = quarters[0]
                row.findViewById<TextView>(R.id.scoreQ2).text = quarters[1]
                row.findViewById<TextView>(R.id.scoreQ3).text = quarters[2]
                row.findViewById<TextView>(R.id.scoreQ4).text = quarters[3]
                val total = quarters.sumOf { it.toIntOrNull() ?: 0 }
                row.findViewById<TextView>(R.id.scoreTotal).text = total.toString()
                rows.addView(row)
                teams++
            }
            Log.i(TAG, "score card: $teams teams")
            return
        }
        var count = 0
        for (item in (intent.getStringExtra("kv") ?: "").split(";")) {
            val parts = item.split("|", limit = 2)
            if (parts.size < 2) continue
            val row = LayoutInflater.from(this)
                .inflate(R.layout.kv_row, rows, false)
            row.findViewById<TextView>(R.id.kvLabel).text = parts[0].trim()
            row.findViewById<TextView>(R.id.kvValue).text = parts[1].trim()
            rows.addView(row)
            count++
        }
        if (count > 0) {
            Log.i(TAG, "facts card: $count rows")
            return
        }
        val items = (intent.getStringExtra("items") ?: "").split("\n")
            .map { it.trim() }.filter { it.isNotEmpty() }
        for (item in items) {
            val row = LayoutInflater.from(this)
                .inflate(R.layout.kv_row, rows, false)
            val label = row.findViewById<TextView>(R.id.kvLabel)
            label.text = item
            label.textSize = 30f
            label.setTextColor(0xFFF5EDDF.toInt())
            row.findViewById<TextView>(R.id.kvValue).visibility = View.GONE
            rows.addView(row)
        }
        Log.i(TAG, "facts card: ${items.size} plain items")
    }

    private fun showPhotoCard(intent: Intent) {
        activeCard = "photo"
        val url = intent.getStringExtra("url").orEmpty()
        if (!url.startsWith("https://") && !url.startsWith("http://")) {
            Log.i(TAG, "photo card ignored: bad url")
            return
        }
        val card = mountCard(R.layout.card_photo)
        card.findViewById<TextView>(R.id.photoCaption).text =
            intent.getStringExtra("caption") ?: ""
        card.findViewById<Button>(R.id.photoDismiss).setOnClickListener {
            Log.i(TAG, "photo dismissed")
            clearCard()
        }
        photoGen++
        val mine = photoGen
        Thread {
            val bitmap = fetchPhoto(url)
            runOnUiThread {
                if (mine != photoGen || activeCard != "photo") return@runOnUiThread
                if (bitmap != null) {
                    card.findViewById<android.widget.ImageView>(R.id.photoImage)
                        .setImageBitmap(bitmap)
                    Log.i(TAG, "photo shown (${bitmap.width}x${bitmap.height})")
                } else {
                    card.findViewById<TextView>(R.id.photoCaption).text =
                        "Couldn't load that photo."
                    Log.i(TAG, "photo fetch failed")
                }
            }
        }.start()
    }

    private fun fetchPhoto(url: String): android.graphics.Bitmap? {
        // Plain download, capped: no cache, no cookies, one photo at a time.
        return runCatching {
            val connection = java.net.URL(url).openConnection()
                as java.net.HttpURLConnection
            connection.connectTimeout = 15000
            connection.readTimeout = 15000
            connection.instanceFollowRedirects = true
            connection.connect()
            if (connection.responseCode !in 200..299) return@runCatching null
            val bytes = connection.inputStream.use { it.readBytes() }
            if (bytes.size > 10 * 1024 * 1024) return@runCatching null
            val bounds = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
            android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            var sample = 1
            while (bounds.outWidth / sample > 1280 || bounds.outHeight / sample > 800) sample *= 2
            android.graphics.BitmapFactory.decodeByteArray(
                bytes, 0, bytes.size,
                android.graphics.BitmapFactory.Options().apply { inSampleSize = sample })
        }.getOrNull()
    }

    private fun addScoreHeader(rows: LinearLayout) {
        val row = LayoutInflater.from(this)
            .inflate(R.layout.score_row, rows, false)
        row.findViewById<TextView>(R.id.scoreTeam).text = ""
        row.findViewById<TextView>(R.id.scoreQ1).text = "Q1"
        row.findViewById<TextView>(R.id.scoreQ2).text = "Q2"
        row.findViewById<TextView>(R.id.scoreQ3).text = "Q3"
        row.findViewById<TextView>(R.id.scoreQ4).text = "Q4"
        row.findViewById<TextView>(R.id.scoreTotal).text = "T"
        for (id in listOf(R.id.scoreQ1, R.id.scoreQ2, R.id.scoreQ3, R.id.scoreQ4, R.id.scoreTotal)) {
            val cell = row.findViewById<TextView>(id)
            cell.textSize = 20f
            cell.setTextColor(0xFFC9BFAE.toInt())
        }
        rows.addView(row)
    }

    private fun showApprovalCard(intent: Intent) {
        activeCard = "approval"
        val card = mountCard(R.layout.card_approval)
        val ask = intent.getStringExtra("title") ?: "Allow this?"
        val scope = intent.getStringExtra("scope") ?: ""
        val subject = intent.getStringExtra("subject") ?: "this"
        card.findViewById<TextView>(R.id.approvalAsk).text = ask
        card.findViewById<TextView>(R.id.approvalScope).text = scope
        Log.i(TAG, "approval asked: $ask")
        card.findViewById<Button>(R.id.approvalAllow).setOnClickListener {
            Log.i(TAG, "approval: allow")
            clearCard()
            setState(VoiceState.DONE, title = "Allowed.", body = ask)
        }
        card.findViewById<Button>(R.id.approvalAlways).setOnClickListener {
            Log.i(TAG, "approval: always for $subject")
            clearCard()
            setState(VoiceState.DONE, title = "Always allowed.", body = "For $subject.")
        }
        card.findViewById<Button>(R.id.approvalDont).setOnClickListener {
            Log.i(TAG, "approval: declined")
            clearCard()
            findViewById<LucyOrbView>(R.id.orb)?.settle()
            Log.i(TAG, "lucy accepts the decline")
            setState(VoiceState.DONE, title = "Okay, I won't.", body = ask, celebrateBeat = false)
        }
    }

    private fun renderTasks(raw: String) {
        tasks.clear()
        for (item in raw.split(";")) {
            val parts = item.split("|", limit = 2)
            if (parts.size < 2) continue
            tasks.add(parts[0].trim() to parts[1].trim())
        }
        val list = findViewById<LinearLayout>(R.id.taskList)
        list.removeAllViews()
        for ((title, status) in tasks) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                minimumHeight = (72 * resources.displayMetrics.density).toInt()
                gravity = android.view.Gravity.CENTER_VERTICAL
                setPadding(0, 8, 0, 8)
                isClickable = true
                isFocusable = true
            }
            val titleView = TextView(this).apply {
                text = title
                setTextColor(0xFFFFF6E8.toInt())
                textSize = 24f
                maxLines = 1
            }
            val statusView = TextView(this).apply {
                text = status
                setTextColor(0xFFC9BFAE.toInt())
                textSize = 20f
                maxLines = 1
            }
            row.addView(titleView)
            row.addView(statusView)
            row.setOnClickListener { showTaskDetail(title, status) }
            list.addView(row)
        }
        Log.i(TAG, "rail tasks: ${tasks.size}")
    }

    private fun showTaskDetail(title: String, status: String) {
        activeCard = "task"
        val card = mountCard(R.layout.card_task)
        card.findViewById<TextView>(R.id.taskTitle).text = title
        card.findViewById<TextView>(R.id.taskStatus).text = status
        Log.i(TAG, "task opened: $title")
        card.findViewById<Button>(R.id.taskDone).setOnClickListener {
            tasks.removeAll { it.first == title }
            Log.i(TAG, "task done: $title (${tasks.size} left)")
            clearCard()
            renderTasks(tasks.joinToString(";") { "${it.first}|${it.second}" })
            setState(VoiceState.DONE, title = "Done.", body = title)
        }
    }

    // ---------- pairing walkthrough (device-led, rehearsed on a test account) ----------

    private val tourSteps = listOf(
        "Say Hey Lucy." to "She turns toward you and listens.",
        "Tap Lucy to mute." to "One tap quiets her instantly.",
        "Flick Lucy." to "A little spin, just for fun.",
        "Say Set a timer." to "Timers just work.",
    )

    private fun pairHero(text: String?) {
        val hero = findViewById<TextView>(R.id.pairHero)
        hero.visibility = if (text.isNullOrEmpty()) View.GONE else View.VISIBLE
        hero.text = text ?: ""
    }

    private fun pairButtons(primary: String?, primaryTo: String?, secondary: String?, secondaryTo: String?) {
        val recovery = findViewById<Button>(R.id.recoveryButton)
        recovery.visibility = if (primary.isNullOrEmpty()) View.GONE else View.VISIBLE
        recovery.text = primary ?: ""
        recovery.setOnClickListener {
            Log.i(TAG, "pair: chose $primary")
            showPairStep(primaryTo ?: "wake", Intent())
        }
        val second = findViewById<Button>(R.id.pairSecondary)
        second.visibility = if (secondary.isNullOrEmpty()) View.GONE else View.VISIBLE
        second.text = secondary ?: ""
        second.setOnClickListener {
            Log.i(TAG, "pair: chose $secondary")
            showPairStep(secondaryTo ?: "wake", Intent())
        }
    }

    private fun groupedCode(raw: String): String {
        val digits = raw.filter { it.isDigit() }
        return if (digits.length == 6) digits.take(3) + " " + digits.drop(3) else raw
    }

    private fun showPairStep(step: String, intent: Intent) {
        if (state != VoiceState.PAIRING) setState(VoiceState.PAIRING)
        clearCard()
        pairHero(null)
        pairButtons(null, null, null, null)
        findViewById<ProgressBar>(R.id.updateProgress).visibility = View.GONE
        findViewById<TextView>(R.id.queuePill).visibility = View.GONE
        hideSetupViews()
        showStepDots(step)
        markSetupShown(step, intent)
        Log.i(TAG, "pair step: $step")
        when (step) {
            "token" -> {
                renderStage(
                    "Connect your Muse account.",
                    "Muse needs your developer token to add this Portal to your account. " +
                        "Create one at gadgets.muse.ai, then type it here.",
                    null, null,
                )
                showTokenStep()
            }
            "name" -> {
                renderStage(
                    "Name this Portal.",
                    "This is the name you'll see for it in the Muse app on your phone.",
                    null, null,
                )
                showNameStep()
            }
            "wake" -> {
                findViewById<LucyOrbView>(R.id.orb)?.tumble()
                Log.i(TAG, "lucy waves (face art)")
                renderStage(
                    "Ready when you are.",
                    "Open the Muse app, tap Add Device, choose ${settings.name}.",
                    null, null,
                )
                pairCode = intent.getStringExtra("code") ?: pairCode
                pairHero(groupedCode(pairCode))
                renderPairLine(intent)
            }
            "account" -> {
                val who = intent.getStringExtra("account") ?: "Test User"
                renderStage("Pairing as $who.", "Is this you? Lucy will live in this account.", null, null)
                pairButtons("Yes, it is me", "confirm", "Not me", "fail-account")
            }
            "confirm" -> {
                renderStage("Match the code on your phone.", "Same code on both screens, then Confirm.", null, null)
                pairCode = intent.getStringExtra("code") ?: pairCode
                pairHero(groupedCode(pairCode))
                pairButtons("Confirm", "wifi", "Codes differ", "fail-code")
            }
            "wifi" -> {
                renderStage(
                    "Joining Wi-Fi.",
                    "About a minute. Put the phone down; this finishes itself and resumes if interrupted.",
                    null, null,
                )
                findViewById<ProgressBar>(R.id.updateProgress).apply {
                    visibility = View.VISIBLE
                    progress = intent.getIntExtra("progress", 40)
                }
            }
            "privacy" -> {
                renderStage(
                    "Your desk stays yours.",
                    "Lucy hears only after Hey Lucy. Flip the mic switch anytime; yellow means recording.",
                    null, null,
                )
                val preview = findViewById<Button>(R.id.recoveryButton)
                preview.visibility = View.VISIBLE
                preview.text = "Show me the banner"
                preview.setOnClickListener {
                    Log.i(TAG, "pair: banner preview")
                    renderRecording(true, camera = false, hwmuted = false)
                    ui.postDelayed({
                        if (state == VoiceState.PAIRING) renderRecording(false, false, false)
                    }, 3000)
                }
                val gotIt = findViewById<Button>(R.id.pairSecondary)
                gotIt.visibility = View.VISIBLE
                gotIt.text = "Got it"
                gotIt.setOnClickListener {
                    Log.i(TAG, "pair: chose Got it")
                    showPairStep("connected", Intent())
                }
            }
            "connected" -> {
                findViewById<LucyOrbView>(R.id.orb)?.celebrate()
                renderStage("Connected to Lucy.", "Her voice is on its way. Say Hey Lucy.", null, null)
                if (intent.getBooleanExtra("flow", false)) {
                    pairButtons("Take the tour", "tour", "Done", "done-setup")
                }
            }
            "done-setup" -> {
                settings.paired = true
                finishSetup()
                setState(VoiceState.IDLE)
            }
            "tour" -> showTourCard(intent.getIntExtra("tourstep", 0))
            "starters" -> showStartersCard(intent)
            "fail-pairing" -> pairFail(
                "Pairing did not finish.",
                "No harm done. Lucy forgot the attempt.", "Try again", "wake",
            )
            "fail-find" -> pairFail(
                "I can't find ${settings.name}.",
                "Keep the phone close and Bluetooth on.", "Look again", "wake",
            )
            "fail-wifi" -> pairFail(
                "Wi-Fi did not connect.",
                "Check the password on your phone.", "Retry Wi-Fi", "wifi",
            )
            "fail-account" -> pairFail(
                "Wrong account.",
                "This Portal wants a different home.", "Start over", "account",
            )
            "fail-code" -> pairFail(
                "Codes do not match.",
                "Start over and compare carefully.", "Start over", "confirm",
            )
            else -> Log.w(TAG, "unknown pair step $step")
        }
    }

    private fun pairFail(title: String, body: String, action: String, to: String) {
        renderStage(title, body, null, null)
        pairButtons(action, to, null, null)
    }

    // ---------- setup flow (gated onboarding, resumable across restarts) ----------

    private fun routeSetup() {
        // Lucy's home never shows pairing: the daemon is the backend.
        if (settings.lucyHome) return
        val facts = SetupFacts(settings.hasToken, settings.named, settings.paired, settings.setup)
        when (val s = facts.screen) {
            is SetupScreen.Setup -> {
                val to = when (s.step) {
                    SetupStep.Token -> "token"
                    SetupStep.Name -> "name"
                    SetupStep.Pair -> "wake"
                    SetupStep.HeyLucy -> "privacy"
                }
                showPairStep(to, Intent().putExtra("flow", true))
            }
            // No backend yet: pairing state is unreported, so keep gate order
            // by named instead of stranding installs on a spinner. The
            // backend's first paired report flips this to Home via SetupFacts.
            SetupScreen.Loading -> {
                val to = if (!settings.named) "name" else "wake"
                showPairStep(to, Intent().putExtra("flow", true))
            }
            SetupScreen.Home -> Unit // already ambient
        }
    }

    private fun hasLabKeys(intent: Intent?): Boolean {
        if (intent == null) return false
        return intent.hasExtra("state") || intent.hasExtra("card") || intent.hasExtra("tasks") ||
            intent.hasExtra("pair") || intent.hasExtra("sdkToken") || intent.hasExtra("name") ||
            intent.hasExtra("connection") || intent.hasExtra("pairState") || intent.hasExtra("diag") ||
            intent.hasExtra("lucyCall") || intent.hasExtra("heyLucy") || intent.hasExtra("videoSelfTest") || intent.hasExtra("videoOff") ||
            intent.hasExtra("setupFinish") || intent.hasExtra("setupReset") || intent.hasExtra("lucyHome")
    }

    private fun hideSetupViews() {
        findViewById<EditText>(R.id.setupInput).visibility = View.GONE
        findViewById<TextView>(R.id.setupVerdict).visibility = View.GONE
        findViewById<TextView>(R.id.stepDots).visibility = View.GONE
    }

    private fun showStepDots(step: String) {
        val gated = when (step) {
            "token" -> SetupStep.Token
            "name" -> SetupStep.Name
            "wake", "account", "confirm", "wifi" -> SetupStep.Pair
            "privacy" -> SetupStep.HeyLucy
            else -> null
        } ?: return
        val dots = findViewById<TextView>(R.id.stepDots)
        dots.visibility = View.VISIBLE
        dots.text = stepCounter(gated)
    }

    private fun markSetupShown(step: String, intent: Intent) {
        if (!intent.getBooleanExtra("flow", false)) return
        if (step !in setOf("token", "name", "wake", "account", "confirm", "wifi", "privacy")) return
        if (settings.setup == SetupProgress.NotStarted) {
            settings.setup = SetupProgress.Started
            Log.i(TAG, "setup started")
        }
    }

    private fun finishSetup() {
        if (settings.setup != SetupProgress.Finished) {
            settings.setup = SetupProgress.Finished
            Log.i(TAG, "setup finished")
        }
    }

    private fun showVerdict(text: String, colorRes: Int) {
        val verdict = findViewById<TextView>(R.id.setupVerdict)
        verdict.visibility = View.VISIBLE
        verdict.text = text
        verdict.setTextColor(getColor(colorRes))
    }

    private fun showTokenStep() {
        val input = findViewById<EditText>(R.id.setupInput)
        input.visibility = View.VISIBLE
        input.hint = "mgst_…"
        input.setText("")
        input.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        findViewById<TextView>(R.id.setupVerdict).visibility = View.GONE
        showToken = false
        val save = findViewById<Button>(R.id.recoveryButton)
        save.visibility = View.VISIBLE
        save.text = "Save & verify"
        fun saveToken() {
            val token = SdkToken.parse(input.text.toString())
            if (token == null) {
                showVerdict(TokenCheck.Malformed.line(), R.color.muted_red)
                Log.i(TAG, "token rejected: malformed")
                return
            }
            settings.sdkToken = token
            input.setText("")
            val check = savedTokenCheck(settings.paired, connection)
            val color = when (check) {
                is TokenCheck.Malformed -> R.color.muted_red
                is TokenCheck.Offline -> R.color.warn_amber
                TokenCheck.Checking -> R.color.secondary
                else -> R.color.ok_green
            }
            showVerdict(check.line(), color)
            Log.i(TAG, "token saved (${settings.tokenHint})")
            ui.postDelayed({
                if (state == VoiceState.PAIRING) {
                    val next = if (settings.named) "wake" else "name"
                    showPairStep(next, Intent().putExtra("flow", true))
                }
            }, 900)
        }
        save.setOnClickListener { saveToken() }
        // The keyboard's Done key saves: it is the only submission path
        // visible while the keyboard covers the buttons. Guarded to fire
        // once: a raw Enter delivers both down and up to this listener.
        input.setOnEditorActionListener { _, actionId, event ->
            if (actionId == EditorInfo.IME_ACTION_DONE ||
                (event != null && event.keyCode == KeyEvent.KEYCODE_ENTER &&
                    event.action == KeyEvent.ACTION_DOWN)
            ) {
                saveToken()
            }
            true
        }
        val toggle = findViewById<Button>(R.id.pairSecondary)
        toggle.visibility = View.VISIBLE
        toggle.text = "Show"
        toggle.setOnClickListener {
            showToken = !showToken
            input.inputType = if (showToken) {
                InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
            } else {
                InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            }
            toggle.text = if (showToken) "Hide" else "Show"
            input.setSelection(input.text.length)
        }
    }

    private fun showNameStep() {
        val input = findViewById<EditText>(R.id.setupInput)
        input.visibility = View.VISIBLE
        input.hint = "Name"
        input.inputType = InputType.TYPE_CLASS_TEXT
        input.setText(settings.name)
        findViewById<TextView>(R.id.setupVerdict).visibility = View.GONE
        val cont = findViewById<Button>(R.id.recoveryButton)
        cont.visibility = View.VISIBLE
        cont.text = "Continue"
        fun go() {
            val name = input.text.toString()
            if (name.isBlank()) return
            settings.name = name
            Log.i(TAG, "renamed to ${settings.name}")
            showPairStep("wake", Intent().putExtra("flow", true))
        }
        cont.setOnClickListener { go() }
        input.setOnEditorActionListener { _, actionId, event ->
            if (actionId == EditorInfo.IME_ACTION_DONE ||
                (event != null && event.keyCode == KeyEvent.KEYCODE_ENTER &&
                    event.action == KeyEvent.ACTION_DOWN)
            ) {
                go()
            }
            true
        }
        findViewById<Button>(R.id.pairSecondary).visibility = View.GONE
    }

    private fun renderPairLine(intent: Intent) {
        if (pairLink == null && !intent.getBooleanExtra("flow", false)) return
        val line = pairLink.line()
        val color = if (pairLink?.state == PairState.Paired) R.color.ok_green else R.color.secondary
        showVerdict(line.text, color)
        if (line.retry) {
            val retry = findViewById<Button>(R.id.recoveryButton)
            retry.visibility = View.VISIBLE
            retry.text = "Try again"
            retry.setOnClickListener {
                pairLink = PairStatus(PairState.Open, settings.name)
                Log.i(TAG, "pair: try again")
                showPairStep("wake", intent)
            }
        }
    }

    // Lab: -e sdkToken mgst_... | -e name "Office" | -e connection <phase>
    //   [-e connError ...] | -e pairState <state> [-e pairError ...] [-e gadget ...]
    //   | --ez wake true | -e diag 1 | -e setupReset 1 | -e setupFinish 1
    // The Portal has no on-screen keyboard path for tokens, so adb is the
    // real token route until a companion owns it — same as wobsoriano documents.

    private fun handleSetupExtras(intent: Intent?) {
        if (intent == null) return
        if (intent.hasExtra("setupReset")) {
            settings.resetSetup()
            connection = ConnectionStatus()
            pairLink = null
            Log.i(TAG, "setup reset to first run")
        }
        intent.getStringExtra("sdkToken")?.let { raw ->
            val token = SdkToken.parse(raw)
            if (token == null) {
                Log.w(TAG, "sdkToken extra malformed; ignored")
            } else {
                settings.sdkToken = token
                Log.i(TAG, "sdkToken extra saved (${settings.tokenHint})")
            }
        }
        intent.getStringExtra("name")?.let {
            if (it.isNotBlank()) {
                settings.name = it
                Log.i(TAG, "renamed to ${settings.name}")
            }
        }
        if (intent.hasExtra("connection")) {
            val phase = connectionPhaseOf(intent.getStringExtra("connection"))
            connection = ConnectionStatus(phase, intent.getStringExtra("connError").orEmpty())
            Log.i(TAG, "connection -> $phase" +
                connection.error.takeIf { it.isNotEmpty() }?.let { " ($it)" }.orEmpty())
            renderConnection()
        }
        pairStateOf(intent.getStringExtra("pairState"))?.let {
            pairLink = PairStatus(
                it,
                intent.getStringExtra("gadget") ?: settings.name,
                intent.getStringExtra("pairError").orEmpty(),
            )
            Log.i(TAG, "pair link -> $it")
        }
        if (intent.hasExtra("wake")) {
            settings.wakeEnabled = intent.getBooleanExtra("wake", false)
            lucyWake?.enabled = settings.wakeEnabled
            Log.i(TAG, "wake -> ${settings.wakeEnabled}")
        }
        if (intent.hasExtra("heyLucy")) {
            Log.i(TAG, "lab: simulated hey lucy")
            onHeyLucy()
        }
        if (intent.hasExtra("setupFinish")) finishSetup()
        if (intent.hasExtra("lucyHome")) {
            settings.lucyHome = intent.getBooleanExtra("lucyHome", true)
            Log.i(TAG, "lucyHome -> ${settings.lucyHome}")
        }
        if (intent.hasExtra("diag")) logDiagnostics()
        intent.getStringExtra("lucyCall")?.let {
            when (it.lowercase()) {
                "start" -> {
                    Log.i(TAG, "lab: starting lucy call")
                    lucy?.startCall()
                }
                "end" -> {
                    Log.i(TAG, "lab: ending lucy call")
                    lucy?.endCall()
                }
                else -> Log.w(TAG, "unknown lucyCall $it")
            }
        }
        if (intent.hasExtra("videoSelfTest")) {
            val seconds = intent.getIntExtra("videoSelfTest", 6).coerceIn(2, 30)
            Log.i(TAG, "lab: video self-test ${seconds}s")
            showVideoOverlay()
            // The surface arrives asynchronously; wait for it off the UI thread.
            Thread({
                val deadline = System.currentTimeMillis() + 5000
                while (videoSurface == null && System.currentTimeMillis() < deadline) {
                    try {
                        Thread.sleep(100)
                    } catch (ie: InterruptedException) {
                        return@Thread
                    }
                }
                val surface = videoSurface
                if (surface == null) {
                    Log.w(TAG, "lab: video surface never arrived")
                    return@Thread
                }
                stopVideoDecoder()
                LucyVideoSelfTest.run(surface, seconds) { summary ->
                    Log.i(TAG, "lab: self-test done: $summary")
                }
            }, "video-selftest-wait").start()
        }
        if (intent.hasExtra("videoOff")) hideVideoOverlay()
    }

    private fun renderConnection() {
        val line = findViewById<TextView>(R.id.connectionLine) ?: return
        line.text = "● ${connection.label}"
        line.setTextColor(getColor(when (connection.phase) {
            ConnectionPhase.Online -> R.color.ok_green
            ConnectionPhase.Unpaired, ConnectionPhase.Unknown -> R.color.secondary
            else -> R.color.warn_amber
        }))
    }

    private fun logDiagnostics() {
        val facts = DiagnosticFacts(
            version = runCatching { packageManager.getPackageInfo(packageName, 0).versionName }.getOrNull() ?: "dev",
            manufacturer = Build.MANUFACTURER, model = Build.MODEL, release = Build.VERSION.RELEASE,
            name = settings.name, hasToken = settings.hasToken, setup = settings.setup,
            connection = connection, pairing = pairLink, wakeEnabled = settings.wakeEnabled,
        )
        val text = diagnostics(facts)
        text.lines().forEach { Log.i(TAG, "diag: $it") }
        getSystemService(ClipboardManager::class.java)
            ?.setPrimaryClip(ClipData.newPlainText("Lucy diagnostics", text))
        Toast.makeText(this, "Diagnostics copied", Toast.LENGTH_SHORT).show()
    }

    // ---------- lucy link: the daemon drives, the screen follows ----------

    private fun startLucyLink() {
        val link = LucyLink()
        lucy = link
        link.onLinked = { up ->
            ui.post {
                connection = ConnectionStatus(
                    if (up) ConnectionPhase.Online else ConnectionPhase.Offline,
                    if (up) "" else "usb link down",
                )
                renderConnection()
                if (state == VoiceState.IDLE) renderIdle()
                if (!up && inCall) {
                    inCall = false
                    setState(VoiceState.IDLE)
                }
            }
        }
        link.onEvent = { event -> ui.post { onLucyEvent(event) } }
        link.onVideoUnit = { unit -> lucyVideo?.feed(unit) }
        link.start()
    }

    private fun startMicFeed() {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            Log.w(TAG, "mic permission missing; feed parked")
            return
        }
        val feed = MicFeed()
        micFeed = feed
        feed.onLevel = { level ->
            val shown = demoLevel ?: level
            ui.post {
                findViewById<LevelBarView>(R.id.levelBar)?.level = shown
                val orb = findViewById<LucyOrbView>(R.id.orb)
                if (state == VoiceState.LISTENING || state == VoiceState.RECORDING) orb?.voiceLevel = shown
            }
        }
        feed.onFrames = { shorts, n ->
            lucy?.feedPcm16k(shorts, n)
            lucyWake?.feed(shorts, n)
        }
        feed.start()
    }

    private fun startLucyWake() {
        val wake = LucyWake(this)
        lucyWake = wake
        wake.enabled = settings.wakeEnabled
        wake.onWake = {
            ui.post { onHeyLucy() }
        }
        wake.start()
        syncWake()
    }

    private var wakeWasSuppressed = true

    private fun syncWake() {
        val wake = lucyWake ?: return
        val suppressed = inCall || state == VoiceState.SPEAKING
        if (wakeWasSuppressed && !suppressed) wake.resetAfterSuppression()
        wakeWasSuppressed = suppressed
        wake.suppressed = suppressed
    }

    private fun onHeyLucy() {
        if (inCall || state == VoiceState.SPEAKING) return
        try {
            val tone = android.media.ToneGenerator(
                android.media.AudioManager.STREAM_MUSIC, 70)
            tone.startTone(android.media.ToneGenerator.TONE_PROP_BEEP, 150)
            ui.postDelayed({ tone.release() }, 400)
        } catch (e: Exception) {
            Log.w(TAG, "wake chime failed: ${e.javaClass.simpleName}")
        }
        setState(VoiceState.LISTENING, caption = "")
        // The wake is the call: ask the daemon to admit one. Its
        // call-active event re-enters LISTENING with the live mic;
        // failure lands in ERROR with Try again via call-failed.
        if (lucy?.linked == true) {
            Log.i(TAG, "hey lucy: starting call")
            lucy?.startCall()
        } else {
            Log.i(TAG, "hey lucy: link down, call not started")
        }
    }

    private fun wireVideoSurface() {
        // Double-tap the video hangs up: the one in-call control a desk
        // device needs, hard to hit by accident, no chrome added. The
        // SurfaceView consumes taps itself, so it carries the handler too.
        var lastTapMs = 0L
        val hangUpOnDoubleTap = {
            val now = android.os.SystemClock.uptimeMillis()
            if (now - lastTapMs < 400 && inCall) {
                lastTapMs = 0L
                Log.i(TAG, "video double-tap: ending call")
                lucy?.endCall()
            } else {
                lastTapMs = now
            }
        }
        findViewById<View>(R.id.videoOverlay).setOnClickListener { hangUpOnDoubleTap() }
        val view = findViewById<android.view.SurfaceView>(R.id.videoSurface)
        view.setOnClickListener { hangUpOnDoubleTap() }
        view.holder.addCallback(object : android.view.SurfaceHolder.Callback {
            override fun surfaceCreated(holder: android.view.SurfaceHolder) {
                videoSurface = holder.surface
                if (videoWanted) startVideoDecoder()
            }

            override fun surfaceChanged(holder: android.view.SurfaceHolder, format: Int, w: Int, h: Int) = Unit

            override fun surfaceDestroyed(holder: android.view.SurfaceHolder) {
                stopVideoDecoder()
                videoSurface = null
            }
        })
    }

    private fun showVideoOverlay() {
        videoWanted = true
        findViewById<View>(R.id.videoOverlay).visibility = View.VISIBLE
        findViewById<TextView>(R.id.videoPill).visibility = View.VISIBLE
        videoSurface?.let { startVideoDecoder() }
        Log.i(TAG, "lucy video overlay shown")
    }

    private fun hideVideoOverlay() {
        videoWanted = false
        stopVideoDecoder()
        findViewById<View>(R.id.videoOverlay).visibility = View.GONE
        findViewById<TextView>(R.id.videoPill).visibility = View.GONE
        findViewById<TextView>(R.id.videoCaption).visibility = View.GONE
        Log.i(TAG, "lucy video overlay hidden")
    }

    private fun startVideoDecoder() {
        val surface = videoSurface ?: return
        if (lucyVideo != null) return
        val decoder = LucyVideo()
        lucyVideo = decoder
        decoder.onVideoSize = { w, h -> ui.post { fitVideoSurface(w, h) } }
        decoder.start(surface)
    }

    /**
     * Bust crop: the portrait stream overscans a square viewport, so
     * Lucy fills the frame face-first and is never stretched. The
     * surface keeps the stream's aspect (uniform scale, no warp); the
     * viewport's clip does the cropping, and the black around the
     * square is the overlay itself.
     */
    private fun fitVideoSurface(w: Int, h: Int) {
        if (w <= 0 || h <= 0) return
        val view = findViewById<android.view.SurfaceView>(R.id.videoSurface)
        val viewport = 800 // square, full screen height
        val params = view.layoutParams as android.widget.FrameLayout.LayoutParams
        params.width = viewport
        params.height = (viewport.toFloat() * h / w).toInt()
        params.gravity = android.view.Gravity.TOP or android.view.Gravity.CENTER_HORIZONTAL
        // Start the crop just above her head: shoulders, not shoes.
        params.topMargin = -(params.height * BUST_TOP_FRACTION).toInt()
        view.layoutParams = params
        Log.i(TAG, "lucy video bust ${params.width}x${params.height} from ${w}x$h, top ${params.topMargin}")
    }

    private fun stopVideoDecoder() {
        lucyVideo?.stop()
        lucyVideo = null
    }

    private fun onLucyEvent(event: Map<String, Any?>) {
        // Cards and device commands win over the live-caption shortcut
        // below: a photo card carries its own caption key.
        if (event.containsKey("card")) {
            lucyCard(event)
            return
        }
        if (event.containsKey("cmd")) {
            lucyDeviceCommand(event)
            return
        }
        event["caption"]?.let { text ->
            lastCaption = text.toString()
            val partial = findViewById<TextView>(R.id.partialCaption)
            if (state == VoiceState.SPEAKING || state == VoiceState.LISTENING) {
                partial.text = lastCaption
            }
            if (findViewById<View>(R.id.videoOverlay).visibility == View.VISIBLE) {
                val overlay = findViewById<TextView>(R.id.videoCaption)
                overlay.visibility = View.VISIBLE
                overlay.text = lastCaption
            }
            if (event["final"] == true) Log.i(TAG, "lucy caption final: ${lastCaption.take(80)}")
            return
        }
        when {
            event["thinking"] == true && state != VoiceState.SPEAKING ->
                setState(VoiceState.THINKING, title = "Working on it.", body = "")
            event["speaking"] == true ->
                setState(VoiceState.SPEAKING, caption = "…", speakAloud = false)
            event["speaking"] == false ->
                if (inCall) setState(VoiceState.LISTENING, caption = "") else doneFromSpeech()
            event["suppressed"] == true -> {
                Log.i(TAG, "lucy: server suppressed the input")
                if (state == VoiceState.LISTENING) {
                    findViewById<TextView>(R.id.partialCaption).text = "Didn't catch that."
                }
            }
            event["flush_playback"] == true || event.containsKey("flushed") ->
                lucy?.flushSpeaker()
            event["call"] == "active" -> {
                inCall = true
                Log.i(TAG, "lucy call active (video=${event["video"]})")
                if (event["video"] == true) showVideoOverlay()
                setState(VoiceState.LISTENING, caption = "")
            }
            event["call"] == "ended" -> {
                inCall = false
                lucy?.flushSpeaker()
                hideVideoOverlay()
                Log.i(TAG, "lucy call ended: ${event["reason"]}")
                setState(VoiceState.IDLE)
            }
            event["call"] == "failed" -> {
                inCall = false
                Log.w(TAG, "lucy call failed: ${event["error"]}")
                setState(VoiceState.ERROR, title = "Couldn't reach Lucy.",
                    body = event["error"]?.toString().orEmpty(), action = "Try again")
            }
        }
    }

    private fun doneFromSpeech() {
        val keep = activeCard == "timer" || activeCard == "recipe"
        setState(VoiceState.DONE, title = "Done.", body = lastCaption, keepCard = keep)
    }

    private fun lucyCard(event: Map<String, Any?>) {
        fun num(key: String): Int = (event[key] as? Number)?.toInt() ?: 0
        fun str(key: String): String = event[key]?.toString().orEmpty()
        val intent = Intent()
        for ((key, value) in event) {
            when (value) {
                is String -> intent.putExtra(key, value)
                is Number -> if (key == "seconds" || key == "timersec" || key == "progress") {
                    intent.putExtra(key, value.toInt())
                } else {
                    intent.putExtra(key, value.toDouble())
                }
                is Boolean -> intent.putExtra(key, value)
            }
        }
        when (event["card"]?.toString()) {
            "timer" -> showTimerCard(str("label").ifEmpty { "Timer" }, num("seconds").coerceAtLeast(1))
            "recipe" -> showRecipeCard(intent)
            "facts", "list", "score" -> showFactsCard(intent)
            "photo" -> showPhotoCard(intent)
            "clear" -> clearCard()
            else -> Log.i(TAG, "lucy card ignored: ${event["card"]}")
        }
    }

    private fun lucyDeviceCommand(event: Map<String, Any?>) {
        when (event["cmd"]?.toString()) {
            "volume" -> {
                val fraction = (event["volume"] as? Number)?.toDouble()?.coerceIn(0.0, 1.0) ?: return
                val audio = getSystemService(AUDIO_SERVICE) as? android.media.AudioManager ?: return
                val max = audio.getStreamMaxVolume(android.media.AudioManager.STREAM_MUSIC)
                audio.setStreamVolume(android.media.AudioManager.STREAM_MUSIC, (fraction * max).toInt(), 0)
                Log.i(TAG, "lucy volume ${(fraction * 100).toInt()}%")
            }
            "brightness" -> {
                val fraction = (event["brightness"] as? Number)?.toDouble()?.coerceIn(0.05, 1.0) ?: return
                window.attributes = window.attributes.apply { screenBrightness = fraction.toFloat() }
                Log.i(TAG, "lucy brightness ${(fraction * 100).toInt()}%")
            }
            "health" -> sendLucyHealth()
            else -> Log.i(TAG, "lucy command ignored: ${event["cmd"]}")
        }
    }

    private fun sendLucyHealth() {
        val battery = registerReceiver(null, android.content.IntentFilter(
            android.content.Intent.ACTION_BATTERY_CHANGED))
        val level = battery?.getIntExtra(android.os.BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = battery?.getIntExtra(android.os.BatteryManager.EXTRA_SCALE, 100) ?: 100
        val pct = if (level >= 0) (level * 100 / scale) else -1
        val version = runCatching { packageManager.getPackageInfo(packageName, 0).versionName }.getOrNull() ?: "dev"
        lucy?.sendCommand(
            """{"health":{"battery":$pct,"version":"$version","muted":${state == VoiceState.MUTED},"call":$inCall}}"""
        )
    }

    private fun showTourCard(index: Int) {
        val i = index.coerceIn(0, tourSteps.size - 1)
        activeCard = "tour"
        val card = mountCard(R.layout.card_tour)
        val (title, hint) = tourSteps[i]
        card.findViewById<TextView>(R.id.tourCounter).text = "Step ${i + 1} of ${tourSteps.size}"
        card.findViewById<TextView>(R.id.tourStep).text = "$title $hint"
        Log.i(TAG, "tour step ${i + 1}: $title")
        card.findViewById<Button>(R.id.tourNext).apply {
            text = if (i == tourSteps.size - 1) "Finish" else "Next"
            setOnClickListener {
                if (i == tourSteps.size - 1) {
                    Log.i(TAG, "tour finished")
                    finishSetup()
                    clearCard()
                    setState(VoiceState.DONE, title = "Tour done.", body = "Sixty seconds, flat.")
                } else {
                    showTourCard(i + 1)
                }
            }
        }
    }

    private fun showStartersCard(intent: Intent) {
        activeCard = "starters"
        val card = mountCard(R.layout.card_starters)
        card.findViewById<TextView>(R.id.startersGreeting).text =
            intent.getStringExtra("greeting") ?: "What sounds good?"
        fun start(what: String) {
            Log.i(TAG, "starter tapped: $what")
            finishSetup()
            clearCard()
            setState(VoiceState.THINKING, title = "Starting $what.", body = "")
        }
        card.findViewById<Button>(R.id.starterDinner).setOnClickListener { start("tonight's dinner") }
        card.findViewById<Button>(R.id.starterBriefing).setOnClickListener { start("the morning briefing") }
        card.findViewById<Button>(R.id.starterTimer).setOnClickListener { start("a timer") }
    }

    private fun renderIdle() {
        val hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
        val greeting = when (hour) {
            in 5..11 -> "Good morning."
            in 12..16 -> "Good afternoon."
            in 17..21 -> "Good evening."
            else -> "Still up?"
        }
        renderStage(greeting, ambientLine(connection, null, null), null, null)
    }

    private fun swapText(view: TextView, text: String) {
        // Cancel first: a rapid A->B->A must not let B's pending fade
        // install stale text after A returns early on the same check.
        view.animate().cancel()
        view.alpha = 1f
        if (view.text.toString() == text) return
        view.animate().alpha(0f).setDuration(150).withEndAction {
            view.text = text
            view.animate().alpha(1f).setDuration(150).start()
        }.start()
    }

    private fun renderStage(title: String?, body: String?, steps: String?, stamp: String?) {
        swapText(findViewById(R.id.stageTitle), title ?: "")
        swapText(findViewById(R.id.stageBody), body ?: "")
        val stepsView = findViewById<TextView>(R.id.stageSteps)
        stepsView.visibility = if (steps.isNullOrEmpty()) View.GONE else View.VISIBLE
        stepsView.text = steps ?: ""
        val stampView = findViewById<TextView>(R.id.doneStamp)
        stampView.visibility = if (stamp.isNullOrEmpty()) View.GONE else View.VISIBLE
        stampView.text = stamp ?: ""
    }

    private fun doneStampText(): String {
        val now = Calendar.getInstance().time
        return "Done " + SimpleDateFormat("h:mm a", Locale.US).format(now)
    }

    private fun tickClock() {
        val now = Calendar.getInstance().time
        val time = SimpleDateFormat("h:mm", Locale.US).format(now)
        findViewById<TextView>(R.id.clock).text = time
        findViewById<TextView>(R.id.videoClock)?.text = time
        findViewById<TextView>(R.id.date).text =
            SimpleDateFormat("EEE, MMM d", Locale.US).format(now)
    }

    // ---------- live mic level: MicFeed, the single recorder (see it) ----------

    companion object {
        private const val TAG = "LucyCharm"

        /** Crop starts this far down the portrait stream (0 = top). */
        private const val BUST_TOP_FRACTION = 0.015f
    }
}
