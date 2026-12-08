package com.kizakiworks.kizami.widget

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.kizakiworks.kizami.core.model.ProviderId
import kotlinx.coroutines.flow.first

private val Context.widgetDataStore: DataStore<Preferences> by preferencesDataStore(name = "gauge_widget_prefs")

/**
 * 每個 widget 實例自己選的 provider。
 *
 * 預設是 [AUTO]:顯示「最接近上限的那一家」。大多數人放 widget 就是想看那一格,
 * 所以不設定也能用;真的想釘住某一家的人才需要進設定頁。
 */
object WidgetPrefs {

    const val AUTO = "auto"

    suspend fun providerFor(context: Context, appWidgetId: Int): ProviderId? {
        val raw = context.widgetDataStore.data.first()[key(appWidgetId)] ?: AUTO
        return if (raw == AUTO) null else ProviderId.fromKey(raw)
    }

    suspend fun setProvider(context: Context, appWidgetId: Int, provider: ProviderId?) {
        context.widgetDataStore.edit { prefs ->
            prefs[key(appWidgetId)] = provider?.key ?: AUTO
        }
    }

    suspend fun clear(context: Context, appWidgetId: Int) {
        context.widgetDataStore.edit { it.remove(key(appWidgetId)) }
    }

    private fun key(appWidgetId: Int) = stringPreferencesKey("widget_$appWidgetId")
}
