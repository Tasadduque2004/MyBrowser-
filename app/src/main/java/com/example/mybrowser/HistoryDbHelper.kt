package com.example.mybrowser

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class HistoryItem(val title: String, val url: String, val time: String)

class HistoryDbHelper(context: Context) : SQLiteOpenHelper(context, "BrowserHistory.db", null, 1) {

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE history (" +
                    "id INTEGER PRIMARY KEY AUTOINCREMENT, " +
                    "title TEXT, " +
                    "url TEXT, " +
                    "visited_at TEXT)"
        )
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        db.execSQL("DROP TABLE IF EXISTS history")
        onCreate(db)
    }

    fun addHistory(title: String, url: String): String {
        val db = writableDatabase
        val currentTime = SimpleDateFormat("dd-MM-yyyy hh:mm a", Locale.getDefault()).format(Date())
        val values = ContentValues().apply {
            put("title", title)
            put("url", url)
            put("visited_at", currentTime)
        }
        db.insert("history", null, values)
        db.close()
        return currentTime
    }

    fun addHistoryIfMissing(title: String, url: String, time: String) {
        val db = writableDatabase
        val cursor = db.rawQuery(
            "SELECT id FROM history WHERE url = ? AND visited_at = ? LIMIT 1",
            arrayOf(url, time)
        )
        val exists = cursor.moveToFirst()
        cursor.close()
        if (!exists) {
            val values = ContentValues().apply {
                put("title", title)
                put("url", url)
                put("visited_at", time)
            }
            db.insert("history", null, values)
        }
        db.close()
    }

    fun clearLocalCache() {
        val db = writableDatabase
        db.execSQL("DELETE FROM history")
        db.close()
    }

    fun getAllHistory(): List<HistoryItem> {
        val list = mutableListOf<HistoryItem>()
        val db = readableDatabase
        val cursor = db.rawQuery("SELECT title, url, visited_at FROM history ORDER BY id DESC", null)
        if (cursor.moveToFirst()) {
            do {
                val title = cursor.getString(0) ?: "No Title"
                val url = cursor.getString(1) ?: ""
                val time = cursor.getString(2) ?: ""
                list.add(HistoryItem(title, url, time))
            } while (cursor.moveToNext())
        }
        cursor.close()
        db.close()
        return list
    }
}