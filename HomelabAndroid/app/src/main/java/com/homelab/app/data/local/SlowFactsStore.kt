package com.homelab.app.data.local

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import com.homelab.app.domain.model.SlowFacts
import com.homelab.app.util.Logger
import kotlinx.coroutines.flow.first
import kotlinx.serialization.json.Json
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Storage for [SlowFacts], written once a day and read by every fast refresh.
 *
 * Separate from [DashboardSnapshotStore] rather than folded into it, because the two have different
 * lifetimes on purpose: the snapshot is rewritten wholesale every fifteen minutes, and burying the
 * daily figures inside it would mean every fast refresh had to carefully copy them forward or lose
 * them. Keeping them in their own record makes that impossible to get wrong.
 */
@Singleton
class SlowFactsStore @Inject constructor(
    private val dataStore: DataStore<Preferences>,
    private val json: Json
) {

    suspend fun save(facts: SlowFacts) {
        try {
            dataStore.edit { it[KEY] = json.encodeToString(SlowFacts.serializer(), facts) }
        } catch (error: Exception) {
            // Losing a write costs a day's freshness on figures that move on a scale of days.
            Logger.e(TAG, "Could not save slow facts: ${error.message}")
        }
    }

    /** Null when nothing has been stored yet, or when the stored value can't be read. */
    suspend fun load(): SlowFacts? {
        return try {
            val encoded = dataStore.data.first()[KEY] ?: return null
            json.decodeFromString(SlowFacts.serializer(), encoded)
        } catch (error: Exception) {
            // Most likely a shape change across an app update. Treated as "never fetched", which
            // the next slow run repairs.
            Logger.w(TAG, "Discarding unreadable slow facts: ${error.message}")
            null
        }
    }

    private companion object {
        const val TAG = "SlowFactsStore"
        val KEY = stringPreferencesKey("slow_facts_v1")
    }
}
