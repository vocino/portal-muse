package com.vocino.embercharm

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.util.Log
import java.io.DataInputStream
import java.io.DataOutputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.sqrt

/**
 * The Portal's end of the Lucy USB link: one TCP connection to the Zetatech
 * daemon over `adb reverse` (see lucy-voice/protocol.py for the framing).
 *
 * Mic PCM streams up, speaker PCM and H.264 come down, JSON events both
 * ways. Reconnects with backoff; quiet when the daemon isn't there. The
 * link owns the microphone while connected — the level meter feeds from
 * these same frames instead of opening a second recorder.
 */
class LucyLink {

    /** JSON events from the daemon, on the read thread. */
    var onEvent: ((Map<String, Any?>) -> Unit)? = null

    /** Link up/down, on the read thread. */
    var onLinked: ((Boolean) -> Unit)? = null

    /** Mic streaming or not, on the mic thread. */
    var onMicActive: ((Boolean) -> Unit)? = null

    /** Mic level 0..1 for the meter, on the mic thread. */
    var onLevel: ((Float) -> Unit)? = null

    /** One Annex-B access unit per call, on the read thread. */
    var onVideoUnit: ((ByteArray) -> Unit)? = null

    /** Muted: the mic keeps time with silence frames, never content. */
    @Volatile
    var muted = false

    private val running = AtomicBoolean(false)
    private var worker: Thread? = null
    private var mic: Thread? = null
    private var speaker: Thread? = null
    private val speakerQueue = ArrayBlockingQueue<ByteArray>(16)

    @Volatile
    private var sock: Socket? = null
    private val sendLock = Any()

    // All socket writes leave from background threads: Android throws
    // NetworkOnMainThreadException for UI-thread writes, which silently
    // ate every command until this executor existed.
    private val sender = java.util.concurrent.Executors.newSingleThreadExecutor()

    @Volatile
    private var backoffMs = 1000L

    @Volatile
    private var track: AudioTrack? = null

    // Played-byte accounting for the daemon's half-duplex gate.
    private var writtenTotal = 0L
    private var ackBase = 0L
    private var lastAckSent = 0L
    private var lastAckAt = 0L

    fun start() {
        if (!running.compareAndSet(false, true)) return
        worker = Thread({ connectLoop() }, "lucy-link").also { it.start() }
    }

    fun stop() {
        running.set(false)
        sender.shutdownNow()
        try {
            sock?.close()
        } catch (ignored: Exception) {
        }
        worker?.interrupt()
        mic?.interrupt()
        speaker?.interrupt()
        try {
            worker?.join(2000)
        } catch (ignored: Exception) {
        }
        worker = null
        mic = null
        speaker = null
    }

    val linked: Boolean
        get() = sock?.let { it.isConnected && !it.isClosed } == true

    // ---------- connection ----------

    private fun connectLoop() {
        while (running.get()) {
            try {
                val s = Socket()
                s.tcpNoDelay = true
                s.connect(InetSocketAddress("127.0.0.1", LINK_PORT), 3000)
                sock = s
                Log.i(TAG, "lucy tcp up; waiting for daemon hello")
                onLinked?.invoke(true)
                // Audio starts on the daemon's hello, not on TCP connect:
                // a dead reverse accepts-then-EOFs, and the mic must not
                // churn against that.
                readLoop(DataInputStream(s.getInputStream()))
            } catch (e: InterruptedException) {
                break
            } catch (e: Exception) {
                if (running.get()) Log.i(TAG, "lucy link down (${e.javaClass.simpleName}); retry ${backoffMs}ms")
            } finally {
                stopAudio()
                try {
                    sock?.close()
                } catch (ignored: Exception) {
                }
                sock = null
                onLinked?.invoke(false)
            }
            if (!running.get()) break
            try {
                Thread.sleep(backoffMs)
            } catch (ie: InterruptedException) {
                break
            }
            backoffMs = (backoffMs * 2).coerceAtMost(15000L)
        }
    }

    private fun readLoop(input: DataInputStream) {
        val header = ByteArray(5)
        while (running.get()) {
            input.readFully(header)
            val length = ByteBuffer.wrap(header, 0, 4).order(ByteOrder.BIG_ENDIAN).int
            val type = header[4].toInt() and 0xFF
            if (length < 1 || length - 1 > MAX_FRAME) throw IllegalStateException("over-bound frame")
            val payload = ByteArray(length - 1)
            input.readFully(payload)
            when (type) {
                SPKR_DOWN -> speakerQueue.offer(payload)
                VIDEO_DOWN -> onVideoUnit?.invoke(payload)
                JSON_DOWN -> decodeJson(payload)?.let {
                    if (it["hello"] == "lucyd") {
                        Log.i(TAG, "lucy hello from daemon; starting audio")
                        backoffMs = 1000L
                        startMic()
                        startSpeaker()
                    } else {
                        onEvent?.invoke(it)
                    }
                }
                PING -> sendFrame(PONG, payload)
                else -> Log.i(TAG, "lucy skips frame type $type")
            }
        }
    }

    private fun decodeJson(payload: ByteArray): Map<String, Any?>? {
        // Tiny decoder: flat string/boolean/number values only. The daemon
        // sends small flat objects; anything richer waits for a real need.
        val text = try {
            String(payload, Charsets.UTF_8)
        } catch (e: Exception) {
            return null
        }
        if (!text.startsWith("{") || !text.endsWith("}")) return null
        val out = mutableMapOf<String, Any?>()
        var i = 1
        fun skipWs() {
            while (i < text.length && text[i].isWhitespace()) i++
        }
        fun readString(): String? {
            if (i >= text.length || text[i] != '"') return null
            i++
            val sb = StringBuilder()
            while (i < text.length) {
                val c = text[i++]
                if (c == '"') return sb.toString()
                if (c == '\\' && i < text.length) {
                    when (val e = text[i++]) {
                        'n' -> sb.append('\n')
                        't' -> sb.append('\t')
                        'r' -> sb.append('\r')
                        '"' -> sb.append('"')
                        '\\' -> sb.append('\\')
                        'u' -> {
                            val hex = text.substring(i.coerceAtMost(text.length - 4), text.length)
                                .take(4)
                            sb.append(hex.toIntOrNull(16)?.toChar() ?: '?')
                            i += 4
                        }
                        else -> sb.append(e)
                    }
                } else {
                    sb.append(c)
                }
            }
            return null
        }
        try {
            while (true) {
                skipWs()
                if (i < text.length && text[i] == '}') break
                val key = readString() ?: return null
                skipWs()
                if (i >= text.length || text[i] != ':') return null
                i++
                skipWs()
                val value: Any? = when {
                    i < text.length && text[i] == '"' -> readString() ?: return null
                    text.startsWith("true", i) -> {
                        i += 4
                        true
                    }
                    text.startsWith("false", i) -> {
                        i += 5
                        false
                    }
                    text.startsWith("null", i) -> {
                        i += 4
                        null
                    }
                    else -> {
                        val start = i
                        while (i < text.length && (text[i].isDigit() || text[i] == '.' ||
                                text[i] == '-' || text[i] == '+' || text[i] == 'e' ||
                                text[i] == 'E')
                        ) i++
                        text.substring(start, i).toDoubleOrNull() ?: return null
                    }
                }
                out[key] = value
                skipWs()
                if (i < text.length && text[i] == ',') {
                    i++
                } else {
                    break
                }
            }
        } catch (e: Exception) {
            return null
        }
        return out
    }

    // ---------- sending ----------

    private fun sendFrame(type: Int, payload: ByteArray) {
        val s = sock ?: return
        synchronized(sendLock) {
            try {
                val out = DataOutputStream(s.getOutputStream())
                val header = ByteBuffer.allocate(5).order(ByteOrder.BIG_ENDIAN)
                header.putInt(payload.size + 1)
                header.put(type.toByte())
                out.write(header.array())
                out.write(payload)
                out.flush()
            } catch (e: Exception) {
                throw IllegalStateException("send failed: ${e.javaClass.simpleName}")
            }
        }
    }

    fun sendCommand(json: String) {
        try {
            sender.execute {
                try {
                    sendFrame(JSON_UP, json.toByteArray(Charsets.UTF_8))
                } catch (e: Exception) {
                    Log.w(TAG, "lucy command unsent (${e.javaClass.simpleName})")
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "lucy sender gone (${e.javaClass.simpleName})")
        }
    }

    fun startCall() = sendCommand("""{"cmd":"start_call"}""")

    fun endCall() = sendCommand("""{"cmd":"end_call"}""")

    private fun sendAck() {
        val head = try {
            track?.playbackHeadPosition ?: 0
        } catch (e: Exception) {
            0
        }
        val played = ackBase + (if (head > 0) head * 2L else 0L)
        if (played != lastAckSent) {
            lastAckSent = played
            sendCommand("""{"ack_bytes":$played}""")
        }
    }

    // ---------- mic ----------

    private fun startMic() {
        if (mic?.isAlive == true) return
        mic = Thread({
            // The Portal's HAL speaks 16 kHz; a 24 kHz recorder initializes
            // but never delivers. Capture native, upsample to the link's
            // 24 kHz by linear interpolation (precedent: the SDK's own
            // 24<->48 kHz adapters). Non-blocking reads: a starved
            // recorder must report, never hang the thread.
            val minBuf = AudioRecord.getMinBufferSize(
                MIC_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT
            )
            if (minBuf <= 0) {
                Log.w(TAG, "lucy mic: no buffer size at 16k")
                return@Thread
            }
            val rec = try {
                AudioRecord(
                    MediaRecorder.AudioSource.MIC, MIC_RATE,
                    AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT,
                    minBuf * 2,
                )
            } catch (e: Exception) {
                Log.w(TAG, "lucy mic open failed: ${e.javaClass.simpleName}")
                return@Thread
            }
            if (rec.state != AudioRecord.STATE_INITIALIZED) {
                Log.w(TAG, "lucy mic not initialized at 16k")
                rec.release()
                return@Thread
            }
            Log.i(TAG, "lucy mic streaming 16k native, upsampling to 24k (minBuf $minBuf)")
            onMicActive?.invoke(true)
            val buf = ShortArray(1024)
            val acc = ShortArray(MIC_FRAME * 4)
            var accLen = 0
            val bytes = ByteArray(FRAME_BYTES)
            val silence = ByteArray(FRAME_BYTES)
            var smooth = 0f
            var starvedAt = 0L
            var logAt = 0L
            var sent = 0L
            try {
                rec.startRecording()
                Log.i(TAG, "lucy mic recording")
                while (running.get() && linked && !Thread.currentThread().isInterrupted) {
                    val n = rec.read(buf, 0, buf.size, AudioRecord.READ_NON_BLOCKING)
                    if (n <= 0) {
                        val now = System.currentTimeMillis()
                        if (starvedAt == 0L) starvedAt = now
                        if (now - starvedAt > 5000 && now - logAt > 1000) {
                            logAt = now
                            Log.w(TAG, "lucy mic starved %.0fs (contended?)".format((now - starvedAt) / 1000f))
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
                    onLevel?.invoke(smooth)
                    if (muted) {
                        sendFrame(MIC_UP, silence)
                        continue
                    }
                    var off = 0
                    while (off < n) {
                        val take = minOf(n - off, acc.size - accLen)
                        System.arraycopy(buf, off, acc, accLen, take)
                        accLen += take
                        off += take
                        while (accLen >= MIC_FRAME) {
                            upsample16to24(acc, bytes)
                            sendFrame(MIC_UP, bytes.copyOf(FRAME_BYTES))
                            sent++
                            val left = accLen - MIC_FRAME
                            System.arraycopy(acc, MIC_FRAME, acc, 0, left)
                            accLen = left
                        }
                    }
                }
            } catch (e: InterruptedException) {
                // shutdown
            } catch (e: Exception) {
                Log.w(TAG, "lucy mic ended: ${e.javaClass.simpleName}")
            } finally {
                onMicActive?.invoke(false)
                Log.i(TAG, "lucy mic stopped ($sent frames sent)")
                try {
                    rec.stop()
                } catch (ignored: Exception) {
                }
                rec.release()
            }
        }, "lucy-mic").also { it.start() }
    }

    /**
     * 640 native samples in [src] to 960 link samples out, little-endian.
     * Every third output sample lands exactly on an input; the rest are
     * the linear blend of their neighbors.
     */
    private fun upsample16to24(src: ShortArray, out: ByteArray) {
        var si = 0
        var frac = 0 // thirds of the way from src[si] to src[si+1]
        for (oi in 0 until FRAME_SAMPLES) {
            val a = src[si].toInt()
            val b = src[(si + 1).coerceAtMost(MIC_FRAME - 1)].toInt()
            val v = (a * (3 - frac) + b * frac + 1) / 3
            out[oi * 2] = (v and 0xFF).toByte()
            out[oi * 2 + 1] = ((v shr 8) and 0xFF).toByte()
            frac += 2
            if (frac >= 3) {
                frac -= 3
                si++
            }
        }
    }

    // ---------- speaker ----------

    private fun startSpeaker() {
        if (speaker?.isAlive == true) return
        speakerQueue.clear()
        writtenTotal = 0L
        ackBase = 0L
        lastAckSent = -1L
        lastAckAt = 0L
        speaker = Thread({
            val minBuf = AudioTrack.getMinBufferSize(
                SAMPLE_RATE, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT
            )
            if (minBuf <= 0) {
                Log.w(TAG, "lucy speaker: no buffer size at 24k")
                return@Thread
            }
            val attributes = AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                .build()
            val format = AudioFormat.Builder()
                .setSampleRate(SAMPLE_RATE)
                .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                .build()
            val t = try {
                AudioTrack.Builder()
                    .setAudioAttributes(attributes)
                    .setAudioFormat(format)
                    // ~320 ms of track buffer: reply audio arrives from the
                    // network in bursts, and an 80 ms buffer underruns on
                    // every jitter spike (8 underruns in one 4.6 s reply).
                    .setBufferSizeInBytes((minBuf * 2).coerceAtLeast(FRAME_BYTES * 8))
                    .setTransferMode(AudioTrack.MODE_STREAM)
                    .setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY)
                    .build()
            } catch (e: Exception) {
                Log.w(TAG, "lucy speaker open failed: ${e.javaClass.simpleName}")
                return@Thread
            }
            if (t.state != AudioTrack.STATE_INITIALIZED) {
                Log.w(TAG, "lucy speaker not initialized at 24k")
                t.release()
                return@Thread
            }
            track = t
            Log.i(TAG, "lucy speaker live 24k mono (minBuf $minBuf)")
            var teleAt = 0L
            try {
                // Prebuffer one frame so playback never starts dry: play()
                // before data guarantees the first underrun.
                val first = speakerQueue.poll(5, java.util.concurrent.TimeUnit.SECONDS)
                if (first == null) {
                    Log.i(TAG, "lucy speaker: no audio in 5 s, playing anyway")
                } else {
                    var off = 0
                    while (off < first.size) {
                        val n = t.write(first, off, first.size - off)
                        if (n <= 0) break
                        off += n
                    }
                    writtenTotal += first.size
                }
                t.play()
                while (running.get() && linked && !Thread.currentThread().isInterrupted) {
                    val chunk = speakerQueue.poll(100, java.util.concurrent.TimeUnit.MILLISECONDS)
                    if (chunk != null) {
                        var off = 0
                        while (off < chunk.size) {
                            val n = t.write(chunk, off, chunk.size - off)
                            if (n <= 0) break
                            off += n
                        }
                        writtenTotal += chunk.size
                    }
                    val now = System.currentTimeMillis()
                    if (now - lastAckAt > 200) {
                        lastAckAt = now
                        try {
                            sendAck()
                        } catch (ignored: Exception) {
                        }
                    }
                    if (now - teleAt > 5000) {
                        teleAt = now
                        val head = try {
                            t.playbackHeadPosition
                        } catch (e: Exception) {
                            -1
                        }
                        val under = try {
                            t.underrunCount
                        } catch (e: Exception) {
                            -1
                        }
                        Log.i(TAG, "lucy speaker: written=$writtenTotal head=$head underruns=$under")
                    }
                }
            } catch (e: InterruptedException) {
                // shutdown
            } catch (e: Exception) {
                Log.w(TAG, "lucy speaker ended: ${e.javaClass.simpleName}")
            } finally {
                track = null
                try {
                    t.stop()
                } catch (ignored: Exception) {
                }
                t.release()
            }
        }, "lucy-speaker").also { it.start() }
    }

    /** Drop queued reply audio: barge-in, flush event, new turn. */
    fun flushSpeaker() {
        speakerQueue.clear()
        // Everything written so far is dropped-or-played; rebase acks past it.
        ackBase = writtenTotal
        try {
            track?.flush()
            track?.play()
        } catch (ignored: Exception) {
        }
        try {
            sendAck()
        } catch (ignored: Exception) {
        }
        Log.i(TAG, "lucy speaker flushed")
    }

    private fun stopAudio() {
        mic?.interrupt()
        speaker?.interrupt()
        mic = null
        speaker = null
        speakerQueue.clear()
    }

    companion object {
        private const val TAG = "EmberCharm"
        const val LINK_PORT = 18700
        const val SAMPLE_RATE = 24000
        const val FRAME_SAMPLES = 960
        const val FRAME_BYTES = FRAME_SAMPLES * 2
        const val MIC_RATE = 16000
        const val MIC_FRAME = 640
        const val MIC_UP = 0x01
        const val SPKR_DOWN = 0x02
        const val VIDEO_DOWN = 0x03
        const val JSON_DOWN = 0x04
        const val JSON_UP = 0x05
        const val PING = 0x06
        const val PONG = 0x07
        const val MAX_FRAME = 1024 * 1024
    }
}
