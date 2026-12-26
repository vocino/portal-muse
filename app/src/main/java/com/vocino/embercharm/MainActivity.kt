package com.vocino.embercharm

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.View
import android.widget.TextView
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale
import kotlin.math.sqrt

class MainActivity : Activity() {

    enum class VoiceState {
        IDLE, LISTENING, THINKING, SPEAKING, DONE
    }

    private val ui = Handler(Looper.getMainLooper())
    private var state = VoiceState.IDLE
    private var micThread: Thread? = null
    private var returnToIdle: Runnable? = null
    private var demoLevel: Float? = null

    private val clockTick = object : Runnable {
        override fun run() {
            tickClock()
            ui.postDelayed(this, 1000)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        hideSystemBars()
        renderIdle()
        tickClock()
        handleStateIntent(intent)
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
        startMic()
    }

    override fun onPause() {
        ui.removeCallbacks(clockTick)
        stopMic()
        super.onPause()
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
    // is the same one the backend will call.

    private fun handleStateIntent(intent: Intent?) {
        val name = intent?.getStringExtra("state") ?: return
        val next = try {
            VoiceState.valueOf(name.uppercase(Locale.US))
        } catch (e: IllegalArgumentException) {
            Log.w(TAG, "unknown state $name")
            return
        }
        demoLevel = if (intent.hasExtra("demolevel")) {
            intent.getFloatExtra("demolevel", 0f).coerceIn(0f, 1f).also {
                Log.i(TAG, "demo level $it (screenshot layout proof; mic stays live)")
            }
        } else {
            null
        }
        setState(
            next,
            caption = intent.getStringExtra("caption"),
            title = intent.getStringExtra("title"),
            body = intent.getStringExtra("body"),
            steps = intent.getStringExtra("steps"),
        )
    }

    private fun setState(
        next: VoiceState,
        caption: String? = null,
        title: String? = null,
        body: String? = null,
        steps: String? = null,
    ) {
        returnToIdle?.let { ui.removeCallbacks(it) }
        returnToIdle = null
        state = next
        Log.i(TAG, "state -> $next")

        val pill = findViewById<TextView>(R.id.statePill)
        val partial = findViewById<TextView>(R.id.partialCaption)
        val levelBar = findViewById<LevelBarView>(R.id.levelBar)
        val dim = findViewById<View>(R.id.stageDim)
        val orb = findViewById<EmberOrbView>(R.id.orb)

        pill.text = when (next) {
            VoiceState.THINKING -> "WORKING"
            else -> next.name
        }
        partial.visibility =
            if (next == VoiceState.LISTENING || next == VoiceState.SPEAKING) View.VISIBLE else View.GONE
        levelBar.visibility =
            if (next == VoiceState.LISTENING || next == VoiceState.SPEAKING) View.VISIBLE else View.GONE
        if (caption != null) partial.text = caption

        if (next == VoiceState.LISTENING) {
            dim.visibility = View.VISIBLE
            dim.alpha = 0f
            dim.animate().alpha(1f).setDuration(300).start()
        } else {
            dim.animate().cancel()
            dim.visibility = View.GONE
        }

        orb.mode = when (next) {
            VoiceState.IDLE -> EmberOrbView.Mode.IDLE
            VoiceState.LISTENING -> EmberOrbView.Mode.LISTENING
            VoiceState.THINKING -> EmberOrbView.Mode.THINKING
            VoiceState.SPEAKING -> EmberOrbView.Mode.SPEAKING
            VoiceState.DONE -> EmberOrbView.Mode.IDLE
        }

        when (next) {
            VoiceState.IDLE -> renderIdle()
            VoiceState.LISTENING -> renderStage(title, body, null, null)
            VoiceState.THINKING -> renderStage(title, body, steps, null)
            VoiceState.SPEAKING -> renderStage(title, body, null, null)
            VoiceState.DONE -> {
                orb.celebrate()
                renderStage(title, body, null, doneStampText())
                returnToIdle = Runnable {
                    Log.i(TAG, "done: 60 s elapsed, returning to ambient")
                    setState(VoiceState.IDLE)
                }.also { ui.postDelayed(it, 60_000) }
                Log.i(TAG, "done: returning to ambient in 60 s")
            }
        }
    }

    private fun renderIdle() {
        val hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
        val greeting = when (hour) {
            in 5..11 -> "Good morning."
            in 12..16 -> "Good afternoon."
            in 17..21 -> "Good evening."
            else -> "Still up?"
        }
        renderStage(greeting, "Say \u201CHey Ember\u201D to begin.", null, null)
    }

    private fun renderStage(title: String?, body: String?, steps: String?, stamp: String?) {
        findViewById<TextView>(R.id.stageTitle).text = title ?: ""
        findViewById<TextView>(R.id.stageBody).text = body ?: ""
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
        findViewById<TextView>(R.id.clock).text =
            SimpleDateFormat("h:mm", Locale.US).format(now)
        findViewById<TextView>(R.id.date).text =
            SimpleDateFormat("EEE, MMM d", Locale.US).format(now)
    }

    // ---------- live mic level (room RMS only, never content) ----------

    private fun startMic() {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            Log.w(TAG, "mic permission missing; level meter parked at 0")
            return
        }
        if (micThread != null) return
        val rate = 16000
        val minBuf = AudioRecord.getMinBufferSize(rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        if (minBuf <= 0) {
            Log.w(TAG, "no mic buffer size; meter parked")
            return
        }
        val rec = try {
            AudioRecord(
                MediaRecorder.AudioSource.MIC, rate,
                AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT,
                minBuf * 2,
            )
        } catch (e: Exception) {
            Log.w(TAG, "mic open failed: ${e.javaClass.simpleName}")
            return
        }
        if (rec.state != AudioRecord.STATE_INITIALIZED) {
            Log.w(TAG, "mic not initialized; meter parked")
            rec.release()
            return
        }
        Log.i(TAG, "mic starting 16k mono")
        val thread = Thread({
            val buf = ShortArray(1024)
            var smooth = 0f
            var logAt = 0L
            var starvedAt = 0L
            try {
                rec.startRecording()
                Log.i(TAG, "mic recording")
                while (!Thread.currentThread().isInterrupted) {
                    // Non-blocking: a starved recorder must report, never hang.
                    val n = rec.read(buf, 0, buf.size, AudioRecord.READ_NON_BLOCKING)
                    if (n <= 0) {
                        val now = System.currentTimeMillis()
                        if (starvedAt == 0L) starvedAt = now
                        if (now - starvedAt > 5000 && now - logAt > 1000) {
                            logAt = now
                            Log.w(TAG, "mic starved %.0fs (contended?)".format((now - starvedAt) / 1000f))
                        }
                        try {
                            Thread.sleep(10)
                        } catch (ie: InterruptedException) {
                            break
                        }
                        continue
                    }
                    starvedAt = 0L
                    var sum = 0.0
                    for (i in 0 until n) sum += buf[i] * buf[i].toDouble()
                    val rms = sqrt(sum / n).toFloat()
                    smooth += ((rms / 1000f).coerceIn(0f, 1f) - smooth) * 0.3f
                    val now = System.currentTimeMillis()
                    if (now - logAt > 1000) {
                        logAt = now
                        Log.i(TAG, "mic rms=%.1f level=%.2f".format(rms, smooth))
                    }
                    val level = demoLevel ?: smooth
                    ui.post {
                        findViewById<LevelBarView>(R.id.levelBar)?.level = level
                        val orb = findViewById<EmberOrbView>(R.id.orb)
                        if (state == VoiceState.LISTENING) orb?.voiceLevel = level
                    }
                }
            } catch (e: Exception) {
                Log.w(TAG, "mic loop ended: ${e.javaClass.simpleName}")
            } finally {
                try {
                    rec.stop()
                } catch (ignored: Exception) {
                }
                rec.release()
            }
        }, "mic-level")
        micThread = thread
        thread.start()
    }

    private fun stopMic() {
        micThread?.interrupt()
        micThread = null
    }

    companion object {
        private const val TAG = "EmberCharm"
    }
}
