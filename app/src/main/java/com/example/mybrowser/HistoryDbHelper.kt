package com.example.mybrowser

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class HistoryItem(val title: String, val url: String, val time: String)
data class BookmarkItem(val title: String, val url: String)
data class DownloadItem(val id: Long, val fileName: String, val url: String, val mimeType: String, val localUri: String, val dmId: Long, val time: String)

class HistoryDbHelper(context: Context) : SQLiteOpenHelper(context, "BrowserHistory.db", null, 3) {
    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE history (id INTEGER PRIMARY KEY AUTOINCREMENT, title TEXT, url TEXT, visited_at TEXT)")
        db.execSQL("CREATE TABLE IF NOT EXISTS bookmarks (id INTEGER PRIMARY KEY AUTOINCREMENT, title TEXT, url TEXT UNIQUE)")
        db.execSQL("CREATE TABLE IF NOT EXISTS downloads (id INTEGER PRIMARY KEY AUTOINCREMENT, file_name TEXT, url TEXT, mime_type TEXT, local_uri TEXT, dm_id INTEGER, downloaded_at TEXT)")
    }
    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 2) db.execSQL("CREATE TABLE IF NOT EXISTS bookmarks (id INTEGER PRIMARY KEY AUTOINCREMENT, title TEXT, url TEXT UNIQUE)")
        if (oldVersion < 3) db.execSQL("CREATE TABLE IF NOT EXISTS downloads (id INTEGER PRIMARY KEY AUTOINCREMENT, file_name TEXT, url TEXT, mime_type TEXT, local_uri TEXT, dm_id INTEGER, downloaded_at TEXT)")
    }
    fun addHistory(title: String, url: String): String {
        val db = writableDatabase; val t = SimpleDateFormat("dd-MM-yyyy hh:mm a", Locale.getDefault()).format(Date())
        db.insert("history", null, ContentValues().apply { put("title", title); put("url", url); put("visited_at", t) })
        db.close(); return t
    }
    fun addHistoryIfMissing(title: String, url: String, time: String) {
        val db = writableDatabase; val c = db.rawQuery("SELECT id FROM history WHERE url = ? AND visited_at = ? LIMIT 1", arrayOf(url, time))
        val exists = c.moveToFirst(); c.close()
        if (!exists) db.insert("history", null, ContentValues().apply { put("title", title); put("url", url); put("visited_at", time) })
        db.close()
    }
    fun addBookmark(title: String, url: String) {
        val db = writableDatabase
        db.insertWithOnConflict("bookmarks", null, ContentValues().apply { put("title", title); put("url", url) }, SQLiteDatabase.CONFLICT_REPLACE)
        db.close()
    }
    fun removeBookmark(url: String) { val db = writableDatabase; db.delete("bookmarks", "url = ?", arrayOf(url)); db.close() }
    fun isBookmarked(url: String): Boolean {
        val db = readableDatabase; val c = db.rawQuery("SELECT id FROM bookmarks WHERE url = ? LIMIT 1", arrayOf(url))
        val f = c.moveToFirst(); c.close(); db.close(); return f
    }
    fun getAllBookmarks(): List<BookmarkItem> {
        val list = mutableListOf<BookmarkItem>(); val db = readableDatabase
        val c = db.rawQuery("SELECT title, url FROM bookmarks ORDER BY id DESC", null)
        if (c.moveToFirst()) do { list.add(BookmarkItem(c.getString(0) ?: "Bookmark", c.getString(1) ?: "")) } while (c.moveToNext())
        c.close(); db.close(); return list
    }
    fun addDownload(fileName: String, url: String, mimeType: String, localUri: String, dmId: Long) {
        val db = writableDatabase; val t = SimpleDateFormat("dd-MM-yyyy hh:mm a", Locale.getDefault()).format(Date())
        db.insert("downloads", null, ContentValues().apply {
            put("file_name", fileName); put("url", url); put("mime_type", mimeType)
            put("local_uri", localUri); put("dm_id", dmId); put("downloaded_at", t)
        })
        db.close()
    }
    fun removeDownload(id: Long) { val db = writableDatabase; db.delete("downloads", "id = ?", arrayOf(id.toString())); db.close() }
    fun getAllDownloads(): List<DownloadItem> {
        val list = mutableListOf<DownloadItem>(); val db = readableDatabase
        val c = db.rawQuery("SELECT id, file_name, url, mime_type, local_uri, dm_id, downloaded_at FROM downloads ORDER BY id DESC", null)
        if (c.moveToFirst()) do {
            list.add(DownloadItem(c.getLong(0), c.getString(1) ?: "file", c.getString(2) ?: "", c.getString(3) ?: "*/*", c.getString(4) ?: "", c.getLong(5), c.getString(6) ?: ""))
        } while (c.moveToNext())
        c.close(); db.close(); return list
    }
    fun clearLocalCache() { val db = writableDatabase; db.execSQL("DELETE FROM history"); db.execSQL("DELETE FROM bookmarks"); db.close() }
    fun getAllHistory(): List<HistoryItem> {
        val list = mutableListOf<HistoryItem>(); val db = readableDatabase
        val c = db.rawQuery("SELECT title, url, visited_at FROM history ORDER BY id DESC", null)
        if (c.moveToFirst()) do { list.add(HistoryItem(c.getString(0) ?: "No Title", c.getString(1) ?: "", c.getString(2) ?: "")) } while (c.moveToNext())
        c.close(); db.close(); return list
    }
}