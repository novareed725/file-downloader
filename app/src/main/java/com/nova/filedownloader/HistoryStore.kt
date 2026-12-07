package com.nova.filedownloader

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

data class HistoryItem(
    val name: String,
    val uri: String,
    val path: String,
    val size: Long,
    val time: Long
)

class HistoryStore(context: Context) {

    private val prefs = context.getSharedPreferences("download_history", Context.MODE_PRIVATE)

    fun load(): MutableList<HistoryItem> {
        val raw = prefs.getString(KEY_ITEMS, null) ?: return mutableListOf()
        val out = mutableListOf<HistoryItem>()
        try {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                out.add(
                    HistoryItem(
                        o.optString("name", ""),
                        o.optString("uri", ""),
                        o.optString("path", ""),
                        o.optLong("size", 0L),
                        o.optLong("time", 0L)
                    )
                )
            }
        } catch (e: Exception) {
            // corrupted history: start clean
        }
        return out
    }

    fun add(item: HistoryItem) {
        val list = load()
        list.add(0, item)
        while (list.size > MAX_ITEMS) {
            list.removeAt(list.size - 1)
        }
        save(list)
    }

    fun remove(item: HistoryItem) {
        val list = load()
        list.removeAll { it.uri == item.uri && it.name == item.name }
        save(list)
    }

    fun clear() {
        prefs.edit().remove(KEY_ITEMS).apply()
    }

    private fun save(list: List<HistoryItem>) {
        val arr = JSONArray()
        for (item in list) {
            val o = JSONObject()
            o.put("name", item.name)
            o.put("uri", item.uri)
            o.put("path", item.path)
            o.put("size", item.size)
            o.put("time", item.time)
            arr.put(o)
        }
        prefs.edit().putString(KEY_ITEMS, arr.toString()).apply()
    }

    companion object {
        private const val KEY_ITEMS = "items"
        private const val MAX_ITEMS = 100
    }
}
