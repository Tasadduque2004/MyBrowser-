package com.example.mybrowser

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.net.Uri
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class HistoryItem(val title: String, val url: String, val time: String)
data class BookmarkItem(val title: String, val url: String)
data class TopSite(val name: String, val url: String)
data class DownloadItem(val id: Long, val fileName: String, val url: String, val mimeType: String, val localUri: String, val dmId: Long, val time: String)

class HistoryDbHelper(context: Context) : SQLiteOpenHelper(context, "BrowserHistory.db", null, 4) {
    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE history (id INTEGER PRIMARY KEY AUTOINCREMENT, title TEXT, url TEXT, visited_at TEXT)")
        db.execSQL("CREATE TABLE IF NOT EXISTS bookmarks (id INTEGER PRIMARY KEY AUTOINCREMENT, title TEXT, url TEXT UNIQUE)")
        db.execSQL("CREATE TABLE IF NOT EXISTS downloads (id INTEGER PRIMARY KEY AUTOINCREMENT, file_name TEXT, url TEXT, mime_type TEXT, local_uri TEXT, dm_id INTEGER, downloaded_at TEXT)")
        db.execSQL("CREATE TABLE IF NOT EXISTS notes (id INTEGER PRIMARY KEY, content TEXT)")
        db.execSQL("CREATE TABLE IF NOT EXISTS session_tabs (id INTEGER PRIMARY KEY AUTOINCREMENT, url TEXT)")
    }
    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 2) db.execSQL("CREATE TABLE IF NOT EXISTS bookmarks (id INTEGER PRIMARY KEY AUTOINCREMENT, title TEXT, url TEXT UNIQUE)")
        if (oldVersion < 3) db.execSQL("CREATE TABLE IF NOT EXISTS downloads (id INTEGER PRIMARY KEY AUTOINCREMENT, file_name TEXT, url TEXT, mime_type TEXT, local_uri TEXT, dm_id INTEGER, downloaded_at TEXT)")
        if (oldVersion < 4) {
            db.execSQL("CREATE TABLE IF NOT EXISTS notes (id INTEGER PRIMARY KEY, content TEXT)")
            db.execSQL("CREATE TABLE IF NOT EXISTS session_tabs (id INTEGER PRIMARY KEY AUTOINCREMENT, url TEXT)")
        }
    }
    fun getNote(): String {
        val db = readableDatabase; val c = db.rawQuery("SELECT content FROM notes WHERE id = 1", null)
        val txt = if (c.moveToFirst()) c.getString(0) ?: "" else ""; c.close(); db.close(); return txt
    }
    fun saveNote(content: String) {
        val db = writableDatabase
        db.insertWithOnConflict("notes", null, ContentValues().apply { put("id", 1); put("content", content) }, SQLiteDatabase.CONFLICT_REPLACE)
        db.close()
    }
    fun saveSessionTabs(urls: List<String>) {
        val db = writableDatabase; db.execSQL("DELETE FROM session_tabs")
        for (u in urls) db.insert("session_tabs", null, ContentValues().apply { put("url", u) })
        db.close()
    }
    fun getSessionTabs(): List<String> {
        val list = mutableListOf<String>(); val db = readableDatabase
        val c = db.rawQuery("SELECT url FROM session_tabs ORDER BY id ASC", null)
        if (c.moveToFirst()) do { c.getString(0)?.takeIf { it.isNotBlank() }?.let { list.add(it) } } while (c.moveToNext())
        c.close(); db.close(); return list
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
    fun getTopSites(limit: Int = 8): List<TopSite> {
        val counts = linkedMapOf<String, Int>(); val urls = linkedMapOf<String, String>()
        val skipHosts = setOf("mybrowser.local", "tasadduquebrowser.local", "localhost", "127.0.0.1", "accounts.google.com", "l.facebook.com", "lm.facebook.com")
        val db = readableDatabase; val c = db.rawQuery("SELECT url FROM history ORDER BY id DESC LIMIT 400", null)
        if (c.moveToFirst()) do {
            val raw = c.getString(0) ?: continue
            try {
                val uri = Uri.parse(raw); val host = uri.host?.lowercase() ?: continue
                if (host in skipHosts || ((host.contains("google.") || host.contains("bing.") || host.contains("duckduckgo.")) && uri.path?.contains("/search") == true)) continue
                val key = host.removePrefix("www.").removePrefix("m.").removePrefix("en.")
                counts[key] = (counts[key] ?: 0) + 1
                if (!urls.containsKey(key)) {
                    val cleanHost = if (host.startsWith("m.") && (key == "youtube.com" || key == "facebook.com")) "www.$key" else host
                    urls[key] = "https://$cleanHost"
                }
            } catch (_: Exception) {}
        } while (c.moveToNext())
        c.close(); db.close()
        val sorted = counts.entries.sortedByDescending { it.value }.map { e ->
            TopSite(e.key.substringBefore(".").replaceFirstChar { it.uppercase() }.ifBlank { e.key }, urls[e.key] ?: "https://${e.key}")
        }.toMutableList()
        val defaults = listOf(
            TopSite("Google", "https://www.google.com"), TopSite("YouTube", "https://www.youtube.com"),
            TopSite("ChatGPT", "https://chatgpt.com"), TopSite("Wikipedia", "https://en.wikipedia.org"),
            TopSite("News", "https://news.google.com"), TopSite("GitHub", "https://github.com"),
            TopSite("Amazon", "https://www.amazon.in"), TopSite("Instagram", "https://www.instagram.com")
        )
        for (d in defaults) { if (sorted.size >= limit) break; if (sorted.none { it.name.equals(d.name, true) }) sorted.add(d) }
        return sorted.take(limit)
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
        db.insert("downloads", null, ContentValues().apply { put("file_name", fileName); put("url", url); put("mime_type", mimeType); put("local_uri", localUri); put("dm_id", dmId); put("downloaded_at", t) })
        db.close()
    }
    fun removeDownload(id: Long) { val db = writableDatabase; db.delete("downloads", "id = ?", arrayOf(id.toString())); db.close() }
    fun getAllDownloads(): List<DownloadItem> {
        val list = mutableListOf<DownloadItem>(); val db = readableDatabase
        val c = db.rawQuery("SELECT id, file_name, url, mime_type, local_uri, dm_id, downloaded_at FROM downloads ORDER BY id DESC", null)
        if (c.moveToFirst()) do { list.add(DownloadItem(c.getLong(0), c.getString(1) ?: "file", c.getString(2) ?: "", c.getString(3) ?: "*/*", c.getString(4) ?: "", c.getLong(5), c.getString(6) ?: "")) } while (c.moveToNext())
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