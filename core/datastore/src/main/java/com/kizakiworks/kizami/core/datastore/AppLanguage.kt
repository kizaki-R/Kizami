package com.kizakiworks.kizami.core.datastore

import android.content.Context
import android.content.res.Configuration
import android.os.LocaleList
import java.util.Locale

/**
 * app 內的顯示語言。存進偏好的是 [name],列舉名稱一旦發出去就不能改。
 *
 * 為什麼不用系統的「每個 app 的語言」:那只有 Android 13 以上,而且要使用者跑去系統設定。
 * 這裡的切換鍵在導覽第一頁和設定頁,所有版本行為一致。
 */
enum class AppLanguage {
    /** 跟著手機系統(預設)。 */
    SYSTEM,

    /** 繁體中文(台灣)。 */
    ZH_TW,

    /** English。 */
    EN;

    /** 對應的 Locale。[SYSTEM] 沒有固定語言,回系統目前的。 */
    fun toLocale(): Locale = when (this) {
        ZH_TW -> Locale.TAIWAN
        EN -> Locale.ENGLISH
        SYSTEM -> Locale.getDefault()
    }

    companion object {
        /** 沒存過、被未來版本寫入的陌生字串一律退回 [SYSTEM],不丟例外。 */
        fun fromStored(raw: String?): AppLanguage = entries.firstOrNull { it.name == raw } ?: SYSTEM

        /** 系統語言是中文就當繁體中文,其他都當英文(app 只有這兩份字串)。 */
        fun fromSystemLocale(locale: Locale): AppLanguage = if (locale.language == "zh") ZH_TW else EN
    }
}

/**
 * 語言偏好的存放與套用。
 *
 * **用 SharedPreferences 而不是 DataStore**:`attachBaseContext` 在畫面出現前同步呼叫,
 * 那時沒有協程可等。這個值只有一個字串、不含任何憑證,放普通偏好檔沒有問題。
 */
object AppLanguageStore {

    private const val PREFS = "gauge_language"
    private const val KEY = "language"

    fun get(context: Context): AppLanguage =
        AppLanguage.fromStored(context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, null))

    fun set(context: Context, language: AppLanguage) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY, language.name).apply()
    }

    /** 實際生效的語言:偏好是 [AppLanguage.SYSTEM] 時看系統。畫面上的切換鍵拿它決定誰是選取狀態。 */
    fun effective(context: Context): AppLanguage = when (val chosen = get(context)) {
        AppLanguage.SYSTEM -> AppLanguage.fromSystemLocale(systemLocale())
        else -> chosen
    }

    /**
     * 套用語言偏好,回傳換了語系的 Context。Activity、Service、Application 都要在
     * `attachBaseContext` 裡包一次,不然通知、widget 設定頁會停在系統語言。
     * 偏好是跟隨系統時原樣回傳。同時改 `Locale.setDefault`,日期、星期的格式才會跟著換。
     */
    fun wrap(base: Context): Context {
        val chosen = get(base)
        if (chosen == AppLanguage.SYSTEM) return base
        val locale = chosen.toLocale()
        Locale.setDefault(locale)
        val config = Configuration(base.resources.configuration)
        config.setLocales(LocaleList(locale))
        return base.createConfigurationContext(config)
    }

    private fun systemLocale(): Locale =
        android.content.res.Resources.getSystem().configuration.locales.get(0) ?: Locale.getDefault()
}
