/**
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.music.utils

import com.metrolist.innertube.models.YouTubeLocale
import com.metrolist.music.constants.CountryCodeToName
import com.metrolist.music.constants.LanguageCodeToName
import com.metrolist.music.constants.SYSTEM_DEFAULT
import java.util.Locale

object YouTubeLocaleResolver {
    fun resolve(
        contentCountry: String?,
        contentLanguage: String?,
        appLanguage: String?,
        systemLocale: Locale = Locale.getDefault(),
        supportedCountries: Set<String> = CountryCodeToName.keys,
        supportedLanguages: Set<String> = LanguageCodeToName.keys,
    ): YouTubeLocale {
        val effectiveAppLocale =
            appLanguage
                ?.takeUnless { it == SYSTEM_DEFAULT || it.isBlank() }
                ?.let(Locale::forLanguageTag)
                ?: systemLocale

        val gl =
            contentCountry?.takeIf { it != SYSTEM_DEFAULT && it.isNotBlank() }
                ?: effectiveAppLocale.country.uppercase(Locale.ROOT).takeIf { it in supportedCountries }
                ?: systemLocale.country.uppercase(Locale.ROOT).takeIf { it in supportedCountries }
                ?: "US"

        val hl =
            contentLanguage?.takeIf { it != SYSTEM_DEFAULT && it.isNotBlank() }
                ?: resolveSupportedLanguage(effectiveAppLocale, supportedLanguages)
                ?: resolveSupportedLanguage(systemLocale, supportedLanguages)
                ?: "en"

        return YouTubeLocale(gl = gl, hl = hl)
    }

    fun resolveSupportedLanguage(
        locale: Locale,
        supportedLanguages: Set<String> = LanguageCodeToName.keys,
    ): String? {
        val exactTag = locale.toLanguageTag()
        if (exactTag in supportedLanguages) return exactTag

        val rawLanguage = locale.language.lowercase(Locale.ROOT)
        val normalizedLanguage =
            when (rawLanguage) {
                "he" -> "iw"
                "in" -> "id"
                else -> rawLanguage
            }
        val country = locale.country.uppercase(Locale.ROOT)
        val script = locale.script

        // Android reports Traditional/Simplified Chinese with a script subtag (e.g. zh-Hant-TW),
        // while YouTube/LanguageCodeToName keys use language-region tags (zh-TW, zh-HK, zh-CN).
        if (normalizedLanguage.isNotEmpty() && country.isNotEmpty()) {
            val langRegion = "$normalizedLanguage-$country"
            if (langRegion in supportedLanguages) return langRegion
        }

        if (normalizedLanguage == "zh") {
            val chineseTag =
                when {
                    country == "HK" || country == "MO" -> "zh-HK"
                    country == "TW" || script.equals("Hant", ignoreCase = true) -> "zh-TW"
                    else -> "zh-CN"
                }
            if (chineseTag in supportedLanguages) return chineseTag
        }

        if (normalizedLanguage in supportedLanguages) return normalizedLanguage
        if (rawLanguage in supportedLanguages) return rawLanguage

        return null
    }

    fun useTraditionalChinese(hl: String): Boolean = hl == "zh-TW" || hl == "zh-HK"

    /**
     * Returns true when [existingTitle] looks like a stale fallback title from a Latin locale
     * (e.g. "Soft Hearted" cached while `hl` fell back to `"en"`) and [remoteTitle] is now
     * localized in the non-Latin script expected for [hl] (e.g. `"做一個惜情軟心的人"`).
     * Existing titles that already contain the target script are preserved so manual edits stay intact.
     */
    fun shouldReplaceStaleLocalizedTitle(
        existingTitle: String,
        remoteTitle: String,
        hl: String,
    ): Boolean {
        if (remoteTitle.isBlank() || existingTitle == remoteTitle) return false
        val targetScripts = nonLatinScriptsForLanguage(hl) ?: return false
        return !containsAnyScript(existingTitle, targetScripts) &&
            containsAnyScript(remoteTitle, targetScripts)
    }

    private fun nonLatinScriptsForLanguage(hl: String): Set<Character.UnicodeScript>? =
        when (hl.substringBefore('-').lowercase(Locale.ROOT)) {
            "zh" -> setOf(Character.UnicodeScript.HAN)
            "ja" -> setOf(
                Character.UnicodeScript.HAN,
                Character.UnicodeScript.HIRAGANA,
                Character.UnicodeScript.KATAKANA,
            )
            "ko" -> setOf(Character.UnicodeScript.HANGUL, Character.UnicodeScript.HAN)
            "th" -> setOf(Character.UnicodeScript.THAI)
            "ru", "uk", "bg", "sr", "mk", "kk", "ky", "mn" -> setOf(Character.UnicodeScript.CYRILLIC)
            "el" -> setOf(Character.UnicodeScript.GREEK)
            "ar", "fa", "ur" -> setOf(Character.UnicodeScript.ARABIC)
            "iw", "he" -> setOf(Character.UnicodeScript.HEBREW)
            "hi", "mr", "ne" -> setOf(Character.UnicodeScript.DEVANAGARI)
            else -> null
        }

    private fun containsAnyScript(
        text: String,
        scripts: Set<Character.UnicodeScript>,
    ): Boolean {
        var index = 0
        while (index < text.length) {
            val codePoint = text.codePointAt(index)
            if (Character.UnicodeScript.of(codePoint) in scripts) {
                return true
            }
            index += Character.charCount(codePoint)
        }
        return false
    }
}
