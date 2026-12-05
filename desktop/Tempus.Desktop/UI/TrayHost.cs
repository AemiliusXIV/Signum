using System.Globalization;
using System.Windows;
using System.Windows.Controls;
using System.Windows.Media.Imaging;
using H.NotifyIcon;
using Microsoft.Toolkit.Uwp.Notifications;
using Tempus.Core;
using Tempus.Desktop.Diagnostics;
using Tempus.Desktop.Settings;
using Tempus.Desktop.Sync;
using Tempus.Desktop.Tracking;

namespace Tempus.Desktop.UI;

/// <summary>
/// Owns the tray icon, settings, the tracker, the sync engine and the progress-folder watcher,
/// and opens the windows. Everything runs on the UI thread except the tracker's and engine's
/// own work, whose events are marshalled back here.
/// </summary>
public sealed partial class TrayHost : IDisposable
{
    private readonly App _app;
    private readonly TaskbarIcon _tray;
    private readonly PlaybackTracker _tracker = new();
    private readonly EngineHost _engine = new();
    private readonly EventWaitHandle _showEvent;
    private readonly RegisteredWaitHandle _showWait;
    private readonly EventWaitHandle _quitEvent;
    private readonly RegisteredWaitHandle _quitWait;
    private readonly System.Windows.Threading.DispatcherTimer _engineRetry = new() { Interval = TimeSpan.FromSeconds(30) };
    private readonly System.Windows.Threading.DispatcherTimer _folderCheck = new() { Interval = TimeSpan.FromSeconds(10) };
    private readonly System.Windows.Threading.DispatcherTimer _refreshDebounce = new() { Interval = TimeSpan.FromSeconds(1) };
    // First look a minute after start (not while Windows is still logging in), then daily.
    private readonly System.Windows.Threading.DispatcherTimer _updateCheck = new() { Interval = TimeSpan.FromMinutes(1) };

    /// <summary>A newer release the user hasn't put off, for Help &amp; About.</summary>
    public Updates.Release? AvailableUpdate { get; private set; }
    private readonly MenuItem _statusItem = new() { IsEnabled = false };
    private readonly MenuItem _syncItem = new() { IsEnabled = false };
    private readonly MenuItem _pairItem = new();
    private readonly MenuItem _startupItem = new() { Header = "Start with Windows", IsCheckable = true };

    private AppSettings _settings;
    private ProgressStore? _store;
    private FileSystemWatcher? _watcher;
    private DateTime _folderStamp;
    private bool _engineBusy, _engineWarned;
    // First run: sync waits for setup's "Start sync" (or Finish), so Windows' network question comes after the
    // page that explains it, not over the welcome screen.
    private bool _holdEngine;

    /// <summary>Signum hadn't been set up when it started: setup's first-time steps apply.</summary>
    public bool FirstRun { get; }
    private TrackerState _trayState = TrackerState.NotConfigured;

    private ShowsWindow? _shows;
    private SettingsWindow? _settingsWindow;
    private WelcomeWindow? _welcome;
    private PairWindow? _pair;
    private HelpWindow? _help;

    public EngineHost Engine => _engine;
    public AppSettings Settings => _settings;
    public ProgressStore? Store => _store;
    public TrackerStatus TrackerStatus => _tracker.Status;

#if DEBUG
    private readonly bool _render;

    /// <summary>For RenderHarness: settings and a store, no tray icon, no tracker, no engine.</summary>
    internal TrayHost(App app, AppSettings settings, ProgressStore store)
    {
        _render = true;
        _app = app;
        _settings = settings;
        _store = store;
        _tray = new TaskbarIcon();
        _showEvent = new EventWaitHandle(false, EventResetMode.AutoReset);
        _quitEvent = new EventWaitHandle(false, EventResetMode.AutoReset);
        _showWait = ThreadPool.RegisterWaitForSingleObject(_showEvent, (_, _) => { }, null, Timeout.Infinite, true);
        _quitWait = ThreadPool.RegisterWaitForSingleObject(_quitEvent, (_, _) => { }, null, Timeout.Infinite, true);
    }
#endif

    public TrayHost(App app, bool showOnStartup, string? playNextFolder = null)
    {
        _app = app;
        _settings = AppSettings.Load(out bool fresh);
        FirstRun = _holdEngine = fresh || !_settings.IsComplete;
        // Installers an in-app update downloaded: the update is over by the time Signum starts again.
        // One still running (it just relaunched us) stays locked and goes next time.
        try { Directory.Delete(Path.Combine(Path.GetTempPath(), "Signum-update"), recursive: true); } catch { }
        Brand.Apply(app, _settings.Theme);
        Log.Line($"[startup] {Program.AppName} up, fresh={fresh}, sync={_settings.Sync}, folder={_settings.ProgressFolder}, device={_settings.DeviceId}");

        _tray = new TaskbarIcon
        {
            ToolTipText = Program.AppName,
            ContextMenu = BuildMenu(),
            MenuActivation = H.NotifyIcon.Core.PopupActivationMode.RightClick,
        };
        // One click opens Shows (most people single-click a tray icon). A double-click is just two clicks here;
        // the window guards below check the field, not IsLoaded, which is still false a few ms after Show().
        _tray.NoLeftClickDelay = true;
        _tray.TrayLeftMouseUp += (_, _) => OpenShows();
        UpdateTrayIcon();
        _tray.ForceCreate(enablesEfficiencyMode: false);
        Microsoft.Win32.SystemEvents.UserPreferenceChanged += OnSystemThemeChanged;

        _tracker.StatusChanged += s => Ui(() => OnTrackerStatus(s));
        _tracker.ProgressWritten += () => Ui(() => { _shows?.RefreshData(); LastChanged(); });
        _tracker.Resumed += (title, pos, device, before) => Ui(() => Notices.Resumed(_settings, title, pos, device, before));
        _tracker.Offered += (title, pos, device) => Ui(() => Notices.Offer(_settings, title, pos, device));
        Notices.Seek = pos => _ = _tracker.SeekAsync(pos);
        Notices.Open = () => Ui(OpenShows);
        Notices.Later = v => Ui(() => { var n = _settings.Clone(); n.UpdateLater = v; Save(n); AvailableUpdate = null; });
        Notices.UpdateNow = () => Ui(() => _ = UpdateNowAsync());
        _updateCheck.Tick += async (_, _) => { _updateCheck.Interval = TimeSpan.FromHours(24); await CheckForUpdateAsync(); };
        _updateCheck.Start();

        _refreshDebounce.Tick += (_, _) => { _refreshDebounce.Stop(); _shows?.RefreshData(); LastChanged(); };
        _engineRetry.Tick += (_, _) =>
        {
            if (_settings.BuiltInSync && !_engine.Running) _ = ApplyEngineAsync();
            else _ = ApplyRemovalsAsync();
        };
        // Removing or pairing a device is a shared choice: a line in this PC's progress file tells the others.
        _engine.Removed += id => Ui(() => _store?.Append(KeyMap.Gone(id, true, _store.DeviceId, DateTimeOffset.UtcNow)));
        _engine.Paired += id => Ui(() =>
        {
            if (_store is { } s && s.GoneDevices().Contains(id)) s.Append(KeyMap.Gone(id, false, s.DeviceId, DateTimeOffset.UtcNow));
        });
        _engineRetry.Start();
        _folderCheck.Tick += (_, _) => CheckFolder();
        _folderCheck.Start();

        // A second launch sets this event; show our window instead of starting twice.
        _showEvent = new EventWaitHandle(false, EventResetMode.AutoReset, Program.ShowEventName);
        _showWait = ThreadPool.RegisterWaitForSingleObject(_showEvent, (_, _) => Ui(OpenShows), null, Timeout.Infinite, false);
        // The installer sets this before replacing our files: exit cleanly, engine included.
        _quitEvent = new EventWaitHandle(false, EventResetMode.AutoReset, Program.QuitEventName);
        _quitWait = ThreadPool.RegisterWaitForSingleObject(_quitEvent, (_, _) => Ui(Exit), null, Timeout.Infinite, false);

        ApplySettings();
        _tracker.Start();
        StartLibrary(playNextFolder);

        if (fresh || !_settings.IsComplete) Ui(OpenWelcome);
        else if (showOnStartup) Ui(OpenShows);
    }

    private void Ui(Action a) => _app.Dispatcher.BeginInvoke(a);

    // ------------------------------------------------------------------ tray

    private ContextMenu BuildMenu()
    {
        var m = new ContextMenu();
        m.Items.Add(_statusItem);
        m.Items.Add(_syncItem);
        m.Items.Add(new Separator());
        var shows = new MenuItem { Header = "Shows", FontWeight = FontWeights.SemiBold };
        shows.Click += (_, _) => OpenShows();
        m.Items.Add(shows);
        m.Items.Add(_continueItem);
        _pairItem.Click += (_, _) => OpenPair();
        m.Items.Add(_pairItem);
        m.Items.Add(Item("Settings", () => OpenSettings()));
        m.Items.Add(new Separator());
        _startupItem.Click += (_, _) =>
        {
            try { StartupRegistration.SetEnabled(_startupItem.IsChecked); }
            catch (Exception ex) { Log.Line($"[startup] couldn't change Run key: {ex.Message}"); }
        };
        m.Items.Add(_startupItem);
        m.Items.Add(Item("Help & About", OpenHelp));
        m.Items.Add(Item("Quit Signum", Exit));
        m.Opened += (_, _) =>
        {
            _startupItem.IsChecked = StartupRegistration.IsEnabled();
            _pairItem.Header = _settings.BuiltInSync ? "Pair a device" : "Switch to built-in sync";
            FillContinueMenu();
            _ = UpdateSyncItemAsync();
        };
        return m;
    }

    private static MenuItem Item(string header, Action click)
    {
        var i = new MenuItem { Header = header };
        i.Click += (_, _) => click();
        return i;
    }

    /// <summary>Frame and ribbon: hollow ribbon while VLC is away, red when something's wrong; follows the taskbar's light/dark.</summary>
    private void UpdateTrayIcon()
    {
        string tone = Brand.TaskbarIsDark() ? "dark" : "light";
        string state = _trayState switch
        {
            TrackerState.Idle or TrackerState.Watching => "",
            TrackerState.VlcAuthFailed or TrackerState.NotConfigured => "-problem",
            _ => "-idle",
        };
        _tray.IconSource = new BitmapImage(new Uri($"pack://application:,,,/Signum;component/Assets/tray-{tone}{state}.ico"));
    }

    private void OnSystemThemeChanged(object? sender, Microsoft.Win32.UserPreferenceChangedEventArgs e)
    {
        if (e.Category != Microsoft.Win32.UserPreferenceCategory.General) return;
        Ui(() =>
        {
            UpdateTrayIcon();
            if (_settings.Theme == "system") Brand.Apply(_app, "system");
        });
    }

    // ------------------------------------------------------------------ last watched

    public sealed record LastSpot(string What, string Where, string When, string State)
    {
        /// <summary>"47, Season 1 Part 1, Episode 5 on phone, today at 00:48 (stopped at 9:38)"</summary>
        public string Full => $"{What} on {Where}, {When} ({State})";
    }

    private LastSpot? _last;
    private bool _lastStale = true;

    /// <summary>While nothing plays: the newest spot from any device, so the tray and the Shows window say something useful.</summary>
    public LastSpot? LastWatched(List<Library.LibShow>? shows = null)
    {
        if (!_lastStale && shows == null) return _last;
        _lastStale = false;
        try
        {
            var known = (shows ?? CurrentShows()).SelectMany(s => s.Episodes.Concat(s.Specials).Where(e => e.State != null).Select(e => (Show: s, Ep: e))).ToList();
            if (known.Count == 0) return _last = null;
            var (show, ep) = known.MaxBy(x => x.Ep.State!.Ts);
            var r = ep.State!;
            // A section named after its series says it already ("Strike the Tide II, Episode 3"); "Season 2" needs the show.
            bool named = ep.Section.Length > 0 && ep.Kind == Tempus.Core.Shelf.Kind.Episode
                         && !System.Text.RegularExpressions.Regex.IsMatch(ep.Section, @"^(Season|Part|Series)(?![a-z])", System.Text.RegularExpressions.RegexOptions.IgnoreCase);
            string what = show.Group == EpisodeLabel.OtherGroup ? ep.Title ?? ep.Label.Spoken : named ? ep.Spoken : $"{TitleOf(show)}, {ep.Spoken}";
            string where = r.Device == _settings.DeviceId ? "this PC" : r.Device;
            var local = r.Ts.ToLocalTime();
            string when = local.Date == DateTime.Today ? "today at " + local.ToString("HH:mm", System.Globalization.CultureInfo.InvariantCulture)
                : local.Date == DateTime.Today.AddDays(-1) ? "yesterday at " + local.ToString("HH:mm", System.Globalization.CultureInfo.InvariantCulture)
                : "on " + local.ToString("d MMM", System.Globalization.CultureInfo.CurrentCulture);
            return _last = new LastSpot(what, where, when, r.Watched ? "finished" : $"stopped at {Clock(r.Pos)}");
        }
        catch (Exception ex)
        {
            Log.Line($"[tray] last watched: {ex.Message}");
            return _last = null;
        }
    }

    /// <summary>History changed (a save here or a file from another device): the tray line follows.</summary>
    private void LastChanged()
    {
        _lastStale = true;
        OnTrackerStatus(TrackerStatus);
    }

    private void OnTrackerStatus(TrackerStatus s)
    {
        bool idle = s.State is TrackerState.VlcUnreachable or TrackerState.Idle;
        var last = idle ? LastWatched() : null;
        string text = s.State switch
        {
            TrackerState.NotConfigured => "Not set up yet",
            TrackerState.VlcAuthFailed => "VLC rejected the password",
            _ when last != null => $"Last watched: {last.What}",
            TrackerState.VlcUnreachable => "Nothing watched yet",
            TrackerState.Idle => "VLC is open, nothing playing",
            _ => $"Watching {s.Title}",
        };
        _statusItem.Header = text;
        string name = Program.TestCopy ? Program.AppName + " (test copy)" : Program.AppName;
        string tip = last != null ? $"{name} · Last watched: {last.What} ({last.Where})" : $"{name}: {text}";
        _tray.ToolTipText = tip.Length > 127 ? tip[..127] : tip;
        if (_trayState != s.State)
        {
            _trayState = s.State;
            UpdateTrayIcon();
        }
        _shows?.ShowTrackerStatus(s);
    }

    private async Task UpdateSyncItemAsync()
    {
        if (!_settings.BuiltInSync) { _syncItem.Header = "Sync: your own Syncthing folder"; return; }
        if (_holdEngine) { _syncItem.Header = "Sync: starts once the introduction is done"; return; }
        if (!_engine.Running) { _syncItem.Header = "Sync: starting…"; return; }
        try
        {
            var devices = await _engine.DevicesAsync();
            int on = devices.Count(d => d.Connected);
            _syncItem.Header = devices.Count == 0 ? "Sync: on, no devices paired yet"
                : $"Sync: on, {on} of {devices.Count} device{(devices.Count == 1 ? "" : "s")} connected";
        }
        catch { _syncItem.Header = "Sync: on"; }
    }

    // ------------------------------------------------------------------ settings, store, engine

    private void ApplySettings()
    {
        _watcher?.Dispose();
        _watcher = null;
        _store = null;
        if (_settings.IsComplete)
        {
            try
            {
                Directory.CreateDirectory(_settings.ProgressFolder);
                _store = new ProgressStore(_settings.ProgressFolder, _settings.DeviceId);
                try
                {
                    int removed = _store.Compact();
                    if (removed > 0) Log.Line($"[startup] compacted own file, dropped {removed} old line(s)");
                }
                // The engine reading the file can block the swap; the tidy-up waits for next time, the store is fine.
                catch (Exception ex) { Log.Line($"[startup] couldn't tidy our progress file this time: {ex.Message}"); }
                WatchFolder(_settings.ProgressFolder);
            }
            catch (Exception ex)
            {
                Log.Line($"[settings] progress folder unusable: {ex.Message}");
                _store = null;
            }
        }
        _tracker.Configure(_settings);
        _shows?.RefreshData();
        _ = ApplyEngineAsync();
    }

    private bool _updating;

    /// <summary>"Update now": download, check, run the installer (which closes this copy and starts the new one).</summary>
    public async Task<string?> UpdateNowAsync(IProgress<int>? progress = null)
    {
        if (AvailableUpdate is not { } r || _updating) return null;
        _updating = true;
        try
        {
            string? error = await Updates.InstallAsync(r, progress);
            if (error != null) Notices.Plain("The update didn't go through", error);
            return error;
        }
        finally { _updating = false; }
    }

    public async Task CheckForUpdateAsync(bool quiet = false)
    {
        if (!_settings.CheckUpdates) return;
        var r = await Updates.LatestAsync();
        AvailableUpdate = r != null && Updates.WorthMentioning(r, _settings) ? r : null;
        if (AvailableUpdate != null && !quiet)
        {
            Log.Line($"[update] {AvailableUpdate.Version} is out");
            Notices.UpdateAvailable(AvailableUpdate);
        }
    }

    private void Save(AppSettings next)
    {
        MoveHistoryIfRenamed(_settings, next);
        bool foldersChanged = !next.VideoFolders.SequenceEqual(_settings.VideoFolders, StringComparer.OrdinalIgnoreCase);
        bool themeChanged = next.Theme != _settings.Theme;
        _settings = next;
        try { _settings.Save(); }
        catch (Exception ex) { Log.Line($"[settings] save failed: {ex.Message}"); }
        if (themeChanged) Brand.Apply(_app, _settings.Theme);
        ApplySettings();
        ApplyLibrarySettings();
        if (foldersChanged) _ = RescanAsync();
    }

    private async Task ApplyRemovalsAsync()
    {
        if (_store is not { } s) return;
        try { await _engine.ApplyRemovalsAsync(s.GoneDevices()); }
        catch (Exception ex) { Log.Line($"[engine] couldn't apply a removal: {ex.Message}"); }
    }

    /// <summary>The engine runs whenever Signum does, in built-in mode; retried every 30 s if it won't start.</summary>
    private async Task ApplyEngineAsync()
    {
        if (_engineBusy || _holdEngine) return;
        _engineBusy = true;
        try
        {
            if (_settings.BuiltInSync && _settings.IsComplete)
            {
                await _engine.StartAsync();
                try { await _engine.AnnounceNameAsync(_settings.DeviceId); }
                catch (Exception ex) { Log.Line($"[engine] couldn't announce our name: {ex.Message}"); }
            }
            else await _engine.StopAsync();
        }
        catch (Exception ex)
        {
            Log.Line($"[engine] couldn't start: {ex.Message}");
            if (!_engineWarned)
            {
                _engineWarned = true; // once; it keeps retrying quietly
                // Our own message (engine missing) is written for people; anything else stays in the log.
                Notices.Plain("Sync couldn't start yet", (ex is FileNotFoundException ? ex.Message + " " : "") + "Signum keeps trying in the background.");
            }
        }
        finally { _engineBusy = false; }
    }

    /// <summary>The first-run window pairs before settings are saved: start the engine early, under the chosen name.</summary>
    public async Task<bool> StartEngineEarlyAsync(string name)
    {
#if DEBUG
        if (_render) return false;
#endif
        _holdEngine = false;
        try
        {
            await _engine.StartAsync();
            await _engine.AnnounceNameAsync(name);
            return true;
        }
        catch (Exception ex)
        {
            Log.Line($"[engine] early start failed: {ex.Message}");
            return false;
        }
    }

    private void WatchFolder(string folder)
    {
        // Syncthing delivers other devices' files by writing a temp file and renaming it into place.
        _watcher = new FileSystemWatcher(folder, "progress-*.jsonl")
        {
            NotifyFilter = NotifyFilters.FileName | NotifyFilters.LastWrite | NotifyFilters.Size,
        };
        FileSystemEventHandler changed = (_, e) =>
        {
            Ui(DebouncedRefresh);
            // Our own save: have the engine send it now, not at its next periodic scan.
            if (_settings.BuiltInSync && _engine.Running && e.Name == ProgressStore.FileNameFor(_settings.DeviceId))
                _ = _engine.ScanNowAsync(e.Name);
        };
        _watcher.Changed += changed;
        _watcher.Created += changed;
        _watcher.Deleted += changed;
        _watcher.Renamed += (_, _) => Ui(DebouncedRefresh);
        _watcher.EnableRaisingEvents = true;
    }

    private void DebouncedRefresh()
    {
        _refreshDebounce.Stop();
        _refreshDebounce.Start();
    }

    /// <summary>Backstop for the folder watcher, which can miss a rename now and then.</summary>
    private void CheckFolder()
    {
        if (_store == null || _shows == null) return;
        try
        {
            var stamp = Directory.GetFiles(_store.Folder, "progress-*.jsonl").Select(File.GetLastWriteTimeUtc).DefaultIfEmpty().Max();
            if (stamp != _folderStamp) { _folderStamp = stamp; _shows.RefreshData(); }
        }
        catch { /* folder busy; next tick */ }
    }

    /// <summary>From a Syncthing folder to the built-in engine, bringing this PC's own history along.</summary>
    public bool SwitchToBuiltIn(Window? owner)
    {
        if (!AskWindow.Ask(owner, "Switch to built-in sync?",
                "Signum can sync on its own, without the Syncthing app.\n\n" +
                "Your saved positions on this PC move with it. Your phone and tablet switch the same way, " +
                "then you pair each one once.",
                "Switch"))
            return false;
        int moved = 0;
        try { moved = ImportOwnFile(_settings.SyncFolder, AppSettings.EngineSyncDir, _settings.DeviceId); }
        catch (Exception ex) { Log.Line($"[sync] couldn't bring the old file along: {ex.Message}"); }
        var next = _settings.Clone();
        next.Sync = "builtin";
        Log.Line($"[sync] switched to built-in sync, brought {moved} record(s) along");
        Save(next);
        return true;
    }

    /// <summary>Appends lines from our old file that the new one doesn't have yet.</summary>
    private static int ImportOwnFile(string fromFolder, string toFolder, string deviceId)
    {
        string from = Path.Combine(fromFolder, ProgressStore.FileNameFor(deviceId));
        if (string.IsNullOrWhiteSpace(fromFolder) || !File.Exists(from)) return 0;
        Directory.CreateDirectory(toFolder);
        string to = Path.Combine(toFolder, ProgressStore.FileNameFor(deviceId));
        var have = File.Exists(to) ? File.ReadAllLines(to).ToHashSet() : [];
        var add = File.ReadAllLines(from).Where(l => l.Trim().Length > 0 && !have.Contains(l)).ToList();
        if (add.Count == 0) return 0;
        string before = File.Exists(to) ? File.ReadAllText(to) : "";
        string sep = before.Length > 0 && !before.EndsWith('\n') ? "\n" : "";
        File.AppendAllText(to, sep + string.Join("\n", add) + "\n");
        return add.Count;
    }

    /// <summary>A new name for this PC: its history moves along, so every device shows the new name.</summary>
    private static void MoveHistoryIfRenamed(AppSettings before, AppSettings after)
    {
        if (before.DeviceId == after.DeviceId || string.IsNullOrEmpty(before.DeviceId)) return;
        try
        {
            int n = ProgressStore.MoveToName(after.ProgressFolder, before.DeviceId, after.DeviceId);
            Log.Line($"[settings] renamed {before.DeviceId} -> {after.DeviceId}, moved {n} record(s)");
        }
        catch (Exception ex) { Log.Line($"[settings] couldn't move the history to the new name: {ex.Message}"); }
    }

    // ------------------------------------------------------------------ windows

    public void OpenShows()
    {
        if (SetupStillOpen()) return;
        if (_shows != null) { Bring(_shows); return; }
        _shows = new ShowsWindow(this);
        var opened = _shows;
        _shows.Closed += (_, _) => { if (_shows == opened) _shows = null; }; // an older copy closing must not cut off the live one
        _shows.Show();
        Bring(_shows);
    }

    /// <summary>The Shows window's sort, kept without going through Settings (nothing else needs to change).</summary>
    /// <summary>The Shows window's list width, saved when the divider is let go.</summary>
    public void RememberListWidth(double width)
    {
        _settings.ShowListWidth = Math.Round(width);
        try { _settings.Save(); }
        catch (Exception ex) { Log.Line($"[settings] save failed: {ex.Message}"); }
    }

    /// <summary>"Move to Films / Specials / Extras": kept per file on this PC, like the phone's choice.</summary>
    public void Place(IEnumerable<string> relPaths, string show, Tempus.Core.Shelf.Kind kind)
    {
        foreach (string rel in relPaths) _settings.Placements[rel] = new Tempus.Core.Shelf.Placement(show, kind);
        try { _settings.Save(); }
        catch (Exception ex) { Log.Line($"[settings] save failed: {ex.Message}"); }
    }

    public void RememberSort(bool recent)
    {
        _settings.SortRecent = recent;
        try { _settings.Save(); }
        catch (Exception ex) { Log.Line($"[settings] save failed: {ex.Message}"); }
    }

    public void OpenSettings(string? page = null)
    {
        if (SetupStillOpen()) return;
        if (_settingsWindow != null) { if (page != null) _settingsWindow.ShowPage(page); Bring(_settingsWindow); return; }
        _settingsWindow = new SettingsWindow(this, _settings);
        if (page != null) _settingsWindow.ShowPage(page);
        if (_settingsWindow.ShowDialog() == true)
        {
            bool artWas = _settings.FetchArt;
            _holdEngine = false; // set up through Settings instead of the introduction: sync can start
            Save(_settingsWindow.Result);
            if (_settingsWindow.ArtForAll && _store is { } st)
                st.Append(KeyMap.Setting("artwork", _settings.FetchArt ? "on" : "off", st.DeviceId, DateTimeOffset.UtcNow));
            if (artWas != _settings.FetchArt) OnArtChanged();
        }
        _settingsWindow = null;
    }

    public void OpenWelcome()
    {
        if (SetupStillOpen()) return;
        // Setup replaces what these windows show, and they'd only sit greyed out behind it.
        foreach (Window? w in new Window?[] { _shows, _settingsWindow, _pair, _help }) w?.Close();
        _welcome = new WelcomeWindow(this, _settings);
        if (_welcome.ShowDialog() == true)
        {
            var next = _welcome.Result;
            if (!_settings.BuiltInSync && next.BuiltInSync && _settings.IsComplete)
            {
                try { ImportOwnFile(_settings.SyncFolder, AppSettings.EngineSyncDir, _settings.DeviceId); }
                catch (Exception ex) { Log.Line($"[sync] couldn't bring the old file along: {ex.Message}"); }
            }
            _holdEngine = false;
            Save(next);
            OpenShows();
        }
        _welcome = null;
    }

    public void OpenPair()
    {
        if (SetupStillOpen()) return;
        // Setup was closed before it finished: pairing lives there, with the network explanation first.
        if (_holdEngine) { OpenWelcome(); return; }
        if (!_settings.BuiltInSync && !SwitchToBuiltIn(null)) return;
        if (_pair != null) { Bring(_pair); return; }
        _pair = new PairWindow(_engine, _settings.DeviceId);
        var opened = _pair;
        _pair.Closed += (_, _) => { if (_pair == opened) _pair = null; };
        _pair.Show();
        Bring(_pair);
    }

    public void OpenHelp()
    {
        if (SetupStillOpen()) return;
        if (_help != null) { Bring(_help); return; }
        _help = new HelpWindow(this);
        var opened = _help;
        _help.Closed += (_, _) => { if (_help == opened) _help = null; };
        _help.Show();
        Bring(_help);
    }

    /// <summary>Setup saves nothing until Finish, so while it's open the other windows would show an empty app; bring setup back instead.</summary>
    private bool SetupStillOpen()
    {
        if (_welcome is not { IsLoaded: true }) return false;
        // Setup's own folder picker or message box, if one is open, goes in front (setup comes along under
        // it). Windows lets us bring only one window forward, so it's either that or setup itself.
        var hwnd = new System.Windows.Interop.WindowInteropHelper(_welcome).Handle;
        var popup = GetLastActivePopup(hwnd);
        if (popup != IntPtr.Zero && popup != hwnd) SetForegroundWindow(popup);
        else Bring(_welcome);
        return true;
    }

    [System.Runtime.InteropServices.DllImport("user32.dll")]
    private static extern IntPtr GetLastActivePopup(IntPtr hwnd);

    [System.Runtime.InteropServices.DllImport("user32.dll")]
    [return: System.Runtime.InteropServices.MarshalAs(System.Runtime.InteropServices.UnmanagedType.Bool)]
    private static extern bool SetForegroundWindow(IntPtr hwnd);

    private static void Bring(Window w)
    {
        if (w.WindowState == WindowState.Minimized) w.WindowState = WindowState.Normal;
        w.Activate();
    }

    /// <summary>
    /// Windows is logging off or shutting down. Save first, then let the engine stop in the background,
    /// so Windows gets its answer straight away. The shutdown that follows only waits briefly for it.
    /// </summary>
    public void EndSession()
    {
        Log.Line("[app] Windows is ending the session");
        try { _tracker.SaveNow(); } catch (Exception ex) { Log.Line($"[app] last save failed: {ex.Message}"); }
        _engine.BeginStop();
    }

    public void Exit()
    {
        _tray.Visibility = Visibility.Collapsed;
        _app.Shutdown();
    }

    public void Dispose()
    {
        Microsoft.Win32.SystemEvents.UserPreferenceChanged -= OnSystemThemeChanged;
        _showWait.Unregister(null);
        _quitWait.Unregister(null);
        _showEvent.Dispose();
        _quitEvent.Dispose();
        _engineRetry.Stop();
        _folderCheck.Stop();
        _tracker.Dispose();
        _engine.Dispose();
        _watcher?.Dispose();
        _tray.Dispose();
        try { ToastNotificationManagerCompat.History.Clear(); } catch { /* nothing shown, or toasts unavailable */ }
    }

    public static string Clock(long ms)
    {
        var t = TimeSpan.FromMilliseconds(ms);
        return t.TotalHours >= 1 ? t.ToString(@"h\:mm\:ss", CultureInfo.InvariantCulture) : t.ToString(@"m\:ss", CultureInfo.InvariantCulture);
    }
}
