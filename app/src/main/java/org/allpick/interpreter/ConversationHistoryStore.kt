package org.allpick.interpreter

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/**
 * Lightweight on-device conversation history persistence (zero server cost).
 * Automatically preserves the last 100 completed translations across app restarts.
 */
object ConversationHistoryStore {
    private const val PREFS_NAME = "allpick_interpreter_history"
    private const val KEY_MESSAGES_JSON = "messages_json"
    private const val MAX_STORED = 100

    fun save(context: Context, messages: List<ConversationMessage>) {
        val valid = messages.filter { !it.isFailed && it.translatedText.isNotBlank() }.takeLast(MAX_STORED)
        val arr = JSONArray()
        for (m in valid) {
            val obj = JSONObject().apply {
                put("id", m.id)
                put("side", m.side.name)
                put("src", m.sourceLang.code)
                put("dst", m.targetLang.code)
                put("orig", m.originalText)
                put("trans", m.translatedText)
                put("pron", m.pronunciation)
                put("ts", m.timestampMs)
            }
            arr.put(obj)
        }
        context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_MESSAGES_JSON, arr.toString())
            .apply()
    }

    fun load(context: Context): List<ConversationMessage> {
        val raw = context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_MESSAGES_JSON, null)
            ?: return emptyList()
        return try {
            val arr = JSONArray(raw)
            val list = mutableListOf<ConversationMessage>()
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val side = if (obj.optString("side") == SpeakerSide.B.name) SpeakerSide.B else SpeakerSide.A
                val src = SupportedLanguage.findByCode(obj.optString("src"), SupportedLanguage.DEFAULT_A)
                val dst = SupportedLanguage.findByCode(obj.optString("dst"), SupportedLanguage.DEFAULT_B)
                val orig = obj.optString("orig", "").trim()
                val trans = obj.optString("trans", "").trim()
                if (orig.isNotBlank() && trans.isNotBlank()) {
                    list.add(
                        ConversationMessage(
                            id = obj.optLong("id", System.currentTimeMillis()),
                            side = side,
                            sourceLang = src,
                            targetLang = dst,
                            originalText = orig,
                            translatedText = trans,
                            pronunciation = obj.optString("pron", "").trim(),
                            timestampMs = obj.optLong("ts", System.currentTimeMillis())
                        )
                    )
                }
            }
            list
        } catch (_: Throwable) {
            emptyList()
        }
    }

    fun clear(context: Context) {
        context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .remove(KEY_MESSAGES_JSON)
            .apply()
    }
}
