package org.allpick.interpreter

import com.google.mlkit.nl.translate.TranslateLanguage
import java.util.Locale

data class SupportedLanguage(
    val code: String,
    val flag: String,
    val koreanName: String,
    val nativeName: String,
    val mlKitCode: String,
    val speechTag: String,
    val ttsLocale: Locale
) {
    fun displayShort(): String = "$flag $koreanName"
    fun displayFull(): String = if (koreanName == nativeName) "$flag $koreanName" else "$flag $koreanName ($nativeName)"

    companion object {
        val ALL: List<SupportedLanguage> = listOf(
            SupportedLanguage("ko", "🇰🇷", "한국어", "한국어", TranslateLanguage.KOREAN, "ko-KR", Locale.KOREA),
            SupportedLanguage("ru", "🇷🇺", "러시아어", "Русский", TranslateLanguage.RUSSIAN, "ru-RU", Locale("ru", "RU")),
            SupportedLanguage("en", "🇺🇸", "영어", "English", TranslateLanguage.ENGLISH, "en-US", Locale.US),
            SupportedLanguage("ja", "🇯🇵", "일본어", "日本語", TranslateLanguage.JAPANESE, "ja-JP", Locale.JAPAN),
            SupportedLanguage("zh", "🇨🇳", "중국어", "中文", TranslateLanguage.CHINESE, "zh-CN", Locale.SIMPLIFIED_CHINESE),
            SupportedLanguage("vi", "🇻🇳", "베트남어", "Tiếng Việt", TranslateLanguage.VIETNAMESE, "vi-VN", Locale("vi", "VN")),
            SupportedLanguage("th", "🇹🇭", "태국어", "ไทย", TranslateLanguage.THAI, "th-TH", Locale("th", "TH")),
            SupportedLanguage("es", "🇪🇸", "스페인어", "Español", TranslateLanguage.SPANISH, "es-ES", Locale("es", "ES")),
            SupportedLanguage("fr", "🇫🇷", "프랑스어", "Français", TranslateLanguage.FRENCH, "fr-FR", Locale.FRANCE),
            SupportedLanguage("de", "🇩🇪", "독일어", "Deutsch", TranslateLanguage.GERMAN, "de-DE", Locale.GERMANY),
            SupportedLanguage("it", "🇮🇹", "이탈리아어", "Italiano", TranslateLanguage.ITALIAN, "it-IT", Locale.ITALY),
            SupportedLanguage("pt", "🇧🇷", "포르투갈어", "Português", TranslateLanguage.PORTUGUESE, "pt-BR", Locale("pt", "BR")),
            SupportedLanguage("ar", "🇸🇦", "아랍어", "العربية", TranslateLanguage.ARABIC, "ar-SA", Locale("ar", "SA")),
            SupportedLanguage("hi", "🇮🇳", "힌디어", "हिन्दी", TranslateLanguage.HINDI, "hi-IN", Locale("hi", "IN")),
            SupportedLanguage("id", "🇮🇩", "인도네시아어", "Bahasa Indonesia", TranslateLanguage.INDONESIAN, "id-ID", Locale("id", "ID")),
            SupportedLanguage("tr", "🇹🇷", "튀르키예어", "Türkçe", TranslateLanguage.TURKISH, "tr-TR", Locale("tr", "TR")),
            SupportedLanguage("pl", "🇵🇱", "폴란드어", "Polski", TranslateLanguage.POLISH, "pl-PL", Locale("pl", "PL")),
            SupportedLanguage("uk", "🇺🇦", "우크라이나어", "Українська", TranslateLanguage.UKRAINIAN, "uk-UA", Locale("uk", "UA")),
            SupportedLanguage("nl", "🇳🇱", "네덜란드어", "Nederlands", TranslateLanguage.DUTCH, "nl-NL", Locale("nl", "NL")),
            SupportedLanguage("cs", "🇨🇿", "체코어", "Čeština", TranslateLanguage.CZECH, "cs-CZ", Locale("cs", "CZ"))
        )

        val DEFAULT_A: SupportedLanguage = ALL[0] // Korean
        val DEFAULT_B: SupportedLanguage = ALL[1] // Russian

        fun findByCode(code: String?, fallback: SupportedLanguage): SupportedLanguage {
            if (code.isNullOrBlank()) return fallback
            return ALL.firstOrNull { it.code.equals(code, ignoreCase = true) } ?: fallback
        }
    }
}
