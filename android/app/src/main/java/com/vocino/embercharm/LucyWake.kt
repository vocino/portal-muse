package com.vocino.embercharm

import android.content.Context
import android.util.Log
import java.io.File
import org.vosk.Model
import org.vosk.Recognizer

/**
 * On-device "Hey Lucy" spotter. Vosk with a two-word grammar, fed 16 kHz
 * frames from the shared [MicFeed] — no second recorder, no network, no
 * audio leaving the Portal. Suppressed while Lucy speaks or a call runs.
 */
class LucyWake(context: Context) {
    private val appContext = context.applicationContext
    private var model: Model? = null
    private var recognizer: Recognizer? = null
    private var ready = false
    private var starting = false

    @Volatile var suppressed = true
    @Volatile var enabled = false

    /** Fired on the feeder thread; keep it short, hop to ui as needed. */
    var onWake: (() -> Unit)? = null

    private var lastWakeAt = 0L

    /**
     * Unpacks the model (once) and builds the recognizer, off the main
     * thread. Safe to call repeatedly; extra calls are no-ops.
     */
    fun start() {
        synchronized(this) {
            if (ready || starting) return
            starting = true
        }
        Thread({
            try {
                val dir = File(appContext.filesDir, MODEL_DIR)
                if (!File(dir, READY).exists()) {
                    Log.i(TAG, "wake: unpacking model (one-time, ~68MB)")
                    dir.deleteRecursively()
                    copyAssetDir(MODEL_ASSET, dir)
                    File(dir, READY).writeText("ok")
                }
                val m = Model(dir.absolutePath)
                val r = Recognizer(m, RATE.toFloat(), GRAMMAR)
                synchronized(this) {
                    model = m
                    recognizer = r
                    ready = true
                    starting = false
                }
                Log.i(TAG, "wake: spotter ready")
            } catch (e: Exception) {
                synchronized(this) { starting = false }
                Log.w(TAG, "wake: spotter failed: ${e.javaClass.simpleName} ${e.message}")
            }
        }, "LucyWakeInit").apply { isDaemon = true }.start()
    }

    fun feed(frames: ShortArray, count: Int) {
        val r = synchronized(this) { recognizer.takeIf { ready } } ?: return
        if (!enabled || suppressed || count <= 0) return
        if (System.currentTimeMillis() - lastWakeAt < COOLDOWN_MS) return
        try {
            if (r.acceptWaveForm(frames, count)) {
                val text = r.result
                if (text.contains("\"hey lucy\"")) {
                    lastWakeAt = System.currentTimeMillis()
                    Log.i(TAG, "wake: hey lucy")
                    r.reset()
                    onWake?.invoke()
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "wake: feed failed: ${e.javaClass.simpleName}")
        }
    }

    /** Call when suppression lifts so stale audio can't false-wake. */
    fun resetAfterSuppression() {
        try {
            synchronized(this) { recognizer }?.reset()
        } catch (ignored: Exception) {
        }
    }

    fun stop() {
        synchronized(this) {
            ready = false
            starting = false
        }
        try {
            recognizer?.close()
        } catch (ignored: Exception) {
        }
        try {
            model?.close()
        } catch (ignored: Exception) {
        }
        recognizer = null
        model = null
    }

    private fun copyAssetDir(assetPath: String, dest: File) {
        val assets = appContext.assets
        val entries = assets.list(assetPath) ?: return
        if (entries.isEmpty()) {
            dest.parentFile?.mkdirs()
            assets.open(assetPath).use { input ->
                dest.outputStream().use { input.copyTo(it) }
            }
            return
        }
        dest.mkdirs()
        for (entry in entries) {
            copyAssetDir("$assetPath/$entry", File(dest, entry))
        }
    }

    companion object {
        private const val TAG = "LucyWake"
        private const val MODEL_ASSET = "vosk-model-small-en-us-0.15"
        private const val MODEL_DIR = "vosk-model"
        private const val READY = ".ready"
        private const val RATE = 16000
        private const val COOLDOWN_MS = 3000L
        private const val GRAMMAR = "[\"hey lucy\", \"[unk]\"]"
    }
}
