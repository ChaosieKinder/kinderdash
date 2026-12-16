package com.homelab.app.data.local

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import com.homelab.app.data.local.crypto.CredentialCipher
import com.homelab.app.domain.model.WidgetData
import com.homelab.app.util.Logger
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.serialization.json.Json
import javax.inject.Inject
import javax.inject.Singleton

/** What the widget draws: the last good response, plus why the latest refresh failed, if it did. */
data class WidgetSnapshot(val data: WidgetData?, val error: String?)

data class WidgetConnection(val url: String, val token: String)

/**
 * The widget's connection settings and last-known-good data.
 *
 * The widget only ever reads from here. It never fetches while rendering, so off the network it
 * keeps showing the last real data with the time it was fetched.
 */
@Singleton
class WidgetStore @Inject constructor(
    private val dataStore: DataStore<Preferences>,
    private val cipher: CredentialCipher,
    private val json: Json
) {
    val url: Flow<String> = dataStore.data.map { it[URL].orEmpty() }
    val hasToken: Flow<Boolean> = dataStore.data.map { !it[TOKEN].isNullOrEmpty() }

    suspend fun connection(): WidgetConnection? {
        val preferences = dataStore.data.first()
        val url = preferences[URL]?.takeIf { it.isNotBlank() } ?: return null
        val token = cipher.decrypt(preferences[TOKEN])?.takeIf { it.isNotBlank() } ?: return null
        return WidgetConnection(url, token)
    }

    suspend fun saveConnection(connection: WidgetConnection) {
        val encrypted = cipher.encrypt(connection.token)
        dataStore.edit {
            it[URL] = connection.url
            if (encrypted != null) it[TOKEN] = encrypted
        }
    }

    suspend fun saveData(data: WidgetData) {
        val encoded = json.encodeToString(WidgetData.serializer(), data)
        dataStore.edit {
            it[DATA] = encoded
            it.remove(ERROR)
        }
    }

    suspend fun saveError(message: String) {
        dataStore.edit { it[ERROR] = message }
    }

    suspend fun snapshot(): WidgetSnapshot {
        val preferences = dataStore.data.first()
        val data = preferences[DATA]?.let { encoded ->
            // An unreadable value is most likely a shape change across an app update. The next
            // refresh replaces it; throwing would crash the widget host instead.
            runCatching { json.decodeFromString(WidgetData.serializer(), encoded) }
                .onFailure { Logger.w(TAG, "Discarding unreadable widget data: ${it.message}") }
                .getOrNull()
        }
        return WidgetSnapshot(data, preferences[ERROR])
    }

    private companion object {
        const val TAG = "WidgetStore"
        val URL = stringPreferencesKey("widget_service_url")
        val TOKEN = stringPreferencesKey("widget_service_token")
        val DATA = stringPreferencesKey("widget_data_v1")
        val ERROR = stringPreferencesKey("widget_error")
    }
}
