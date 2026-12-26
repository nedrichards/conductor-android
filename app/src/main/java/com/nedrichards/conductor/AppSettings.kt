// SPDX-License-Identifier: GPL-3.0-only WITH AdditionRef-Conductor-Cast-Exception
// See COPYING and licenses/AdditionRef-Conductor-Cast-Exception.txt.
package com.nedrichards.conductor

import android.content.Context
import androidx.datastore.preferences.core.Preferences as StoredPreferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.nedrichards.conductor.domain.PlaybackFormat
import com.nedrichards.conductor.domain.Preferences
import com.nedrichards.conductor.domain.SettingsRepository
import com.nedrichards.conductor.domain.ThemeMode
import java.io.IOException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import org.json.JSONArray

private val Context.appPreferences by preferencesDataStore(name = "conductor_settings")

internal suspend fun Context.clearAccountSearches() {
    appPreferences.edit { it.remove(AppSettings.recent) }
}

internal class AppSettings(
    context: Context,
    scope: CoroutineScope,
    private val clearArtwork: suspend () -> Unit,
) : SettingsRepository {
    private val store = context.applicationContext.appPreferences

    override val preferences = store.data
        .catch { error ->
            if (error is IOException) emit(emptyPreferences()) else throw error
        }
        .map { stored ->
            Preferences(
                theme = ThemeMode.entries.firstOrNull { it.name == stored[theme] } ?: ThemeMode.SYSTEM,
                dynamicColour = stored[dynamicColour] ?: true,
                format = PlaybackFormat.entries.firstOrNull { it.name == stored[format] } ?: PlaybackFormat.AUTO,
                recentSearches = stored.readSearches(),
                lastRouteName = stored[lastRoute],
            )
        }
        .stateIn(scope, SharingStarted.Eagerly, Preferences())

    override suspend fun setTheme(theme: ThemeMode) {
        store.edit { it[Companion.theme] = theme.name }
    }

    override suspend fun setDynamicColour(enabled: Boolean) {
        store.edit { it[dynamicColour] = enabled }
    }

    override suspend fun setFormat(format: PlaybackFormat) {
        store.edit { it[Companion.format] = format.name }
    }

    override suspend fun recordSearch(query: String) {
        val cleaned = query.trim().take(200)
        if (cleaned.isEmpty()) return
        store.edit { stored ->
            val searches = listOf(cleaned) + stored.readSearches().filterNot { it.equals(cleaned, ignoreCase = true) }
            stored[recent] = JSONArray(searches.take(12)).toString()
        }
    }

    override suspend fun clearSearches() {
        store.edit { it.remove(recent) }
    }

    override suspend fun clearArtworkCache() = clearArtwork()

    override suspend fun rememberRoute(name: String) {
        store.edit { it[lastRoute] = name.take(100) }
    }

    private fun StoredPreferences.readSearches(): List<String> = runCatching {
        val values = JSONArray(this[recent] ?: "[]")
        List(values.length().coerceAtMost(12)) { values.getString(it) }
    }.getOrDefault(emptyList())

    companion object {
        val theme = stringPreferencesKey("theme")
        val dynamicColour = booleanPreferencesKey("dynamic_colour")
        val format = stringPreferencesKey("playback_format")
        val recent = stringPreferencesKey("recent_searches")
        val lastRoute = stringPreferencesKey("last_route")
    }
}
