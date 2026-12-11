using System;
using System.Collections.Generic;
using System.Diagnostics;
using System.IO;
using System.IO.Compression;
using System.Linq;
using System.Net;
using System.Net.Http;
using System.Text;
using System.Text.Json.Nodes;
using System.Text.RegularExpressions;
using System.Threading.Tasks;
using System.Windows;
using System.Windows.Controls;
using System.Windows.Input;
using System.Windows.Media;
using System.Windows.Shell;
using System.Xml.Linq;
using Microsoft.Web.WebView2.Core;
using Microsoft.Web.WebView2.Wpf;

namespace TasadduquesBrowser;

public partial class MainWindow : Window
{
    private const string AppVersion = "5.1";
    private const string HomeUrl = "https://tasadduquebrowser.local/";
    private const string VersionJsonUrl = "https://tasadduque2004.github.io/MyBrowser-/version.json";
    private const string PcZipUrl = "https://tasadduque2004.github.io/MyBrowser-/Tasadduques-Browser-PC.zip";

    private static readonly string[] AdHosts = {
        "doubleclick.net", "googlesyndication.com", "googleadservices.com", "adservice.google.com",
        "adnxs.com", "pubmatic.com", "taboola.com", "outbrain.com", "criteo.com", "moatads.com",
        "scorecardresearch.com", "quantserve.com", "amazon-adsystem.com", "adsrvr.org", "rubiconproject.com",
        "openx.net", "casalemedia.com", "media.net", "popads.net", "popcash.net", "propellerads.com",
        "adsterra.com", "mgid.com", "revcontent.com", "hotjar.com", "mixpanel.com", "ads.yahoo.com"
    };
    private static readonly (string Name, string A1, string A2)[] Accents = {
        ("Indigo", "#6366F1", "#06B6D4"), ("Emerald", "#10B981", "#06B6D4"),
        ("Sunset", "#F43F5E", "#F59E0B"), ("Violet", "#8B5CF6", "#EC4899"), ("Cobalt", "#2563EB", "#38BDF8")
    };
    private static readonly (string Name, string Url)[] Engines = {
        ("Google", "https://www.google.com/search?q="),
        ("DuckDuckGo", "https://duckduckgo.com/?q="),
        ("Bing", "https://www.bing.com/search?q="),
        ("Brave", "https://search.brave.com/search?q=")
    };

    private record SuggestItem(string Text, string Url, bool IsHistory);
    private record NewsRow(string Title, string Url, string Source, string Img);

    private readonly LocalDb _db = new();
    private readonly FirebaseSync _fb;
    private readonly HttpClient _http = new() { Timeout = TimeSpan.FromSeconds(6) };
    private readonly List<WebView2> _tabs = new();
    private readonly List<string> _closedTabs = new();
    private readonly List<NewsRow> _cachedNews = new();
    private CoreWebView2Environment _wvEnv;
    private int _curIdx = -1;
    private bool _dark;
    private bool _adBlock = true;
    private bool _discoverOn = true;
    private bool _sidebarOpen = true;
    private int _accentIdx;
    private int _engineIdx;
    private int _blockedAds;
    private string _newsCat = "top";
    private string _lastNewsCat = "";
    private DateTime _lastNewsFetch = DateTime.MinValue;
    private bool _suppressUrlChange;
    private string _lastSuggestQ = "";

    public MainWindow()
    {
        InitializeComponent();
        _fb = new FirebaseSync(_db);
        _dark = _db.GetPref("dark_mode", "0") == "1";
        _adBlock = _db.GetPref("ad_block", "1") == "1";
        _discoverOn = _db.GetPref("discover_on", "1") == "1";
        int.TryParse(_db.GetPref("accent_idx", "0"), out _accentIdx);
        int.TryParse(_db.GetPref("engine_idx", "0"), out _engineIdx);
        _accentIdx = Math.Clamp(_accentIdx, 0, Accents.Length - 1);
        _engineIdx = Math.Clamp(_engineIdx, 0, Engines.Length - 1);

        ApplyTheme();
        StateChanged += (_, _) => RootGrid.Margin = WindowState == WindowState.Maximized ? new Thickness(7) : new Thickness(0);
        Closing += (_, _) => _db.SaveSessionTabs(_tabs.Select(t => t.Source?.ToString() ?? HomeUrl));
        PreviewKeyDown += MainWindow_PreviewKeyDown;
        Loaded += MainWindow_Loaded;
    }

    private async void MainWindow_Loaded(object sender, RoutedEventArgs e)
    {
        try { _wvEnv = await CoreWebView2Environment.CreateAsync(null, Path.Combine(LocalDb.DataDir, "WebView2Data")); }
        catch (Exception ex) { MessageBox.Show($"Microsoft Edge WebView2 Runtime missing: {ex.Message}", "Tasadduque's Browser"); return; }

        var saved = _db.GetSessionTabs();
        if (saved.Count > 0)
        {
            foreach (var u in saved.Take(6)) await CreateNewTabAsync(u);
        }
        else await CreateNewTabAsync(HomeUrl);

        var refreshed = await _fb.TryAutoRefreshAsync();
        if (refreshed)
        {
            UpdateAccountButton();
            await _fb.SyncFromCloudAsync();
            RefreshHomeIfOpen();
            _ = CheckForPcUpdateAsync(false);
        }
        else if (_db.GetPref("guest_mode") != "1") ShowAuthModal();
        else _ = CheckForPcUpdateAsync(false);

        UpdateAccountButton();
    }

    private void MainWindow_PreviewKeyDown(object sender, KeyEventArgs e)
    {
        if (Keyboard.Modifiers == ModifierKeys.Control)
        {
            if (e.Key == Key.T) { _ = CreateNewTabAsync(HomeUrl); e.Handled = true; }
            else if (e.Key == Key.W && _curIdx >= 0) { CloseTab(_curIdx); e.Handled = true; }
            else if (e.Key == Key.L) { TxtUrl.Focus(); TxtUrl.SelectAll(); e.Handled = true; }
            else if (e.Key == Key.F) { ToggleFindBar(); e.Handled = true; }
        }
        else if (e.Key == Key.F5) { BtnRefresh_Click(null, null); e.Handled = true; }
        else if (e.Key == Key.Escape) { ModalOverlay.Visibility = Visibility.Collapsed; SuggestBox.Visibility = Visibility.Collapsed; }
    }

    private void BtnMin_Click(object s, RoutedEventArgs e) => WindowState = WindowState.Minimized;
    private void BtnMax_Click(object s, RoutedEventArgs e) => WindowState = WindowState == WindowState.Maximized ? WindowState.Normal : WindowState.Maximized;
    private void BtnCloseWin_Click(object s, RoutedEventArgs e) => Close();


    private static Brush HexBrush(string hex) => new SolidColorBrush((Color)ColorConverter.ConvertFromString(hex));
    private static LinearGradientBrush GradBrush(string h1, string h2) => new(
        (Color)ColorConverter.ConvertFromString(h1), (Color)ColorConverter.ConvertFromString(h2), new Point(0, 0), new Point(1, 1));
    private string BgMain() => _dark ? "#0B0F19" : "#F1F5F9";
    private string Surface() => _dark ? "#151B2B" : "#FFFFFF";
    private string CardBg() => _dark ? "#1C2438" : "#FFFFFF";
    private string BorderHex() => _dark ? "#2A354F" : "#CBD5E1";
    private string TextPri() => _dark ? "#F8FAFC" : "#0F172A";
    private string TextSec() => _dark ? "#94A3B8" : "#64748B";
    private string Acc1() => Accents[_accentIdx].A1;
    private string Acc2() => Accents[_accentIdx].A2;

    private void ApplyTheme()
    {
        RootGrid.Background = HexBrush(BgMain());
        SidebarPanel.Background = HexBrush(_dark ? "#090D16" : "#E8EDF5");
        SidebarPanel.BorderBrush = HexBrush(BorderHex());
        TxtBrandSide.Foreground = HexBrush(TextPri());
        ToolbarBar.Background = HexBrush(Surface());
        ToolbarBar.BorderBrush = HexBrush(BorderHex());
        UrlPill.Background = HexBrush(BgMain());
        UrlPill.BorderBrush = HexBrush(BorderHex());
        TxtUrl.Foreground = HexBrush(TextPri());
        TxtUrl.CaretBrush = HexBrush(Acc1());
        SuggestBox.Background = HexBrush(Surface());
        SuggestBox.BorderBrush = HexBrush(BorderHex());
        FindBar.Background = HexBrush(Surface());
        FindBar.BorderBrush = HexBrush(BorderHex());
        ModalCard.Background = HexBrush(BgMain());
        ModalCard.BorderBrush = HexBrush(BorderHex());

        var iconBr = HexBrush(_dark ? "#E2E8F0" : "#334155");
        foreach (var b in new[] { BtnBack, BtnForward, BtnRefresh, BtnHome, BtnReopen, BtnNotes, BtnDownloads, BtnHistory, BtnMore, BtnMin, BtnMax, BtnCloseWin })
            b.Foreground = iconBr;
        BtnNewTab.Background = GradBrush(Acc1(), Acc2()); BtnNewTab.Foreground = Brushes.White;
        BtnAdBlock.Background = HexBrush(_adBlock ? "#10B981" : (_dark ? "#252F47" : "#E2E8F0"));
        BtnAdBlock.Foreground = _adBlock ? Brushes.White : iconBr;
        BtnAdBlock.Content = $"🛡️ {_blockedAds}";
        LoadBar.Foreground = HexBrush(Acc1());
        UpdateAccountButton(); RebuildTabStrip(); RefreshHomeIfOpen();
    }

    private void UpdateAccountButton()
    {
        BtnAccount.Background = _fb.IsSignedIn ? GradBrush(Acc1(), Acc2()) : HexBrush(_dark ? "#252F47" : "#E2E8F0");
        BtnAccount.Foreground = _fb.IsSignedIn ? Brushes.White : HexBrush(TextPri());
        BtnAccount.Content = _fb.IsSignedIn ? $"👤 {_fb.Email.Split('@')[0]}" : "👤 Guest";
    }

    private void ShowToast(string msg)
    {
        TxtToast.Text = msg; ToastBar.Visibility = Visibility.Visible;
        _ = Task.Delay(2600).ContinueWith(_ => Dispatcher.Invoke(() => ToastBar.Visibility = Visibility.Collapsed));
    }

    private static bool IsAdHost(string url)
    {
        if (!Uri.TryCreate(url, UriKind.Absolute, out var u)) return false;
        var host = u.Host.ToLowerInvariant();
        return AdHosts.Any(ad => host == ad || host.EndsWith("." + ad));
    }

    private static string ExtractGoogleQuery(string url)
    {
        if (string.IsNullOrEmpty(url) || !Uri.TryCreate(url, UriKind.Absolute, out var u)) return null;
        if (!(u.Host.Contains("google.") || u.Host.Contains("bing.") || u.Host.Contains("brave.") || u.Host.Contains("duckduckgo."))) return null;
        foreach (var part in u.Query.TrimStart('?').Split('&', StringSplitOptions.RemoveEmptyEntries))
        {
            var kv = part.Split('=', 2);
            if (kv.Length == 2 && kv[0] == "q") return WebUtility.UrlDecode(kv[1]);
        }
        return null;
    }

    private static string GetDisplayUrl(string url)
    {
        if (string.IsNullOrEmpty(url) || url.StartsWith(HomeUrl) || url == "about:blank") return "";
        var q = ExtractGoogleQuery(url);
        if (q != null) return q;
        if (!Uri.TryCreate(url, UriKind.Absolute, out var u)) return url;
        return u.Host.StartsWith("www.") ? u.Host[4..] : u.Host;
    }
    private async Task CreateNewTabAsync(string url)
    {
        if (_wvEnv == null) return;
        var wv = new WebView2();
        WebHost.Children.Add(wv); _tabs.Add(wv); SwitchToTab(_tabs.Count - 1);

        await wv.EnsureCoreWebView2Async(_wvEnv);
        wv.CoreWebView2.Settings.IsStatusBarEnabled = false;
        wv.CoreWebView2.Settings.AreDevToolsEnabled = false;
        wv.CoreWebView2.AddWebResourceRequestedFilter("*", CoreWebView2WebResourceContext.All);

        wv.CoreWebView2.WebResourceRequested += (s, e) =>
        {
            if (e.Request.Uri.StartsWith(HomeUrl))
            {
                var ms = new MemoryStream(Encoding.UTF8.GetBytes(BuildHomeHtml()));
                e.Response = _wvEnv.CreateWebResourceResponse(ms, 200, "OK", "Content-Type: text/html; charset=utf-8");
                return;
            }
            if (_adBlock && IsAdHost(e.Request.Uri))
            {
                _blockedAds++; Dispatcher.InvokeAsync(() => BtnAdBlock.Content = $"🛡️ {_blockedAds}");
                e.Response = _wvEnv.CreateWebResourceResponse(null, 403, "Blocked", "");
            }
        };

        wv.CoreWebView2.NavigationStarting += (_, _) => { if (GetCurWv() == wv) { LoadBar.Visibility = Visibility.Visible; BtnRefresh.Content = "✕"; } };

        wv.CoreWebView2.NavigationCompleted += (s, e) =>
        {
            var curUrl = wv.Source?.ToString() ?? "";
            if (GetCurWv() == wv)
            {
                LoadBar.Visibility = Visibility.Collapsed; BtnRefresh.Content = "↻";
                if (!TxtUrl.IsFocused) { _suppressUrlChange = true; TxtUrl.Text = GetDisplayUrl(curUrl); _suppressUrlChange = false; }
                UpdateNavState();
            }
            if (e.IsSuccess && curUrl.StartsWith(HomeUrl) && _discoverOn) _ = FetchDiscoverNewsAsync(wv);
            if (e.IsSuccess && !string.IsNullOrEmpty(curUrl) && !curUrl.StartsWith(HomeUrl) && curUrl != "about:blank" && wv.Tag?.ToString() != curUrl)
            {
                wv.Tag = curUrl;
                var title = ExtractGoogleQuery(curUrl) ?? (string.IsNullOrWhiteSpace(wv.CoreWebView2.DocumentTitle) ? curUrl : wv.CoreWebView2.DocumentTitle);
                var tm = _db.AddHistory(title, curUrl); _ = _fb.PushHistoryAsync(title, curUrl, tm);
            }
        };

        wv.CoreWebView2.DocumentTitleChanged += (_, _) => Dispatcher.InvokeAsync(RebuildTabStrip);
        wv.CoreWebView2.WebMessageReceived += (_, e) =>
        {
            var msg = e.TryGetWebMessageAsString();
            if (!(wv.Source?.ToString() ?? "").StartsWith(HomeUrl)) return;
            if (msg == "toggle_discover") { _discoverOn = !_discoverOn; _db.SetPref("discover_on", _discoverOn ? "1" : "0"); RefreshHomeIfOpen(); ShowToast(_discoverOn ? "📰 Discover ON" : "Discover Hidden"); }
            else if (msg == "open_notes") { ShowNotesModal(); }
            else if (msg != null && msg.StartsWith("cat:")) { _newsCat = msg[4..]; _ = FetchDiscoverNewsAsync(wv, true); }
        };

        wv.CoreWebView2.DownloadStarting += (s, e) => { var fn = Path.GetFileName(e.ResultFilePath); _db.AddDownload(fn, e.ResultFilePath); Dispatcher.InvokeAsync(() => ShowToast($"⬇️ Downloading {fn}...")); };
        wv.CoreWebView2.NewWindowRequested += async (s, e) =>
        {
            if (e.WindowFeatures.HasSize)
            {
                var def = e.GetDeferral();
                var popWin = new Window { Title = "Tasadduque's Browser", Width = 520, Height = 680, WindowStartupLocation = WindowStartupLocation.CenterOwner, Owner = this };
                var popWv = new WebView2(); popWin.Content = popWv; popWin.Closed += (_, _) => popWv.Dispose(); popWin.Show();
                await popWv.EnsureCoreWebView2Async(_wvEnv); popWv.CoreWebView2.WindowCloseRequested += (_, _) => popWin.Close();
                e.NewWindow = popWv.CoreWebView2; def.Complete();
            }
            else { e.Handled = true; await CreateNewTabAsync(e.Uri); }
        };
        wv.CoreWebView2.Navigate(url); RebuildTabStrip();
    }

    private WebView2 GetCurWv() => (_curIdx >= 0 && _curIdx < _tabs.Count) ? _tabs[_curIdx] : null;

    private void SwitchToTab(int idx)
    {
        if (idx < 0 || idx >= _tabs.Count) return; _curIdx = idx;
        for (int i = 0; i < _tabs.Count; i++) _tabs[i].Visibility = (i == idx) ? Visibility.Visible : Visibility.Collapsed;
        var curUrl = _tabs[idx].Source?.ToString() ?? ""; _suppressUrlChange = true; TxtUrl.Text = GetDisplayUrl(curUrl); _suppressUrlChange = false;
        UpdateNavState(); RebuildTabStrip();
    }

    private void CloseTab(int idx)
    {
        if (idx < 0 || idx >= _tabs.Count) return;
        var u = _tabs[idx].Source?.ToString() ?? "";
        if (!string.IsNullOrEmpty(u) && !u.StartsWith(HomeUrl) && u != "about:blank") { _closedTabs.Add(u); if (_closedTabs.Count > 15) _closedTabs.RemoveAt(0); }
        if (_tabs.Count <= 1) { _tabs[0].CoreWebView2?.Navigate(HomeUrl); SwitchToTab(0); return; }
        var wv = _tabs[idx]; _tabs.RemoveAt(idx); WebHost.Children.Remove(wv); wv.Dispose();
        SwitchToTab(idx >= _tabs.Count ? _tabs.Count - 1 : idx);
    }

    private void RebuildTabStrip()
    {
        TabStripPanel.Children.Clear();
        BtnReopen.IsEnabled = _closedTabs.Count > 0; BtnReopen.Opacity = _closedTabs.Count > 0 ? 1.0 : 0.4;
        for (int i = 0; i < _tabs.Count; i++)
        {
            int idx = i; var wv = _tabs[i]; var u = wv.Source?.ToString() ?? HomeUrl;
            var title = u.StartsWith(HomeUrl) ? "Start Page" : (ExtractGoogleQuery(u) ?? (string.IsNullOrWhiteSpace(wv.CoreWebView2?.DocumentTitle) ? "New Tab" : wv.CoreWebView2.DocumentTitle));
            if (title.Length > 22) title = title[..22] + "…";
            bool active = i == _curIdx;

            var pill = new Border
            {
                CornerRadius = new CornerRadius(10, 10, 0, 0), Margin = new Thickness(0, 2, 4, 0), Padding = new Thickness(12, 6, 8, 6),
                Background = active ? HexBrush(Surface()) : HexBrush(_dark ? "#131826" : "#CBD5E1"),
                BorderBrush = active ? HexBrush(Acc1()) : Brushes.Transparent, BorderThickness = new Thickness(active ? 1.5 : 0, active ? 1.5 : 0, active ? 1.5 : 0, 0), Cursor = Cursors.Hand
            };
            WindowChrome.SetIsHitTestVisibleInChrome(pill, true);
            var sp = new StackPanel { Orientation = Orientation.Horizontal };
            var tb = new TextBlock { Text = title, Foreground = HexBrush(active ? TextPri() : TextSec()), FontSize = 12, FontWeight = active ? FontWeights.Bold : FontWeights.Normal, VerticalAlignment = VerticalAlignment.Center, Margin = new Thickness(0, 0, 10, 0) };
            var closeBtn = new Button { Content = "✕", Width = 18, Height = 18, FontSize = 10, Background = Brushes.Transparent, BorderThickness = new Thickness(0), Foreground = HexBrush(TextSec()), Cursor = Cursors.Hand };
            closeBtn.Click += (s, e) => { e.Handled = true; CloseTab(idx); };
            sp.Children.Add(tb); sp.Children.Add(closeBtn); pill.Child = sp;
            pill.MouseLeftButtonUp += (_, _) => SwitchToTab(idx);
            TabStripPanel.Children.Add(pill);
        }
    }
    private void UpdateNavState()
    {
        var wv = GetCurWv(); BtnBack.IsEnabled = wv?.CanGoBack == true; BtnBack.Opacity = BtnBack.IsEnabled ? 1.0 : 0.35;
        BtnForward.IsEnabled = wv?.CanGoForward == true; BtnForward.Opacity = BtnForward.IsEnabled ? 1.0 : 0.35;
        var u = wv?.Source?.ToString() ?? ""; TxtSecIcon.Text = (u.StartsWith("https://") && !u.StartsWith(HomeUrl)) ? "🔒" : "🌐";
        bool bm = !string.IsNullOrEmpty(u) && !u.StartsWith(HomeUrl) && _db.IsBookmarked(u);
        BtnStar.Content = bm ? "⭐" : "☆"; BtnStar.Foreground = bm ? HexBrush("#F59E0B") : HexBrush(TextSec());
    }

    private void RefreshHomeIfOpen() { foreach (var wv in _tabs) if ((wv.Source?.ToString() ?? "").StartsWith(HomeUrl)) wv.CoreWebView2?.Navigate(HomeUrl); }
    private static string Esc(string s) => (s ?? "").Replace("&", "&amp;").Replace("<", "&lt;").Replace(">", "&gt;").Replace("\"", "&quot;");

    private async Task<List<NewsRow>> ParseRssFeedAsync(string feedUrl, string defSource)
    {
        var list = new List<NewsRow>();
        try
        {
            var xml = await _http.GetStringAsync(feedUrl); var doc = XDocument.Parse(xml);
            var rx = new Regex(@"src=[""'](https?://[^""']+)[""']", RegexOptions.IgnoreCase);
            foreach (var it in doc.Descendants("item"))
            {
                if (list.Count >= 9) break;
                var title = (it.Element("title")?.Value ?? "").Trim(); var link = (it.Element("link")?.Value ?? "").Trim();
                var src = (it.Element("source")?.Value ?? defSource).Trim(); if (string.IsNullOrEmpty(src)) src = defSource;
                var img = it.Element("enclosure")?.Attribute("url")?.Value ?? it.Elements().FirstOrDefault(x => x.Name.LocalName == "thumbnail" || x.Name.LocalName == "content")?.Attribute("url")?.Value ?? "";
                if (string.IsNullOrEmpty(img)) { var mt = rx.Match(it.Element("description")?.Value ?? ""); if (mt.Success) img = mt.Groups[1].Value; }
                img = img.Replace("http://", "https://").Trim();
                if (!string.IsNullOrWhiteSpace(title) && link.StartsWith("http") && img.StartsWith("http")) list.Add(new NewsRow(title, link, src, img));
            }
        } catch { }
        return list;
    }

    private async Task FetchDiscoverNewsAsync(WebView2 targetWv, bool force = false)
    {
        if (!force && _cachedNews.Count > 0 && _lastNewsCat == _newsCat && (DateTime.UtcNow - _lastNewsFetch).TotalMinutes < 15) return;
        var cat = _newsCat;
        var (fUrl, dSrc) = cat switch {
            "tech" => ("https://timesofindia.indiatimes.com/rssfeeds/66949542.cms", "TOI Tech"),
            "sports" => ("https://timesofindia.indiatimes.com/rssfeeds/4719148.cms", "TOI Sports"),
            "business" => ("https://timesofindia.indiatimes.com/rssfeeds/1898055.cms", "TOI Business"),
            _ => ("https://timesofindia.indiatimes.com/rssfeedstopstories.cms", "Times of India")
        };
        var list = await ParseRssFeedAsync(fUrl, dSrc);
        if (list.Count == 0) list = await ParseRssFeedAsync("https://feeds.bbci.co.uk/news/world/rss.xml", "BBC News");
        if (list.Count > 0)
        {
            _cachedNews.Clear(); _cachedNews.AddRange(list); _lastNewsFetch = DateTime.UtcNow; _lastNewsCat = cat;
            if ((targetWv.Source?.ToString() ?? "").StartsWith(HomeUrl) && _discoverOn)
                await targetWv.CoreWebView2.ExecuteScriptAsync($"if(window.renderNews) renderNews({System.Text.Json.JsonSerializer.Serialize(_cachedNews)});");
        }
    }

    private string BuildHomeHtml()
    {
        var sky = _dark
            ? "url(\"data:image/svg+xml;utf8,<svg xmlns='http://www.w3.org/2000/svg' viewBox='0 0 800 600' preserveAspectRatio='xMidYMid slice'><defs><linearGradient id='s' x1='0' y1='0' x2='0' y2='1'><stop offset='0%25' stop-color='%230B1026'/><stop offset='55%25' stop-color='%231E1B4B'/><stop offset='100%25' stop-color='%23312E81'/></linearGradient></defs><rect width='800' height='600' fill='url(%23s)'/><circle cx='640' cy='120' r='85' fill='%2338BDF8' opacity='0.18'/><circle cx='160' cy='150' r='120' fill='%23818CF8' opacity='0.15'/><path d='M0 440 L180 300 L360 410 L550 265 L800 420 L800 600 L0 600 Z' fill='%231E293B' opacity='0.72'/><path d='M0 495 L230 375 L440 470 L670 345 L800 460 L800 600 L0 600 Z' fill='%230F172A' opacity='0.94'/></svg>\")"
            : "url(\"data:image/svg+xml;utf8,<svg xmlns='http://www.w3.org/2000/svg' viewBox='0 0 800 600' preserveAspectRatio='xMidYMid slice'><defs><linearGradient id='s' x1='0' y1='0' x2='0' y2='1'><stop offset='0%25' stop-color='%237DD3FC'/><stop offset='50%25' stop-color='%23C7D2FE'/><stop offset='100%25' stop-color='%23FBCFE8'/></linearGradient></defs><rect width='800' height='600' fill='url(%23s)'/><circle cx='630' cy='125' r='68' fill='%23FEF08A' opacity='0.75'/><path d='M0 435 L175 295 L355 405 L560 260 L800 415 L800 600 L0 600 Z' fill='%236366F1' opacity='0.28'/><path d='M0 495 L230 370 L445 470 L670 340 L800 455 L800 600 L0 600 Z' fill='%234338CA' opacity='0.38'/></svg>\")";
        var glass = _dark ? "rgba(15,23,42,0.66)" : "rgba(255,255,255,0.76)";
        var br = _dark ? "rgba(255,255,255,0.16)" : "rgba(255,255,255,0.68)";
        var tx = TextPri(); var sub = _dark ? "rgba(248,250,252,0.78)" : "rgba(15,23,42,0.72)"; var a1 = Acc1(); var a2 = Acc2();

        string MakeCircle(string name, string url)
        {
            var host = Uri.TryCreate(url, UriKind.Absolute, out var u) ? u.Host : "google.com";
            var fav = $"https://www.google.com/s2/favicons?domain={Esc(host)}&sz=64";
            var ltr = Esc((name.Length > 0 ? name[0].ToString() : "W").ToUpper());
            return $"<a class='ctile' href='{Esc(url)}'><div class='cico'><img src='{fav}' onerror=\"this.style.display='none';this.nextElementSibling.style.display='flex'\"/><div class='fb' style='display:none;background:linear-gradient(135deg,{a1},{a2})'>{ltr}</div></div><span>{Esc(name)}</span></a>";
        }
        var topHtml = string.Join("", _db.GetTopSites(8).Select(s => MakeCircle(s.Name, s.Url)));
        var bms = _db.GetAllBookmarks();
        var bmHtml = bms.Count == 0 ? "" : "<div class='sec-row'><span class='sec-t'>⭐ Bookmarks</span></div><div class='rail'>" + string.Join("", bms.Take(6).Select(b => MakeCircle(b.Title, b.Url))) + "</div>";
        string Chip(string id, string lbl) => $"<button class='chip{(_newsCat == id ? " active" : "")}' onclick=\"selCat('{id}',this)\">{lbl}</button>";
        var discHtml = _discoverOn
            ? $"<div class='sec-row'><span class='sec-t'>📰 Discover Feed</span><button class='tog' onclick=\"chrome.webview.postMessage('toggle_discover')\">Hide ✕</button></div><div class='chips'>{Chip("top","🔥 Top")}{Chip("tech","💻 Tech")}{Chip("sports","🏏 Sports")}{Chip("business","💼 Business")}</div><div id='news' class='nlist'><div class='nload'>Fetching latest photo stories...</div></div>"
            : "<div class='doff'><span>📰 Discover News is off</span><button class='tog' onclick=\"chrome.webview.postMessage('toggle_discover')\">Turn On</button></div>";
        var initNews = _discoverOn ? System.Text.Json.JsonSerializer.Serialize(_cachedNews) : "[]";

        return $@"<!DOCTYPE html><html><head><style>
            *{{box-sizing:border-box;font-family:'Segoe UI',sans-serif}} body{{margin:0;padding:28px 24px 48px;min-height:100vh;background:{sky} center/cover fixed no-repeat;color:{tx}}}
            .main{{width:100%;max-width:780px;margin:0 auto}}
            .sky-head{{display:flex;justify-content:space-between;align-items:flex-start;margin-bottom:24px}}
            .clk{{font-size:44px;font-weight:900;letter-spacing:-1.5px;line-height:1}}
            .gr{{font-size:15px;font-weight:700;color:{sub};margin-top:6px}}
            .pills{{display:flex;gap:8px;align-items:center}}
            .gpill{{background:{glass};backdrop-filter:blur(14px);border:1px solid {br};color:{tx};padding:7px 14px;border-radius:99px;font-size:12px;font-weight:700;cursor:pointer}}
            .sbox{{width:100%;display:flex;background:{glass};backdrop-filter:blur(18px);border:1.5px solid {br};border-radius:99px;padding:7px 8px 7px 22px;box-shadow:0 14px 32px rgba(0,0,0,0.12);margin-bottom:28px}}
            .sbox input{{flex:1;border:none;outline:none;background:transparent;color:{tx};font-size:15.5px}}
            .sbox button{{border:none;border-radius:99px;background:linear-gradient(135deg,{a1},{a2});color:#fff;font-weight:700;padding:10px 26px;cursor:pointer}}
            .sec-row{{display:flex;justify-content:space-between;align-items:center;margin-bottom:10px}}
            .sec-t{{font-size:11.5px;font-weight:800;color:{sub};text-transform:uppercase;letter-spacing:.7px}}
            .tog{{border:1px solid {br};background:{glass};color:{tx};font-size:11px;font-weight:700;padding:4px 12px;border-radius:99px;cursor:pointer}}
            .rail{{display:grid;grid-template-columns:repeat(8,1fr);gap:12px;margin-bottom:26px}}
            .ctile{{text-decoration:none;color:{tx};display:flex;flex-direction:column;align-items:center;gap:7px;font-size:11.5px;font-weight:700;transition:transform .15s}}
            .ctile:hover{{transform:translateY(-4px)}}
            .cico{{width:52px;height:52px;border-radius:26px;background:{glass};backdrop-filter:blur(14px);border:1px solid {br};display:flex;align-items:center;justify-content:center;box-shadow:0 8px 18px rgba(0,0,0,0.1);overflow:hidden}}
            .cico img{{width:26px;height:26px;border-radius:7px;object-fit:contain}}
            .fb{{width:52px;height:52px;align-items:center;justify-content:center;color:#fff;font-weight:800;font-size:18px}}
            .ctile span{{max-width:74px;overflow:hidden;text-overflow:ellipsis;white-space:nowrap}}
            .chips{{display:flex;gap:8px;margin-bottom:14px}}
            .chip{{border:1px solid {br};background:{glass};backdrop-filter:blur(12px);color:{tx};padding:6px 14px;border-radius:99px;font-size:12px;font-weight:700;cursor:pointer}}
            .chip.active{{background:linear-gradient(135deg,{a1},{a2});color:#fff;border-color:transparent}}
            .nlist{{display:grid;grid-template-columns:1fr 1fr;gap:12px}}
            .hero-n{{grid-column:1/-1;position:relative;border-radius:20px;overflow:hidden;height:230px;display:block;text-decoration:none;border:1px solid {br}}}
            .hero-n img{{width:100%;height:100%;object-fit:cover;display:block}}
            .hero-ov{{position:absolute;inset:0;background:linear-gradient(to top,rgba(0,0,0,0.88) 12%,rgba(0,0,0,0.12) 65%,transparent);display:flex;flex-direction:column;justify-content:flex-end;padding:18px}}
            .hero-h{{color:#fff;font-size:18px;font-weight:800;line-height:1.35}}
            .ncard{{background:{glass};backdrop-filter:blur(14px);border:1px solid {br};border-radius:18px;overflow:hidden;text-decoration:none;color:{tx};display:flex;flex-direction:column;transition:transform .15s}}
            .ncard:hover{{transform:translateY(-3px);border-color:{a1}}}
            .nthumb{{width:100%;height:132px;object-fit:cover}}
            .nb{{padding:12px}} .nsrc{{display:inline-block;font-size:10px;font-weight:800;color:#fff;background:linear-gradient(135deg,{a1},{a2});padding:2px 8px;border-radius:99px;margin-bottom:6px}}
            .nh{{font-size:13px;font-weight:700;line-height:1.4}}
            .nload{{grid-column:1/-1;text-align:center;padding:20px;font-size:12.5px;color:{sub};background:{glass};border:1px solid {br};border-radius:14px}}
            .doff{{display:flex;justify-content:space-between;align-items:center;background:{glass};border:1px solid {br};border-radius:14px;padding:11px 16px;font-size:12px;color:{sub}}}
        </style></head><body>
            <div class='main'>
                <div class='sky-head'>
                    <div><div id='clk' class='clk'>--:--</div><div id='gr' class='gr'>Tasadduque's Browser</div></div>
                    <div class='pills'><div class='gpill'>🛡️ {_blockedAds} Blocked</div><button class='gpill' onclick=""chrome.webview.postMessage('open_notes')"">📝 Notes</button></div>
                </div>
                <form class='sbox' onsubmit='go(event)'><input id='q' placeholder='Search {Engines[_engineIdx].Name} or type URL...' autofocus><button type='submit'>Search</button></form>
                <div class='sec-row'><span class='sec-t'>⚡ Top Sites</span></div>
                <div class='rail'>{topHtml}</div>{bmHtml}{discHtml}
            </div>
            <script>
                function clk(){{var d=new Date(),h=d.getHours(),g=h<12?'Good Morning':(h<17?'Good Afternoon':'Good Evening');document.getElementById('clk').innerText=d.toLocaleTimeString([],{{hour:'2-digit',minute:'2-digit'}});document.getElementById('gr').innerText=g+' • '+d.toLocaleDateString([],{{weekday:'long',day:'numeric',month:'short'}});}}
                clk(); setInterval(clk, 15000);
                function go(e){{e.preventDefault();var v=document.getElementById('q').value.trim();if(!v)return;if(v.indexOf(' ')===-1&&(v.indexOf('http://')===0||v.indexOf('https://')===0))location.href=v;else if(v.indexOf(' ')===-1&&v.indexOf('.')>0)location.href='https://'+v;else location.href='{Engines[_engineIdx].Url}'+encodeURIComponent(v);}}
                function selCat(c,el){{document.querySelectorAll('.chip').forEach(x=>x.classList.remove('active'));el.classList.add('active');var b=document.getElementById('news');if(b)b.innerHTML='<div class=""nload"">Loading '+c+' stories...</div>';chrome.webview.postMessage('cat:'+c);}}
                function esc(t){{var d=document.createElement('div');d.textContent=t;return d.innerHTML;}}
                window.renderNews=function(arr){{var box=document.getElementById('news');if(!box)return;if(!arr||!arr.length){{box.innerHTML='<div class=""nload"">No news right now.</div>';return;}}box.innerHTML=arr.map(function(n,i){{var u=n.Url.replace(/""/g,'&quot;'),im=n.Img.replace(/""/g,'&quot;');if(i===0)return '<a class=""hero-n"" href=""'+u+'""><img src=""'+im+'""/><div class=""hero-ov""><span class=""nsrc"">🔥 '+esc(n.Source)+'</span><div class=""hero-h"">'+esc(n.Title)+'</div></div></a>';return '<a class=""ncard"" href=""'+u+'""><img class=""nthumb"" src=""'+im+'""/><div class=""nb""><span class=""nsrc"">'+esc(n.Source)+'</span><div class=""nh"">'+esc(n.Title)+'</div></div></a>';}}).join('');}};
                var initN={initNews}; if(initN&&initN.length)window.renderNews(initN);
            </script>
        </body></html>";
    }
    private void LoadUrlOrSearch(string input)
    {
        if (string.IsNullOrWhiteSpace(input)) return;
        string url = (input.StartsWith("http://") || input.StartsWith("https://")) ? input
            : (!input.Contains(' ') && input.Contains('.')) ? "https://" + input
            : Engines[_engineIdx].Url + Uri.EscapeDataString(input);
        GetCurWv()?.CoreWebView2?.Navigate(url);
    }

    private void TxtUrl_KeyDown(object s, KeyEventArgs e) { if (e.Key == Key.Enter) { SuggestBox.Visibility = Visibility.Collapsed; LoadUrlOrSearch(TxtUrl.Text.Trim()); GetCurWv()?.Focus(); } }
    private void TxtUrl_GotFocus(object s, RoutedEventArgs e)
    {
        var cur = GetCurWv()?.Source?.ToString() ?? ""; _suppressUrlChange = true;
        TxtUrl.Text = cur.StartsWith(HomeUrl) ? "" : (ExtractGoogleQuery(cur) ?? cur);
        TxtUrl.SelectAll(); _suppressUrlChange = false; _ = UpdateSuggestionsAsync("");
    }
    private void TxtUrl_LostFocus(object s, RoutedEventArgs e)
    {
        _ = Task.Delay(180).ContinueWith(_ => Dispatcher.Invoke(() => {
            if (!TxtUrl.IsFocused) { SuggestBox.Visibility = Visibility.Collapsed; _suppressUrlChange = true; TxtUrl.Text = GetDisplayUrl(GetCurWv()?.Source?.ToString()); _suppressUrlChange = false; }
        }));
    }
    private void TxtUrl_TextChanged(object s, TextChangedEventArgs e) { if (!_suppressUrlChange && TxtUrl.IsFocused) _ = UpdateSuggestionsAsync(TxtUrl.Text.Trim()); }

    private async Task UpdateSuggestionsAsync(string q)
    {
        _lastSuggestQ = q;
        var hist = _db.GetAllHistory().Where(h => string.IsNullOrEmpty(q) || h.Title.Contains(q, StringComparison.OrdinalIgnoreCase) || h.Url.Contains(q, StringComparison.OrdinalIgnoreCase))
            .DistinctBy(h => h.Url).Take(string.IsNullOrEmpty(q) ? 6 : 3).Select(h => new SuggestItem(ExtractGoogleQuery(h.Url) ?? h.Title, h.Url, true)).ToList();
        ShowSuggestions(hist);
        if (q.Length < 2) return;
        var live = new List<SuggestItem>();
        try
        {
            var body = await _http.GetStringAsync($"https://suggestqueries.google.com/complete/search?client=firefox&q={Uri.EscapeDataString(q)}");
            var arr = JsonNode.Parse(body)?[1]?.AsArray();
            if (arr != null) foreach (var item in arr.Take(6)) { var t = item?.ToString(); if (!string.IsNullOrWhiteSpace(t)) live.Add(new SuggestItem(t, "", false)); }
        } catch { }
        if (TxtUrl.IsFocused && _lastSuggestQ == q) ShowSuggestions(hist.Concat(live).DistinctBy(x => x.Text.ToLowerInvariant()).Take(8).ToList());
    }

    private void ShowSuggestions(List<SuggestItem> items)
    {
        LstSuggest.Items.Clear();
        foreach (var it in items) LstSuggest.Items.Add(new TextBlock { Text = (it.IsHistory ? "🕒  " : "🔍  ") + it.Text, Foreground = HexBrush(TextPri()), FontSize = 13, Padding = new Thickness(6, 5, 6, 5), Tag = it });
        SuggestBox.Visibility = (TxtUrl.IsFocused && items.Count > 0) ? Visibility.Visible : Visibility.Collapsed;
    }

    private void LstSuggest_Click(object s, MouseButtonEventArgs e)
    {
        if (LstSuggest.SelectedItem is TextBlock tb && tb.Tag is SuggestItem it)
        {
            SuggestBox.Visibility = Visibility.Collapsed;
            if (it.IsHistory && !string.IsNullOrEmpty(it.Url)) GetCurWv()?.CoreWebView2?.Navigate(it.Url); else LoadUrlOrSearch(it.Text);
        }
    }

    private void BtnNewTab_Click(object s, RoutedEventArgs e) => _ = CreateNewTabAsync(HomeUrl);
    private void BtnReopen_Click(object s, RoutedEventArgs e) { if (_closedTabs.Count > 0) { var u = _closedTabs[^1]; _closedTabs.RemoveAt(_closedTabs.Count - 1); _ = CreateNewTabAsync(u); } }
    private void BtnBack_Click(object s, RoutedEventArgs e) { if (GetCurWv()?.CanGoBack == true) GetCurWv().GoBack(); }
    private void BtnForward_Click(object s, RoutedEventArgs e) { if (GetCurWv()?.CanGoForward == true) GetCurWv().GoForward(); }
    private void BtnHome_Click(object s, RoutedEventArgs e) => GetCurWv()?.CoreWebView2?.Navigate(HomeUrl);
    private void BtnRefresh_Click(object s, RoutedEventArgs e) { var wv = GetCurWv(); if (wv?.CoreWebView2 != null) { if (LoadBar.Visibility == Visibility.Visible) wv.CoreWebView2.Stop(); else wv.Reload(); } }
    private void BtnStar_Click(object s, RoutedEventArgs e)
    {
        var wv = GetCurWv(); var u = wv?.Source?.ToString() ?? "";
        if (string.IsNullOrEmpty(u) || u.StartsWith(HomeUrl)) { ShowToast("Open a website first"); return; }
        if (_db.IsBookmarked(u)) { _db.RemoveBookmark(u); ShowToast("Bookmark removed"); }
        else { var t = ExtractGoogleQuery(u) ?? (wv.CoreWebView2?.DocumentTitle ?? u); _db.AddBookmark(t, u); _ = _fb.PushBookmarkAsync(t, u); ShowToast("⭐ Saved to Bookmarks!"); }
        UpdateNavState(); RefreshHomeIfOpen();
    }
    private void BtnAdBlock_Click(object s, RoutedEventArgs e) { _adBlock = !_adBlock; _db.SetPref("ad_block", _adBlock ? "1" : "0"); ApplyTheme(); GetCurWv()?.Reload(); ShowToast(_adBlock ? "🚫 Ad Blocker ON" : "Ad Blocker OFF"); }
    private void ToggleFindBar() { FindBar.Visibility = FindBar.Visibility == Visibility.Visible ? Visibility.Collapsed : Visibility.Visible; if (FindBar.Visibility == Visibility.Visible) TxtFind.Focus(); }
    private void TxtFind_KeyDown(object s, KeyEventArgs e) { if (e.Key == Key.Enter) BtnFindNext_Click(null, null); }
    private void BtnFindNext_Click(object s, RoutedEventArgs e) { var q = (TxtFind.Text ?? "").Replace("'", "\\'"); if (!string.IsNullOrEmpty(q)) _ = GetCurWv()?.CoreWebView2?.ExecuteScriptAsync($"window.find('{q}')"); }
    private void BtnFindClose_Click(object s, RoutedEventArgs e) { FindBar.Visibility = Visibility.Collapsed; }
    private void BtnNotes_Click(object s, RoutedEventArgs e) => ShowNotesModal();
    private async void BtnPdf_Click(object s, RoutedEventArgs e)
    {
        var wv = GetCurWv(); if (wv?.CoreWebView2 == null) return;
        var dlg = new Microsoft.Win32.SaveFileDialog { Filter = "PDF Document (*.pdf)|*.pdf", FileName = "Tasadduque_Page.pdf" };
        if (dlg.ShowDialog() == true) { var ok = await wv.CoreWebView2.PrintToPdfAsync(dlg.FileName); ShowToast(ok ? "✅ PDF Saved!" : "PDF save failed"); }
    }
    private async void BtnReader_Click(object s, RoutedEventArgs e) => await OpenReaderModalAsync();
    private void BtnDownloads_Click(object s, RoutedEventArgs e) => ShowDownloadsModal();
    private void BtnBookmarks_Click(object s, RoutedEventArgs e) => ShowBookmarksModal();
    private void BtnHistory_Click(object s, RoutedEventArgs e) => ShowHistoryModal();
    private void BtnAccount_Click(object s, RoutedEventArgs e) => ShowAuthModal();
    private void BtnMore_Click(object s, RoutedEventArgs e) => ShowMoreMenuModal();

    private void OpenModal(UIElement content, double width = 500) { ModalCard.Width = width; ModalContent.Content = content; ModalOverlay.Visibility = Visibility.Visible; }
    private Button MakeBtn(string text, bool primary = false, bool danger = false) => new()
    {
        Content = text, Padding = new Thickness(14, 7, 14, 7), Style = (Style)FindResource("PillBtn"),
        Background = primary ? GradBrush(Acc1(), Acc2()) : (danger ? HexBrush("#EF4444") : HexBrush(_dark ? "#252F47" : "#E2E8F0")),
        Foreground = (primary || danger) ? Brushes.White : HexBrush(TextPri())
    };
    private StackPanel ModalHeader(string title)
    {
        var g = new Grid { Margin = new Thickness(0, 0, 0, 14) };
        g.Children.Add(new TextBlock { Text = title, FontSize = 18, FontWeight = FontWeights.Bold, Foreground = HexBrush(TextPri()), VerticalAlignment = VerticalAlignment.Center });
        var close = new Button { Content = "✕", Width = 30, Height = 30, HorizontalAlignment = HorizontalAlignment.Right, Style = (Style)FindResource("IconBtn"), Foreground = HexBrush(TextPri()) };
        close.Click += (_, _) => ModalOverlay.Visibility = Visibility.Collapsed;
        g.Children.Add(close); var sp = new StackPanel(); sp.Children.Add(g); return sp;
    }

    private void ShowNotesModal()
    {
        var root = ModalHeader("📝 Quick Notes");
        var tb = new TextBox { Text = _db.GetNote(), AcceptsReturn = true, TextWrapping = TextWrapping.Wrap, Height = 240, Padding = new Thickness(12), FontSize = 13.5, Background = HexBrush(CardBg()), Foreground = HexBrush(TextPri()), BorderBrush = HexBrush(BorderHex()), VerticalScrollBarVisibility = ScrollBarVisibility.Auto };
        root.Children.Add(tb);
        var save = MakeBtn("💾 Save Note", true); save.Height = 38; save.Margin = new Thickness(0, 12, 0, 0);
        save.Click += (_, _) => { _db.SaveNote(tb.Text); ModalOverlay.Visibility = Visibility.Collapsed; ShowToast("📝 Note Saved!"); };
        root.Children.Add(save); OpenModal(root, 460);
    }

    private void ShowMoreMenuModal()
    {
        var root = ModalHeader($"Quick Controls (v{AppVersion})");
        var r0 = new Grid { Margin = new Thickness(0, 0, 0, 10) }; for (int i=0;i<3;i++) r0.ColumnDefinitions.Add(new ColumnDefinition());
        var bRead = MakeBtn("📖 Reader"); bRead.Margin = new Thickness(0, 0, 4, 0);
        var bPdf = MakeBtn("🖨️ Save PDF"); bPdf.Margin = new Thickness(4, 0, 4, 0);
        var bBm = MakeBtn($"📑 Saved ({_db.GetAllBookmarks().Count})"); bBm.Margin = new Thickness(4, 0, 0, 0);
        bRead.Click += async (_, _) => { ModalOverlay.Visibility = Visibility.Collapsed; await OpenReaderModalAsync(); };
        bPdf.Click += (_, _) => { ModalOverlay.Visibility = Visibility.Collapsed; BtnPdf_Click(null, null); };
        bBm.Click += (_, _) => ShowBookmarksModal();
        Grid.SetColumn(bRead, 0); Grid.SetColumn(bPdf, 1); Grid.SetColumn(bBm, 2);
        r0.Children.Add(bRead); r0.Children.Add(bPdf); r0.Children.Add(bBm); root.Children.Add(r0);
        var r1 = new Grid { Margin = new Thickness(0, 0, 0, 10) }; r1.ColumnDefinitions.Add(new ColumnDefinition()); r1.ColumnDefinitions.Add(new ColumnDefinition());
        var bEng = MakeBtn($"🌐 Search: {Engines[_engineIdx].Name}"); bEng.Margin = new Thickness(0, 0, 4, 0);
        var bClr = MakeBtn("🧹 Clear Cache"); bClr.Margin = new Thickness(4, 0, 0, 0);
        bEng.Click += (_, _) => { _engineIdx = (_engineIdx + 1) % Engines.Length; _db.SetPref("engine_idx", _engineIdx.ToString()); bEng.Content = $"🌐 Search: {Engines[_engineIdx].Name}"; ShowToast($"Search Engine: {Engines[_engineIdx].Name}"); };
        bClr.Click += async (_, _) => { if (GetCurWv()?.CoreWebView2 != null) await GetCurWv().CoreWebView2.Profile.ClearBrowsingDataAsync(CoreWebView2BrowsingDataKinds.CacheStorage | CoreWebView2BrowsingDataKinds.DiskCache); ModalOverlay.Visibility = Visibility.Collapsed; ShowToast("🧹 Cache cleared (History safe!)"); };
        Grid.SetColumn(bEng, 0); Grid.SetColumn(bClr, 1); r1.Children.Add(bEng); r1.Children.Add(bClr); root.Children.Add(r1);

        var r2 = new Grid { Margin = new Thickness(0, 0, 0, 10) }; r2.ColumnDefinitions.Add(new ColumnDefinition()); r2.ColumnDefinitions.Add(new ColumnDefinition());
        var bFind = MakeBtn("🔍 Find in Page"); bFind.Margin = new Thickness(0, 0, 4, 0);
        var bDark = MakeBtn(_dark ? "☀️ Light Mode" : "🌙 Dark Mode", _dark); bDark.Margin = new Thickness(4, 0, 0, 0);
        bFind.Click += (_, _) => { ModalOverlay.Visibility = Visibility.Collapsed; ToggleFindBar(); };
        bDark.Click += (_, _) => { _dark = !_dark; _db.SetPref("dark_mode", _dark ? "1" : "0"); ApplyTheme(); ShowMoreMenuModal(); };
        Grid.SetColumn(bFind, 0); Grid.SetColumn(bDark, 1); r2.Children.Add(bFind); r2.Children.Add(bDark); root.Children.Add(r2);

        var accPanel = new StackPanel { Orientation = Orientation.Horizontal, Margin = new Thickness(0, 4, 0, 14), HorizontalAlignment = HorizontalAlignment.Center };
        accPanel.Children.Add(new TextBlock { Text = "🎨 Theme Color:  ", Foreground = HexBrush(TextSec()), FontWeight = FontWeights.SemiBold, VerticalAlignment = VerticalAlignment.Center });
        for (int i = 0; i < Accents.Length; i++)
        {
            int idx = i;
            var dot = new Border { Width = 26, Height = 26, CornerRadius = new CornerRadius(13), Margin = new Thickness(4, 0, 4, 0), Cursor = Cursors.Hand, Background = GradBrush(Accents[i].A1, Accents[i].A2), BorderBrush = i == _accentIdx ? HexBrush(TextPri()) : Brushes.Transparent, BorderThickness = new Thickness(i == _accentIdx ? 2.5 : 0) };
            dot.MouseLeftButtonUp += (_, _) => { _accentIdx = idx; _db.SetPref("accent_idx", idx.ToString()); ApplyTheme(); ShowMoreMenuModal(); };
            accPanel.Children.Add(dot);
        }
        root.Children.Add(accPanel);
        var bUpd = MakeBtn("🔄 Check for PC Updates", true); bUpd.Height = 36;
        bUpd.Click += async (_, _) => { ModalOverlay.Visibility = Visibility.Collapsed; ShowToast("Checking for updates..."); await CheckForPcUpdateAsync(true); };
        root.Children.Add(bUpd); OpenModal(root, 440);
    }

    private static bool IsNewerVersion(string remote, string current)
    {
        var r = remote.TrimStart('v', 'V').Split('.').Select(x => int.TryParse(x, out var n) ? n : 0).ToArray();
        var c = current.TrimStart('v', 'V').Split('.').Select(x => int.TryParse(x, out var n) ? n : 0).ToArray();
        for (int i = 0; i < Math.Max(r.Length, c.Length); i++) { int rv = i < r.Length ? r[i] : 0, cv = i < c.Length ? c[i] : 0; if (rv > cv) return true; if (rv < cv) return false; }
        return false;
    }

    private async Task CheckForPcUpdateAsync(bool manual)
    {
        try
        {
            var json = await _http.GetStringAsync($"{VersionJsonUrl}?t={DateTimeOffset.UtcNow.ToUnixTimeMilliseconds()}");
            var node = JsonNode.Parse(json); var remote = node?["pcVersion"]?.ToString() ?? node?["tag"]?.ToString() ?? "";
            if (!string.IsNullOrEmpty(remote) && IsNewerVersion(remote, AppVersion)) ShowUpdateModal(remote);
            else if (manual) ShowToast($"✅ Latest version (v{AppVersion})!");
        } catch { if (manual) ShowToast("Update check failed"); }
    }

    private void ShowUpdateModal(string remoteVer)
    {
        var root = ModalHeader($"🚀 Update Available (v{remoteVer})");
        root.Children.Add(new TextBlock { Text = $"Naya version (v{remoteVer}) aa gaya hai! Update Now dabane par app khud download hokar restart ho jayega.", TextWrapping = TextWrapping.Wrap, Foreground = HexBrush(TextSec()), FontSize = 13, Margin = new Thickness(0, 0, 0, 16) });
        var btn = MakeBtn("⬇️ Update & Restart Now", true); btn.Height = 40;
        btn.Click += async (_, _) => { btn.IsEnabled = false; btn.Content = "Downloading update..."; await DownloadAndApplyPcUpdateAsync(btn); };
        root.Children.Add(btn); OpenModal(root, 430);
    }

    private async Task DownloadAndApplyPcUpdateAsync(Button statusBtn)
    {
        try
        {
            var bytes = await _http.GetByteArrayAsync($"{PcZipUrl}?t={DateTimeOffset.UtcNow.ToUnixTimeMilliseconds()}");
            var tmp = Path.Combine(Path.GetTempPath(), "tb_pc_upd"); if (Directory.Exists(tmp)) Directory.Delete(tmp, true); Directory.CreateDirectory(tmp);
            var zipPath = Path.Combine(tmp, "pc.zip"); await File.WriteAllBytesAsync(zipPath, bytes); ZipFile.ExtractToDirectory(zipPath, tmp, true);
            var newExe = Directory.GetFiles(tmp, "*.exe").FirstOrDefault(); var curExe = Environment.ProcessPath;
            if (!string.IsNullOrEmpty(newExe) && !string.IsNullOrEmpty(curExe))
            {
                Process.Start(new ProcessStartInfo("cmd.exe", $"/c timeout /t 2 /nobreak >nul & copy /Y \"{newExe}\" \"{curExe}\" & start \"\" \"{curExe}\"") { CreateNoWindow = true, UseShellExecute = false });
                Application.Current.Shutdown();
            }
        } catch (Exception ex) { statusBtn.IsEnabled = true; statusBtn.Content = "⬇️ Retry Update"; ShowToast($"Update error: {ex.Message}"); }
    }

    private void ShowAuthModal()
    {
        var root = ModalHeader(_fb.IsSignedIn ? "Account & Cloud Sync" : "Tasadduque's Browser");
        if (_fb.IsSignedIn)
        {
            root.Children.Add(new TextBlock { Text = $"Signed in as: {_fb.Email}", Foreground = HexBrush(TextSec()), FontSize = 13, Margin = new Thickness(0, 0, 0, 14) });
            var row = new StackPanel { Orientation = Orientation.Horizontal };
            var syncBtn = MakeBtn("🔄 Sync History & Bookmarks", true); syncBtn.Margin = new Thickness(0, 0, 8, 0);
            syncBtn.Click += async (_, _) => { await _fb.SyncFromCloudAsync(); RefreshHomeIfOpen(); ShowToast("✅ Cloud Synced!"); ModalOverlay.Visibility = Visibility.Collapsed; };
            var outBtn = MakeBtn("Sign Out", false, true); outBtn.Click += (_, _) => { _fb.SignOut(); UpdateAccountButton(); ShowAuthModal(); };
            row.Children.Add(syncBtn); row.Children.Add(outBtn); root.Children.Add(row); OpenModal(root, 440); return;
        }
        bool isSignUp = false; bool showPass = false;
        var tabRow = new Grid { Margin = new Thickness(0, 0, 0, 14) }; tabRow.ColumnDefinitions.Add(new ColumnDefinition()); tabRow.ColumnDefinitions.Add(new ColumnDefinition());
        var tIn = MakeBtn("Sign In", true); var tUp = MakeBtn("Create Account", false); Grid.SetColumn(tIn, 0); Grid.SetColumn(tUp, 1); tIn.Margin = new Thickness(0, 0, 4, 0); tUp.Margin = new Thickness(4, 0, 0, 0);
        tabRow.Children.Add(tIn); tabRow.Children.Add(tUp); root.Children.Add(tabRow);
        var tbEmail = new TextBox { Height = 36, Padding = new Thickness(10, 0, 10, 0), VerticalContentAlignment = VerticalAlignment.Center, Margin = new Thickness(0, 0, 0, 10), Background = HexBrush(CardBg()), Foreground = HexBrush(TextPri()), BorderBrush = HexBrush(BorderHex()) };
        root.Children.Add(new TextBlock { Text = "Email Address", Foreground = HexBrush(TextSec()), FontSize = 11, Margin = new Thickness(0, 0, 0, 4) }); root.Children.Add(tbEmail);
        root.Children.Add(new TextBlock { Text = "Password (min 6 characters)", Foreground = HexBrush(TextSec()), FontSize = 11, Margin = new Thickness(0, 0, 0, 4) });
        var passGrid = new Grid { Margin = new Thickness(0, 0, 0, 10) }; passGrid.ColumnDefinitions.Add(new ColumnDefinition()); passGrid.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
        var pb = new PasswordBox { Height = 36, Padding = new Thickness(10, 0, 10, 0), VerticalContentAlignment = VerticalAlignment.Center, Background = HexBrush(CardBg()), Foreground = HexBrush(TextPri()), BorderBrush = HexBrush(BorderHex()) };
        var tbPassVis = new TextBox { Height = 36, Padding = new Thickness(10, 0, 10, 0), VerticalContentAlignment = VerticalAlignment.Center, Visibility = Visibility.Collapsed, Background = HexBrush(CardBg()), Foreground = HexBrush(TextPri()), BorderBrush = HexBrush(BorderHex()) };
        var eyeBtn = MakeBtn("👁"); eyeBtn.Margin = new Thickness(6, 0, 0, 0); Grid.SetColumn(pb, 0); Grid.SetColumn(tbPassVis, 0); Grid.SetColumn(eyeBtn, 1);
        passGrid.Children.Add(pb); passGrid.Children.Add(tbPassVis); passGrid.Children.Add(eyeBtn); root.Children.Add(passGrid);
        var lblConfirm = new TextBlock { Text = "Confirm Password", Foreground = HexBrush(TextSec()), FontSize = 11, Margin = new Thickness(0, 0, 0, 4), Visibility = Visibility.Collapsed };
        var pbConf = new PasswordBox { Height = 36, Padding = new Thickness(10, 0, 10, 0), VerticalContentAlignment = VerticalAlignment.Center, Margin = new Thickness(0, 0, 0, 10), Visibility = Visibility.Collapsed, Background = HexBrush(CardBg()), Foreground = HexBrush(TextPri()), BorderBrush = HexBrush(BorderHex()) };
        root.Children.Add(lblConfirm); root.Children.Add(pbConf);
        var errTxt = new TextBlock { Foreground = HexBrush("#EF4444"), FontSize = 12, Margin = new Thickness(0, 0, 0, 8), TextWrapping = TextWrapping.Wrap, Visibility = Visibility.Collapsed }; root.Children.Add(errTxt);
        var submitBtn = MakeBtn("Sign In  →", true); submitBtn.Height = 38; submitBtn.FontSize = 13; root.Children.Add(submitBtn);
        var guestBtn = new Button { Content = "Continue as Guest (Local Mode)", Margin = new Thickness(0, 10, 0, 0), Style = (Style)FindResource("IconBtn"), Foreground = HexBrush(TextSec()), FontWeight = FontWeights.SemiBold, Padding = new Thickness(8) }; root.Children.Add(guestBtn);
        void SyncMode() { tIn.Background = !isSignUp ? GradBrush(Acc1(), Acc2()) : HexBrush(_dark ? "#252F47" : "#E2E8F0"); tIn.Foreground = !isSignUp ? Brushes.White : HexBrush(TextPri()); tUp.Background = isSignUp ? GradBrush(Acc1(), Acc2()) : HexBrush(_dark ? "#252F47" : "#E2E8F0"); tUp.Foreground = isSignUp ? Brushes.White : HexBrush(TextPri()); lblConfirm.Visibility = pbConf.Visibility = isSignUp ? Visibility.Visible : Visibility.Collapsed; submitBtn.Content = isSignUp ? "Create Account  →" : "Sign In  →"; errTxt.Visibility = Visibility.Collapsed; }
        tIn.Click += (_, _) => { isSignUp = false; SyncMode(); }; tUp.Click += (_, _) => { isSignUp = true; SyncMode(); };
        eyeBtn.Click += (_, _) => { showPass = !showPass; if (showPass) { tbPassVis.Text = pb.Password; pb.Visibility = Visibility.Collapsed; tbPassVis.Visibility = Visibility.Visible; } else { pb.Password = tbPassVis.Text; tbPassVis.Visibility = Visibility.Collapsed; pb.Visibility = Visibility.Visible; } };
        guestBtn.Click += (_, _) => { _db.SetPref("guest_mode", "1"); UpdateAccountButton(); ModalOverlay.Visibility = Visibility.Collapsed; ShowToast("Guest Local Mode ON"); };
        submitBtn.Click += async (_, _) => {
            var em = tbEmail.Text.Trim(); var pw = showPass ? tbPassVis.Text : pb.Password;
            if (string.IsNullOrEmpty(em) || !em.Contains("@") || pw.Length < 6) { errTxt.Text = "Enter valid email and password (min 6 chars)"; errTxt.Visibility = Visibility.Visible; return; }
            if (isSignUp && pw != pbConf.Password) { errTxt.Text = "Passwords do not match!"; errTxt.Visibility = Visibility.Visible; return; }
            submitBtn.IsEnabled = false; var (ok, err) = await _fb.SignInOrUpAsync(em, pw, isSignUp); submitBtn.IsEnabled = true;
            if (!ok) { errTxt.Text = err; errTxt.Visibility = Visibility.Visible; return; }
            UpdateAccountButton(); ModalOverlay.Visibility = Visibility.Collapsed; ShowToast($"✅ Synced with {_fb.Email}"); await _fb.SyncFromCloudAsync(); RefreshHomeIfOpen();
        }; OpenModal(root, 430);
    }

    private void ShowHistoryModal()
    {
        var root = ModalHeader("Permanent History (Cannot Delete)");
        var searchBox = new TextBox { Height = 34, Padding = new Thickness(10, 0, 10, 0), VerticalContentAlignment = VerticalAlignment.Center, Margin = new Thickness(0, 0, 0, 10), Background = HexBrush(CardBg()), Foreground = HexBrush(TextPri()), BorderBrush = HexBrush(BorderHex()) };
        root.Children.Add(searchBox); var listPanel = new StackPanel(); root.Children.Add(new ScrollViewer { Height = 400, Content = listPanel });
        var all = _db.GetAllHistory();
        void Render(string q) {
            listPanel.Children.Clear();
            foreach (var h in all.Where(x => string.IsNullOrEmpty(q) || x.Title.Contains(q, StringComparison.OrdinalIgnoreCase) || x.Url.Contains(q, StringComparison.OrdinalIgnoreCase)).Take(80)) {
                var card = new Border { Background = HexBrush(CardBg()), BorderBrush = HexBrush(BorderHex()), BorderThickness = new Thickness(1), CornerRadius = new CornerRadius(12), Padding = new Thickness(12), Margin = new Thickness(0, 0, 0, 8) };
                var g = new Grid(); g.ColumnDefinitions.Add(new ColumnDefinition()); g.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
                var info = new StackPanel(); info.Children.Add(new TextBlock { Text = h.Title, Foreground = HexBrush(TextPri()), FontWeight = FontWeights.Bold, FontSize = 13, TextTrimming = TextTrimming.CharacterEllipsis }); info.Children.Add(new TextBlock { Text = $"{h.Url}  •  {h.Time}", Foreground = HexBrush(TextSec()), FontSize = 11, TextTrimming = TextTrimming.CharacterEllipsis });
                var acts = new StackPanel { Orientation = Orientation.Horizontal, VerticalAlignment = VerticalAlignment.Center, Margin = new Thickness(8, 0, 0, 0) };
                var bOpen = MakeBtn("Open", true); bOpen.Margin = new Thickness(0, 0, 4, 0); bOpen.Click += (_, _) => { GetCurWv()?.CoreWebView2?.Navigate(h.Url); ModalOverlay.Visibility = Visibility.Collapsed; };
                var bTab = MakeBtn("+ Tab"); bTab.Click += (_, _) => { _ = CreateNewTabAsync(h.Url); ModalOverlay.Visibility = Visibility.Collapsed; };
                acts.Children.Add(bOpen); acts.Children.Add(bTab); Grid.SetColumn(info, 0); Grid.SetColumn(acts, 1); g.Children.Add(info); g.Children.Add(acts); card.Child = g; listPanel.Children.Add(card);
            }
        }
        searchBox.TextChanged += (_, _) => Render(searchBox.Text.Trim()); Render(""); OpenModal(root, 580);
    }

    private void ShowBookmarksModal()
    {
        var root = ModalHeader("Saved Bookmarks"); var listPanel = new StackPanel(); root.Children.Add(new ScrollViewer { Height = 400, Content = listPanel });
        void Render() {
            listPanel.Children.Clear();
            foreach (var b in _db.GetAllBookmarks()) {
                var card = new Border { Background = HexBrush(CardBg()), BorderBrush = HexBrush(BorderHex()), BorderThickness = new Thickness(1), CornerRadius = new CornerRadius(12), Padding = new Thickness(12), Margin = new Thickness(0, 0, 0, 8) };
                var g = new Grid(); g.ColumnDefinitions.Add(new ColumnDefinition()); g.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
                var info = new StackPanel(); info.Children.Add(new TextBlock { Text = b.Title, Foreground = HexBrush(TextPri()), FontWeight = FontWeights.Bold, FontSize = 13, TextTrimming = TextTrimming.CharacterEllipsis }); info.Children.Add(new TextBlock { Text = b.Url, Foreground = HexBrush(Acc1()), FontSize = 11, TextTrimming = TextTrimming.CharacterEllipsis });
                var acts = new StackPanel { Orientation = Orientation.Horizontal, VerticalAlignment = VerticalAlignment.Center, Margin = new Thickness(8, 0, 0, 0) };
                var bOpen = MakeBtn("Open", true); bOpen.Margin = new Thickness(0, 0, 4, 0); bOpen.Click += (_, _) => { GetCurWv()?.CoreWebView2?.Navigate(b.Url); ModalOverlay.Visibility = Visibility.Collapsed; };
                var bDel = MakeBtn("✕", false, true); bDel.Click += (_, _) => { _db.RemoveBookmark(b.Url); Render(); UpdateNavState(); RefreshHomeIfOpen(); };
                acts.Children.Add(bOpen); acts.Children.Add(bDel); Grid.SetColumn(info, 0); Grid.SetColumn(acts, 1); g.Children.Add(info); g.Children.Add(acts); card.Child = g; listPanel.Children.Add(card);
            }
        }
        Render(); OpenModal(root, 560);
    }

    private void ShowDownloadsModal()
    {
        var root = ModalHeader("Downloads"); var listPanel = new StackPanel(); root.Children.Add(new ScrollViewer { Height = 400, Content = listPanel });
        void Render() {
            listPanel.Children.Clear();
            foreach (var d in _db.GetAllDownloads()) {
                var card = new Border { Background = HexBrush(CardBg()), BorderBrush = HexBrush(BorderHex()), BorderThickness = new Thickness(1), CornerRadius = new CornerRadius(12), Padding = new Thickness(12), Margin = new Thickness(0, 0, 0, 8) };
                var g = new Grid(); g.ColumnDefinitions.Add(new ColumnDefinition()); g.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
                var info = new StackPanel(); info.Children.Add(new TextBlock { Text = d.FileName, Foreground = HexBrush(TextPri()), FontWeight = FontWeights.Bold, FontSize = 13, TextTrimming = TextTrimming.CharacterEllipsis }); info.Children.Add(new TextBlock { Text = d.Time, Foreground = HexBrush(TextSec()), FontSize = 11 });
                var acts = new StackPanel { Orientation = Orientation.Horizontal, VerticalAlignment = VerticalAlignment.Center, Margin = new Thickness(8, 0, 0, 0) };
                var bOpen = MakeBtn("Open", true); bOpen.Margin = new Thickness(0, 0, 4, 0); bOpen.Click += (_, _) => { try { Process.Start(new ProcessStartInfo(d.FilePath) { UseShellExecute = true }); } catch { } };
                var bDir = MakeBtn("Folder"); bDir.Margin = new Thickness(0, 0, 4, 0); bDir.Click += (_, _) => { try { Process.Start("explorer.exe", $"/select,\"{d.FilePath}\""); } catch { } };
                var bDel = MakeBtn("✕", false, true); bDel.Click += (_, _) => { _db.RemoveDownload(d.Id); Render(); };
                acts.Children.Add(bOpen); acts.Children.Add(bDir); acts.Children.Add(bDel); Grid.SetColumn(info, 0); Grid.SetColumn(acts, 1); g.Children.Add(info); g.Children.Add(acts); card.Child = g; listPanel.Children.Add(card);
            }
        }
        Render(); OpenModal(root, 580);
    }

    private async Task OpenReaderModalAsync()
    {
        var wv = GetCurWv(); if (wv?.CoreWebView2 == null || (wv.Source?.ToString() ?? "").StartsWith(HomeUrl)) { ShowToast("Open an article first"); return; }
        var js = "(function(){var r=document.querySelector('article')||document.querySelector('main')||document.body;var b=r.querySelectorAll('h1,h2,h3,p,li');var o=[];for(var i=0;i<b.length;i++){if(b[i].closest('nav,header,footer,aside'))continue;var t=(b[i].innerText||'').trim();if(t.length>20||b[i].tagName.indexOf('H')===0)o.push(t);}return JSON.stringify({title:document.title||'',text:o.join('\\n\\n')});})();";
        var raw = await wv.CoreWebView2.ExecuteScriptAsync(js);
        try {
            var json = System.Text.Json.JsonSerializer.Deserialize<string>(raw); var node = JsonNode.Parse(json);
            var root = ModalHeader("📖 Reader Mode");
            var body = new TextBox { Text = (node?["title"]?.ToString() + "\n\n" + node?["text"]?.ToString()), IsReadOnly = true, TextWrapping = TextWrapping.Wrap, BorderThickness = new Thickness(0), Background = HexBrush(_dark ? "#0B0F19" : "#F4ECD8"), Foreground = HexBrush(_dark ? "#E2E8F0" : "#3B2F2F"), FontSize = 15, Padding = new Thickness(16), Height = 440, VerticalScrollBarVisibility = ScrollBarVisibility.Auto };
            root.Children.Add(body); OpenModal(root, 680);
        } catch { ShowToast("Reader Mode unavailable for this page"); }
    }
}