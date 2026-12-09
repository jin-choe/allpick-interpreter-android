package org.allpick.interpreter

enum class SpeakerSide {
    A, // Primary / bottom speaker (e.g., Korean)
    B  // Partner / top speaker (e.g., Russian)
}

enum class TranslationTone(val apiValue: String) {
    POLITE("polite"),
    CASUAL("casual"),
    BUSINESS("business");

    companion object {
        fun fromApiValue(raw: String?): TranslationTone =
            entries.firstOrNull { it.apiValue.equals(raw, ignoreCase = true) } ?: POLITE
    }
}

data class ConversationMessage(
    val id: Long,
    val side: SpeakerSide,
    val sourceLang: SupportedLanguage,
    val targetLang: SupportedLanguage,
    val originalText: String,
    val translatedText: String,
    val pronunciation: String = "",
    val isFailed: Boolean = false,
    val failureReason: String = "",
    val timestampMs: Long = System.currentTimeMillis()
)

object ConversationShareFormatter {
    fun formatSingle(message: ConversationMessage): String {
        return buildString {
            append("${message.sourceLang.flag} ${message.originalText.trim()}\n")
            append("${message.targetLang.flag} ${message.translatedText.trim()}")
            if (message.pronunciation.isNotBlank()) {
                append("\n(${message.pronunciation.trim()})")
            }
        }
    }

    fun formatConversation(
        appTitle: String,
        langA: SupportedLanguage,
        langB: SupportedLanguage,
        messages: List<ConversationMessage>,
        uiLangCode: String = java.util.Locale.getDefault().language
    ): String {
        val valid = messages.filter { !it.isFailed && it.translatedText.isNotBlank() }
        if (valid.isEmpty()) return ""
        return buildString {
            append("[$appTitle | ${langA.labelForUi(uiLangCode)} ↔ ${langB.labelForUi(uiLangCode)}]\n\n")
            valid.forEachIndexed { index, msg ->
                append("${msg.sourceLang.flag} ${msg.originalText.trim()}\n")
                append("${msg.targetLang.flag} ${msg.translatedText.trim()}")
                if (msg.pronunciation.isNotBlank()) {
                    append("\n(${msg.pronunciation.trim()})")
                }
                if (index < valid.lastIndex) {
                    append("\n\n")
                }
            }
        }
    }
}
