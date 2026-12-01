package com.example.data.local

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.data.model.ExportFormat
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "web2apk_prefs")

class UserPreferencesRepository(private val context: Context) {

    private object Keys {
        val DARK_MODE = booleanPreferencesKey("dark_mode")
        val DEFAULT_EXPORT_FORMAT = stringPreferencesKey("default_export_format")
        val LAST_URL = stringPreferencesKey("last_url")
    }

    val darkMode: Flow<Boolean> = context.dataStore.data.map { prefs ->
        prefs[Keys.DARK_MODE] ?: false
    }

    val defaultExportFormat: Flow<ExportFormat> = context.dataStore.data.map { prefs ->
        val raw = prefs[Keys.DEFAULT_EXPORT_FORMAT]
        runCatching { if (raw != null) ExportFormat.valueOf(raw) else ExportFormat.APK_AND_AAB }
            .getOrDefault(ExportFormat.APK_AND_AAB)
    }

    val lastUrl: Flow<String> = context.dataStore.data.map { prefs ->
        prefs[Keys.LAST_URL] ?: "https://example.com"
    }

    suspend fun setDarkMode(enabled: Boolean) {
        context.dataStore.edit { it[Keys.DARK_MODE] = enabled }
    }

    suspend fun setDefaultExportFormat(format: ExportFormat) {
        context.dataStore.edit { it[Keys.DEFAULT_EXPORT_FORMAT] = format.name }
    }

    suspend fun setLastUrl(url: String) {
        context.dataStore.edit { it[Keys.LAST_URL] = url }
    }
}
