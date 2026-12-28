package com.vocino.embercharm

import android.content.Context
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.util.Log
import java.util.Locale
import java.util.UUID

/**
 * Lucy's voice: framework TTS, no dependencies. The Portal ships
 * Facebook TTS services but sets no default synth, so engines are
 * probed at runtime — default first, then whatever is installed.
 * Until an engine answers, she is captions-only and says so in the
 * log; nothing crashes, nothing waits.
 */
class Speaker(context: Context) {

    private var tts: TextToSpeech? = null
    private var readyEngine: String? = null
    private val appContext = context.applicationContext

    val ready: Boolean
        get() = readyEngine != null

    init {
        try {
            tts = TextToSpeech(appContext, { status ->
                if (status == TextToSpeech.SUCCESS) {
                    onEngineUp(null, tts!!)
                } else {
                    Log.i(TAG, "tts default engine failed ($status); probing installed engines")
                    probeEngines()
                }
            })
        } catch (e: Exception) {
            Log.w(TAG, "tts unavailable: ${e.javaClass.simpleName}")
        }
    }

    private fun probeEngines() {
        val engines = try {
            tts?.engines.orEmpty()
        } catch (e: Exception) {
            emptyList()
        }
        if (engines.isEmpty()) {
            Log.w(TAG, "tts has no engines; captions only")
            return
        }
        Log.i(TAG, "tts engines: ${engines.joinToString { it.name }}")
        val pick = engines.first().name
        try {
            tts = TextToSpeech(appContext, { status ->
                if (status == TextToSpeech.SUCCESS) {
                    tts?.let { onEngineUp(pick, it) }
                } else {
                    Log.w(TAG, "tts engine $pick failed ($status); captions only")
                }
            }, pick)
        } catch (e: Exception) {
            Log.w(TAG, "tts engine $pick unavailable: ${e.javaClass.simpleName}")
        }
    }

    private fun onEngineUp(name: String?, engine: TextToSpeech) {
        val lang = try {
            engine.setLanguage(Locale.US)
        } catch (e: Exception) {
            TextToSpeech.LANG_MISSING_DATA
        }
        if (lang == TextToSpeech.LANG_MISSING_DATA || lang == TextToSpeech.LANG_NOT_SUPPORTED) {
            Log.w(TAG, "tts engine ${name ?: "default"} lacks US English ($lang); captions only")
            return
        }
        try {
            engine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(id: String) {
                    Log.i(TAG, "tts speaking: $id")
                }

                override fun onDone(id: String) {
                    Log.i(TAG, "tts done: $id")
                }

                override fun onError(id: String) {
                    Log.w(TAG, "tts error: $id")
                }

                @Deprecated("deprecated in API")
                override fun onError(id: String, code: Int) {
                    Log.w(TAG, "tts error $code: $id")
                }
            })
        } catch (e: Exception) {
            Log.w(TAG, "tts listener failed: ${e.javaClass.simpleName}")
        }
        readyEngine = name ?: "default"
        Log.i(TAG, "tts ready on ${readyEngine ?: "default"}")
    }

    /** Speak [text], cutting off anything in progress. Silent no-op until ready. */
    fun speak(text: String) {
        val engine = tts
        if (engine == null) {
            Log.i(TAG, "tts not built yet; caption only")
            return
        }
        if (readyEngine == null) {
            Log.i(TAG, "tts not ready; caption only")
            return
        }
        if (text.isBlank()) return
        val id = UUID.randomUUID().toString().take(8)
        Log.i(TAG, "lucy says ($id): ${text.take(80)}")
        try {
            engine.speak(text, TextToSpeech.QUEUE_FLUSH, null, id)
        } catch (e: Exception) {
            Log.w(TAG, "tts speak failed: ${e.javaClass.simpleName}")
        }
    }

    fun stop() {
        try {
            tts?.stop()
        } catch (ignored: Exception) {
        }
    }

    fun shutdown() {
        try {
            tts?.shutdown()
        } catch (ignored: Exception) {
        }
        tts = null
        readyEngine = null
    }

    private companion object {
        private const val TAG = "LucyCharm"
    }
}
