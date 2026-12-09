package org.allpick.interpreter

enum class SpeakerSide {
    A, // Primary / bottom speaker (e.g., Korean)
    B  // Partner / top speaker (e.g., Russian)
}

data class ConversationMessage(
    val id: Long,
    val side: SpeakerSide,
    val sourceLang: SupportedLanguage,
    val targetLang: SupportedLanguage,
    val originalText: String,
    val translatedText: String,
    val timestampMs: Long = System.currentTimeMillis()
)

object ConversationShareFormatter {
    fun formatSingle(message: ConversationMessage): String {
        return buildString {
            append("${message.sourceLang.flag} ${message.originalText.trim()}\n")
            append("${message.targetLang.flag} ${message.translatedText.trim()}")
        }
    }

    fun formatConversation(
        appTitle: String,
        langA: SupportedLanguage,
        langB: SupportedLanguage,
        messages: List<ConversationMessage>,
        uiLangCode: String = java.util.Locale.getDefault().language
    ): String {
        if (messages.isEmpty()) return ""
        return buildString {
            append("[$appTitle | ${langA.labelForUi(uiLangCode)} ↔ ${langB.labelForUi(uiLangCode)}]\n\n")
            messages.forEachIndexed { index, msg ->
                append("${msg.sourceLang.flag} ${msg.originalText.trim()}\n")
                append("${msg.targetLang.flag} ${msg.translatedText.trim()}")
                if (index < messages.lastIndex) {
                    append("\n\n")
                }
            }
        }
    }
}
