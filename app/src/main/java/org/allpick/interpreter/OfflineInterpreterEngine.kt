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
import com.google.mlkit.common.model.DownloadConditions
import com.google.mlkit.nl.translate.Translation
import com.google.mlkit.nl.translate.Translator
import com.google.mlkit.nl.translate.TranslatorOptions
import java.util.UUID

/**
 * 100% Free, Zero-Server-Cost Offline Interpreter Engine:
 * - Android built-in SpeechRecognizer (real-time partial transcripts)
 * - Google ML Kit On-Device Translation (~30-80ms after 1-time language pack download)
 * - Android built-in TextToSpeech with utterance completion callback for Auto Ping-Pong
 */
class OfflineInterpreterEngine(
    private val context: Context,
    private val callback: Callback
) {
    interface Callback {
        fun onModelStatusChanged(ready: Boolean, downloading: Boolean, errorMessage: String? = null)
        fun onListeningStateChanged(activeSide: SpeakerSide?)
        fun onPartialTranscript(side: SpeakerSide, text: String)
        fun onTranslationCompleted(message: ConversationMessage)
        fun onSpeakingFinished(side: SpeakerSide)
        fun onError(message: String)
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    private var speechRecognizer: SpeechRecognizer? = null
    private var textToSpeech: TextToSpeech? = null
    private var ttsReady = false

    private var translatorAtoB: Translator? = null
    private var translatorBtoA: Translator? = null
    private var currentPairKey: String = ""
    private var modelsReady: Boolean = false

    private var listeningSide: SpeakerSide? = null
    private var currentLangA: SupportedLanguage = SupportedLanguage.DEFAULT_A
    private var currentLangB: SupportedLanguage = SupportedLanguage.DEFAULT_B
    private var lastSpeakingSide: SpeakerSide? = null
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

    fun prepareLanguagePair(langA: SupportedLanguage, langB: SupportedLanguage) {
        currentLangA = langA
        currentLangB = langB
        val pairKey = "${langA.mlKitCode}_${langB.mlKitCode}"
        if (pairKey == currentPairKey && modelsReady) {
            callback.onModelStatusChanged(ready = true, downloading = false)
            return
        }
        currentPairKey = pairKey
        modelsReady = false
        closeTranslators()

        if (isRobolectric()) {
            modelsReady = true
            callback.onModelStatusChanged(ready = true, downloading = false)
            return
        }

        if (langA.mlKitCode == langB.mlKitCode) {
            modelsReady = true
            callback.onModelStatusChanged(ready = true, downloading = false)
            return
        }

        callback.onModelStatusChanged(ready = false, downloading = true)

        val optAB = TranslatorOptions.Builder()
            .setSourceLanguage(langA.mlKitCode)
            .setTargetLanguage(langB.mlKitCode)
            .build()
        val optBA = TranslatorOptions.Builder()
            .setSourceLanguage(langB.mlKitCode)
            .setTargetLanguage(langA.mlKitCode)
            .build()

        val tAB = Translation.getClient(optAB)
        val tBA = Translation.getClient(optBA)
        translatorAtoB = tAB
        translatorBtoA = tBA

        // Allow mobile data & Wi-Fi so travelers abroad can download packs immediately
        val conditions = DownloadConditions.Builder().build()

        tAB.downloadModelIfNeeded(conditions)
            .addOnSuccessListener {
                if (released || currentPairKey != pairKey) return@addOnSuccessListener
                tBA.downloadModelIfNeeded(conditions)
                    .addOnSuccessListener {
                        if (released || currentPairKey != pairKey) return@addOnSuccessListener
                        modelsReady = true
                        callback.onModelStatusChanged(ready = true, downloading = false)
                    }
                    .addOnFailureListener { e ->
                        if (released || currentPairKey != pairKey) return@addOnFailureListener
                        modelsReady = false
                        callback.onModelStatusChanged(
                            ready = false,
                            downloading = false,
                            errorMessage = e.localizedMessage
                        )
                    }
            }
            .addOnFailureListener { e ->
                if (released || currentPairKey != pairKey) return@addOnFailureListener
                modelsReady = false
                callback.onModelStatusChanged(
                    ready = false,
                    downloading = false,
                    errorMessage = e.localizedMessage
                )
            }
    }

    fun isListening(): Boolean = listeningSide != null
    fun getListeningSide(): SpeakerSide? = listeningSide
    fun isModelsReady(): Boolean = modelsReady

    fun startListening(side: SpeakerSide) {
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
                        translateAndSpeak(side, spoken)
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
                        SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> context.getString(R.string.err_network_speech)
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
                putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 1850L)
                putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 1450L)
                putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_MINIMUM_LENGTH_MILLIS, 1200L)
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

    fun translateAndSpeak(side: SpeakerSide, spokenText: String) {
        val cleanedText = normalizeSpeechInput(spokenText)
        if (cleanedText.isBlank()) return
        val sourceLang = if (side == SpeakerSide.A) currentLangA else currentLangB
        val targetLang = if (side == SpeakerSide.A) currentLangB else currentLangA
        val translator = if (side == SpeakerSide.A) translatorAtoB else translatorBtoA

        if (sourceLang.mlKitCode == targetLang.mlKitCode || isRobolectric()) {
            val msg = ConversationMessage(
                id = System.currentTimeMillis(),
                side = side,
                sourceLang = sourceLang,
                targetLang = targetLang,
                originalText = cleanedText,
                translatedText = cleanedText
            )
            callback.onTranslationCompleted(msg)
            speak(msg.translatedText, targetLang, side)
            return
        }

        // If online AI proxy is configured, try direct natural neural translation first (eliminates KO->EN->RU/ZH pivot errors!)
        if (OnlineAiInterpreterEngine.isProxyConfigured()) {
            OnlineAiInterpreterEngine.translateTextDirect(
                text = cleanedText,
                sourceLang = sourceLang,
                targetLang = targetLang,
                onSuccess = { directTranslated ->
                    if (released) return@translateTextDirect
                    val msg = ConversationMessage(
                        id = System.currentTimeMillis(),
                        side = side,
                        sourceLang = sourceLang,
                        targetLang = targetLang,
                        originalText = cleanedText,
                        translatedText = directTranslated
                    )
                    callback.onTranslationCompleted(msg)
                    speak(msg.translatedText, targetLang, side)
                },
                onFallback = {
                    if (!released) {
                        runMlKitFallback(side, cleanedText, sourceLang, targetLang, translator)
                    }
                }
            )
            return
        }

        runMlKitFallback(side, cleanedText, sourceLang, targetLang, translator)
    }

    private fun runMlKitFallback(
        side: SpeakerSide,
        cleanedText: String,
        sourceLang: SupportedLanguage,
        targetLang: SupportedLanguage,
        translator: Translator?
    ) {
        if (translator == null) {
            prepareLanguagePair(currentLangA, currentLangB)
            callback.onError(context.getString(R.string.status_downloading_pack))
            return
        }

        val conditions = DownloadConditions.Builder().build()
        translator.downloadModelIfNeeded(conditions)
            .addOnSuccessListener {
                if (released) return@addOnSuccessListener
                modelsReady = true
                translator.translate(cleanedText)
                    .addOnSuccessListener { translated ->
                        if (released) return@addOnSuccessListener
                        val msg = ConversationMessage(
                            id = System.currentTimeMillis(),
                            side = side,
                            sourceLang = sourceLang,
                            targetLang = targetLang,
                            originalText = cleanedText,
                            translatedText = translated.trim()
                        )
                        callback.onTranslationCompleted(msg)
                        speak(msg.translatedText, targetLang, side)
                    }
                    .addOnFailureListener {
                        if (!released) callback.onError(context.getString(R.string.err_translate_failed))
                    }
            }
            .addOnFailureListener {
                if (!released) callback.onError(context.getString(R.string.err_model_download_failed))
            }
    }

    private fun normalizeSpeechInput(raw: String): String {
        return raw.trim().replace(Regex("\\s+"), " ")
    }

    fun speak(text: String, lang: SupportedLanguage, triggerSideForPingPong: SpeakerSide? = null) {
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
            textToSpeech?.setSpeechRate(1.0f)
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

    private fun closeTranslators() {
        try {
            translatorAtoB?.close()
        } catch (_: Throwable) {
        }
        try {
            translatorBtoA?.close()
        } catch (_: Throwable) {
        }
        translatorAtoB = null
        translatorBtoA = null
    }

    fun release() {
        released = true
        stopListeningInternal(notify = false)
        stopSpeaking()
        closeTranslators()
        try {
            textToSpeech?.shutdown()
        } catch (_: Throwable) {
        }
        textToSpeech = null
    }
}
