package com.nova.filedownloader

import android.content.Context

class SettingsStore(context: Context) {

    private val prefs = context.applicationContext
        .getSharedPreferences("downloader_settings", Context.MODE_PRIVATE)

    var maxConcurrent: Int
        get() = prefs.getInt(KEY_MAX_CONCURRENT, 1).coerceIn(1, 3)
        set(value) {
            prefs.edit().putInt(KEY_MAX_CONCURRENT, value.coerceIn(1, 3)).apply()
        }

    /** 0 means unlimited. */
    var speedLimitKbps: Int
        get() = prefs.getInt(KEY_SPEED_LIMIT, 0).coerceAtLeast(0)
        set(value) {
            prefs.edit().putInt(KEY_SPEED_LIMIT, value.coerceAtLeast(0)).apply()
        }

    var allowMobileData: Boolean
        get() = prefs.getBoolean(KEY_MOBILE_DATA, true)
        set(value) {
            prefs.edit().putBoolean(KEY_MOBILE_DATA, value).apply()
        }

    var notifyOnComplete: Boolean
        get() = prefs.getBoolean(KEY_NOTIFY, true)
        set(value) {
            prefs.edit().putBoolean(KEY_NOTIFY, value).apply()
        }

    fun recentSearches(): MutableList<String> {
        val raw = prefs.getString(KEY_RECENT, null) ?: return mutableListOf()
        return raw.split("\n").filter { it.isNotBlank() }.toMutableList()
    }

    fun addRecent(query: String) {
        val text = query.trim()
        if (text.isEmpty()) return
        val list = recentSearches()
        list.remove(text)
        list.add(0, text)
        while (list.size > MAX_RECENT) list.removeAt(list.size - 1)
        prefs.edit().putString(KEY_RECENT, list.joinToString("\n")).apply()
    }

    fun clearRecent() {
        prefs.edit().remove(KEY_RECENT).apply()
    }

    fun popularSearches(): List<String> =
        listOf("اغاني", "عمرو دياب", "حالات واتس", "نغمات رنين")

    companion object {
        private const val KEY_MAX_CONCURRENT = "max_concurrent"
        private const val KEY_SPEED_LIMIT = "speed_limit_kbps"
        private const val KEY_MOBILE_DATA = "allow_mobile_data"
        private const val KEY_NOTIFY = "notify_on_complete"
        private const val KEY_RECENT = "recent_searches"
        private const val MAX_RECENT = 12
    }
}
