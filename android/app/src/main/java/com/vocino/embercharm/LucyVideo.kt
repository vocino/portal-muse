package com.vocino.embercharm

import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.media.MediaFormat
import android.util.Log
import android.view.Surface
import java.nio.ByteBuffer
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * H.264 Annex-B access units in, rendered frames out. One unit per input
 * buffer with 40 ms-spaced timestamps (Muse paces call video at 25 fps);
 * output renders immediately — the feeder paces, not the codec. After a
 * (re)start, units drop until the next keyframe so the decoder never sees
 * a broken reference chain. Errors recreate the codec; a sick stream
 * restarts instead of wedging.
 */
class LucyVideo {

    private val running = AtomicBoolean(false)
    private var worker: Thread? = null
    private val units = ArrayBlockingQueue<ByteArray>(8)

    @Volatile
    var framesDecoded = 0L
        private set

    @Volatile
    var unitsDropped = 0L
        private set

    @Volatile
    var restarts = 0
        private set

    @Volatile
    var codecName = ""
        private set

    @Volatile
    var videoSize = ""
        private set

    /** Called (decode thread) when the stream's real size is known. */
    @Volatile
    var onVideoSize: ((Int, Int) -> Unit)? = null

    fun start(surface: Surface) {
        if (!running.compareAndSet(false, true)) return
        units.clear()
        framesDecoded = 0
        unitsDropped = 0
        restarts = 0
        videoSize = ""
        worker = Thread({ decodeLoop(surface) }, "lucy-video").also { it.start() }
    }

    fun stop() {
        running.set(false)
        worker?.interrupt()
        try {
            worker?.join(2000)
        } catch (ignored: Exception) {
        }
        worker = null
        units.clear()
    }

    /** Queue one access unit; drops (counted) when the decoder is behind. */
    fun feed(unit: ByteArray) {
        if (!running.get()) return
        if (!units.offer(unit)) unitsDropped++
    }

    private fun decodeLoop(surface: Surface) {
        var codec: MediaCodec? = null
        var needKeyframe = true
        var ptsUs = 0L
        val info = MediaCodec.BufferInfo()
        try {
            while (running.get() && !Thread.currentThread().isInterrupted) {
                if (codec == null) {
                    var fresh: MediaCodec? = null
                    try {
                        fresh = hardwareDecoder()
                        codecName = fresh.name
                        val format = MediaFormat()
                        format.setString(MediaFormat.KEY_MIME, MediaFormat.MIMETYPE_VIDEO_AVC)
                        // A size hint: some firmware refuses a bare format.
                        // The real SPS reconfigures on arrival.
                        format.setInteger(MediaFormat.KEY_WIDTH, 1280)
                        format.setInteger(MediaFormat.KEY_HEIGHT, 720)
                        fresh.configure(format, surface, null, 0)
                        fresh.start()
                        Log.i(TAG, "lucy video decoding on $codecName")
                        codec = fresh
                    } catch (e: Exception) {
                        try {
                            fresh?.release()
                        } catch (ignored: Exception) {
                        }
                        val diag = (e as? MediaCodec.CodecException)?.diagnosticInfo ?: ""
                        Log.w(TAG, "lucy video codec failed: ${e.javaClass.simpleName} $diag")
                        try {
                            Thread.sleep(1000)
                        } catch (ie: InterruptedException) {
                            break
                        }
                        continue
                    }
                    needKeyframe = true
                }
                val c = codec ?: continue
                val unit = try {
                    units.poll(100, TimeUnit.MILLISECONDS) ?: continue
                } catch (ie: InterruptedException) {
                    break
                }
                if (needKeyframe) {
                    if (!isKeyframe(unit)) {
                        unitsDropped++
                        continue
                    }
                    needKeyframe = false
                    Log.i(TAG, "lucy video keyed (${unit.size} bytes)")
                }
                try {
                    val inIndex = c.dequeueInputBuffer(10_000)
                    if (inIndex < 0) {
                        unitsDropped++
                        continue
                    }
                    val input = c.getInputBuffer(inIndex) ?: continue
                    input.clear()
                    if (unit.size > input.capacity()) {
                        Log.w(TAG, "lucy video unit ${unit.size} exceeds input ${input.capacity()}")
                        c.queueInputBuffer(inIndex, 0, 0, ptsUs, 0)
                    } else {
                        input.put(unit)
                        c.queueInputBuffer(inIndex, 0, unit.size, ptsUs, 0)
                    }
                    ptsUs += 40_000
                    var drained = false
                    while (!drained) {
                        when (val outIndex = c.dequeueOutputBuffer(info, 0)) {
                            MediaCodec.INFO_TRY_AGAIN_LATER -> drained = true
                            MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                                val f = c.outputFormat
                                val w = if (f.containsKey(MediaFormat.KEY_WIDTH)) f.getInteger(MediaFormat.KEY_WIDTH) else 0
                                val h = if (f.containsKey(MediaFormat.KEY_HEIGHT)) f.getInteger(MediaFormat.KEY_HEIGHT) else 0
                                videoSize = "${w}x$h"
                                Log.i(TAG, "lucy video size $videoSize")
                                if (w > 0 && h > 0) onVideoSize?.invoke(w, h)
                            }
                            else -> {
                                if (outIndex >= 0) {
                                    c.releaseOutputBuffer(outIndex, true)
                                    // Surface output reports size 0 on every
                                    // frame; count releases, not bytes.
                                    if ((info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) == 0) {
                                        framesDecoded++
                                    }
                                }
                            }
                        }
                    }
                } catch (e: Exception) {
                    Log.w(TAG, "lucy video decode error (${e.javaClass.simpleName}); restarting at next keyframe")
                    restarts++
                    try {
                        c.stop()
                    } catch (ignored: Exception) {
                    }
                    try {
                        c.release()
                    } catch (ignored: Exception) {
                    }
                    codec = null
                }
            }
        } finally {
            try {
                codec?.stop()
            } catch (ignored: Exception) {
            }
            try {
                codec?.release()
            } catch (ignored: Exception) {
            }
            Log.i(TAG, "lucy video stopped ($framesDecoded frames, $unitsDropped dropped, $restarts restarts)")
        }
    }

    companion object {
        private const val TAG = "LucyCharm"

        /**
         * A hardware AVC decoder by explicit name. createDecoderByType
         * may hand back the software decoder, which cannot render to a
         * Surface on this Portal (DynamicANWBuffer unsupported).
         */
        fun hardwareDecoder(): MediaCodec {
            val list = MediaCodecList(MediaCodecList.ALL_CODECS)
            for (info in list.codecInfos) {
                if (info.isEncoder) continue
                if (!info.supportedTypes.contains(MediaFormat.MIMETYPE_VIDEO_AVC)) continue
                val name = info.name
                if (name.startsWith("OMX.google.")) continue
                if (".software." in name) continue
                return MediaCodec.createByCodecName(name)
            }
            throw IllegalStateException("no hardware AVC decoder on this device")
        }

        /** True when the unit holds an IDR slice (NAL type 5). */
        fun isKeyframe(unit: ByteArray): Boolean {
            var i = 0
            while (i + 3 < unit.size) {
                val four = unit[i] == 0.toByte() && unit[i + 1] == 0.toByte() &&
                    unit[i + 2] == 0.toByte() && unit[i + 3] == 1.toByte()
                val three = !four && unit[i] == 0.toByte() && unit[i + 1] == 0.toByte() &&
                    unit[i + 2] == 1.toByte()
                if (four || three) {
                    val header = i + (if (four) 4 else 3)
                    if (header < unit.size && (unit[header].toInt() and 0x1F) == 5) return true
                    i = header + 1
                } else {
                    i++
                }
            }
            return false
        }
    }
}
