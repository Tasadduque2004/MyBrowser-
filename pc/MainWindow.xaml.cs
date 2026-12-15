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
    private static readonly string AppVersion = typeof(MainWindow).Assembly.GetName().Version is Version v ? (v.Build > 0 ? $"{v.Major}.{v.Minor}.{v.Build}" : $"{v.Major}.{v.Minor}") : "5.8";
    private static readonly int AppBuild = typeof(MainWindow).Assembly.GetName().Version?.Revision ?? 0;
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
        ("Vermilion", "#E8502A", "#F97316"), ("Obsidian", "#18181B", "#52525B"),
        ("Forest", "#15803D", "#10B981"), ("Cobalt", "#1D4ED8", "#3B82F6"),
        ("Amber", "#B45309", "#F59E0B"), ("Royal", "#6D28D9", "#A855F7"),
        ("Crimson", "#BE123C", "#F43F5E"), ("Teal", "#0F766E", "#14B8A6")
    };
    private static readonly (string Name, string Url)[] Engines = {
        ("Google", "https://www.google.com/search?q="),
        ("DuckDuckGo", "https://duckduckgo.com/?q="),
        ("Bing", "https://www.bing.com/search?q="),
        ("Brave", "https://search.brave.com/search?q=")
    };

    private record SuggestItem(string Text, string Url, bool IsHistory);
    private record NewsRow(string Title, string Url, string Source, string Img, long PubMs = 0);
    private record PinSite(string Name, string Url);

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
    private int _accentIdx;
    private int _engineIdx;
    private int _blockedAds;
    private string _newsCat = "top";
    private string _lastNewsCat = "";
    private DateTime _lastNewsFetch = DateTime.MinValue;
    private bool _suppressUrlChange;
    private string _lastSuggestQ = ""; private int _toastSeq;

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
        ModalOverlay.IsVisibleChanged += (_, _) => { WebHost.Visibility = ModalOverlay.IsVisible ? Visibility.Collapsed : Visibility.Visible; if (ModalOverlay.IsVisible) SuggestPopup.IsOpen = false; };
        Deactivated += (_, _) => { SuggestPopup.IsOpen = false; ToastPopup.IsOpen = false; };
        LocationChanged += (_, _) => { SuggestPopup.IsOpen = false; ToastPopup.IsOpen = false; };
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
        else if (e.Key == Key.Escape) { ModalOverlay.Visibility = Visibility.Collapsed; SuggestPopup.IsOpen = false; }
    }

    private void BtnMin_Click(object s, RoutedEventArgs e) => WindowState = WindowState.Minimized;
    private void BtnMax_Click(object s, RoutedEventArgs e) => WindowState = WindowState == WindowState.Maximized ? WindowState.Normal : WindowState.Maximized;
    private void BtnCloseWin_Click(object s, RoutedEventArgs e) => Close();


    private static Brush HexBrush(string hex) => new SolidColorBrush((Color)ColorConverter.ConvertFromString(hex));
    private static LinearGradientBrush GradBrush(string h1, string h2) => new(
        (Color)ColorConverter.ConvertFromString(h1), (Color)ColorConverter.ConvertFromString(h2), new Point(0, 0), new Point(1, 1));
    private string BgMain() => _dark ? "#0D0D0F" : "#F6F5F0";
    private string Surface() => _dark ? "#17171A" : "#FFFFFF";
    private string CardBg() => _dark ? "#1E1E22" : "#FFFFFF";
    private string BorderHex() => _dark ? "#2C2C32" : "#E5E2DC";
    private string TextPri() => _dark ? "#F5F4F0" : "#141413";
    private string TextSec() => _dark ? "#9C9A93" : "#6B6963";
    private string Acc1() => Accents[_accentIdx].A1;
    private string Acc2() => Accents[_accentIdx].A2;

    private void ApplyTheme()
    {
        RootGrid.Background = HexBrush(BgMain());
        TabStripBar.Background = HexBrush(_dark ? "#09090B" : "#EAE7E0");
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
        var seq = ++_toastSeq;
        TxtToast.Text = msg; ToastPopup.IsOpen = true;
        _ = Task.Delay(2600).ContinueWith(_ => Dispatcher.Invoke(() => { if (_toastSeq == seq) ToastPopup.IsOpen = false; }));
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

        wv.GotFocus += (_, _) => SuggestPopup.IsOpen = false;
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
            else if (msg == "edit_quick") { ShowManageQuickAccessModal(); }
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
            else { e.Handled = true; _ = Dispatcher.InvokeAsync(async () => await CreateNewTabAsync(e.Uri)); }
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
        var cutoff = DateTimeOffset.UtcNow.AddHours(-48);
        try
        {
            var xml = await _http.GetStringAsync(feedUrl);
            var doc = XDocument.Parse(xml);
            var rx = new Regex("src=[\"'](https?://[^\"']+)[\"']", RegexOptions.IgnoreCase);
            foreach (var it in doc.Descendants("item"))
            {
                if (list.Count >= 20) break;
                var pubStr = (it.Element("pubDate")?.Value ?? it.Elements().FirstOrDefault(x => x.Name.LocalName == "date" || x.Name.LocalName == "updated")?.Value ?? "").Trim();
                long pubMs = 0;
                if (!string.IsNullOrEmpty(pubStr) && DateTimeOffset.TryParse(pubStr, out var dt))
                {
                    if (dt < cutoff) continue;
                    pubMs = dt.ToUnixTimeMilliseconds();
                }
                var title = Regex.Replace((it.Element("title")?.Value ?? "").Trim(), "<[^>]*>", "");
                var link = (it.Element("link")?.Value ?? "").Trim();
                var src = (it.Element("source")?.Value ?? defSource).Trim(); if (string.IsNullOrEmpty(src)) src = defSource;
                var img = it.Element("enclosure")?.Attribute("url")?.Value ?? it.Elements().FirstOrDefault(x => x.Name.LocalName == "thumbnail" || x.Name.LocalName == "content")?.Attribute("url")?.Value ?? it.Elements().FirstOrDefault(x => x.Name.LocalName == "fullimage" || x.Name.LocalName == "StoryImage")?.Value ?? "";
                if (string.IsNullOrEmpty(img)) { var mt = rx.Match(it.Element("description")?.Value ?? ""); if (mt.Success) img = mt.Groups[1].Value; }
                img = img.Replace("http://", "https://").Trim();
                if (!string.IsNullOrWhiteSpace(title) && link.StartsWith("http") && img.StartsWith("http") && !img.Contains("1x1") && !img.Contains("pixel"))
                    list.Add(new NewsRow(title, link, src, img, pubMs));
            }
        } catch { }
        return list.OrderByDescending(x => x.PubMs).Take(9).ToList();
    }

    private async Task FetchDiscoverNewsAsync(WebView2 targetWv, bool force = false)
    {
        if (!force && _cachedNews.Count > 0 && _lastNewsCat == _newsCat && (DateTime.UtcNow - _lastNewsFetch).TotalMinutes < 5) return;
        var cat = _newsCat;
        var feeds = cat switch {
            "tech" => new[] {
                ("https://timesofindia.indiatimes.com/rssfeeds/66949542.cms", "TOI Tech"),
                ("https://feeds.feedburner.com/gadgets360-latest", "Gadgets 360"),
                ("https://indianexpress.com/section/technology/feed/", "Indian Express"),
                ("https://www.thehindu.com/sci-tech/technology/feeder/default.rss", "The Hindu"),
                ("https://www.hindustantimes.com/feeds/rss/technology/rssfeed.xml", "HT Tech"),
                ("https://feeds.bbci.co.uk/news/technology/rss.xml", "BBC Tech")
            },
            "sports" => new[] {
                ("https://timesofindia.indiatimes.com/rssfeeds/4719148.cms", "TOI Sports"),
                ("https://feeds.feedburner.com/ndtvsports-latest", "NDTV Sports"),
                ("https://www.hindustantimes.com/feeds/rss/cricket/rssfeed.xml", "HT Cricket"),
                ("https://indianexpress.com/section/sports/feed/", "Indian Express"),
                ("https://www.thehindu.com/sport/feeder/default.rss", "The Hindu"),
                ("https://feeds.bbci.co.uk/sport/rss.xml", "BBC Sport")
            },
            "business" => new[] {
                ("https://timesofindia.indiatimes.com/rssfeeds/1898055.cms", "TOI Business"),
                ("https://www.livemint.com/rss/markets", "LiveMint"),
                ("https://feeds.feedburner.com/ndtvprofit-latest", "NDTV Profit"),
                ("https://indianexpress.com/section/business/feed/", "Indian Express"),
                ("https://www.thehindu.com/business/feeder/default.rss", "The Hindu"),
                ("https://feeds.bbci.co.uk/news/business/rss.xml", "BBC Business")
            },
            _ => new[] {
                ("https://timesofindia.indiatimes.com/rssfeedstopstories.cms", "Times of India"),
                ("https://feeds.feedburner.com/ndtvnews-top-stories", "NDTV"),
                ("https://www.hindustantimes.com/feeds/rss/india-news/rssfeed.xml", "Hindustan Times"),
                ("https://www.thehindu.com/feeder/default.rss", "The Hindu"),
                ("https://indianexpress.com/feed/", "Indian Express"),
                ("https://feeds.bbci.co.uk/news/world/rss.xml", "BBC World")
            }
        };
        var buckets = await Task.WhenAll(feeds.Select(f => ParseRssFeedAsync(f.Item1, f.Item2)));
        var merged = new List<NewsRow>();
        var seen = new HashSet<string>();
        for (int round = 0; round < 9 && merged.Count < 14; round++)
        {
            foreach (var b in buckets)
            {
                if (round < b.Count)
                {
                    var item = b[round];
                    var key = item.Title.ToLowerInvariant();
                    if (key.Length > 40) key = key[..40];
                    if (seen.Add(key)) merged.Add(item);
                }
                if (merged.Count >= 14) break;
            }
        }
        merged = merged.OrderByDescending(x => x.PubMs).Take(18).ToList();
        if (merged.Count > 0)
        {
            _cachedNews.Clear(); _cachedNews.AddRange(merged); _lastNewsFetch = DateTime.UtcNow; _lastNewsCat = cat;
            if ((targetWv.Source?.ToString() ?? "").StartsWith(HomeUrl) && _discoverOn)
                await targetWv.CoreWebView2.ExecuteScriptAsync($"if(window.renderNews) renderNews({System.Text.Json.JsonSerializer.Serialize(_cachedNews)});");
        }
    }

    private string BuildHomeHtml()
    {
        var bg = BgMain(); var card = Surface(); var br = BorderHex(); var tx = TextPri(); var sub = TextSec(); var a1 = Acc1();
        var glass = _dark ? "rgba(22,22,28,0.68)" : "rgba(255,255,255,0.74)";
        var glassStrong = _dark ? "rgba(26,26,34,0.84)" : "rgba(255,255,255,0.90)";
        var dot = _dark ? "rgba(255,255,255,0.08)" : "rgba(20,20,19,0.09)";
        int.TryParse(_db.GetPref("home_wall"), out var hWall);
        var wallCss = (hWall % 6) switch {
            1 => $"background-image:linear-gradient(150deg, {a1}4D 0%, rgba(236,72,153,0.28) 50%, rgba(139,92,246,0.30) 100%);background-attachment:fixed;",
            2 => "background-image:radial-gradient(circle at 15% 12%, rgba(16,185,129,0.38) 0%, transparent 50%), radial-gradient(circle at 85% 80%, rgba(14,165,233,0.35) 0%, transparent 52%);background-attachment:fixed;",
            3 => $"background-image:linear-gradient(to right, {dot} 1px, transparent 1px), linear-gradient(to bottom, {dot} 1px, transparent 1px), radial-gradient(circle at 50% 0%, {a1}42 0%, transparent 58%);background-size:26px 26px, 26px 26px, 100% 100%;background-attachment:fixed;",
            4 => $"background-image:radial-gradient({dot} 1.2px,transparent 1.2px);background-size:22px 22px;",
            5 => "background-image:none;",
            _ => $"background-image:radial-gradient(circle at 12% 8%, {a1}55 0%, transparent 50%), radial-gradient(circle at 88% 22%, rgba(99,102,241,0.38) 0%, transparent 48%), radial-gradient(circle at 50% 95%, rgba(236,72,153,0.25) 0%, transparent 55%);background-attachment:fixed;"
        };

        string MakeTile(string name, string url)
        {
            var host = Uri.TryCreate(url, UriKind.Absolute, out var u) ? u.Host : "google.com";
            var fav = $"https://www.google.com/s2/favicons?domain={Esc(host)}&sz=128";
            var ltr = Esc((name.Length > 0 ? name[0].ToString() : "W").ToUpper());
            return $"<a class='etile' href='{Esc(url)}'><div class='eico'><img src='{fav}' onload=\"if(this.dataset.s!=='1'&&this.naturalWidth<=16){{this.dataset.s='1';this.src='https://{Esc(host)}/favicon.ico';}}\" onerror=\"if(this.dataset.s!=='2'){{this.dataset.s='2';this.src='https://icons.duckduckgo.com/ip3/{Esc(host)}.ico';}}else{{this.style.display='none';this.nextElementSibling.style.display='flex';}}\"/><div class='fb' style='display:none;background:{a1}'>{ltr}</div></div><span>{Esc(name)}</span></a>";
        }
        var topHtml = string.Join("", GetPinnedSites().Select(s => MakeTile(s.Name, s.Url)));
        var bms = _db.GetAllBookmarks();
        var bmHtml = bms.Count == 0 ? "" : "<div class='sec-hd'><span>BOOKMARKS</span></div><div class='rail'>" + string.Join("", bms.Take(8).Select(b => MakeTile(b.Title, b.Url))) + "</div>";
        string Tab(string id, string lbl) => $"<button class='ctab{(_newsCat == id ? " active" : "")}' onclick=\"selCat('{id}',this)\">{lbl}</button>";
        var discHtml = _discoverOn
            ? $"<div class='sec-hd'><span>DISCOVER FEED</span><button class='mini-btn' onclick=\"chrome.webview.postMessage('toggle_discover')\">HIDE</button></div><div class='ctabs'>{Tab("top","Top")}{Tab("tech","Tech")}{Tab("sports","Sports")}{Tab("business","Business")}</div><div id='news' class='nlist'><div class='nload'>Loading stories...</div></div>"
            : "<div class='doff'><span>DISCOVER FEED HIDDEN</span><button class='mini-btn' onclick=\"chrome.webview.postMessage('toggle_discover')\">SHOW</button></div>";
        var initNews = _discoverOn ? System.Text.Json.JsonSerializer.Serialize(_cachedNews) : "[]";

        return $@"<!DOCTYPE html><html><head><style>
            *{{box-sizing:border-box;font-family:'Segoe UI',sans-serif}}
            body{{margin:0;padding:24px 36px 48px;min-height:100vh;background-color:{bg};{wallCss}color:{tx}}}
            .main{{width:100%;max-width:1180px;margin:0 auto}}
            .ed-head{{display:flex;justify-content:space-between;align-items:center;padding:20px 24px;border-radius:22px;background:{glass};backdrop-filter:blur(16px);border:1px solid {br};margin-bottom:18px;box-shadow:0 10px 28px rgba(0,0,0,0.06)}}
            .kicker{{font-size:10.5px;font-weight:800;letter-spacing:1.5px;text-transform:uppercase;color:{a1};margin-bottom:4px}}
            .clk{{font-size:44px;font-weight:300;letter-spacing:-1.5px;line-height:1}}
            .dt{{font-size:12px;font-weight:700;letter-spacing:.7px;text-transform:uppercase;color:{sub};margin-top:6px}}
            .acts{{display:flex;gap:8px;align-items:center}}
            .ed-pill{{background:{card};border:1px solid {br};color:{tx};padding:7px 13px;border-radius:8px;font-size:11.5px;font-weight:700;cursor:pointer}}
            .sbox{{width:100%;display:flex;background:{glassStrong};backdrop-filter:blur(16px);border:1.5px solid {br};border-radius:99px;padding:6px 6px 6px 20px;margin-bottom:24px;box-shadow:0 8px 24px rgba(0,0,0,0.06)}}
            .sbox:focus-within{{border-color:{a1}}}
            .sbox input{{flex:1;border:none;outline:none;background:transparent;color:{tx};font-size:15px}}
            .sbox input::placeholder{{color:{sub}}}
            .sbox button{{border:none;border-radius:99px;background:{a1};color:#fff;font-weight:800;padding:10px 24px;cursor:pointer;font-size:12.5px;letter-spacing:.4px}}
            .sec-hd{{display:flex;justify-content:space-between;align-items:center;margin-bottom:10px}}
            .sec-hd span{{font-size:11px;font-weight:800;color:{sub};letter-spacing:1.2px}}
            .mini-btn{{border:1px solid {br};background:{card};color:{sub};font-size:10.5px;font-weight:800;letter-spacing:.6px;padding:4px 11px;border-radius:6px;cursor:pointer}}
            .rail{{display:grid;grid-template-columns:repeat(8,minmax(0,1fr));gap:14px;padding:18px 20px;border-radius:22px;background:{glass};backdrop-filter:blur(16px);border:1px solid {br};margin-bottom:26px}}
            .etile{{position:relative;z-index:2;cursor:pointer;text-decoration:none;color:{tx};display:flex;flex-direction:column;align-items:center;gap:6px;font-size:11px;font-weight:600;transition:transform .15s}}
            .etile:hover{{transform:translateY(-3px)}}
            .eico{{width:48px;height:48px;border-radius:14px;background:{card};border:1px solid {br};display:flex;align-items:center;justify-content:center;overflow:hidden}}
            .eico img{{width:30px;height:30px;padding:3px;border-radius:9px;background:rgba(255,255,255,0.92);object-fit:contain}}
            .fb{{width:48px;height:48px;align-items:center;justify-content:center;color:#fff;font-weight:800;font-size:17px}}
            .etile span{{max-width:100%;overflow:hidden;text-overflow:ellipsis;white-space:nowrap}}
            .ctabs{{display:flex;gap:22px;border-bottom:1px solid {br};margin-bottom:16px}}
            .ctab{{background:transparent;border:none;border-bottom:2px solid transparent;padding:0 2px 9px;font-size:13px;font-weight:700;color:{sub};cursor:pointer}}
            .ctab.active{{color:{tx};border-bottom-color:{a1}}}
            .nlist{{display:grid;grid-template-columns:repeat(3,minmax(0,1fr));gap:16px}}@media (max-width:900px){{.nlist{{grid-template-columns:1fr 1fr}}}}
            .hero-n{{grid-column:1/-1;position:relative;z-index:2;cursor:pointer;border-radius:14px;overflow:hidden;height:260px;display:block;text-decoration:none;border:1px solid {br}}}
            .hero-n img{{width:100%;height:100%;object-fit:cover;display:block}}
            .hero-ov{{position:absolute;inset:0;background:linear-gradient(to top,rgba(10,10,12,0.92) 12%,rgba(10,10,12,0.16) 65%,transparent);display:flex;flex-direction:column;justify-content:flex-end;padding:20px}}
            .hero-src{{font-size:10.5px;font-weight:800;letter-spacing:.8px;text-transform:uppercase;color:{a1};margin-bottom:5px}}
            .hero-h{{color:#fff;font-size:19px;font-weight:700;line-height:1.32}}
            .ncard{{position:relative;z-index:2;cursor:pointer;background:{card};border:1px solid {br};border-radius:14px;overflow:hidden;text-decoration:none;color:{tx};display:flex;flex-direction:column;transition:border-color .15s}}
            .ncard:hover{{border-color:{a1}}}
            .nthumb{{width:100%;height:150px;object-fit:cover}}
            .nb{{padding:12px}} .nsrc{{font-size:10px;font-weight:800;text-transform:uppercase;letter-spacing:.6px;color:{a1};margin-bottom:5px;display:block}}
            .nh{{font-size:13px;font-weight:700;line-height:1.4}}
            .nload{{grid-column:1/-1;text-align:center;padding:22px;font-size:12.5px;color:{sub};border:1px dashed {br};border-radius:12px}}
            .doff{{display:flex;justify-content:space-between;align-items:center;background:{card};border:1px solid {br};border-radius:12px;padding:12px 16px;font-size:11.5px;font-weight:700;color:{sub}}}
        </style></head><body>
            <div class='main'>
                <div class='ed-head'>
                    <div><div class='kicker'>TASADDUQUE'S BROWSER &bull; PC v{AppVersion}</div><div id='clk' class='clk'>--:--</div><div id='dt' class='dt'>TODAY</div></div>
                    <div class='acts'><div class='ed-pill'>SHIELD &bull; {_blockedAds}</div><button class='ed-pill' onclick=""chrome.webview.postMessage('open_notes')"">📝 NOTES</button></div>
                </div>
                <form class='sbox' onsubmit='go(event)'><input id='q' placeholder='Search {Engines[_engineIdx].Name} or enter URL...' autofocus><button type='submit'>GO</button></form>
                <div class='sec-hd'><span>TOP SITES</span><button class='mini-btn' onclick=""chrome.webview.postMessage('edit_quick')"">✎ EDIT</button></div>
                <div class='rail'>{topHtml}</div>{bmHtml}{discHtml}
            </div>
            <script>
                function clk(){{var d=new Date();document.getElementById('clk').innerText=d.toLocaleTimeString([],{{hour:'2-digit',minute:'2-digit',hour12:false}});document.getElementById('dt').innerText=d.toLocaleDateString([],{{weekday:'long',month:'short',day:'numeric'}});}}
                clk(); setInterval(clk, 15000);
                function go(e){{e.preventDefault();var v=document.getElementById('q').value.trim();if(!v)return;if(v.indexOf(' ')===-1&&(v.indexOf('http://')===0||v.indexOf('https://')===0))location.href=v;else if(v.indexOf(' ')===-1&&v.indexOf('.')>0)location.href='https://'+v;else location.href='{Engines[_engineIdx].Url}'+encodeURIComponent(v);}}
                function selCat(c,el){{document.querySelectorAll('.ctab').forEach(x=>x.classList.remove('active'));el.classList.add('active');var b=document.getElementById('news');if(b)b.innerHTML='<div class=""nload"">Loading stories...</div>';chrome.webview.postMessage('cat:'+c);}}
                function esc(t){{var d=document.createElement('div');d.textContent=t;return d.innerHTML;}}
                window.renderNews=function(arr){{var box=document.getElementById('news');if(!box)return;if(!arr||!arr.length){{box.innerHTML='<div class=""nload"">No stories right now.</div>';return;}}box.innerHTML=arr.map(function(n,i){{var u=n.Url.replace(/""/g,'&quot;'),im=n.Img.replace(/""/g,'&quot;');if(i===0)return '<a class=""hero-n"" href=""'+u+'""><img src=""'+im+'""/><div class=""hero-ov""><div class=""hero-src"">FEATURED &bull; '+esc(n.Source)+'</div><div class=""hero-h"">'+esc(n.Title)+'</div></div></a>';return '<a class=""ncard"" href=""'+u+'""><img class=""nthumb"" src=""'+im+'""/><div class=""nb""><span class=""nsrc"">'+esc(n.Source)+'</span><div class=""nh"">'+esc(n.Title)+'</div></div></a>';}}).join('');}};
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

    private void TxtUrl_KeyDown(object s, KeyEventArgs e) { if (e.Key == Key.Enter) { SuggestPopup.IsOpen = false; LoadUrlOrSearch(TxtUrl.Text.Trim()); GetCurWv()?.Focus(); } }
    private void TxtUrl_GotFocus(object s, RoutedEventArgs e)
    {
        var cur = GetCurWv()?.Source?.ToString() ?? ""; _suppressUrlChange = true;
        TxtUrl.Text = cur.StartsWith(HomeUrl) ? "" : (ExtractGoogleQuery(cur) ?? cur);
        TxtUrl.SelectAll(); _suppressUrlChange = false; _ = UpdateSuggestionsAsync("");
    }
    private void TxtUrl_LostFocus(object s, RoutedEventArgs e)
    {
        _ = Task.Delay(180).ContinueWith(_ => Dispatcher.Invoke(() => {
            if (!TxtUrl.IsFocused) { SuggestPopup.IsOpen = false; _suppressUrlChange = true; TxtUrl.Text = GetDisplayUrl(GetCurWv()?.Source?.ToString()); _suppressUrlChange = false; }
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
        SuggestPopup.IsOpen = TxtUrl.IsFocused && items.Count > 0;
    }

    private void LstSuggest_Click(object s, MouseButtonEventArgs e)
    {
        if (LstSuggest.SelectedItem is TextBlock tb && tb.Tag is SuggestItem it)
        {
            SuggestPopup.IsOpen = false;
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
        var root = ModalHeader($"Menu • v{AppVersion}");

        var topStrip = new Grid { Margin = new Thickness(0, 0, 0, 12) };
        for (int i = 0; i < 4; i++) topStrip.ColumnDefinitions.Add(new ColumnDefinition());
        var bStar = MakeBtn("⭐ Save"); bStar.Margin = new Thickness(0, 0, 4, 0);
        var bDl = MakeBtn("⬇️ Downloads"); bDl.Margin = new Thickness(3, 0, 3, 0);
        var bNote = MakeBtn("📝 Notes"); bNote.Margin = new Thickness(3, 0, 3, 0);
        var bPdf = MakeBtn("🖨️ PDF"); bPdf.Margin = new Thickness(4, 0, 0, 0);
        bStar.Click += (_, _) => { ModalOverlay.Visibility = Visibility.Collapsed; BtnStar_Click(null, null); };
        bDl.Click += (_, _) => ShowDownloadsModal();
        bNote.Click += (_, _) => ShowNotesModal();
        bPdf.Click += (_, _) => { ModalOverlay.Visibility = Visibility.Collapsed; BtnPdf_Click(null, null); };
        Grid.SetColumn(bStar, 0); Grid.SetColumn(bDl, 1); Grid.SetColumn(bNote, 2); Grid.SetColumn(bPdf, 3);
        topStrip.Children.Add(bStar); topStrip.Children.Add(bDl); topStrip.Children.Add(bNote); topStrip.Children.Add(bPdf);
        root.Children.Add(topStrip);

        var r1 = new Grid { Margin = new Thickness(0, 0, 0, 8) }; r1.ColumnDefinitions.Add(new ColumnDefinition()); r1.ColumnDefinitions.Add(new ColumnDefinition());
        var bNew = MakeBtn("➕ New Tab"); bNew.Margin = new Thickness(0, 0, 4, 0);
        var bReopen = MakeBtn("↩️ Reopen Tab"); bReopen.Margin = new Thickness(4, 0, 0, 0);
        bNew.Click += (_, _) => { ModalOverlay.Visibility = Visibility.Collapsed; BtnNewTab_Click(null, null); };
        bReopen.Click += (_, _) => { ModalOverlay.Visibility = Visibility.Collapsed; BtnReopen_Click(null, null); };
        Grid.SetColumn(bNew, 0); Grid.SetColumn(bReopen, 1); r1.Children.Add(bNew); r1.Children.Add(bReopen); root.Children.Add(r1);

        var r2 = new Grid { Margin = new Thickness(0, 0, 0, 8) }; r2.ColumnDefinitions.Add(new ColumnDefinition()); r2.ColumnDefinitions.Add(new ColumnDefinition()); r2.ColumnDefinitions.Add(new ColumnDefinition());
        var bRead = MakeBtn("📖 Reader"); bRead.Margin = new Thickness(0, 0, 3, 0);
        var bFind = MakeBtn("🔍 Find"); bFind.Margin = new Thickness(3, 0, 3, 0);
        var bTr = MakeBtn("🌐 Translate"); bTr.Margin = new Thickness(3, 0, 0, 0);
        bRead.Click += async (_, _) => { ModalOverlay.Visibility = Visibility.Collapsed; await OpenReaderModalAsync(); };
        bFind.Click += (_, _) => { ModalOverlay.Visibility = Visibility.Collapsed; ToggleFindBar(); };
        bTr.Click += (_, _) => ShowTranslateModal();
        Grid.SetColumn(bRead, 0); Grid.SetColumn(bFind, 1); Grid.SetColumn(bTr, 2); r2.Children.Add(bRead); r2.Children.Add(bFind); r2.Children.Add(bTr); root.Children.Add(r2);

        var r3 = new Grid { Margin = new Thickness(0, 0, 0, 10) }; r3.ColumnDefinitions.Add(new ColumnDefinition()); r3.ColumnDefinitions.Add(new ColumnDefinition());
        var bBm = MakeBtn($"📑 Bookmarks ({_db.GetAllBookmarks().Count})"); bBm.Margin = new Thickness(0, 0, 4, 0);
        var bHist = MakeBtn("🕒 History"); bHist.Margin = new Thickness(4, 0, 0, 0);
        bBm.Click += (_, _) => ShowBookmarksModal();
        bHist.Click += (_, _) => ShowHistoryModal();
        Grid.SetColumn(bBm, 0); Grid.SetColumn(bHist, 1); r3.Children.Add(bBm); r3.Children.Add(bHist); root.Children.Add(r3);

        var r4 = new Grid { Margin = new Thickness(0, 0, 0, 12) }; r4.ColumnDefinitions.Add(new ColumnDefinition()); r4.ColumnDefinitions.Add(new ColumnDefinition());
        var bDark = MakeBtn(_dark ? "☀️ Light Mode" : "🌙 Dark Mode", _dark); bDark.Margin = new Thickness(0, 0, 4, 0);
        var bSet = MakeBtn("⚙️ Settings", true); bSet.Margin = new Thickness(4, 0, 0, 0);
        bDark.Click += (_, _) => { _dark = !_dark; _db.SetPref("dark_mode", _dark ? "1" : "0"); ApplyTheme(); ShowMoreMenuModal(); };
        bSet.Click += (_, _) => ShowSettingsModal();
        Grid.SetColumn(bDark, 0); Grid.SetColumn(bSet, 1); r4.Children.Add(bDark); r4.Children.Add(bSet); root.Children.Add(r4);

        OpenModal(root, 410);
    }

    private List<PinSite> GetPinnedSites()
    {
        var raw = _db.GetPref("custom_quick_sites");
        if (!string.IsNullOrWhiteSpace(raw))
        {
            try {
                var list = System.Text.Json.JsonSerializer.Deserialize<List<PinSite>>(raw);
                if (list != null && list.Count > 0) return list;
            } catch { }
        }
        return _db.GetTopSites(8).Select(s => new PinSite(s.Name, s.Url)).ToList();
    }

    private void SavePinnedSites(List<PinSite> list)
    {
        _db.SetPref("custom_quick_sites", System.Text.Json.JsonSerializer.Serialize(list.Take(8).ToList()));
        RefreshHomeIfOpen();
    }

    private void ShowManageQuickAccessModal()
    {
        var root = ModalHeader("✎ Edit Quick Access");
        var list = GetPinnedSites();
        var addGrid = new Grid { Margin = new Thickness(0, 0, 0, 10) };
        addGrid.ColumnDefinitions.Add(new ColumnDefinition()); addGrid.ColumnDefinitions.Add(new ColumnDefinition()); addGrid.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
        var tbN = new TextBox { Height = 34, Padding = new Thickness(8, 0, 8, 0), VerticalContentAlignment = VerticalAlignment.Center, Margin = new Thickness(0, 0, 4, 0), Background = HexBrush(CardBg()), Foreground = HexBrush(TextPri()), BorderBrush = HexBrush(BorderHex()), ToolTip = "Site Name" };
        var tbU = new TextBox { Height = 34, Padding = new Thickness(8, 0, 8, 0), VerticalContentAlignment = VerticalAlignment.Center, Margin = new Thickness(4, 0, 4, 0), Background = HexBrush(CardBg()), Foreground = HexBrush(TextPri()), BorderBrush = HexBrush(BorderHex()), ToolTip = "https://..." };
        var bAdd = MakeBtn("+ Pin", true); bAdd.Height = 34; bAdd.Margin = new Thickness(4, 0, 0, 0);
        Grid.SetColumn(tbN, 0); Grid.SetColumn(tbU, 1); Grid.SetColumn(bAdd, 2);
        addGrid.Children.Add(tbN); addGrid.Children.Add(tbU); addGrid.Children.Add(bAdd);
        root.Children.Add(addGrid);

        var lp = new StackPanel();
        root.Children.Add(new ScrollViewer { Height = 260, Content = lp });
        void Render()
        {
            lp.Children.Clear();
            for (int i = 0; i < list.Count; i++)
            {
                int idx = i; var it = list[i];
                var card = new Border { Background = HexBrush(CardBg()), BorderBrush = HexBrush(BorderHex()), BorderThickness = new Thickness(1), CornerRadius = new CornerRadius(10), Padding = new Thickness(10), Margin = new Thickness(0, 0, 0, 6) };
                var g = new Grid(); g.ColumnDefinitions.Add(new ColumnDefinition()); g.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
                var info = new StackPanel();
                info.Children.Add(new TextBlock { Text = it.Name, FontWeight = FontWeights.Bold, FontSize = 13, Foreground = HexBrush(TextPri()) });
                info.Children.Add(new TextBlock { Text = it.Url, FontSize = 11, Foreground = HexBrush(TextSec()), TextTrimming = TextTrimming.CharacterEllipsis });
                var bDel = MakeBtn("✕", false, true);
                bDel.Click += (_, _) => { list.RemoveAt(idx); SavePinnedSites(list); Render(); };
                Grid.SetColumn(info, 0); Grid.SetColumn(bDel, 1); g.Children.Add(info); g.Children.Add(bDel); card.Child = g; lp.Children.Add(card);
            }
        }
        bAdd.Click += (_, _) => {
            var n = (tbN.Text ?? "").Trim(); var u = (tbU.Text ?? "").Trim();
            if (string.IsNullOrEmpty(n) || string.IsNullOrEmpty(u)) { ShowToast("Enter Name and URL"); return; }
            if (!u.StartsWith("http://", StringComparison.OrdinalIgnoreCase) && !u.StartsWith("https://", StringComparison.OrdinalIgnoreCase)) u = "https://" + u;
            if (list.Count >= 8) list.RemoveAt(list.Count - 1);
            list.Insert(0, new PinSite(n, u)); tbN.Text = ""; tbU.Text = ""; SavePinnedSites(list); Render();
        };
        var bReset = MakeBtn("↺ Reset Auto Top Sites"); bReset.Height = 34; bReset.Margin = new Thickness(0, 10, 0, 0);
        bReset.Click += (_, _) => { _db.SetPref("custom_quick_sites", ""); list = GetPinnedSites(); RefreshHomeIfOpen(); Render(); ShowToast("Reset to Top Sites"); };
        root.Children.Add(bReset);
        Render(); OpenModal(root, 480);
    }

    private void ShowTranslateModal()
    {
        var cur = GetCurWv()?.Source?.ToString() ?? "";
        if (string.IsNullOrEmpty(cur) || cur.StartsWith(HomeUrl)) { ShowToast("Open a webpage first"); return; }
        var root = ModalHeader("🌐 Translate Page");
        foreach (var (lbl, code) in new[] { ("Hindi (हिन्दी)", "hi"), ("English", "en"), ("Urdu (اردو)", "ur"), ("Arabic (العربية)", "ar") })
        {
            var b = MakeBtn(lbl); b.Height = 38; b.Margin = new Thickness(0, 0, 0, 8);
            b.Click += (_, _) => { GetCurWv()?.CoreWebView2?.Navigate($"https://translate.google.com/translate?sl=auto&tl={code}&u={Uri.EscapeDataString(cur)}"); ModalOverlay.Visibility = Visibility.Collapsed; };
            root.Children.Add(b);
        }
        OpenModal(root, 360);
    }

    private void ShowSettingsModal()
    {
        var root = ModalHeader("⚙️ Settings");
        var sv = new ScrollViewer { MaxHeight = 440, VerticalScrollBarVisibility = ScrollBarVisibility.Auto };
        var box = new StackPanel();
        sv.Content = box;
        root.Children.Add(sv);

        void AddSec(string t) => box.Children.Add(new TextBlock { Text = t, FontSize = 10.5, FontWeight = FontWeights.Bold, Foreground = HexBrush(Acc1()), Margin = new Thickness(2, 8, 0, 6) });

        AddSec("ACCOUNT & SYNC");
        var accTxt = string.IsNullOrEmpty(_fb.Email) ? "Guest Mode (Local only)" : $"Signed in: {_fb.Email}";
        var bAcc = MakeBtn($"{accTxt}  •  Manage", !string.IsNullOrEmpty(_fb.Email));
        bAcc.Height = 38; bAcc.Margin = new Thickness(0, 0, 0, 8);
        bAcc.Click += (_, _) => ShowAuthModal();
        box.Children.Add(bAcc);

        AddSec("PRIVACY & CACHE");
        var pRow = new Grid { Margin = new Thickness(0, 0, 0, 8) }; pRow.ColumnDefinitions.Add(new ColumnDefinition()); pRow.ColumnDefinitions.Add(new ColumnDefinition());
        var bAd = MakeBtn(_adBlock ? "🚫 AdBlock: ON" : "AdBlock: OFF", _adBlock); bAd.Margin = new Thickness(0, 0, 4, 0);
        var bClr = MakeBtn("🧹 Clear Cache"); bClr.Margin = new Thickness(4, 0, 0, 0);
        bAd.Click += (_, _) => { _adBlock = !_adBlock; _db.SetPref("ad_block", _adBlock ? "1" : "0"); ApplyTheme(); GetCurWv()?.Reload(); ShowSettingsModal(); };
        bClr.Click += async (_, _) => { if (GetCurWv()?.CoreWebView2 != null) await GetCurWv().CoreWebView2.Profile.ClearBrowsingDataAsync(CoreWebView2BrowsingDataKinds.CacheStorage | CoreWebView2BrowsingDataKinds.DiskCache); ShowToast("🧹 Cache cleared (History safe!)"); };
        Grid.SetColumn(bAd, 0); Grid.SetColumn(bClr, 1); pRow.Children.Add(bAd); pRow.Children.Add(bClr); box.Children.Add(pRow);

        AddSec("SEARCH & HOME FEED");
        var engGrid = new Grid { Margin = new Thickness(0, 0, 0, 8) };
        for (int i = 0; i < Engines.Length; i++) engGrid.ColumnDefinitions.Add(new ColumnDefinition());
        for (int i = 0; i < Engines.Length; i++)
        {
            int idx = i;
            var sel = idx == _engineIdx;
            var bE = MakeBtn(sel ? $"✓ {Engines[i].Name}" : Engines[i].Name, sel);
            bE.Margin = new Thickness(i == 0 ? 0 : 3, 0, i == Engines.Length - 1 ? 0 : 3, 0);
            bE.Click += (_, _) => { _engineIdx = idx; _db.SetPref("engine_idx", idx.ToString()); RefreshHomeIfOpen(); ShowSettingsModal(); };
            Grid.SetColumn(bE, i); engGrid.Children.Add(bE);
        }
        box.Children.Add(engGrid);
        var bDisc = MakeBtn(_discoverOn ? "📰 Discover News Feed: ON" : "📰 Discover News Feed: OFF", _discoverOn);
        bDisc.Height = 36; bDisc.Margin = new Thickness(0, 0, 0, 8);
        bDisc.Click += (_, _) => { _discoverOn = !_discoverOn; _db.SetPref("discover_on", _discoverOn ? "1" : "0"); RefreshHomeIfOpen(); ShowSettingsModal(); };
        box.Children.Add(bDisc);

        AddSec("APPEARANCE");
        var bDark = MakeBtn(_dark ? "☀️ Switch to Paper Light" : "🌙 Switch to Obsidian Dark", _dark);
        bDark.Height = 36; bDark.Margin = new Thickness(0, 0, 0, 8);
        bDark.Click += (_, _) => { _dark = !_dark; _db.SetPref("dark_mode", _dark ? "1" : "0"); ApplyTheme(); ShowSettingsModal(); };
        box.Children.Add(bDark);

        int.TryParse(_db.GetPref("home_wall"), out var curWall);
        AddSec("HOME WALLPAPER");
        var wOpts = new[] {
            (0, "Aurora", Acc1(), "#6366F1"), (1, "Sunset", "#EC4899", "#8B5CF6"), (2, "Emerald", "#10B981", "#0EA5E9"),
            (3, "Cyber", Acc1(), "#1E293B"), (4, "Editorial", Surface(), BorderHex()), (5, "Minimal", BgMain(), BgMain())
        };
        var wGrid = new Grid { Margin = new Thickness(0, 0, 0, 10) };
        for (int c = 0; c < 3; c++) wGrid.ColumnDefinitions.Add(new ColumnDefinition());
        for (int r = 0; r < 2; r++) wGrid.RowDefinitions.Add(new RowDefinition());
        foreach (var (wIdx, wName, c1, c2) in wOpts)
        {
            var sel = (curWall % 6) == wIdx;
            var tile = new Border {
                CornerRadius = new CornerRadius(12), Padding = new Thickness(6), Margin = new Thickness(3), Cursor = Cursors.Hand,
                Background = HexBrush(CardBg()), BorderBrush = HexBrush(sel ? Acc1() : BorderHex()), BorderThickness = new Thickness(sel ? 2 : 1)
            };
            var spW = new StackPanel();
            spW.Children.Add(new Border { Height = 28, CornerRadius = new CornerRadius(8), Background = GradBrush(c1, c2), Margin = new Thickness(0, 0, 0, 4) });
            spW.Children.Add(new TextBlock { Text = sel ? $"✓ {wName}" : wName, FontSize = 11, FontWeight = FontWeights.SemiBold, Foreground = HexBrush(sel ? Acc1() : TextPri()), HorizontalAlignment = HorizontalAlignment.Center });
            tile.Child = spW;
            tile.MouseLeftButtonUp += (_, _) => { _db.SetPref("home_wall", wIdx.ToString()); RefreshHomeIfOpen(); ShowSettingsModal(); };
            Grid.SetRow(tile, wIdx / 3); Grid.SetColumn(tile, wIdx % 3);
            wGrid.Children.Add(tile);
        }
        box.Children.Add(wGrid);

        var accPanel = new StackPanel { Orientation = Orientation.Horizontal, Margin = new Thickness(0, 4, 0, 12), HorizontalAlignment = HorizontalAlignment.Center };
        accPanel.Children.Add(new TextBlock { Text = "🎨 Accent Color:  ", Foreground = HexBrush(TextSec()), FontWeight = FontWeights.SemiBold, VerticalAlignment = VerticalAlignment.Center });
        for (int i = 0; i < Accents.Length; i++)
        {
            int idx = i;
            var dot = new Border { Width = 26, Height = 26, CornerRadius = new CornerRadius(13), Margin = new Thickness(4, 0, 4, 0), Cursor = Cursors.Hand, Background = GradBrush(Accents[i].A1, Accents[i].A2), BorderBrush = i == _accentIdx ? HexBrush(TextPri()) : Brushes.Transparent, BorderThickness = new Thickness(i == _accentIdx ? 2.5 : 0) };
            dot.MouseLeftButtonUp += (_, _) => { _accentIdx = idx; _db.SetPref("accent_idx", idx.ToString()); ApplyTheme(); ShowSettingsModal(); };
            accPanel.Children.Add(dot);
        }
        box.Children.Add(accPanel);

        AddSec("ABOUT & UPDATES");
        var bUpd = MakeBtn($"🔄 Check for PC Updates (v{AppVersion})", true); bUpd.Height = 38;
        bUpd.Click += async (_, _) => { ModalOverlay.Visibility = Visibility.Collapsed; ShowToast("Checking for updates..."); await CheckForPcUpdateAsync(true); };
        box.Children.Add(bUpd);

        OpenModal(root, 450);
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
            var node = JsonNode.Parse(json);
            var remote = node?["pcVersion"]?.ToString() ?? node?["tag"]?.ToString() ?? "";
            int.TryParse(node?["pcBuild"]?.ToString(), out var remoteBuild);
            if (!string.IsNullOrEmpty(remote) && (IsNewerVersion(remote, AppVersion) || (remoteBuild > 0 && AppBuild > 0 && remoteBuild > AppBuild)))
            {
                var lbl = (!IsNewerVersion(remote, AppVersion) && remoteBuild > 0) ? $"{remote} • Build #{remoteBuild}" : remote;
                ShowUpdateModal(lbl);
            }
            else if (manual) ShowToast($"✅ Latest version (v{AppVersion})!");
        } catch { if (manual) ShowToast("Update check failed"); }
    }

    private void ShowUpdateModal(string remoteVer)
    {
        var root = ModalHeader($"Update Available (v{remoteVer})");
        root.Children.Add(new TextBlock { Text = $"A new version (v{remoteVer}) of Tasadduque's Browser is available. Click Update & Restart Now to download and install it automatically.", TextWrapping = TextWrapping.Wrap, Foreground = HexBrush(TextSec()), FontSize = 13, Margin = new Thickness(0, 0, 0, 16) });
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
