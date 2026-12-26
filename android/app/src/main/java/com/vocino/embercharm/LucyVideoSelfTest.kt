package com.vocino.embercharm

import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.util.Log
import android.view.Surface
import java.nio.ByteBuffer

/**
 * Hardware self-test for the video path: an AVC encoder draws a moving
 * test pattern, its AVCC output is converted to the Annex-B access units
 * the call path delivers (SPS/PPS prepended to each IDR), and those feed
 * the production [LucyVideo] decoder on the real surface. Proves
 * hardware decode end to end with no network and no call.
 */
object LucyVideoSelfTest {

    private const val TAG = "EmberCharm"
    private const val WIDTH = 640
    private const val HEIGHT = 480
    private const val FPS = 25

    data class Summary(
        val encoded: Int,
        val decoded: Int,
        val size: String,
        val encoder: String,
        val decoder: String,
    )

    fun run(surface: Surface, seconds: Int, done: (Summary) -> Unit) {
        Thread({
            done(runBlocking(surface, seconds))
        }, "lucy-video-selftest").start()
    }

    private fun runBlocking(surface: Surface, seconds: Int): Summary {
        val decoder = LucyVideo()
        decoder.start(surface)
        var encoded = 0
        var encoderName = ""
        var inputSurface: Surface? = null
        try {
            val format = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, WIDTH, HEIGHT)
            format.setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
            format.setInteger(MediaFormat.KEY_BIT_RATE, 1_000_000)
            format.setInteger(MediaFormat.KEY_FRAME_RATE, FPS)
            format.setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
            val encoder = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
            encoderName = encoder.name
            Log.i(TAG, "lucy video self-test encoding on $encoderName")
            encoder.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            inputSurface = encoder.createInputSurface()
            encoder.start()
            try {
                val info = MediaCodec.BufferInfo()
                var sps: ByteArray? = null
                var pps: ByteArray? = null
                val frames = seconds * FPS
                val startCode = byteArrayOf(0, 0, 0, 1)
                var dumped = 0
                fun drain(waitUs: Long): Boolean {
                    var eos = false
                    while (true) {
                        val outIndex = encoder.dequeueOutputBuffer(info, waitUs)
                        if (outIndex == MediaCodec.INFO_TRY_AGAIN_LATER) break
                        if (outIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                            val f = encoder.outputFormat
                            sps = f.getByteBuffer("csd-0")?.let { b ->
                                ByteArray(b.remaining()).also { b.get(it) }
                            }
                            pps = f.getByteBuffer("csd-1")?.let { b ->
                                ByteArray(b.remaining()).also { b.get(it) }
                            }
                            Log.i(TAG, "lucy video self-test csd: sps=${sps?.size} pps=${pps?.size}")
                            continue
                        }
                        if (outIndex < 0) continue
                        val out = encoder.getOutputBuffer(outIndex)
                        if (out != null && info.size > 0) {
                            val packet = ByteArray(info.size)
                            out.get(packet)
                            if (dumped < 5) {
                                dumped++
                                val hex = packet.take(16).joinToString("") { "%02x".format(it) }
                                Log.i(TAG, "lucy video self-test pkt flags=${info.flags} size=${info.size} hex=$hex")
                            }
                            val isKey = (info.flags and MediaCodec.BUFFER_FLAG_KEY_FRAME) != 0
                            decoder.feed(toAccessUnit(packet, isKey, sps, pps))
                            encoded++
                        }
                        if ((info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) eos = true
                        encoder.releaseOutputBuffer(outIndex, false)
                    }
                    return eos
                }
                // Draw the pattern at 25 fps like the call would.
                var nextFrameAt = System.nanoTime()
                for (fed in 0 until frames) {
                    val now = System.nanoTime()
                    if (now < nextFrameAt) {
                        val ms = (nextFrameAt - now) / 1_000_000
                        if (ms > 0) Thread.sleep(ms)
                    }
                    nextFrameAt += 1_000_000_000L / FPS
                    drawPattern(inputSurface, fed)
                    drain(0)
                }
                encoder.signalEndOfInputStream()
                val deadline = System.currentTimeMillis() + 3000
                while (System.currentTimeMillis() < deadline) {
                    if (drain(10_000)) break
                }
            } finally {
                try {
                    encoder.stop()
                } catch (ignored: Exception) {
                }
                try {
                    encoder.release()
                } catch (ignored: Exception) {
                }
                try {
                    inputSurface?.release()
                } catch (ignored: Exception) {
                }
            }
            // Let the decoder drain.
            Thread.sleep(1000)
        } catch (e: Exception) {
            Log.w(TAG, "lucy video self-test failed: ${e.javaClass.simpleName}")
        } finally {
            try {
                inputSurface?.release()
            } catch (ignored: Exception) {
            }
            decoder.stop()
        }
        val summary = Summary(encoded, decoder.framesDecoded.toInt(), decoder.videoSize, encoderName, decoder.codecName)
        Log.i(TAG, "lucy video self-test: encoded=${summary.encoded} decoded=${summary.decoded} " +
            "size=${summary.size} enc=${summary.encoder} dec=${summary.decoder}")
        return summary
    }

    /** Color bars, a moving square, and the frame counter. */
    private fun drawPattern(surface: Surface?, frame: Int) {
        val s = surface ?: return
        val canvas = try {
            s.lockCanvas(null)
        } catch (e: Exception) {
            return
        } ?: return
        try {
            val bars = intArrayOf(
                0xFFFF0000.toInt(), 0xFFFFFF00.toInt(), 0xFF00FF00.toInt(), 0xFF00FFFF.toInt(),
                0xFF0000FF.toInt(), 0xFFFF00FF.toInt(), 0xFFFFFFFF.toInt(), 0xFF000000.toInt(),
            )
            val paint = android.graphics.Paint()
            val barW = WIDTH / bars.size.toFloat()
            for (i in bars.indices) {
                paint.color = bars[i]
                canvas.drawRect(i * barW, 0f, (i + 1) * barW, HEIGHT.toFloat(), paint)
            }
            val squareX = ((frame * 8) % (WIDTH - 64)).toFloat()
            val squareY = ((frame * 5) % (HEIGHT - 64)).toFloat()
            paint.color = 0xFF000000.toInt()
            canvas.drawRect(squareX, squareY, squareX + 64, squareY + 64, paint)
            paint.color = 0xFFFFFFFF.toInt()
            paint.textSize = 96f
            canvas.drawText("f$frame", 48f, HEIGHT - 48f, paint)
        } finally {
            try {
                s.unlockCanvasAndPost(canvas)
            } catch (e: Exception) {
            }
        }
    }

    /**
     * One encoder packet to one Annex-B access unit. Qualcomm emits
     * Annex-B already (start codes, SPS/PPS in-band with keyframes);
     * anything else is treated as AVCC (u32be lengths) and converted,
     * with [sps]/[pps] prepended to keyframes (they ride outside the
     * stream on AVCC encoders but in-band on the call).
     */
    private fun toAccessUnit(packet: ByteArray, isKey: Boolean, sps: ByteArray?, pps: ByteArray?): ByteArray {
        if (isAnnexB(packet)) {
            if (!isKey || sps == null || pps == null || hasNalType(packet, 7)) return packet
            val out = java.io.ByteArrayOutputStream(packet.size + sps.size + pps.size + 8)
            val startCode = byteArrayOf(0, 0, 0, 1)
            out.write(startCode)
            out.write(sps)
            out.write(startCode)
            out.write(pps)
            out.write(packet)
            return out.toByteArray()
        }
        return avccToAnnexB(packet, byteArrayOf(0, 0, 0, 1), if (isKey) sps else null, if (isKey) pps else null)
    }

    private fun isAnnexB(packet: ByteArray): Boolean {
        if (packet.size >= 4 && packet[0] == 0.toByte() && packet[1] == 0.toByte() &&
            packet[2] == 0.toByte() && packet[3] == 1.toByte()
        ) return true
        return packet.size >= 3 && packet[0] == 0.toByte() && packet[1] == 0.toByte() &&
            packet[2] == 1.toByte()
    }

    private fun hasNalType(unit: ByteArray, nalType: Int): Boolean {
        var i = 0
        while (i + 2 < unit.size) {
            val four = i + 3 < unit.size && unit[i] == 0.toByte() && unit[i + 1] == 0.toByte() &&
                unit[i + 2] == 0.toByte() && unit[i + 3] == 1.toByte()
            val three = !four && unit[i] == 0.toByte() && unit[i + 1] == 0.toByte() &&
                unit[i + 2] == 1.toByte()
            if (four || three) {
                val header = i + (if (four) 4 else 3)
                if (header < unit.size && (unit[header].toInt() and 0x1F) == nalType) return true
                i = header + 1
            } else {
                i++
            }
        }
        return false
    }

    /**
     * One AVCC packet (u32be length + NAL, repeated) to one Annex-B access
     * unit, with [sps]/[pps] prepended (they ride outside the stream on
     * the encoder but in-band on the call).
     */
    private fun avccToAnnexB(packet: ByteArray, startCode: ByteArray, sps: ByteArray?, pps: ByteArray?): ByteArray {
        val out = java.io.ByteArrayOutputStream(packet.size + 256)
        if (sps != null) {
            out.write(startCode)
            out.write(sps)
        }
        if (pps != null) {
            out.write(startCode)
            out.write(pps)
        }
        var i = 0
        while (i + 4 <= packet.size) {
            val len = ((packet[i].toInt() and 0xFF) shl 24) or
                ((packet[i + 1].toInt() and 0xFF) shl 16) or
                ((packet[i + 2].toInt() and 0xFF) shl 8) or
                (packet[i + 3].toInt() and 0xFF)
            i += 4
            if (len <= 0 || i + len > packet.size) break
            out.write(startCode)
            out.write(packet, i, len)
            i += len
        }
        return out.toByteArray()
    }
}
