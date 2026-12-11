using System;
using System.Collections.Generic;
using System.IO;
using System.Linq;
using Microsoft.Data.Sqlite;

namespace TasadduquesBrowser;

public record HistoryRow(string Title, string Url, string Time);
public record BookmarkRow(string Title, string Url);
public record TopSiteRow(string Name, string Url);
public record DownloadRow(long Id, string FileName, string FilePath, string Time);

public class LocalDb
{
    private readonly string _connStr;
    public static string DataDir => Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData), "TasadduquesBrowser");

    public LocalDb()
    {
        Directory.CreateDirectory(DataDir);
        _connStr = $"Data Source={Path.Combine(DataDir, "BrowserHistory.db")}";
        using var con = new SqliteConnection(_connStr); con.Open();
        using var cmd = con.CreateCommand();
        cmd.CommandText = @"
            CREATE TABLE IF NOT EXISTS history (id INTEGER PRIMARY KEY AUTOINCREMENT, title TEXT, url TEXT, visited_at TEXT);
            CREATE TABLE IF NOT EXISTS bookmarks (id INTEGER PRIMARY KEY AUTOINCREMENT, title TEXT, url TEXT UNIQUE);
            CREATE TABLE IF NOT EXISTS downloads (id INTEGER PRIMARY KEY AUTOINCREMENT, file_name TEXT, file_path TEXT, downloaded_at TEXT);
            CREATE TABLE IF NOT EXISTS prefs (k TEXT PRIMARY KEY, v TEXT);
            CREATE TABLE IF NOT EXISTS notes (id INTEGER PRIMARY KEY, content TEXT);
            CREATE TABLE IF NOT EXISTS session_tabs (id INTEGER PRIMARY KEY AUTOINCREMENT, url TEXT);";
        cmd.ExecuteNonQuery();
    }

    public string GetPref(string k, string def = "")
    {
        using var con = new SqliteConnection(_connStr); con.Open();
        using var cmd = con.CreateCommand(); cmd.CommandText = "SELECT v FROM prefs WHERE k = $k LIMIT 1";
        cmd.Parameters.AddWithValue("$k", k); return cmd.ExecuteScalar()?.ToString() ?? def;
    }

    public void SetPref(string k, string v)
    {
        using var con = new SqliteConnection(_connStr); con.Open();
        using var cmd = con.CreateCommand(); cmd.CommandText = "INSERT OR REPLACE INTO prefs (k, v) VALUES ($k, $v)";
        cmd.Parameters.AddWithValue("$k", k); cmd.Parameters.AddWithValue("$v", v ?? ""); cmd.ExecuteNonQuery();
    }

    public string GetNote()
    {
        using var con = new SqliteConnection(_connStr); con.Open();
        using var cmd = con.CreateCommand(); cmd.CommandText = "SELECT content FROM notes WHERE id = 1";
        return cmd.ExecuteScalar()?.ToString() ?? "";
    }

    public void SaveNote(string text)
    {
        using var con = new SqliteConnection(_connStr); con.Open();
        using var cmd = con.CreateCommand(); cmd.CommandText = "INSERT OR REPLACE INTO notes (id, content) VALUES (1, $c)";
        cmd.Parameters.AddWithValue("$c", text ?? ""); cmd.ExecuteNonQuery();
    }

    public void SaveSessionTabs(IEnumerable<string> urls)
    {
        using var con = new SqliteConnection(_connStr); con.Open();
        using (var del = con.CreateCommand()) { del.CommandText = "DELETE FROM session_tabs"; del.ExecuteNonQuery(); }
        foreach (var u in urls)
        {
            using var ins = con.CreateCommand(); ins.CommandText = "INSERT INTO session_tabs (url) VALUES ($u)";
            ins.Parameters.AddWithValue("$u", u); ins.ExecuteNonQuery();
        }
    }

    public List<string> GetSessionTabs()
    {
        var list = new List<string>();
        using var con = new SqliteConnection(_connStr); con.Open();
        using var cmd = con.CreateCommand(); cmd.CommandText = "SELECT url FROM session_tabs ORDER BY id ASC";
        using var r = cmd.ExecuteReader();
        while (r.Read()) { var u = r.GetString(0); if (!string.IsNullOrWhiteSpace(u)) list.Add(u); }
        return list;
    }

    public string AddHistory(string title, string url)
    {
        var t = DateTime.Now.ToString("dd-MM-yyyy hh:mm tt");
        using var con = new SqliteConnection(_connStr); con.Open();
        using var cmd = con.CreateCommand(); cmd.CommandText = "INSERT INTO history (title, url, visited_at) VALUES ($t, $u, $tm)";
        cmd.Parameters.AddWithValue("$t", title); cmd.Parameters.AddWithValue("$u", url); cmd.Parameters.AddWithValue("$tm", t);
        cmd.ExecuteNonQuery(); return t;
    }

    public void AddHistoryIfMissing(string title, string url, string time)
    {
        using var con = new SqliteConnection(_connStr); con.Open();
        using var chk = con.CreateCommand(); chk.CommandText = "SELECT id FROM history WHERE url = $u AND visited_at = $tm LIMIT 1";
        chk.Parameters.AddWithValue("$u", url); chk.Parameters.AddWithValue("$tm", time);
        if (chk.ExecuteScalar() != null) return;
        using var ins = con.CreateCommand(); ins.CommandText = "INSERT INTO history (title, url, visited_at) VALUES ($t, $u, $tm)";
        ins.Parameters.AddWithValue("$t", title); ins.Parameters.AddWithValue("$u", url); ins.Parameters.AddWithValue("$tm", time);
        ins.ExecuteNonQuery();
    }

    public List<TopSiteRow> GetTopSites(int limit = 8)
    {
        var counts = new Dictionary<string, int>(); var urls = new Dictionary<string, string>();
        using var con = new SqliteConnection(_connStr); con.Open();
        using var cmd = con.CreateCommand(); cmd.CommandText = "SELECT url FROM history ORDER BY id DESC LIMIT 300";
        using var r = cmd.ExecuteReader();
        while (r.Read())
        {
            if (!Uri.TryCreate(r.GetString(0), UriKind.Absolute, out var u)) continue;
            var host = u.Host.ToLowerInvariant();
            if (host == "tasadduquebrowser.local" || (host.Contains("google.") && u.AbsolutePath.StartsWith("/search"))) continue;
            var key = host.StartsWith("www.") ? host[4..] : (host.StartsWith("m.") ? host[2..] : host);
            counts[key] = counts.TryGetValue(key, out var c) ? c + 1 : 1;
            if (!urls.ContainsKey(key)) urls[key] = $"https://{host}";
        }
        var sorted = counts.OrderByDescending(x => x.Value).Take(limit).Select(kv => {
            var p = kv.Key.Split('.')[0]; return new TopSiteRow(p.Length > 0 ? char.ToUpper(p[0]) + p[1..] : kv.Key, urls[kv.Key]);
        }).ToList();
        var defs = new TopSiteRow[] {
            new("Google","https://www.google.com"), new("YouTube","https://www.youtube.com"),
            new("ChatGPT","https://chatgpt.com"), new("Wikipedia","https://en.wikipedia.org"),
            new("News","https://news.google.com"), new("GitHub","https://github.com"),
            new("Amazon","https://www.amazon.in"), new("Instagram","https://www.instagram.com")
        };
        foreach (var d in defs) { if (sorted.Count >= limit) break; if (!sorted.Any(s => s.Name.Equals(d.Name, StringComparison.OrdinalIgnoreCase))) sorted.Add(d); }
        return sorted;
    }

    public List<HistoryRow> GetAllHistory()
    {
        var list = new List<HistoryRow>(); using var con = new SqliteConnection(_connStr); con.Open();
        using var cmd = con.CreateCommand(); cmd.CommandText = "SELECT title, url, visited_at FROM history ORDER BY id DESC LIMIT 500";
        using var r = cmd.ExecuteReader();
        while (r.Read()) list.Add(new HistoryRow(r.GetString(0), r.GetString(1), r.GetString(2)));
        return list;
    }

    public void AddBookmark(string title, string url)
    {
        using var con = new SqliteConnection(_connStr); con.Open();
        using var cmd = con.CreateCommand(); cmd.CommandText = "INSERT OR REPLACE INTO bookmarks (title, url) VALUES ($t, $u)";
        cmd.Parameters.AddWithValue("$t", title); cmd.Parameters.AddWithValue("$u", url); cmd.ExecuteNonQuery();
    }

    public void RemoveBookmark(string url) { using var con = new SqliteConnection(_connStr); con.Open(); using var cmd = con.CreateCommand(); cmd.CommandText = "DELETE FROM bookmarks WHERE url = $u"; cmd.Parameters.AddWithValue("$u", url); cmd.ExecuteNonQuery(); }
    public bool IsBookmarked(string url) { using var con = new SqliteConnection(_connStr); con.Open(); using var cmd = con.CreateCommand(); cmd.CommandText = "SELECT id FROM bookmarks WHERE url = $u LIMIT 1"; cmd.Parameters.AddWithValue("$u", url); return cmd.ExecuteScalar() != null; }
    public List<BookmarkRow> GetAllBookmarks()
    {
        var list = new List<BookmarkRow>(); using var con = new SqliteConnection(_connStr); con.Open();
        using var cmd = con.CreateCommand(); cmd.CommandText = "SELECT title, url FROM bookmarks ORDER BY id DESC";
        using var r = cmd.ExecuteReader();
        while (r.Read()) list.Add(new BookmarkRow(r.GetString(0), r.GetString(1)));
        return list;
    }

    public void AddDownload(string fileName, string filePath)
    {
        using var con = new SqliteConnection(_connStr); con.Open();
        using var cmd = con.CreateCommand(); cmd.CommandText = "INSERT INTO downloads (file_name, file_path, downloaded_at) VALUES ($n, $p, $t)";
        cmd.Parameters.AddWithValue("$n", fileName); cmd.Parameters.AddWithValue("$p", filePath); cmd.Parameters.AddWithValue("$t", DateTime.Now.ToString("dd-MM-yyyy hh:mm tt"));
        cmd.ExecuteNonQuery();
    }
    public void RemoveDownload(long id) { using var con = new SqliteConnection(_connStr); con.Open(); using var cmd = con.CreateCommand(); cmd.CommandText = "DELETE FROM downloads WHERE id = $id"; cmd.Parameters.AddWithValue("$id", id); cmd.ExecuteNonQuery(); }
    public List<DownloadRow> GetAllDownloads()
    {
        var list = new List<DownloadRow>(); using var con = new SqliteConnection(_connStr); con.Open();
        using var cmd = con.CreateCommand(); cmd.CommandText = "SELECT id, file_name, file_path, downloaded_at FROM downloads ORDER BY id DESC";
        using var r = cmd.ExecuteReader();
        while (r.Read()) list.Add(new DownloadRow(r.GetInt64(0), r.GetString(1), r.GetString(2), r.GetString(3)));
        return list;
    }

    public void ClearAccountCache() { using var con = new SqliteConnection(_connStr); con.Open(); using var cmd = con.CreateCommand(); cmd.CommandText = "DELETE FROM history; DELETE FROM bookmarks;"; cmd.ExecuteNonQuery(); }
}