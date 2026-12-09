package org.allpick.interpreter

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaPlayer
import android.media.MediaRecorder
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Base64
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Calendar
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.sqrt

/**
 * Tier 3: Premium AI Online Auto-Detect Engine (₩9,900/month).
 * - Records 16kHz mono PCM via AudioRecord with automatic Voice Activity Detection (VAD)
 *   so speakers NEVER have to tap language-switch buttons between Language A and Language B.
 * - Encodes audio to WAV in memory and posts to Cloudflare Worker proxy (`BuildConfig.AI_PROXY_URL`)
 *   which runs blind Gemini Flash-Lite auto-language detection + conversational translation
 *   (+ optional natural AI voice within 10h/month allowance, falling back to device TTS afterward).
 */
object OnlineAiInterpreterEngine {
    const val MONTHLY_AI_VOICE_ALLOWANCE_SECONDS: Long = 36_000L // 10 hours / month

    private const val SAMPLE_RATE = 16_000
    private const val SILENCE_RMS_THRESHOLD = 420.0
    private const val SILENCE_STOP_MS = 1_150L
    private const val MAX_RECORD_MS = 15_000L
    private const val MIN_SPEECH_MS = 280L

    private const val PREFS_NAME = "allpick_interpreter_ai_usage"
    private const val KEY_USAGE_MONTH = "usage_month"
    private const val KEY_SECONDS_USED = "seconds_used"

    data class AiInterpretResponse(
        val detectedSide: SpeakerSide?,
        val originalText: String,
        val translatedText: String,
        val audioBase64: String?,
        val audioMime: String?
    )

    interface Listener {
        fun onAiListeningChanged(listening: Boolean)
        fun onAiProcessingChanged(processing: Boolean)
        fun onAiNoiseIgnored()
        fun onAiTranslationCompleted(message: ConversationMessage, aiAudioBase64: String?, aiAudioMime: String?)
        fun onAiPlaybackFinished(side: SpeakerSide)
        fun onAiError(message: String)
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    private val ioExecutor = Executors.newSingleThreadExecutor()
    private val isRecording = AtomicBoolean(false)
    private var mediaPlayer: MediaPlayer? = null

    private fun isRobolectric(): Boolean =
        Build.FINGERPRINT.contains("robolectric", ignoreCase = true)

    fun isProxyConfigured(): Boolean = BuildConfig.AI_PROXY_URL.isNotBlank()

    fun isRecordingNow(): Boolean = isRecording.get()

    fun getMonthlySecondsUsed(context: Context): Long {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val currentMonth = currentYearMonthKey()
        val storedMonth = prefs.getString(KEY_USAGE_MONTH, "")
        if (storedMonth != currentMonth) {
            prefs.edit()
                .putString(KEY_USAGE_MONTH, currentMonth)
                .putLong(KEY_SECONDS_USED, 0L)
                .apply()
            return 0L
        }
        return prefs.getLong(KEY_SECONDS_USED, 0L)
    }

    fun addMonthlySecondsUsed(context: Context, seconds: Long) {
        if (seconds <= 0L) return
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val current = getMonthlySecondsUsed(context)
        prefs.edit()
            .putString(KEY_USAGE_MONTH, currentYearMonthKey())
            .putLong(KEY_SECONDS_USED, current + seconds)
            .apply()
    }

    fun shouldUseNaturalAiVoice(context: Context): Boolean =
        getMonthlySecondsUsed(context) < MONTHLY_AI_VOICE_ALLOWANCE_SECONDS

    private fun currentYearMonthKey(): String {
        val cal = Calendar.getInstance()
        val year = cal.get(Calendar.YEAR)
        val month = cal.get(Calendar.MONTH) + 1
        return "$year-$month"
    }

    fun stopListening() {
        isRecording.set(false)
    }

    fun stopPlayback() {
        try {
            mediaPlayer?.stop()
            mediaPlayer?.release()
        } catch (_: Throwable) {
        }
        mediaPlayer = null
    }

    @SuppressLint("MissingPermission")
    fun startAutoDetectCapture(
        context: Context,
        langA: SupportedLanguage,
        langB: SupportedLanguage,
        listener: Listener
    ) {
        if (isRobolectric()) return
        if (!isProxyConfigured()) {
            mainHandler.post { listener.onAiError(context.getString(R.string.ai_online_proxy_pending)) }
            return
        }
        if (!isRecording.compareAndSet(false, true)) return

        stopPlayback()
        mainHandler.post { listener.onAiListeningChanged(true) }

        val appCtx = context.applicationContext
        ioExecutor.execute {
            val pcmOut = ByteArrayOutputStream()
            var recorder: AudioRecord? = null
            var hadSpeech = false
            val startedAtMs = System.currentTimeMillis()
            var firstSpeechAtMs = 0L
            var lastSpeechAtMs = startedAtMs

            try {
                val minBuf = AudioRecord.getMinBufferSize(
                    SAMPLE_RATE,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT
                ).coerceAtLeast(SAMPLE_RATE / 5)

                recorder = AudioRecord(
                    MediaRecorder.AudioSource.VOICE_RECOGNITION,
                    SAMPLE_RATE,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT,
                    minBuf * 2
                )

                if (recorder.state != AudioRecord.STATE_INITIALIZED) {
                    throw IllegalStateException("AudioRecord init failed")
                }

                recorder.startRecording()
                val readBuf = ShortArray(minBuf / 2)

                while (isRecording.get()) {
                    val count = recorder.read(readBuf, 0, readBuf.size)
                    if (count <= 0) continue

                    val byteBuf = ByteBuffer.allocate(count * 2).order(ByteOrder.LITTLE_ENDIAN)
                    var sumSq = 0.0
                    for (i in 0 until count) {
                        val s = readBuf[i]
                        byteBuf.putShort(s)
                        sumSq += s.toDouble() * s.toDouble()
                    }
                    pcmOut.write(byteBuf.array())

                    val rms = sqrt(sumSq / count)
                    val now = System.currentTimeMillis()
                    if (rms >= SILENCE_RMS_THRESHOLD) {
                        if (!hadSpeech) {
                            hadSpeech = true
                            firstSpeechAtMs = now
                        }
                        lastSpeechAtMs = now
                    }

                    val elapsed = now - startedAtMs
                    if (elapsed >= MAX_RECORD_MS) break
                    if (hadSpeech && (now - firstSpeechAtMs) >= MIN_SPEECH_MS && (now - lastSpeechAtMs) >= SILENCE_STOP_MS) {
                        break
                    }
                    if (!hadSpeech && elapsed >= 6_000L) {
                        break
                    }
                }
            } catch (_: Throwable) {
                isRecording.set(false)
                mainHandler.post {
                    listener.onAiListeningChanged(false)
                    listener.onAiError(appCtx.getString(R.string.err_audio_mic))
                }
                return@execute
            } finally {
                isRecording.set(false)
                try {
                    recorder?.stop()
                    recorder?.release()
                } catch (_: Throwable) {
                }
                mainHandler.post { listener.onAiListeningChanged(false) }
            }

            val pcmBytes = pcmOut.toByteArray()
            if (!hadSpeech || pcmBytes.size < SAMPLE_RATE / 2) {
                mainHandler.post { listener.onAiNoiseIgnored() }
                return@execute
            }

            mainHandler.post { listener.onAiProcessingChanged(true) }
            try {
                val wavBytes = encodePcmToWav(pcmBytes, SAMPLE_RATE, 1, 16)
                val audioB64 = Base64.encodeToString(wavBytes, Base64.NO_WRAP)
                val durationSec = (pcmBytes.size / (SAMPLE_RATE * 2L)).coerceAtLeast(1L)
                val wantVoice = shouldUseNaturalAiVoice(appCtx)
                val payload = buildRequestBody(audioB64, langA, langB, wantVoice)
                val responseStr = postJson(BuildConfig.AI_PROXY_URL, payload)
                val parsed = parseProxyResponse(responseStr)

                if (parsed == null || parsed.detectedSide == null || parsed.translatedText.isBlank()) {
                    mainHandler.post {
                        listener.onAiProcessingChanged(false)
                        listener.onAiNoiseIgnored()
                    }
                    return@execute
                }

                addMonthlySecondsUsed(appCtx, durationSec)

                val sourceLang = if (parsed.detectedSide == SpeakerSide.A) langA else langB
                val targetLang = if (parsed.detectedSide == SpeakerSide.A) langB else langA
                val msg = ConversationMessage(
                    id = System.currentTimeMillis(),
                    side = parsed.detectedSide,
                    sourceLang = sourceLang,
                    targetLang = targetLang,
                    originalText = parsed.originalText,
                    translatedText = parsed.translatedText
                )

                mainHandler.post {
                    listener.onAiProcessingChanged(false)
                    listener.onAiTranslationCompleted(msg, parsed.audioBase64, parsed.audioMime)
                }
            } catch (_: Throwable) {
                mainHandler.post {
                    listener.onAiProcessingChanged(false)
                    listener.onAiError(appCtx.getString(R.string.err_translate_failed))
                }
            }
        }
    }

    fun playNaturalAiAudio(
        context: Context,
        audioBase64: String,
        side: SpeakerSide,
        onFinished: (SpeakerSide) -> Unit,
        onFallbackToTts: () -> Unit
    ) {
        if (isRobolectric()) {
            onFallbackToTts()
            return
        }
        try {
            stopPlayback()
            val raw = Base64.decode(audioBase64, Base64.DEFAULT)
            val tmpFile = File(context.cacheDir, "ai_tts_reply.mp3")
            FileOutputStream(tmpFile).use { it.write(raw) }
            val mp = MediaPlayer()
            mediaPlayer = mp
            mp.setDataSource(tmpFile.absolutePath)
            mp.setOnCompletionListener {
                stopPlayback()
                onFinished(side)
            }
            mp.setOnErrorListener { _, _, _ ->
                stopPlayback()
                onFallbackToTts()
                true
            }
            mp.prepare()
            mp.start()
        } catch (_: Throwable) {
            stopPlayback()
            onFallbackToTts()
        }
    }

    fun encodePcmToWav(
        pcmData: ByteArray,
        sampleRate: Int = SAMPLE_RATE,
        channels: Int = 1,
        bitsPerSample: Int = 16
    ): ByteArray {
        val totalDataLen = pcmData.size + 36
        val byteRate = sampleRate * channels * bitsPerSample / 8
        val blockAlign = channels * bitsPerSample / 8
        val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
        header.put("RIFF".toByteArray(Charsets.US_ASCII))
        header.putInt(totalDataLen)
        header.put("WAVE".toByteArray(Charsets.US_ASCII))
        header.put("fmt ".toByteArray(Charsets.US_ASCII))
        header.putInt(16) // PCM chunk size
        header.putShort(1.toShort()) // AudioFormat = PCM
        header.putShort(channels.toShort())
        header.putInt(sampleRate)
        header.putInt(byteRate)
        header.putShort(blockAlign.toShort())
        header.putShort(bitsPerSample.toShort())
        header.put("data".toByteArray(Charsets.US_ASCII))
        header.putInt(pcmData.size)

        val out = ByteArray(44 + pcmData.size)
        System.arraycopy(header.array(), 0, out, 0, 44)
        System.arraycopy(pcmData, 0, out, 44, pcmData.size)
        return out
    }

    fun buildRequestBody(
        audioBase64: String,
        langA: SupportedLanguage,
        langB: SupportedLanguage,
        wantNaturalVoice: Boolean
    ): String {
        val json = JSONObject().apply {
            put("audioBase64", audioBase64)
            put("mimeType", "audio/wav")
            put("langA", langA.code)
            put("langB", langB.code)
            put("langAName", langA.nativeName)
            put("langBName", langB.nativeName)
            put("wantNaturalVoice", wantNaturalVoice)
        }
        return json.toString()
    }

    fun parseProxyResponse(rawJson: String): AiInterpretResponse? {
        return try {
            val obj = JSONObject(rawJson)
            val detected = obj.optString("detectedLang", "noise")
            val side = when (detected) {
                "A" -> SpeakerSide.A
                "B" -> SpeakerSide.B
                else -> null
            }
            val audioB64 = if (obj.isNull("audioBase64")) null else obj.optString("audioBase64", "").ifBlank { null }
            val audioMime = if (obj.isNull("audioMime")) null else obj.optString("audioMime", "").ifBlank { null }
            AiInterpretResponse(
                detectedSide = side,
                originalText = obj.optString("originalText", "").trim(),
                translatedText = obj.optString("translatedText", "").trim(),
                audioBase64 = audioB64,
                audioMime = audioMime
            )
        } catch (_: Throwable) {
            null
        }
    }

    fun getTranslateEndpointUrl(): String {
        val base = BuildConfig.AI_PROXY_URL.trim()
        if (base.isBlank()) return ""
        return if (base.endsWith("/api/interpret")) {
            base.removeSuffix("/api/interpret") + "/api/translate"
        } else {
            base.trimEnd('/') + "/api/translate"
        }
    }

    /**
     * Direct conversational text translation via Cloudflare Worker + Gemini Flash-Lite
     * (avoids Korean -> English -> Russian/Chinese pivot gibberish when online).
     */
    fun translateTextDirect(
        text: String,
        sourceLang: SupportedLanguage,
        targetLang: SupportedLanguage,
        onSuccess: (String) -> Unit,
        onFallback: () -> Unit
    ) {
        val endpoint = getTranslateEndpointUrl()
        if (isRobolectric() || endpoint.isBlank()) {
            onFallback()
            return
        }
        ioExecutor.execute {
            try {
                val payload = JSONObject().apply {
                    put("text", text)
                    put("sourceName", sourceLang.englishName)
                    put("targetName", targetLang.englishName)
                }.toString()
                val res = postJson(endpoint, payload, connectTimeoutMs = 4_000, readTimeoutMs = 5_000)
                val translated = JSONObject(res).optString("translatedText", "").trim()
                if (translated.isNotBlank()) {
                    mainHandler.post { onSuccess(translated) }
                } else {
                    mainHandler.post { onFallback() }
                }
            } catch (_: Throwable) {
                mainHandler.post { onFallback() }
            }
        }
    }

    private fun postJson(
        endpointUrl: String,
        jsonBody: String,
        connectTimeoutMs: Int = 12_000,
        readTimeoutMs: Int = 20_000
    ): String {
        val conn = (URL(endpointUrl).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = connectTimeoutMs
            readTimeout = readTimeoutMs
            doOutput = true
            setRequestProperty("Content-Type", "application/json; charset=utf-8")
            setRequestProperty("X-App-Client", "allpick-interpreter-android")
        }
        try {
            conn.outputStream.use { os ->
                os.write(jsonBody.toByteArray(Charsets.UTF_8))
            }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val body = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            if (code !in 200..299) {
                throw IllegalStateException("HTTP $code: $body")
            }
            return body
        } finally {
            conn.disconnect()
        }
    }
}
