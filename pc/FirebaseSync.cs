using System;
using System.Collections.Generic;
using System.Net.Http;
using System.Net.Http.Headers;
using System.Text;
using System.Text.Json;
using System.Text.Json.Nodes;
using System.Threading.Tasks;

namespace TasadduquesBrowser;

public class FirebaseSync
{
    private const string ApiKey = "AIzaSyB5Z4jmNUvapyg4XupTO1UsgyKgJUBPSyk";
    private const string ProjectId = "mybrowser-f76d4";
    private readonly HttpClient _http = new() { Timeout = TimeSpan.FromSeconds(10) };
    private readonly LocalDb _db;

    public string Uid { get; private set; } = "";
    public string Email { get; private set; } = "";
    public string IdToken { get; private set; } = "";
    public bool IsSignedIn => !string.IsNullOrEmpty(Uid) && !string.IsNullOrEmpty(IdToken);

    public FirebaseSync(LocalDb db)
    {
        _db = db;
        Uid = _db.GetPref("fb_uid");
        Email = _db.GetPref("fb_email");
    }

    public async Task<(bool ok, string err)> SignInOrUpAsync(string email, string password, bool signUp)
    {
        try
        {
            var ep = signUp ? "signUp" : "signInWithPassword";
            var payload = JsonSerializer.Serialize(new { email, password, returnSecureToken = true });
            var res = await _http.PostAsync($"https://identitytoolkit.googleapis.com/v1/accounts:{ep}?key={ApiKey}",
                new StringContent(payload, Encoding.UTF8, "application/json"));
            var json = await res.Content.ReadAsStringAsync();
            var doc = JsonNode.Parse(json);
            if (!res.IsSuccessStatusCode)
                return (false, doc?["error"]?["message"]?.ToString() ?? "Authentication failed");

            var newUid = doc["localId"]?.ToString() ?? "";
            var lastUid = _db.GetPref("fb_uid");
            if (!string.IsNullOrEmpty(lastUid) && lastUid != newUid) _db.ClearAccountCache();

            Uid = newUid;
            Email = doc["email"]?.ToString() ?? email;
            IdToken = doc["idToken"]?.ToString() ?? "";
            _db.SetPref("fb_uid", Uid);
            _db.SetPref("fb_email", Email);
            _db.SetPref("fb_refresh", doc["refreshToken"]?.ToString() ?? "");
            _db.SetPref("guest_mode", "0");
            return (true, "");
        }
        catch (Exception ex) { return (false, ex.Message); }
    }

    public async Task<bool> TryAutoRefreshAsync()
    {
        var refTok = _db.GetPref("fb_refresh");
        if (string.IsNullOrEmpty(refTok)) return false;
        try
        {
            var content = new FormUrlEncodedContent(new Dictionary<string, string>
            {
                ["grant_type"] = "refresh_token",
                ["refresh_token"] = refTok
            });
            var res = await _http.PostAsync($"https://securetoken.googleapis.com/v1/token?key={ApiKey}", content);
            if (!res.IsSuccessStatusCode) return false;
            var doc = JsonNode.Parse(await res.Content.ReadAsStringAsync());
            IdToken = doc?["id_token"]?.ToString() ?? "";
            Uid = doc?["user_id"]?.ToString() ?? Uid;
            if (!string.IsNullOrEmpty(doc?["refresh_token"]?.ToString())) _db.SetPref("fb_refresh", doc["refresh_token"].ToString());
            return !string.IsNullOrEmpty(IdToken);
        }
        catch { return false; }
    }

    public async Task<bool> SendPasswordResetAsync(string email)
    {
        try
        {
            var payload = JsonSerializer.Serialize(new { requestType = "PASSWORD_RESET", email });
            var res = await _http.PostAsync($"https://identitytoolkit.googleapis.com/v1/accounts:sendOobCode?key={ApiKey}",
                new StringContent(payload, Encoding.UTF8, "application/json"));
            return res.IsSuccessStatusCode;
        }
        catch { return false; }
    }

    public void SignOut()
    {
        Uid = ""; Email = ""; IdToken = "";
        _db.SetPref("fb_refresh", "");
    }

    public async Task PushHistoryAsync(string title, string url, string time)
    {
        if (!IsSignedIn) return;
        try
        {
            var ts = DateTimeOffset.UtcNow.ToUnixTimeMilliseconds().ToString();
            var body = JsonSerializer.Serialize(new
            {
                fields = new
                {
                    title = new { stringValue = title },
                    url = new { stringValue = url },
                    time = new { stringValue = time },
                    timestamp = new { integerValue = ts }
                }
            });
            using var req = new HttpRequestMessage(HttpMethod.Post,
                $"https://firestore.googleapis.com/v1/projects/{ProjectId}/databases/(default)/documents/users/{Uid}/history");
            req.Headers.Authorization = new AuthenticationHeaderValue("Bearer", IdToken);
            req.Content = new StringContent(body, Encoding.UTF8, "application/json");
            await _http.SendAsync(req);
        }
        catch { }
    }

    public async Task PushBookmarkAsync(string title, string url)
    {
        if (!IsSignedIn) return;
        try
        {
            var ts = DateTimeOffset.UtcNow.ToUnixTimeMilliseconds().ToString();
            var body = JsonSerializer.Serialize(new
            {
                fields = new
                {
                    title = new { stringValue = title },
                    url = new { stringValue = url },
                    timestamp = new { integerValue = ts }
                }
            });
            using var req = new HttpRequestMessage(HttpMethod.Post,
                $"https://firestore.googleapis.com/v1/projects/{ProjectId}/databases/(default)/documents/users/{Uid}/bookmarks");
            req.Headers.Authorization = new AuthenticationHeaderValue("Bearer", IdToken);
            req.Content = new StringContent(body, Encoding.UTF8, "application/json");
            await _http.SendAsync(req);
        }
        catch { }
    }

    public async Task SyncFromCloudAsync()
    {
        if (!IsSignedIn) return;
        try
        {
            var qHist = "{\"structuredQuery\":{\"from\":[{\"collectionId\":\"history\"}],\"orderBy\":[{\"field\":{\"fieldPath\":\"timestamp\"},\"direction\":\"DESCENDING\"}],\"limit\":200}}";
            using var reqH = new HttpRequestMessage(HttpMethod.Post,
                $"https://firestore.googleapis.com/v1/projects/{ProjectId}/databases/(default)/documents/users/{Uid}:runQuery");
            reqH.Headers.Authorization = new AuthenticationHeaderValue("Bearer", IdToken);
            reqH.Content = new StringContent(qHist, Encoding.UTF8, "application/json");
            var resH = await _http.SendAsync(reqH);
            if (resH.IsSuccessStatusCode)
            {
                var arr = JsonNode.Parse(await resH.Content.ReadAsStringAsync())?.AsArray();
                if (arr != null)
                {
                    for (int i = arr.Count - 1; i >= 0; i--)
                    {
                        var f = arr[i]?["document"]?["fields"];
                        var u = f?["url"]?["stringValue"]?.ToString() ?? "";
                        if (!string.IsNullOrWhiteSpace(u))
                            _db.AddHistoryIfMissing(f?["title"]?["stringValue"]?.ToString() ?? u, u, f?["time"]?["stringValue"]?.ToString() ?? "");
                    }
                }
            }

            using var reqB = new HttpRequestMessage(HttpMethod.Get,
                $"https://firestore.googleapis.com/v1/projects/{ProjectId}/databases/(default)/documents/users/{Uid}/bookmarks?pageSize=100");
            reqB.Headers.Authorization = new AuthenticationHeaderValue("Bearer", IdToken);
            var resB = await _http.SendAsync(reqB);
            if (resB.IsSuccessStatusCode)
            {
                var docs = JsonNode.Parse(await resB.Content.ReadAsStringAsync())?["documents"]?.AsArray();
                if (docs != null)
                    foreach (var d in docs)
                    {
                        var f = d?["fields"];
                        var u = f?["url"]?["stringValue"]?.ToString() ?? "";
                        if (!string.IsNullOrWhiteSpace(u)) _db.AddBookmark(f?["title"]?["stringValue"]?.ToString() ?? u, u);
                    }
            }
        }
        catch { }
    }
}