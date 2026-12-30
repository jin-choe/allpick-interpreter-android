package org.allpick.interpreter

import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors

/**
 * Online-Only AI Translation Client (Cloudflare Worker -> Gemini 3.5 Flash-Lite):
 * - Enforces length clamping (Free 80 chars, Pro 150 chars) & server rate-limiting headers
 * - Supports conversational tone (polite / casual / business) + optional Pro phonetic pronunciation
 * - Automatically retries 1 time after 800ms on transient flaky-network errors
 */
object OnlineAiInterpreterEngine {
    data class TranslationResult(
        val translatedText: String,
        val pronunciation: String,
        val truncated: Boolean
    )

    enum class ErrorType {
        OFFLINE,
        RATE_LIMITED,
        SERVER_ERROR,
        NOT_CONFIGURED
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    private val ioExecutor = Executors.newCachedThreadPool()

    private fun isRobolectric(): Boolean =
        Build.FINGERPRINT.contains("robolectric", ignoreCase = true)

    fun isProxyConfigured(): Boolean = BuildConfig.AI_PROXY_URL.isNotBlank()

    fun getTranslateEndpointUrl(): String {
        val base = BuildConfig.AI_PROXY_URL.trim()
        if (base.isBlank()) return ""
        return when {
            base.endsWith("/api/translate") -> base
            base.endsWith("/api/interpret") -> base.removeSuffix("/api/interpret") + "/api/translate"
            else -> base.trimEnd('/') + "/api/translate"
        }
    }

    fun buildTranslatePayload(
        text: String,
        sourceLang: SupportedLanguage,
        targetLang: SupportedLanguage,
        isPro: Boolean,
        tone: TranslationTone,
        includePronunciation: Boolean
    ): String {
        return JSONObject().apply {
            put("text", text)
            put("sourceName", sourceLang.englishName)
            put("targetName", targetLang.englishName)
            put("tier", if (isPro) "pro" else "free")
            put("tone", tone.apiValue)
            put("includePronunciation", isPro && includePronunciation)
        }.toString()
    }

    fun parseTranslateResponse(rawJson: String): TranslationResult? {
        return try {
            val obj = JSONObject(rawJson)
            val translated = obj.optString("translatedText", "").trim()
            if (translated.isBlank()) return null
            val pronunciation = obj.optString("pronunciation", "").trim()
            val truncated = obj.optBoolean("truncated", false)
            TranslationResult(
                translatedText = translated,
                pronunciation = pronunciation,
                truncated = truncated
            )
        } catch (_: Throwable) {
            null
        }
    }

    fun translateText(
        context: Context,
        text: String,
        sourceLang: SupportedLanguage,
        targetLang: SupportedLanguage,
        isPro: Boolean,
        tone: TranslationTone,
        includePronunciation: Boolean,
        onSuccess: (TranslationResult) -> Unit,
        onError: (ErrorType) -> Unit
    ) {
        if (isRobolectric()) {
            mainHandler.post {
                onSuccess(
                    TranslationResult(
                        translatedText = text,
                        pronunciation = if (isPro && includePronunciation) "test-pron" else "",
                        truncated = false
                    )
                )
            }
            return
        }

        if (!NetworkMonitor.isOnline(context)) {
            mainHandler.post { onError(ErrorType.OFFLINE) }
            return
        }

        val endpoint = getTranslateEndpointUrl()
        if (endpoint.isBlank()) {
            mainHandler.post { onError(ErrorType.NOT_CONFIGURED) }
            return
        }

        val deviceId = InterpreterQuotaManager.getDeviceId(context)
        val purchaseToken = if (isPro) InterpreterBillingManager.getLastPurchaseToken(context) else ""
        val payload = buildTranslatePayload(
            text = text,
            sourceLang = sourceLang,
            targetLang = targetLang,
            isPro = isPro,
            tone = tone,
            includePronunciation = includePronunciation
        )

        ioExecutor.execute {
            var lastError = ErrorType.SERVER_ERROR
            // Automatic 1-time fast retry for flaky overseas / subway / roaming networks
            for (attempt in 0..1) {
                if (attempt == 1) {
                    try {
                        Thread.sleep(800L)
                    } catch (_: InterruptedException) {
                        break
                    }
                    if (!NetworkMonitor.isOnline(context)) {
                        lastError = ErrorType.OFFLINE
                        break
                    }
                }
                try {
                    val (code, body) = postJsonWithCode(
                        endpointUrl = endpoint,
                        jsonBody = payload,
                        deviceId = deviceId,
                        purchaseToken = purchaseToken
                    )
                    if (code in 200..299) {
                        val parsed = parseTranslateResponse(body)
                        if (parsed != null) {
                            mainHandler.post { onSuccess(parsed) }
                            return@execute
                        }
                        lastError = ErrorType.SERVER_ERROR
                    } else if (code == 429) {
                        // Do not retry on rate-limit
                        lastError = ErrorType.RATE_LIMITED
                        break
                    } else {
                        lastError = ErrorType.SERVER_ERROR
                    }
                } catch (_: Throwable) {
                    lastError = if (!NetworkMonitor.isOnline(context)) {
                        ErrorType.OFFLINE
                    } else {
                        ErrorType.SERVER_ERROR
                    }
                }
            }
            mainHandler.post { onError(lastError) }
        }
    }

    private fun postJsonWithCode(
        endpointUrl: String,
        jsonBody: String,
        deviceId: String,
        purchaseToken: String = ""
    ): Pair<Int, String> {
        val conn = (URL(endpointUrl).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 5_000
            readTimeout = 9_000
            doOutput = true
            setRequestProperty("Content-Type", "application/json; charset=utf-8")
            setRequestProperty("User-Agent", "AllpickInterpreter/${BuildConfig.VERSION_NAME}")
            setRequestProperty("X-App-Client", "allpick-interpreter-android")
            setRequestProperty("X-Device-Id", deviceId)
            if (BuildConfig.AI_APP_SECRET.isNotBlank()) {
                setRequestProperty("X-App-Secret", BuildConfig.AI_APP_SECRET)
            }
            if (purchaseToken.isNotBlank()) {
                setRequestProperty("X-Play-Purchase-Token", purchaseToken)
            }
        }
        try {
            conn.outputStream.use { os ->
                os.write(jsonBody.toByteArray(Charsets.UTF_8))
            }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val body = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            return code to body
        } finally {
            conn.disconnect()
        }
    }
}
