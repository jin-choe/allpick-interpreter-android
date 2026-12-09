package org.allpick.interpreter

import com.google.mlkit.nl.translate.TranslateLanguage
import java.util.Locale

data class SupportedLanguage(
    val code: String,
    val flag: String,
    val koreanName: String,
    val englishName: String,
    val nativeName: String,
    val mlKitCode: String,
    val speechTag: String,
    val ttsLocale: Locale
) {
    /**
     * Shows the language in its own native script (e.g. 🇰🇷 한국어, 🇷🇺 Русский, 🇨🇳 中文)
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
            SupportedLanguage("ko", "🇰🇷", "한국어", "Korean", "한국어", TranslateLanguage.KOREAN, "ko-KR", Locale.KOREA),
            SupportedLanguage("ru", "🇷🇺", "러시아어", "Russian", "Русский", TranslateLanguage.RUSSIAN, "ru-RU", Locale("ru", "RU")),
            SupportedLanguage("en", "🇺🇸", "영어", "English", "English", TranslateLanguage.ENGLISH, "en-US", Locale.US),
            SupportedLanguage("zh", "🇨🇳", "중국어", "Chinese", "中文", TranslateLanguage.CHINESE, "zh-CN", Locale.SIMPLIFIED_CHINESE),
            SupportedLanguage("ja", "🇯🇵", "일본어", "Japanese", "日本語", TranslateLanguage.JAPANESE, "ja-JP", Locale.JAPAN),
            SupportedLanguage("vi", "🇻🇳", "베트남어", "Vietnamese", "Tiếng Việt", TranslateLanguage.VIETNAMESE, "vi-VN", Locale("vi", "VN")),
            SupportedLanguage("th", "🇹🇭", "태국어", "Thai", "ไทย", TranslateLanguage.THAI, "th-TH", Locale("th", "TH")),
            SupportedLanguage("es", "🇪🇸", "스페인어", "Spanish", "Español", TranslateLanguage.SPANISH, "es-ES", Locale("es", "ES")),
            SupportedLanguage("fr", "🇫🇷", "프랑스어", "French", "Français", TranslateLanguage.FRENCH, "fr-FR", Locale.FRANCE),
            SupportedLanguage("de", "🇩🇪", "독일어", "German", "Deutsch", TranslateLanguage.GERMAN, "de-DE", Locale.GERMANY),
            SupportedLanguage("it", "🇮🇹", "이탈리아어", "Italian", "Italiano", TranslateLanguage.ITALIAN, "it-IT", Locale.ITALY),
            SupportedLanguage("pt", "🇧🇷", "포르투갈어", "Portuguese", "Português", TranslateLanguage.PORTUGUESE, "pt-BR", Locale("pt", "BR")),
            SupportedLanguage("ar", "🇸🇦", "아랍어", "Arabic", "العربية", TranslateLanguage.ARABIC, "ar-SA", Locale("ar", "SA")),
            SupportedLanguage("hi", "🇮🇳", "힌디어", "Hindi", "हिन्दी", TranslateLanguage.HINDI, "hi-IN", Locale("hi", "IN")),
            SupportedLanguage("id", "🇮🇩", "인도네시아어", "Indonesian", "Bahasa Indonesia", TranslateLanguage.INDONESIAN, "id-ID", Locale("id", "ID")),
            SupportedLanguage("tr", "🇹🇷", "튀르키예어", "Turkish", "Türkçe", TranslateLanguage.TURKISH, "tr-TR", Locale("tr", "TR")),
            SupportedLanguage("pl", "🇵🇱", "폴란드어", "Polish", "Polski", TranslateLanguage.POLISH, "pl-PL", Locale("pl", "PL")),
            SupportedLanguage("uk", "🇺🇦", "우크라이나어", "Ukrainian", "Українська", TranslateLanguage.UKRAINIAN, "uk-UA", Locale("uk", "UA")),
            SupportedLanguage("nl", "🇳🇱", "네덜란드어", "Dutch", "Nederlands", TranslateLanguage.DUTCH, "nl-NL", Locale("nl", "NL")),
            SupportedLanguage("cs", "🇨🇿", "체코어", "Czech", "Čeština", TranslateLanguage.CZECH, "cs-CZ", Locale("cs", "CZ"))
        )

        val DEFAULT_A: SupportedLanguage = ALL[0] // Korean
        val DEFAULT_B: SupportedLanguage = ALL[1] // Russian

        fun findByCode(code: String?, fallback: SupportedLanguage): SupportedLanguage {
            if (code.isNullOrBlank()) return fallback
            return ALL.firstOrNull { it.code.equals(code, ignoreCase = true) } ?: fallback
        }
    }
}
