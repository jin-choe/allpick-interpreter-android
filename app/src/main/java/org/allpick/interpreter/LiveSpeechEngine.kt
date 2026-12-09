package org.allpick.interpreter

import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import java.util.UUID

/**
 * Online-Only Live Speech & TTS Interpreter Engine:
 * - Android built-in SpeechRecognizer with real-time partial transcripts & max duration guard
 * - 100% Online AI translation via Cloudflare Worker -> Gemini 3.5 Flash-Lite (NO offline ML Kit!)
 * - Automatic 1-retry resilience + retryable failed bubble callback when network drops mid-sentence
 * - Android built-in TextToSpeech supporting both normal (1.0x) and slow (0.7x) playback
 */
class LiveSpeechEngine(
    private val context: Context,
    private val callback: Callback
) {
    interface Callback {
        fun onListeningStateChanged(activeSide: SpeakerSide?)
        fun onTranslatingStateChanged(translating: Boolean)
        fun onPartialTranscript(side: SpeakerSide, text: String)
        fun onInputTruncated(maxChars: Int)
        fun onTranslationCompleted(message: ConversationMessage, replacedMessageId: Long? = null)
        fun onTranslationFailed(failedMessage: ConversationMessage, replacedMessageId: Long? = null)
        fun onSpeakingFinished(side: SpeakerSide)
        fun onError(message: String)
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    private var speechRecognizer: SpeechRecognizer? = null
    private var textToSpeech: TextToSpeech? = null
    private var ttsReady = false

    private var listeningSide: SpeakerSide? = null
    private var currentLangA: SupportedLanguage = SupportedLanguage.DEFAULT_A
    private var currentLangB: SupportedLanguage = SupportedLanguage.DEFAULT_B
    private var lastSpeakingSide: SpeakerSide? = null
    private var maxDurationRunnable: Runnable? = null
    private var released = false

    private fun isRobolectric(): Boolean =
        Build.FINGERPRINT.contains("robolectric", ignoreCase = true)

    init {
        if (!isRobolectric()) {
            initTts()
        }
    }

    private fun initTts() {
        try {
            textToSpeech = TextToSpeech(context.applicationContext) { status ->
                ttsReady = (status == TextToSpeech.SUCCESS)
                if (ttsReady) {
                    textToSpeech?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                        override fun onStart(utteranceId: String?) {}
                        override fun onDone(utteranceId: String?) {
                            val side = lastSpeakingSide
                            if (side != null && !released) {
                                mainHandler.post { callback.onSpeakingFinished(side) }
                            }
                        }

                        @Deprecated("Deprecated in Java")
                        override fun onError(utteranceId: String?) {
                            val side = lastSpeakingSide
                            if (side != null && !released) {
                                mainHandler.post { callback.onSpeakingFinished(side) }
                            }
                        }
                    })
                }
            }
        } catch (_: Throwable) {
            ttsReady = false
        }
    }

    fun setLanguagePair(langA: SupportedLanguage, langB: SupportedLanguage) {
        currentLangA = langA
        currentLangB = langB
    }

    fun isListening(): Boolean = listeningSide != null
    fun getListeningSide(): SpeakerSide? = listeningSide

    fun startListening(
        side: SpeakerSide,
        isPro: Boolean,
        tone: TranslationTone,
        includePronunciation: Boolean
    ) {
        if (released) return
        stopSpeaking()
        stopListeningInternal(notify = false)

        if (isRobolectric()) {
            listeningSide = side
            callback.onListeningStateChanged(side)
            return
        }

        if (!SpeechRecognizer.isRecognitionAvailable(context)) {
            callback.onError(context.getString(R.string.err_speech_unavailable))
            return
        }

        val sourceLang = if (side == SpeakerSide.A) currentLangA else currentLangB
        listeningSide = side
        callback.onListeningStateChanged(side)

        // Hard duration cap (Free: 8.5s, Pro: 15s) to prevent runaway speech length
        val maxMs = InterpreterQuotaManager.maxSpeechDurationMs(isPro)
        val stopGuard = Runnable {
            if (!released && listeningSide == side) {
                try {
                    speechRecognizer?.stopListening()
                } catch (_: Throwable) {
                }
            }
        }
        maxDurationRunnable = stopGuard
        mainHandler.postDelayed(stopGuard, maxMs)

        try {
            val recognizer = SpeechRecognizer.createSpeechRecognizer(context)
            speechRecognizer = recognizer
            recognizer.setRecognitionListener(object : RecognitionListener {
                override fun onReadyForSpeech(params: Bundle?) {}
                override fun onBeginningOfSpeech() {}
                override fun onRmsChanged(rmsdB: Float) {}
                override fun onBufferReceived(buffer: ByteArray?) {}
                override fun onEndOfSpeech() {}

                override fun onPartialResults(partialResults: Bundle?) {
                    val partial = partialResults
                        ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                        ?.firstOrNull()
                        ?.trim()
                        .orEmpty()
                    if (partial.isNotEmpty() && !released) {
                        callback.onPartialTranscript(side, partial)
                    }
                }

                override fun onResults(results: Bundle?) {
                    val spoken = results
                        ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                        ?.firstOrNull()
                        ?.trim()
                        .orEmpty()
                    stopListeningInternal(notify = true)
                    if (spoken.isNotEmpty() && !released) {
                        translateAndSpeak(
                            side = side,
                            rawText = spoken,
                            isPro = isPro,
                            tone = tone,
                            includePronunciation = includePronunciation
                        )
                    }
                }

                override fun onError(error: Int) {
                    stopListeningInternal(notify = true)
                    if (released) return
                    val msg = when (error) {
                        SpeechRecognizer.ERROR_NO_MATCH,
                        SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> context.getString(R.string.err_no_speech)
                        SpeechRecognizer.ERROR_AUDIO -> context.getString(R.string.err_audio_mic)
                        SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> context.getString(R.string.err_mic_permission)
                        SpeechRecognizer.ERROR_NETWORK,
                        SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> context.getString(R.string.err_network_flaky)
                        else -> context.getString(R.string.err_speech_generic)
                    }
                    callback.onError(msg)
                }

                override fun onEvent(eventType: Int, params: Bundle?) {}
            })

            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, sourceLang.speechTag)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, sourceLang.speechTag)
                putExtra(RecognizerIntent.EXTRA_ONLY_RETURN_LANGUAGE_PREFERENCE, true)
                putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
                putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 1650L)
                putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 1300L)
                putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_MINIMUM_LENGTH_MILLIS, 1000L)
            }
            recognizer.startListening(intent)
        } catch (_: Throwable) {
            stopListeningInternal(notify = true)
            callback.onError(context.getString(R.string.err_speech_generic))
        }
    }

    fun stopListening() {
        stopListeningInternal(notify = true)
    }

    private fun stopListeningInternal(notify: Boolean) {
        maxDurationRunnable?.let { mainHandler.removeCallbacks(it) }
        maxDurationRunnable = null
        val wasListening = listeningSide != null
        listeningSide = null
        try {
            speechRecognizer?.stopListening()
            speechRecognizer?.cancel()
            speechRecognizer?.destroy()
        } catch (_: Throwable) {
        }
        speechRecognizer = null
        if (notify && wasListening && !released) {
            callback.onListeningStateChanged(null)
        }
    }

    fun translateAndSpeak(
        side: SpeakerSide,
        rawText: String,
        isPro: Boolean,
        tone: TranslationTone,
        includePronunciation: Boolean,
        sourceOverride: SupportedLanguage? = null,
        targetOverride: SupportedLanguage? = null,
        replaceMessageId: Long? = null
    ) {
        val (clampedText, wasTruncated) = InterpreterQuotaManager.clampText(rawText, isPro)
        if (clampedText.isBlank()) return
        if (wasTruncated) {
            callback.onInputTruncated(InterpreterQuotaManager.maxChars(isPro))
        }

        val sourceLang = sourceOverride ?: if (side == SpeakerSide.A) currentLangA else currentLangB
        val targetLang = targetOverride ?: if (side == SpeakerSide.A) currentLangB else currentLangA

        if (sourceLang.code == targetLang.code) {
            val msg = ConversationMessage(
                id = replaceMessageId ?: System.currentTimeMillis(),
                side = side,
                sourceLang = sourceLang,
                targetLang = targetLang,
                originalText = clampedText,
                translatedText = clampedText
            )
            callback.onTranslationCompleted(msg, replaceMessageId)
            speak(msg.translatedText, targetLang, rate = 1.0f, triggerSideForPingPong = side)
            return
        }

        callback.onTranslatingStateChanged(true)
        OnlineAiInterpreterEngine.translateText(
            context = context,
            text = clampedText,
            sourceLang = sourceLang,
            targetLang = targetLang,
            isPro = isPro,
            tone = tone,
            includePronunciation = includePronunciation,
            onSuccess = { res ->
                if (released) return@translateText
                callback.onTranslatingStateChanged(false)
                val msg = ConversationMessage(
                    id = replaceMessageId ?: System.currentTimeMillis(),
                    side = side,
                    sourceLang = sourceLang,
                    targetLang = targetLang,
                    originalText = clampedText,
                    translatedText = res.translatedText,
                    pronunciation = res.pronunciation
                )
                callback.onTranslationCompleted(msg, replaceMessageId)
                speak(msg.translatedText, targetLang, rate = 1.0f, triggerSideForPingPong = side)
            },
            onError = { errType ->
                if (released) return@translateText
                callback.onTranslatingStateChanged(false)
                val reason = when (errType) {
                    OnlineAiInterpreterEngine.ErrorType.OFFLINE -> context.getString(R.string.err_network_flaky)
                    OnlineAiInterpreterEngine.ErrorType.RATE_LIMITED -> context.getString(R.string.err_rate_limited)
                    else -> context.getString(R.string.err_translate_failed)
                }
                val failed = ConversationMessage(
                    id = replaceMessageId ?: System.currentTimeMillis(),
                    side = side,
                    sourceLang = sourceLang,
                    targetLang = targetLang,
                    originalText = clampedText,
                    translatedText = "",
                    isFailed = true,
                    failureReason = reason
                )
                callback.onTranslationFailed(failed, replaceMessageId)
            }
        )
    }

    fun speak(
        text: String,
        lang: SupportedLanguage,
        rate: Float = 1.0f,
        triggerSideForPingPong: SpeakerSide? = null
    ) {
        if (released || text.isBlank()) return
        lastSpeakingSide = triggerSideForPingPong
        if (isRobolectric() || !ttsReady || textToSpeech == null) {
            if (triggerSideForPingPong != null) {
                mainHandler.post { callback.onSpeakingFinished(triggerSideForPingPong) }
            }
            return
        }
        try {
            textToSpeech?.language = lang.ttsLocale
            textToSpeech?.setSpeechRate(rate.coerceIn(0.5f, 1.5f))
            val utteranceId = UUID.randomUUID().toString()
            textToSpeech?.speak(text, TextToSpeech.QUEUE_FLUSH, null, utteranceId)
        } catch (_: Throwable) {
            if (triggerSideForPingPong != null) {
                mainHandler.post { callback.onSpeakingFinished(triggerSideForPingPong) }
            }
        }
    }

    fun stopSpeaking() {
        lastSpeakingSide = null
        try {
            textToSpeech?.stop()
        } catch (_: Throwable) {
        }
    }

    fun release() {
        released = true
        stopListeningInternal(notify = false)
        stopSpeaking()
        try {
            textToSpeech?.shutdown()
        } catch (_: Throwable) {
        }
        textToSpeech = null
    }
}
