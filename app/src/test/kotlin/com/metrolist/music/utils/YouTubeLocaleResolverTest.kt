/*
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.music.utils

import com.metrolist.music.constants.SYSTEM_DEFAULT
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale

class YouTubeLocaleResolverTest {
    @Test
    fun `android zh-Hant-TW system locale resolves to zh-TW and TW instead of falling back to en`() {
        val resolved =
            YouTubeLocaleResolver.resolve(
                contentCountry = SYSTEM_DEFAULT,
                contentLanguage = SYSTEM_DEFAULT,
                appLanguage = SYSTEM_DEFAULT,
                systemLocale = Locale.forLanguageTag("zh-Hant-TW"),
            )

        assertEquals("TW", resolved.gl)
        assertEquals("zh-TW", resolved.hl)
        assertTrue(YouTubeLocaleResolver.useTraditionalChinese(resolved.hl))
    }

    @Test
    fun `chinese script and region variants map to supported YouTube language codes`() {
        assertEquals("zh-HK", YouTubeLocaleResolver.resolveSupportedLanguage(Locale.forLanguageTag("zh-Hant-HK")))
        assertEquals("zh-HK", YouTubeLocaleResolver.resolveSupportedLanguage(Locale.forLanguageTag("zh-Hant-MO")))
        assertEquals("zh-TW", YouTubeLocaleResolver.resolveSupportedLanguage(Locale.forLanguageTag("zh-Hant")))
        assertEquals("zh-CN", YouTubeLocaleResolver.resolveSupportedLanguage(Locale.forLanguageTag("zh-Hans-CN")))
        assertEquals("zh-CN", YouTubeLocaleResolver.resolveSupportedLanguage(Locale.forLanguageTag("zh-Hans-SG")))
        assertEquals("zh-CN", YouTubeLocaleResolver.resolveSupportedLanguage(Locale.forLanguageTag("zh")))
    }

    @Test
    fun `explicit contentLanguage overrides app and system locales`() {
        val resolved =
            YouTubeLocaleResolver.resolve(
                contentCountry = SYSTEM_DEFAULT,
                contentLanguage = "ja",
                appLanguage = "zh-TW",
                systemLocale = Locale.forLanguageTag("zh-Hant-TW"),
            )

        assertEquals("ja", resolved.hl)
        assertEquals("TW", resolved.gl)
        assertFalse(YouTubeLocaleResolver.useTraditionalChinese(resolved.hl))
    }

    @Test
    fun `explicit appLanguage applies when contentLanguage is system default`() {
        val resolved =
            YouTubeLocaleResolver.resolve(
                contentCountry = SYSTEM_DEFAULT,
                contentLanguage = SYSTEM_DEFAULT,
                appLanguage = "zh-TW",
                systemLocale = Locale.forLanguageTag("en-US"),
            )

        assertEquals("zh-TW", resolved.hl)
        assertEquals("TW", resolved.gl)
    }

    @Test
    fun `non-chinese locales and legacy ISO codes map cleanly`() {
        assertEquals("en", YouTubeLocaleResolver.resolveSupportedLanguage(Locale.forLanguageTag("en-US")))
        assertEquals("en-GB", YouTubeLocaleResolver.resolveSupportedLanguage(Locale.forLanguageTag("en-GB")))
        assertEquals("ja", YouTubeLocaleResolver.resolveSupportedLanguage(Locale.forLanguageTag("ja-JP")))
        assertEquals("ko", YouTubeLocaleResolver.resolveSupportedLanguage(Locale.forLanguageTag("ko-KR")))
        assertEquals("fr-CA", YouTubeLocaleResolver.resolveSupportedLanguage(Locale.forLanguageTag("fr-CA")))
        assertEquals("pt-PT", YouTubeLocaleResolver.resolveSupportedLanguage(Locale.forLanguageTag("pt-PT")))
        assertEquals("pt", YouTubeLocaleResolver.resolveSupportedLanguage(Locale.forLanguageTag("pt-BR")))
        assertEquals("iw", YouTubeLocaleResolver.resolveSupportedLanguage(Locale.forLanguageTag("he-IL")))
        assertEquals("id", YouTubeLocaleResolver.resolveSupportedLanguage(Locale.forLanguageTag("in-ID")))
        assertEquals("sr", YouTubeLocaleResolver.resolveSupportedLanguage(Locale.forLanguageTag("sr-Latn-RS")))
    }

    @Test
    fun `shouldReplaceStaleLocalizedTitle upgrades Latin fallback titles without overwriting manual localized edits`() {
        assertTrue(
            YouTubeLocaleResolver.shouldReplaceStaleLocalizedTitle(
                existingTitle = "Soft Hearted",
                remoteTitle = "做一個惜情軟心的人",
                hl = "zh-TW",
            ),
        )
        assertFalse(
            YouTubeLocaleResolver.shouldReplaceStaleLocalizedTitle(
                existingTitle = "蕭煌奇 - 惜情軟心 (KTV)",
                remoteTitle = "做一個惜情軟心的人",
                hl = "zh-TW",
            ),
        )
        assertFalse(
            YouTubeLocaleResolver.shouldReplaceStaleLocalizedTitle(
                existingTitle = "Shape of You",
                remoteTitle = "Shape of You (Remastered)",
                hl = "zh-TW",
            ),
        )
        assertTrue(
            YouTubeLocaleResolver.shouldReplaceStaleLocalizedTitle(
                existingTitle = "Idol",
                remoteTitle = "アイドル",
                hl = "ja",
            ),
        )
        assertTrue(
            YouTubeLocaleResolver.shouldReplaceStaleLocalizedTitle(
                existingTitle = "LOVE SCENARIO",
                remoteTitle = "사랑을 했다",
                hl = "ko",
            ),
        )
        assertFalse(
            YouTubeLocaleResolver.shouldReplaceStaleLocalizedTitle(
                existingTitle = "Soft Hearted",
                remoteTitle = "做一個惜情軟心的人",
                hl = "en",
            ),
        )
    }
}
