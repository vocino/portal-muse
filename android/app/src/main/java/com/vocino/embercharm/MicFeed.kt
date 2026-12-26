package com.vocino.embercharm

import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.util.Log
import kotlin.math.sqrt

/**
 * The one and only microphone owner. This Portal's mic is exclusive
 * even inside the process: the second AudioRecord to open starves while
 * the first lives, and a recorder stuck in a blocking read never
 * releases. So there is exactly one recorder, one thread, running for
 * the life of the process, fanning out to taps. Starting a second
 * recorder anywhere else reintroduces silent starvation — don't.
 *
 * Taps must never block: level for the meter, frames for the link (and
 * later the wake word). Waiting audio stays in this process; only the
 * link tap forwards, and only to the house daemon over USB.
 */
class MicFeed {

    /** RMS level 0..1, about every read, on the feed thread. */
    var onLevel: ((Float) -> Unit)? = null

    /** Raw 16 kHz mono frames, on the feed thread. Copies nothing. */
    var onFrames: ((ShortArray, Int) -> Unit)? = null

    /** When false the frames tap still fires, but silenced. Unused now. */
    @Volatile
    var framesLive = true

    private var worker: Thread? = null

    @Volatile
    private var rec: AudioRecord? = null

    @Volatile
    var running = false
        private set

    fun start() {
        synchronized(this) {
            if (running) return
            running = true
            worker = Thread({ loop() }, "mic-feed").also { it.start() }
        }
    }

    fun stop() {
        val thread: Thread?
        synchronized(this) {
            if (!running) return
            running = false
            thread = worker
            worker = null
        }
        thread?.interrupt()
        thread?.join(1000)
        if (thread?.isAlive == true) {
            // A read that ignores its non-blocking flag is the only way
            // to get here; stop() unblocks it from the outside.
            Log.w(TAG, "mic feed stuck in read; forcing stop")
            try {
                rec?.stop()
            } catch (ignored: Exception) {
            }
            thread.join(2000)
            if (thread.isAlive) Log.w(TAG, "mic feed would not die")
        }
    }

    private fun loop() {
        val minBuf = AudioRecord.getMinBufferSize(
            RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT
        )
        if (minBuf <= 0) {
            Log.w(TAG, "mic feed: no buffer size at 16k")
            return
        }
        val r = try {
            AudioRecord(
                MediaRecorder.AudioSource.MIC, RATE,
                AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT,
                minBuf * 2,
            )
        } catch (e: Exception) {
            Log.w(TAG, "mic feed open failed: ${e.javaClass.simpleName}")
            return
        }
        rec = r
        if (r.state != AudioRecord.STATE_INITIALIZED) {
            Log.w(TAG, "mic feed not initialized at 16k")
            r.release()
            rec = null
            return
        }
        Log.i(TAG, "mic feed live 16k mono (minBuf $minBuf)")
        val buf = ShortArray(1024)
        var smooth = 0f
        var starvedAt = 0L
        var logAt = 0L
        try {
            r.startRecording()
            Log.i(TAG, "mic recording")
            while (running && !Thread.currentThread().isInterrupted) {
                val n = r.read(buf, 0, buf.size, AudioRecord.READ_NON_BLOCKING)
                if (n <= 0) {
                    val now = System.currentTimeMillis()
                    if (starvedAt == 0L) starvedAt = now
                    if (now - starvedAt > 5000 && now - logAt > 1000) {
                        logAt = now
                        Log.w(TAG, "mic feed starved %.0fs (contended?)".format((now - starvedAt) / 1000f))
                    }
                    try {
                        Thread.sleep(10)
                    } catch (ie: InterruptedException) {
                        break
                    }
                    continue
                }
                starvedAt = 0L
                // Muted silences everything downstream: levels fall to
                // zero and the link keeps time with silence, never content.
                if (!framesLive) java.util.Arrays.fill(buf, 0, n, 0.toShort())
                var sum = 0.0
                for (i in 0 until n) sum += buf[i] * buf[i].toDouble()
                val rms = sqrt(sum / n).toFloat()
                smooth += ((rms / 1000f).coerceIn(0f, 1f) - smooth) * 0.3f
                onLevel?.invoke(smooth)
                onFrames?.invoke(buf, n)
                val now = System.currentTimeMillis()
                if (now - logAt > 5000) {
                    logAt = now
                    Log.i(TAG, "mic rms=%.1f level=%.2f".format(rms, smooth))
                }
            }
        } catch (e: InterruptedException) {
            // shutdown
        } catch (e: Exception) {
            Log.w(TAG, "mic feed ended: ${e.javaClass.simpleName}")
        } finally {
            try {
                r.stop()
            } catch (ignored: Exception) {
            }
            r.release()
            rec = null
            Log.i(TAG, "mic feed stopped")
        }
    }

    companion object {
        private const val TAG = "EmberCharm"
        const val RATE = 16000
    }
}
