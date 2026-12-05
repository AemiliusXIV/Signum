using System.Windows;
using System.Windows.Controls;
using Tempus.Core;
using Tempus.Desktop.Diagnostics;
using Tempus.Desktop.Library;
using Tempus.Desktop.Settings;

namespace Tempus.Desktop.UI;

/// <summary>The PC's own library: video folders, playing an episode, "Continue watching", the folder right-click and the Explorer card.</summary>
public sealed partial class TrayHost
{
    private VideoLibrary _library = VideoLibrary.Empty;
    private bool _scanning;
    private readonly MenuItem _continueItem = new() { Header = "Continue watching" };
    private ExplorerWatcher? _explorer;
    private EventWaitHandle? _playEvent;
    private RegisteredWaitHandle? _playWait;
    private readonly List<FileSystemWatcher> _folderWatchers = [];
    private System.Windows.Threading.DispatcherTimer? _rescanSoon;

    public VideoLibrary Library => _library;

#if DEBUG
    /// <summary>RenderHarness: sample files instead of a scan.</summary>
    internal void UseLibraryForRender(VideoLibrary library) => _library = library;
#endif
    public bool Scanning => _scanning;

    /// <summary>What's missing of "Play next episode with Signum" after adding it, or null when all is in place.</summary>
    public string? FolderMenuProblem { get; private set; }

    /// <summary>After a scan: the Settings window shows the new counts.</summary>
    public event Action? LibraryChanged;

    private void StartLibrary(string? playNextFolder)
    {
        // A right-click on a folder while Signum already runs: the second copy leaves the folder and signals.
        _playEvent = new EventWaitHandle(false, EventResetMode.AutoReset, Program.PlayEventName);
        _playWait = ThreadPool.RegisterWaitForSingleObject(_playEvent, (_, _) => Ui(() =>
        {
            if (Program.TakePlayRequest() is { } folder) _ = PlayNextInFolderAsync(folder);
        }), null, Timeout.Infinite, false);
        Notices.PlayFolder = folder => Ui(() => _ = PlayNextInFolderAsync(folder));

        ApplyLibrarySettings();
        _ = StartupScanAsync(playNextFolder);
    }

    private async Task StartupScanAsync(string? playNextFolder)
    {
        await RescanAsync();
        if (playNextFolder != null) await PlayNextInFolderAsync(playNextFolder);
    }

    /// <summary>
    /// First run: what VLC itself remembers (its recent list with positions) becomes history, so Shows
    /// isn't empty on day one. Only files in the video folders, so each gets the same key as when it's played,
    /// and only episodes with no history yet: this never overrides anything. Once, as soon as there's a library.
    /// </summary>
    private void ImportVlcHistoryOnce()
    {
        if (_settings.VlcHistoryImported || _store is not { } st || _library.Files.Count == 0) return;
        _settings.VlcHistoryImported = true;
        try { _settings.Save(); } catch (Exception ex) { Log.Line($"[settings] save failed: {ex.Message}"); }
        try
        {
            if (!File.Exists(VlcRecents.IniPath)) return;
            var recents = VlcRecents.Parse(File.ReadAllText(VlcRecents.IniPath));
            var byPath = _library.Files.GroupBy(f => f.FullPath, StringComparer.OrdinalIgnoreCase).ToDictionary(g => g.Key, g => g.First(), StringComparer.OrdinalIgnoreCase);
            var merged = st.LoadMerged();
            var keys = st.Keys();
            // Newest first in VLC's list: keep that order in the times, all from when VLC last wrote it.
            var stamp = new DateTimeOffset(File.GetLastWriteTimeUtc(VlcRecents.IniPath), TimeSpan.Zero);
            int added = 0;
            for (int i = 0; i < recents.Count; i++)
            {
                if (!byPath.TryGetValue(recents[i].Path, out var f) || f.Key is not { } raw) continue;
                string key = keys.Canonical(raw);
                if (merged.ContainsKey(key)) continue;
                st.Append(new ProgressRecord(key, recents[i].PosMs, 0, false, stamp.AddSeconds(-i), st.DeviceId, f.Hash, f.Size, f.Name));
                added++;
            }
            Log.Line($"[library] VLC's recent list: {recents.Count} with a position, {added} added");
            if (added == 0) return;
            _shows?.RefreshData();
            LastChanged();
            Notices.Plain($"Added {added} video{(added == 1 ? "" : "s")} from VLC",
                "Signum read VLC's recent list on this PC, so you can carry on where you stopped.");
        }
        catch (Exception ex) { Log.Line($"[library] VLC's recent list: {ex.Message}"); }
    }

    /// <summary>The right-click entry and the Explorer card follow Settings; re-registered each start so the path stays current.</summary>
    private void ApplyLibrarySettings()
    {
        ShowsWindow.ArtOn = _settings.FetchArt;
        try { if (!Program.TestCopy) FolderMenu.SetEnabled(_settings.FolderMenu); }
        catch (Exception ex) { Log.Line($"[library] couldn't change the folder menu: {ex.Message}"); }
        // Checked, not assumed: a write that silently didn't stick would otherwise go unnoticed.
        FolderMenuProblem = _settings.FolderMenu && !Program.TestCopy ? FolderMenu.Problem() : null;
        if (FolderMenuProblem != null) Log.Line($"[library] folder entries missing after adding them: {FolderMenuProblem}");
        if (_settings.ExplorerCard && _explorer == null)
        {
            _explorer = new ExplorerWatcher();
            _explorer.FolderOpened += OnExplorerFolder;
            _explorer.Start();
        }
        else if (!_settings.ExplorerCard && _explorer != null)
        {
            _explorer.Stop();
            _explorer = null;
        }
        WatchVideoFolders();
    }

    /// <summary>
    /// A new season copied in while Signum runs: look again once things go quiet (15 s), so it shows up
    /// without a restart. The scan cache keeps that quick; files already known aren't read again.
    /// </summary>
    private void WatchVideoFolders()
    {
        foreach (var w in _folderWatchers) w.Dispose();
        _folderWatchers.Clear();
        _rescanSoon ??= new System.Windows.Threading.DispatcherTimer { Interval = TimeSpan.FromSeconds(15) };
        _rescanSoon.Tick -= OnRescanSoon;
        _rescanSoon.Tick += OnRescanSoon;
        foreach (string folder in _settings.VideoFolders.Where(Directory.Exists))
        {
            try
            {
                var w = new FileSystemWatcher(folder)
                {
                    IncludeSubdirectories = true,
                    NotifyFilter = NotifyFilters.FileName | NotifyFilters.DirectoryName,
                    InternalBufferSize = 64 * 1024,
                };
                FileSystemEventHandler changed = (_, _) => Ui(() => { _rescanSoon.Stop(); _rescanSoon.Start(); });
                w.Created += changed;
                w.Deleted += changed;
                w.Renamed += (_, _) => Ui(() => { _rescanSoon.Stop(); _rescanSoon.Start(); });
                w.Error += (_, e) => Log.Line($"[library] folder watch: {e.GetException().Message}");
                w.EnableRaisingEvents = true;
                _folderWatchers.Add(w);
            }
            catch (Exception ex) { Log.Line($"[library] can't watch {folder}: {ex.Message}"); }
        }
    }

    private void OnRescanSoon(object? sender, EventArgs e)
    {
        _rescanSoon?.Stop();
        _ = RescanAsync();
    }

    // Asked again while a scan runs (a folder added, files copied in): one more scan once it's done, which
    // sees the new folder list. More asks in the meantime still make only one.
    private bool _rescanAgain;

    public async Task RescanAsync()
    {
        if (_scanning) { _rescanAgain = true; return; }
        _scanning = true;
        _rescanAgain = false;
        LibraryChanged?.Invoke();
        try
        {
            var folders = _settings.VideoFolders.ToList();
            _library = await Task.Run(() => LibraryScanner.Scan(folders));
            if (_store is { } st && _library.Moves.Count > 0) await Task.Run(() => st.NoteMoves(_library.Moves));
        }
        catch (Exception ex) { Log.Line($"[library] scan failed: {ex.Message}"); }
        finally { _scanning = false; }
        _shows?.RefreshData();
        LibraryChanged?.Invoke();
        LastChanged();
        ImportVlcHistoryOnce();
        FollowSharedSettings();
        if (_settings.FetchArt) _ = FetchArtAsync();
        if (_rescanAgain) _ = RescanAsync();
    }

    // ------------------------------------------------------------------ artwork

    private readonly HashSet<string> _artTried = new(StringComparer.Ordinal);
    private bool _artBusy;

    private void OnArtChanged()
    {
        ShowsWindow.ArtOn = _settings.FetchArt;
        if (!_settings.FetchArt) Art.Clear();
        _artTried.Clear();
        _shows?.RefreshData();
        if (_settings.FetchArt) _ = FetchArtAsync();
    }

    /// <summary>
    /// Spec "Shared choices": another device turned artwork on or off for all devices. Followed once
    /// per change, with a notice saying so; this PC's own switch still decides after that.
    /// </summary>
    public void FollowSharedSettings()
    {
        if (_store is not { } st) return;
        Dictionary<string, ProgressRecord> shared;
        try { shared = st.SharedSettings(); } catch { return; }
        if (!shared.TryGetValue("artwork", out var r) || r.Device == st.DeviceId || r.Ts <= _settings.ArtSyncSeen) return;
        bool on = r.Name == "on";
        var next = _settings.Clone();
        next.ArtSyncSeen = r.Ts;
        bool changed = next.FetchArt != on;
        next.FetchArt = on;
        Save(next);
        if (!changed) return;
        OnArtChanged();
        Notices.Plain(on ? $"{r.Device} turned artwork on for all your devices" : $"{r.Device} turned artwork off for all your devices",
            on ? "Signum now finds pictures for your shows online. You can turn it off for this PC in Settings > Library."
               : "You can turn it back on for this PC in Settings > Library.");
    }

    /// <summary>Pictures for every show that has none yet; the first device to find one shares where, so all match.</summary>
    private async Task FetchArtAsync()
    {
        if (_artBusy || _store is not { } st || Program.TestCopy) return;
        _artBusy = true;
        try
        {
            var choices = st.ArtChoices();
            foreach (var s in CurrentShows())
            {
                if (!_settings.FetchArt) break;
                // One show's trouble mustn't stop the rest.
                try { await FetchShowArtAsync(st, s, choices); }
                catch (Exception ex) { Log.Line($"[art] {TitleOf(s)}: {ex.Message}"); }
            }
        }
        finally { _artBusy = false; }
    }

    private async Task FetchShowArtAsync(ProgressStore st, LibShow s, Dictionary<string, string> choices)
    {
        if (s.Slug is not { } slug || s.Group == EpisodeLabel.OtherGroup) return;
        choices.TryGetValue(slug, out var choice);
        if (_artTried.Add(slug) && Art.Cached(slug) == null)
        {
            string? id = await Art.FetchAsync(slug, ArtNameOf(s), choice);
            if (id != null && choice == null) st.Append(KeyMap.ArtChoice(slug, "id=" + id, st.DeviceId, DateTimeOffset.UtcNow));
            if (id != null) _shows?.RefreshData();
        }
        // Each season or series its own picture where there is one; the show's stands in otherwise.
        foreach (var (section, (secSlug, season)) in Shows.SectionArt(s))
        {
            if (!_settings.FetchArt) return;
            if (secSlug == null) continue;
            if (season > 1)
            {
                if (_artTried.Add($"{secSlug}#s{season}") && await Art.FetchSeasonAsync(secSlug, ArtNameOf(s), season, choice)) _shows?.RefreshData();
            }
            else if (secSlug != slug && _artTried.Add(secSlug) && Art.Cached(secSlug) == null)
            {
                choices.TryGetValue(secSlug, out var own);
                string name = s.Episodes.First(e => e.Section == section).Label.Group;
                string? id = await Art.FetchAsync(secSlug, ShowsWindow.DisplayName(name), own);
                if (id != null && own == null) st.Append(KeyMap.ArtChoice(secSlug, "id=" + id, st.DeviceId, DateTimeOffset.UtcNow));
                if (id != null) _shows?.RefreshData();
            }
        }
    }

    /// <summary>Shows from this PC's folders and every device's history, for the window, the tray and the right-click.</summary>
    public List<LibShow> CurrentShows()
    {
        if (_store is not { } st) return [];
        if (_library.Moves.Count > 0) st.NoteMoves(_library.Moves); // a fresh store after a settings change
        return Shows.Build(_library, st.LoadMerged(), st.Keys(), _settings.GroupShows, _settings.Placements);
    }

    /// <summary>The show's name as people write it, for menus and notices.</summary>
    public static string TitleOf(LibShow s)
    {
        if (s.Title != null) return s.Title;
        foreach (var e in s.Episodes)
            if (e.FileName is { } f && EpisodeKeys.ShowTitle(f) is { } t && KeyMap.ShowOf(e.Key) is { } slug && EpisodeKeys.Normalise(t) == slug) return t;
        return ShowsWindow.DisplayName(s.Group);
    }

    /// <summary>The name artwork is looked up by: the series the show's art slug belongs to ("Faro Zero" for a Faro folder).</summary>
    public static string ArtNameOf(LibShow s)
    {
        foreach (var e in s.All.Where(e => KeyMap.ShowOf(e.Key) == s.Slug))
            if (e.FileName is { } f && EpisodeKeys.ShowTitle(f) is { } t && EpisodeKeys.Normalise(t) == s.Slug) return t;
        return s.ArtTitle is { } a ? ShowsWindow.DisplayName(a) : TitleOf(s);
    }

    /// <summary>Plays one episode: the exact file for its key on this PC, asking once when there are several.</summary>
    public void Play(LibEpisode e, Window? owner)
    {
        if (_store is not { } st) return;
        var file = _library.Pick(e.Key, st.Keys(), e.State, _settings.PickedFiles, out var choices);
        if (file == null)
        {
            if (choices.Count == 0)
            {
                Notices.Plain($"{e.Label.Full} isn't on this PC", "Add the folder it's in under Settings > Library.");
                return;
            }
            file = ChooseFileWindow.Ask(owner, e.Label.Full, choices);
            if (file == null) return;
            var next = _settings.Clone();
            next.PickedFiles[e.Key] = file.FullPath;
            Save(next);
        }
        // Start where the newest position is, like the phone does, so VLC doesn't visibly jump.
        long? start = _settings.Resume == "jump" && WatchRules.ShouldResume(e.State)
            ? Math.Max(0, e.State!.Pos - _settings.RewindSeconds * 1000L) : null;
        // Another cut of it (a length 10% off the saved one): open from the start and let the tracker ask first.
        if (start != null && MediaLength.Of(file.FullPath) is { } len && WatchRules.DifferentCut(e.State!.Dur, len))
        {
            Log.Line($"[play] {file.Name} is {len / 1000}s, the saved position came from {e.State.Dur / 1000}s: asking first");
            start = null;
        }
        if (!Player.Play(file.FullPath, start))
            Notices.Plain("VLC didn't start", "Signum couldn't find VLC on this PC. Is it installed?");
    }

    public void PlayNext(LibShow s, Window? owner, string? folder = null)
    {
        var next = folder != null ? Shows.NextIn(s, folder) : s.Next;
        if (next == null) Notices.Plain($"{TitleOf(s)}: all watched", "You've watched every episode Signum knows of.");
        else Play(next, owner);
    }

    /// <summary>The right-click "Play next episode", the Explorer card's Play: the next episode of the show in that folder.</summary>
    public async Task PlayNextInFolderAsync(string folder)
    {
        var shows = CurrentShows();
        var show = Shows.ForFolder(shows, folder, out bool several);
        if (several)
        {
            Notices.Plain("More than one show here", "Signum can't tell which one you mean. Use Send to on a show's own folder instead.");
            return;
        }
        if (show == null && _store is { } st && Directory.Exists(folder))
        {
            // Not one of the video folders in Settings: look at just this one, without keeping it.
            var extra = await Task.Run(() => LibraryScanner.Scan([folder], keepCache: false));
            var both = new VideoLibrary([.. _library.Files, .. extra.Files.Where(f => !_library.Files.Any(l => l.FullPath == f.FullPath))]);
            show = Shows.ForFolder(Shows.Build(both, st.LoadMerged(), st.Keys(), _settings.GroupShows, _settings.Placements), folder);
            if (show != null)
            {
                var old = _library;
                _library = both;
                PlayNext(show, null, folder);
                _library = old;
                return;
            }
        }
        if (show == null) Notices.Plain("No episodes here", "Signum didn't recognise any episodes in that folder.");
        else PlayNext(show, null, folder);
    }

    /// <summary>"Continue watching" in the tray: shows with a next episode on this PC, most recently watched first.</summary>
    private void FillContinueMenu()
    {
        _continueItem.Items.Clear();
        List<LibShow> shows;
        try { shows = CurrentShows(); }
        catch { shows = []; }
        foreach (var s in shows.Where(s => s.Group != EpisodeLabel.OtherGroup && s.LastTs > DateTimeOffset.MinValue
                                          && s.Next is { Files.Count: > 0 }).Take(6))
        {
            var n = s.Next!;
            var item = new MenuItem
            {
                Header = $"{TitleOf(s)}  ·  {Short(n)}" + (n.InProgress ? $" at {Clock(n.State!.Pos)}" : ""),
            };
            item.Click += (_, _) => Play(n, null);
            _continueItem.Items.Add(item);
        }
        _continueItem.Visibility = _continueItem.Items.Count > 0 ? Visibility.Visible : Visibility.Collapsed;
    }

    /// <summary>S01E03 for a plain show; a grouped show names the section too, as one S01E03 could be in several.</summary>
    private static string Short(LibEpisode e) => e.Section.Length > 0 ? e.Spoken : e.Label.Item;

    private readonly Dictionary<string, DateTime> _cardShown = new(StringComparer.Ordinal);

    /// <summary>Explorer opened a folder: if it's a show with a next episode here, say so (once in a while per show).</summary>
    private void OnExplorerFolder(string folder)
    {
        List<LibShow> shows;
        try { shows = CurrentShows(); } catch { return; }
        if (Shows.ForFolder(shows, folder) is not { } s || Shows.NextIn(s, folder) is not { Files.Count: > 0 } n) return;
        if (_cardShown.TryGetValue(s.Group, out var last) && DateTime.UtcNow - last < TimeSpan.FromMinutes(30)) return;
        _cardShown[s.Group] = DateTime.UtcNow;
        int watched = s.Episodes.Count(e => e.Watched);
        string counts = s.OnThisPc ? $"{watched} of {s.Episodes.Count} watched" : $"{watched} watched";
        string what = n.InProgress ? $"Next: {Short(n)} (stopped at {Clock(n.State!.Pos)})" : $"Next: {Short(n)}";
        Notices.ShowCard(TitleOf(s), $"{counts}. {what}", folder);
    }
}
