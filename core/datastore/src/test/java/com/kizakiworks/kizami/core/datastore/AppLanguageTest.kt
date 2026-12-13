package com.kizakiworks.kizami.core.datastore

import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AppLanguageTest {

    @Test
    fun `persisted names are frozen and garbage falls back to system`() {
        assertEquals(listOf("SYSTEM", "ZH_TW", "EN"), AppLanguage.entries.map { it.name })
        assertEquals(AppLanguage.SYSTEM, AppLanguage.fromStored(null))
        assertEquals(AppLanguage.SYSTEM, AppLanguage.fromStored("klingon"))
        assertEquals(AppLanguage.EN, AppLanguage.fromStored("EN"))
    }

    @Test
    fun `any chinese system locale counts as traditional chinese and everything else as english`() {
        assertEquals(AppLanguage.ZH_TW, AppLanguage.fromSystemLocale(Locale.TAIWAN))
        assertEquals(AppLanguage.ZH_TW, AppLanguage.fromSystemLocale(Locale.CHINA))
        assertEquals(AppLanguage.EN, AppLanguage.fromSystemLocale(Locale.FRANCE))
        assertEquals(AppLanguage.EN, AppLanguage.fromSystemLocale(Locale.JAPAN))
    }

    @Test
    fun `existing users skip the tour after an upgrade but a fresh install sees it`() {
        assertTrue(tourSeenFrom(stored = null, onboarded = true))
        assertFalse(tourSeenFrom(stored = null, onboarded = false))
        assertFalse(tourSeenFrom(stored = null, onboarded = null))
        // 設定過的使用者永遠算看過(不能被導覽的權限關卡卡住),存過的 true 也算
        assertTrue(tourSeenFrom(stored = false, onboarded = true))
        assertTrue(tourSeenFrom(stored = true, onboarded = false))
        assertFalse(tourSeenFrom(stored = false, onboarded = false))
    }
}
