package org.allpick.interpreter

import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice
import java.util.Locale
import java.util.UUID

/**
 * Online-Only Live Speech & Crystal-Clear TTS Interpreter Engine:
 * - Explicitly binds Google Speech Services ("com.google.android.tts") first with automatic system
 *   fallback, bypassing Samsung TTS (com.samsung.SMT) third-party sample-rate/buffer distortion
 * - Enforces AudioAttributes(USAGE_MEDIA, CONTENT_TYPE_SPEECH), STREAM_MUSIC, transient AudioFocus,
 *   and explicit setPitch(1.0f) after every locale switch to prevent cracked/monster voice
 * - Enforces a 240ms post-microphone Audio HAL settle delay + strict activeUtteranceId tracking so
 *   SpeechRecognizer (16kHz VOICE_RECOGNITION / AEC) and TTS playback (48kHz Media) never collide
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

    companion object {
        private const val GOOGLE_TTS_PACKAGE = "com.google.android.tts"
        // Give hardware Audio HAL time to exit 16kHz VOICE_RECOGNITION / Bluetooth HFP mic mode
        private const val POST_MIC_AUDIO_SETTLE_MS = 240L
    }

    private val appContext = context.applicationContext
    private val mainHandler = Handler(Looper.getMainLooper())
    private val audioManager = appContext.getSystemService(Context.AUDIO_SERVICE) as? AudioManager

    private val speechAudioAttributes: AudioAttributes by lazy {
        AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_MEDIA)
            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
            .build()
    }

    private var audioFocusRequest: AudioFocusRequest? = null
    private var speechRecognizer: SpeechRecognizer? = null
    private var textToSpeech: TextToSpeech? = null
    private var ttsReady = false
    private var usingGoogleTts = false

    private var listeningSide: SpeakerSide? = null
    private var currentLangA: SupportedLanguage = SupportedLanguage.DEFAULT_A
    private var currentLangB: SupportedLanguage = SupportedLanguage.DEFAULT_B

    @Volatile
    private var activeUtteranceId: String? = null

    @Volatile
    private var activeSpeakingTriggerSide: SpeakerSide? = null

    private data class ActiveSpeechAttempt(
        val utteranceId: String,
        val text: String,
        val lang: SupportedLanguage,
        val rate: Float,
        val triggerSide: SpeakerSide?,
        val usedNetworkVoice: Boolean
    )

    @Volatile
    private var activeAttempt: ActiveSpeechAttempt? = null

    private var pendingSpeakRunnable: Runnable? = null
    private var maxDurationRunnable: Runnable? = null
    private var lastMicReleaseElapsedMs: Long = 0L
    private var released = false

    private fun isRobolectric(): Boolean =
        Build.FINGERPRINT.contains("robolectric", ignoreCase = true)

    init {
        if (!isRobolectric()) {
            initTts(preferGoogleEngine = true)
        }
    }

    private fun initTts(preferGoogleEngine: Boolean) {
        try {
            val enginePkg = if (preferGoogleEngine) GOOGLE_TTS_PACKAGE else null

            var createdTts: TextToSpeech? = null
            val initListener = TextToSpeech.OnInitListener { status ->
                if (released) {
                    try {
                        createdTts?.shutdown()
                    } catch (_: Throwable) {
                    }
                    return@OnInitListener
                }

                if (status == TextToSpeech.SUCCESS && createdTts != null) {
                    textToSpeech = createdTts
                    usingGoogleTts = (enginePkg == GOOGLE_TTS_PACKAGE)
                    configureTtsEngine(createdTts!!)
                    ttsReady = true
                } else if (enginePkg != null) {
                    // Fallback cleanly to device default TTS if explicit Google TTS binding failed
                    try {
                        createdTts?.shutdown()
                    } catch (_: Throwable) {
                    }
                    mainHandler.post { initTts(preferGoogleEngine = false) }
                } else {
                    ttsReady = false
                }
            }

            createdTts = if (enginePkg != null) {
                TextToSpeech(appContext, initListener, enginePkg)
            } else {
                TextToSpeech(appContext, initListener)
            }
        } catch (_: Throwable) {
            if (preferGoogleEngine) {
                initTts(preferGoogleEngine = false)
            } else {
                ttsReady = false
            }
        }
    }

    private fun configureTtsEngine(tts: TextToSpeech) {
        try {
            tts.setAudioAttributes(speechAudioAttributes)
            tts.setPitch(1.0f)
            tts.setSpeechRate(1.0f)
        } catch (_: Throwable) {
        }

        tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) {}

            override fun onDone(utteranceId: String?) {
                handleUtteranceCompleted(utteranceId)
            }

            override fun onStop(utteranceId: String?, interrupted: Boolean) {
                if (utteranceId != null && utteranceId == activeUtteranceId) {
                    activeUtteranceId = null
                    activeSpeakingTriggerSide = null
                    activeAttempt = null
                    abandonSpeechAudioFocus()
                }
            }

            @Deprecated("Deprecated in Java")
            override fun onError(utteranceId: String?) {
                handleUtteranceError(utteranceId)
            }

            override fun onError(utteranceId: String?, errorCode: Int) {
                handleUtteranceError(utteranceId)
            }
        })
    }

    private fun handleUtteranceError(utteranceId: String?) {
        if (utteranceId == null || utteranceId != activeUtteranceId) return
        val attempt = activeAttempt
        if (attempt != null && attempt.utteranceId == utteranceId && attempt.usedNetworkVoice && !released) {
            // Retry once immediately with local on-device voice if network TTS voice errored
            activeUtteranceId = null
            activeSpeakingTriggerSide = null
            activeAttempt = null
            mainHandler.post {
                executeSpeakNow(
                    text = attempt.text,
                    lang = attempt.lang,
                    rate = attempt.rate,
                    triggerSideForPingPong = attempt.triggerSide,
                    allowNetworkVoice = false
                )
            }
            return
        }
        handleUtteranceCompleted(utteranceId)
    }

    private fun handleUtteranceCompleted(utteranceId: String?) {
        if (utteranceId == null || utteranceId != activeUtteranceId) return
        val finishedSide = activeSpeakingTriggerSide
        activeUtteranceId = null
        activeSpeakingTriggerSide = null
        activeAttempt = null
        abandonSpeechAudioFocus()
        if (finishedSide != null && !released) {
            mainHandler.post { callback.onSpeakingFinished(finishedSide) }
        }
    }

    private fun requestSpeechAudioFocus() {
        val am = audioManager ?: return
        try {
            // Ensure audio mode is normal media playback, never stuck in voice communication mode
            if (am.mode == AudioManager.MODE_IN_COMMUNICATION) {
                am.mode = AudioManager.MODE_NORMAL
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val req = audioFocusRequest ?: AudioFocusRequest.Builder(
                    AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK
                )
                    .setAudioAttributes(speechAudioAttributes)
                    .setAcceptsDelayedFocusGain(false)
                    .setOnAudioFocusChangeListener { }
                    .build()
                    .also { audioFocusRequest = it }
                am.requestAudioFocus(req)
            } else {
                @Suppress("DEPRECATION")
                am.requestAudioFocus(
                    null,
                    AudioManager.STREAM_MUSIC,
                    AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK
                )
            }
        } catch (_: Throwable) {
        }
    }

    private fun abandonSpeechAudioFocus() {
        val am = audioManager ?: return
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                audioFocusRequest?.let { am.abandonAudioFocusRequest(it) }
            } else {
                @Suppress("DEPRECATION")
                am.abandonAudioFocus(null)
            }
        } catch (_: Throwable) {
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
        stopListeningInternal(notify = false, fromCallbackCompletion = false)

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
                    stopListeningInternal(notify = true, fromCallbackCompletion = true)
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
                    stopListeningInternal(notify = true, fromCallbackCompletion = true)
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
            stopListeningInternal(notify = true, fromCallbackCompletion = false)
            callback.onError(context.getString(R.string.err_speech_generic))
        }
    }

    fun stopListening() {
        stopListeningInternal(notify = true, fromCallbackCompletion = false)
    }

    private fun stopListeningInternal(notify: Boolean, fromCallbackCompletion: Boolean) {
        maxDurationRunnable?.let { mainHandler.removeCallbacks(it) }
        maxDurationRunnable = null
        val wasListening = listeningSide != null
        listeningSide = null

        val activeRecognizer = speechRecognizer
        speechRecognizer = null
        if (activeRecognizer != null) {
            lastMicReleaseElapsedMs = SystemClock.elapsedRealtime()
            try {
                if (!fromCallbackCompletion) {
                    activeRecognizer.cancel()
                }
                activeRecognizer.destroy()
            } catch (_: Throwable) {
            }
        }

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

        // Ensure microphone is fully closed before speaking so AEC/16kHz mic HAL never distorts voice
        if (listeningSide != null || speechRecognizer != null) {
            stopListeningInternal(notify = true, fromCallbackCompletion = false)
        }
        pendingSpeakRunnable?.let { mainHandler.removeCallbacks(it) }
        pendingSpeakRunnable = null

        if (isRobolectric() || !ttsReady || textToSpeech == null) {
            if (triggerSideForPingPong != null) {
                mainHandler.post { callback.onSpeakingFinished(triggerSideForPingPong) }
            }
            return
        }

        val elapsedSinceMicRelease = SystemClock.elapsedRealtime() - lastMicReleaseElapsedMs
        val settleDelayMs = if (lastMicReleaseElapsedMs > 0L && elapsedSinceMicRelease in 0 until POST_MIC_AUDIO_SETTLE_MS) {
            POST_MIC_AUDIO_SETTLE_MS - elapsedSinceMicRelease
        } else {
            0L
        }

        val speakTask = Runnable {
            pendingSpeakRunnable = null
            executeSpeakNow(
                text = text,
                lang = lang,
                rate = rate,
                triggerSideForPingPong = triggerSideForPingPong,
                allowNetworkVoice = true
            )
        }

        if (settleDelayMs > 0L) {
            pendingSpeakRunnable = speakTask
            mainHandler.postDelayed(speakTask, settleDelayMs)
        } else if (Looper.myLooper() == Looper.getMainLooper()) {
            speakTask.run()
        } else {
            pendingSpeakRunnable = speakTask
            mainHandler.post(speakTask)
        }
    }

    private fun executeSpeakNow(
        text: String,
        lang: SupportedLanguage,
        rate: Float,
        triggerSideForPingPong: SpeakerSide?,
        allowNetworkVoice: Boolean
    ) {
        val tts = textToSpeech
        if (released || !ttsReady || tts == null) return

        try {
            // Invalidate any previous utterance ID BEFORE flushing so its onStop/onError never fires ping-pong
            activeUtteranceId = null
            activeSpeakingTriggerSide = null
            activeAttempt = null

            requestSpeechAudioFocus()
            tts.setAudioAttributes(speechAudioAttributes)
            val usedNetworkVoice = applyBestVoiceAndLocale(tts, lang, allowNetworkVoice)

            // Always reset pitch to 1.0f AFTER setLanguage/setVoice so engine never applies a distorted/low pitch
            tts.setPitch(1.0f)
            tts.setSpeechRate(rate.coerceIn(0.6f, 1.35f))

            val utteranceId = UUID.randomUUID().toString()
            activeUtteranceId = utteranceId
            activeSpeakingTriggerSide = triggerSideForPingPong
            activeAttempt = ActiveSpeechAttempt(
                utteranceId = utteranceId,
                text = text,
                lang = lang,
                rate = rate,
                triggerSide = triggerSideForPingPong,
                usedNetworkVoice = usedNetworkVoice
            )

            val params = Bundle().apply {
                putInt(TextToSpeech.Engine.KEY_PARAM_STREAM, AudioManager.STREAM_MUSIC)
                putFloat(TextToSpeech.Engine.KEY_PARAM_VOLUME, 1.0f)
            }
            val result = tts.speak(text, TextToSpeech.QUEUE_FLUSH, params, utteranceId)
            if (result == TextToSpeech.ERROR) {
                activeUtteranceId = null
                activeSpeakingTriggerSide = null
                activeAttempt = null
                abandonSpeechAudioFocus()
                if (triggerSideForPingPong != null) {
                    mainHandler.post { callback.onSpeakingFinished(triggerSideForPingPong) }
                }
            }
        } catch (_: Throwable) {
            activeUtteranceId = null
            activeSpeakingTriggerSide = null
            activeAttempt = null
            abandonSpeechAudioFocus()
            if (triggerSideForPingPong != null) {
                mainHandler.post { callback.onSpeakingFinished(triggerSideForPingPong) }
            }
        }
    }

    private fun applyBestVoiceAndLocale(
        tts: TextToSpeech,
        lang: SupportedLanguage,
        allowNetworkVoice: Boolean
    ): Boolean {
        val targetLocale = lang.ttsLocale
        var langStatus = tts.setLanguage(targetLocale)
        if (langStatus == TextToSpeech.LANG_MISSING_DATA || langStatus == TextToSpeech.LANG_NOT_SUPPORTED) {
            langStatus = tts.setLanguage(Locale(lang.code))
        }

        // Select the cleanest high-quality non-legacy voice when available
        try {
            val allVoices = tts.voices ?: return false
            val isOnline = allowNetworkVoice && NetworkMonitor.isOnline(appContext)
            val matching = allVoices.filter { voice ->
                val vLocale = voice.locale ?: return@filter false
                if (!vLocale.language.equals(targetLocale.language, ignoreCase = true)) return@filter false
                val features = voice.features.orEmpty()
                if (!isOnline && voice.isNetworkConnectionRequired) return@filter false
                if (!voice.isNetworkConnectionRequired && features.contains("notInstalled")) return@filter false
                true
            }
            if (matching.isNotEmpty()) {
                val best = matching.maxByOrNull { voice ->
                    scoreVoice(voice, targetLocale, isOnline)
                }
                if (best != null) {
                    tts.voice = best
                    return best.isNetworkConnectionRequired
                }
            }
        } catch (_: Throwable) {
            // Keep setLanguage(targetLocale) selection if engine throws while enumerating voices
        }
        return false
    }

    private fun scoreVoice(voice: Voice, targetLocale: Locale, isOnline: Boolean): Int {
        var score = voice.quality // QUALITY_VERY_HIGH=500, QUALITY_HIGH=400, QUALITY_NORMAL=300
        val features = voice.features.orEmpty()
        if (voice.locale.country.equals(targetLocale.country, ignoreCase = true)) {
            score += 150
        }
        if (!features.contains("legacySetLanguageVoice")) {
            score += 120
        }
        if (usingGoogleTts && isOnline && voice.isNetworkConnectionRequired) {
            // Google Speech Services free neural network voices offer natural human timbre without formant crackle
            score += 90
        } else if (!voice.isNetworkConnectionRequired && !features.contains("notInstalled")) {
            score += 60
        }
        score -= (voice.latency / 20)
        return score
    }

    fun stopSpeaking() {
        pendingSpeakRunnable?.let { mainHandler.removeCallbacks(it) }
        pendingSpeakRunnable = null
        activeUtteranceId = null
        activeSpeakingTriggerSide = null
        activeAttempt = null
        try {
            textToSpeech?.stop()
        } catch (_: Throwable) {
        }
        abandonSpeechAudioFocus()
    }

    fun release() {
        released = true
        pendingSpeakRunnable?.let { mainHandler.removeCallbacks(it) }
        pendingSpeakRunnable = null
        stopListeningInternal(notify = false, fromCallbackCompletion = false)
        stopSpeaking()
        try {
            textToSpeech?.shutdown()
        } catch (_: Throwable) {
        }
        textToSpeech = null
    }
}
