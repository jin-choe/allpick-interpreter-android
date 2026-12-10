package org.allpick.interpreter

import java.util.Locale

data class SupportedLanguage(
    val code: String,
    val flag: String,
    val koreanName: String,
    val englishName: String,
    val nativeName: String,
    val speechTag: String,
    val ttsLocale: Locale
) {
    /**
     * Shows the language in its own native script (e.g. 🇰🇷 한국어, 🇺🇸 English, 🇨🇳 中文)
     * or Korean when UI locale is Korean, so users worldwide can always identify any language cleanly.
     */
    fun displayShort(uiLangCode: String = Locale.getDefault().language): String {
        val label = if (uiLangCode.equals("ko", ignoreCase = true)) koreanName else nativeName
        return "$flag $label"
    }

    fun displayFull(uiLangCode: String = Locale.getDefault().language): String {
        return when {
            uiLangCode.equals("ko", ignoreCase = true) ->
                if (koreanName == nativeName) "$flag $koreanName" else "$flag $koreanName ($nativeName)"
            englishName == nativeName -> "$flag $nativeName"
            else -> "$flag $nativeName ($englishName)"
        }
    }

    fun labelForUi(uiLangCode: String = Locale.getDefault().language): String =
        if (uiLangCode.equals("ko", ignoreCase = true)) koreanName else nativeName

    companion object {
        val ALL: List<SupportedLanguage> = listOf(
            SupportedLanguage("ko", "🇰🇷", "한국어", "Korean", "한국어", "ko-KR", Locale.KOREA),
            SupportedLanguage("en", "🇺🇸", "영어", "English", "English", "en-US", Locale.US),
            SupportedLanguage("ja", "🇯🇵", "일본어", "Japanese", "日本語", "ja-JP", Locale.JAPAN),
            SupportedLanguage("zh", "🇨🇳", "중국어", "Chinese", "中文", "zh-CN", Locale.SIMPLIFIED_CHINESE),
            SupportedLanguage("vi", "🇻🇳", "베트남어", "Vietnamese", "Tiếng Việt", "vi-VN", Locale("vi", "VN")),
            SupportedLanguage("th", "🇹🇭", "태국어", "Thai", "ไทย", "th-TH", Locale("th", "TH")),
            SupportedLanguage("ru", "🇷🇺", "러시아어", "Russian", "Русский", "ru-RU", Locale("ru", "RU")),
            SupportedLanguage("es", "🇪🇸", "스페인어", "Spanish", "Español", "es-ES", Locale("es", "ES")),
            SupportedLanguage("fr", "🇫🇷", "프랑스어", "French", "Français", "fr-FR", Locale.FRANCE),
            SupportedLanguage("de", "🇩🇪", "독일어", "German", "Deutsch", "de-DE", Locale.GERMANY),
            SupportedLanguage("it", "🇮🇹", "이탈리아어", "Italian", "Italiano", "it-IT", Locale.ITALY),
            SupportedLanguage("pt", "🇧🇷", "포르투갈어", "Portuguese", "Português", "pt-BR", Locale("pt", "BR")),
            SupportedLanguage("ar", "🇸🇦", "아랍어", "Arabic", "العربية", "ar-SA", Locale("ar", "SA")),
            SupportedLanguage("hi", "🇮🇳", "힌디어", "Hindi", "हिन्दी", "hi-IN", Locale("hi", "IN")),
            SupportedLanguage("id", "🇮🇩", "인도네시아어", "Indonesian", "Bahasa Indonesia", "id-ID", Locale("id", "ID")),
            SupportedLanguage("tr", "🇹🇷", "튀르키예어", "Turkish", "Türkçe", "tr-TR", Locale("tr", "TR")),
            SupportedLanguage("pl", "🇵🇱", "폴란드어", "Polish", "Polski", "pl-PL", Locale("pl", "PL")),
            SupportedLanguage("uk", "🇺🇦", "우크라이나어", "Ukrainian", "Українська", "uk-UA", Locale("uk", "UA")),
            SupportedLanguage("nl", "🇳🇱", "네덜란드어", "Dutch", "Nederlands", "nl-NL", Locale("nl", "NL")),
            SupportedLanguage("cs", "🇨🇿", "체코어", "Czech", "Čeština", "cs-CZ", Locale("cs", "CZ"))
        )

        val DEFAULT_A: SupportedLanguage = ALL[0] // Korean (ko)
        val DEFAULT_B: SupportedLanguage = ALL[1] // English (en)

        fun defaultForeignForHome(homeCode: String): SupportedLanguage {
            return if (homeCode.equals("en", ignoreCase = true)) {
                DEFAULT_A // Korean
            } else {
                DEFAULT_B // English
            }
        }

        fun findByCode(code: String?, fallback: SupportedLanguage): SupportedLanguage {
            if (code.isNullOrBlank()) return fallback
            return ALL.firstOrNull { it.code.equals(code, ignoreCase = true) } ?: fallback
        }
    }
}
