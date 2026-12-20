package com.reiniertutoriales.vireoexplorertv

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import org.json.JSONArray
import java.io.IOException

private val Context.explorerDataStore by preferencesDataStore(name = "explorer_settings")

internal data class ExplorerSettings(
    val grid: Boolean = true,
    val sort: Int = 0,
    val showHidden: Boolean = false,
    val captionSize: Int = 1,
    val slideshowSeconds: Int = 5,
    val favorites: List<String> = emptyList(),
    val recent: List<String> = emptyList()
)

internal class ExplorerPreferences(context: Context) {
    private val store = context.applicationContext.explorerDataStore
    private val grid = booleanPreferencesKey("grid")
    private val sort = intPreferencesKey("sort")
    private val showHidden = booleanPreferencesKey("show_hidden")
    private val captionSize = intPreferencesKey("caption_size")
    private val slideshowSeconds = intPreferencesKey("slideshow_seconds")
    private val favorites = stringPreferencesKey("favorite_folders")
    private val recent = stringPreferencesKey("recent_folders")

    val settings = store.data.catch { if (it is IOException) emit(emptyPreferences()) else throw it }
        .map {
            ExplorerSettings(
                grid = it[grid] ?: true,
                sort = (it[sort] ?: 0).coerceIn(0, EXPLORER_SORT_COUNT - 1),
                showHidden = it[showHidden] ?: false,
                captionSize = (it[captionSize] ?: 1).coerceIn(0, 2),
                slideshowSeconds = (it[slideshowSeconds] ?: 5).let { sec -> if (sec in listOf(3, 5, 10)) sec else 5 },
                favorites = decode(it[favorites]),
                recent = decode(it[recent])
            )
        }

    suspend fun toggleGrid() { store.edit { it[grid] = !(it[grid] ?: true) } }
    suspend fun setGrid(enabled: Boolean) { store.edit { it[grid] = enabled } }
    suspend fun setSort(index: Int) { store.edit { it[sort] = index.coerceIn(0, EXPLORER_SORT_COUNT - 1) } }
    suspend fun nextSort() { store.edit { it[sort] = ((it[sort] ?: 0).coerceIn(0, EXPLORER_SORT_COUNT - 1) + 1) % EXPLORER_SORT_COUNT } }
    suspend fun setShowHidden(enabled: Boolean) { store.edit { it[showHidden] = enabled } }
    suspend fun toggleShowHidden() { store.edit { it[showHidden] = !(it[showHidden] ?: false) } }
    suspend fun setCaptionSize(index: Int) { store.edit { it[captionSize] = index.coerceIn(0, 2) } }
    suspend fun setSlideshowSeconds(seconds: Int) {
        store.edit { it[slideshowSeconds] = if (seconds in listOf(3, 5, 10)) seconds else 5 }
    }

    suspend fun toggleFavorite(uri: String) {
        store.edit { prefs ->
            val values = decode(prefs[favorites])
            prefs[favorites] = JSONArray(if (uri in values) values - uri else (listOf(uri) + values).take(50)).toString()
        }
    }

    suspend fun recordFolder(uri: String) {
        store.edit { prefs ->
            prefs[recent] = JSONArray((listOf(uri) + decode(prefs[recent]).filterNot { it == uri }).take(20)).toString()
        }
    }

    suspend fun clearRecent() { store.edit { it.remove(recent) } }

    private fun decode(value: String?): List<String> = try {
        val array = JSONArray(value ?: "[]")
        (0 until minOf(array.length(), 50))
            .mapNotNull { runCatching { array.getString(it) }.getOrNull()?.takeIf(String::isNotBlank) }
            .distinct()
    } catch (_: org.json.JSONException) { emptyList() }
}
