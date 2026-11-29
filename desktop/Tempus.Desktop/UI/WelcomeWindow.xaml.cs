using Tempus.Desktop.Diagnostics;
using System.Windows;
using System.Windows.Controls;
using System.Windows.Media;
using Tempus.Core;
using Tempus.Desktop.Settings;
using Tempus.Desktop.Sync;
using Tempus.Desktop.Vlc;

namespace Tempus.Desktop.UI;

/// <summary>
/// First run, one step at a time with a rail showing where you are. Each step says why it's
/// needed and ends in a proof line; pairing happens right here, no Syncthing app needed.
/// </summary>
public partial class WelcomeWindow : Window
{
    private static readonly string[] Steps = ["Welcome", "Before you start", "VLC", "This PC's name", "Pair your devices", "Your shows", "Done"];

    private readonly TrayHost _host;
    private readonly StackPanel[] _pages;
    private readonly System.Windows.Threading.DispatcherTimer _tick = new() { Interval = TimeSpan.FromSeconds(1) };
    private readonly string _session = Pairing.NewSession();
    private int _page;
    private int _noticeWait;
    private bool _builtIn;
    private bool _engineAsked;
    private (string Id, string Name)? _pending;
    private string _shownDevices = "";

    public AppSettings Result { get; }

    public WelcomeWindow(TrayHost host, AppSettings current)
    {
        _host = host;
        Result = current.Clone();
        InitializeComponent();
        App.Prepare(this);
        _pages = [Page0, Page1, Page2, Page3, Page4, Page5, Page6];
        _builtIn = Result.BuiltInSync || !current.IsComplete;
        // The genuine-copy notice gets five seconds the first time through.
        _noticeWait = host.FirstRun ? 5 : 0;
        // Run again later, the box shows what's set now, so Finish doesn't quietly turn it back on.
        if (!host.FirstRun)
        {
            try { StartWithWindows.IsChecked = StartupRegistration.IsEnabled(); } catch { }
        }

        NoticeTitle.Text = Official.NoticeTitle;
        NoticeSubtitle.Text = Official.NoticeSubtitle;
        NoticeBody.Text = Official.NoticeBody;
        ProjectLink.Content = Official.ProjectPage.Replace("https://", "");
        ProjectLink.Click += (_, _) => Official.Open(Official.ProjectPage);

        SetUpVlc.Click += (_, _) => DoVlcSetup();
        TestVlc.Click += async (_, _) => await TestVlcAsync();
        GetVlc.Click += (_, _) => Official.Open("https://www.videolan.org/vlc/");

        DeviceName.Text = Result.DeviceId;
        StartSync.Click += async (_, _) => { _networkExplained = true; await RefreshPairAsync(); };
        AddVideoFolder.Click += (_, _) =>
        {
            var dlg = new Microsoft.Win32.OpenFolderDialog { Title = "Pick a folder with your shows or films", Multiselect = true };
            if (dlg.ShowDialog(this) != true) return;
            foreach (var f in dlg.FolderNames)
                if (!Result.VideoFolders.Contains(f, StringComparer.OrdinalIgnoreCase)) Result.VideoFolders.Add(f);
            ShowVideoFolders();
        };
        RemoveVideoFolder.Click += (_, _) =>
        {
            if (VideoFolderList.SelectedItem is not string f) return;
            Result.VideoFolders.RemoveAll(x => string.Equals(x, f, StringComparison.OrdinalIgnoreCase));
            ShowVideoFolders();
        };
        ShowVideoFolders();
        DeviceName.TextChanged += (_, _) => { NameError.Text = ""; UpdateButtons(); };

        Yes.Click += async (_, _) => await AnswerAsync(true);
        No.Click += async (_, _) => await AnswerAsync(false);
        ModeLink.Click += (_, _) => { _builtIn = !_builtIn; ShowPairMode(); };
        StFolders.SelectionChanged += (_, _) => FolderPicked();

        BackButton.Click += (_, _) => GoTo(_page - 1);
        NextButton.Click += (_, _) => Next();
        SkipButton.Click += (_, _) => GoTo(_page + 1);

        _tick.Tick += async (_, _) => await TickAsync();
        _tick.Start();
        Closed += (_, _) => _tick.Stop();
        Loaded += (_, _) => GoTo(0);
    }

    // ------------------------------------------------------------------ navigation

    /// <summary>For RenderHarness: jump straight to a step.</summary>
    internal void ShowStep(int page) => GoTo(page);

    private void GoTo(int page)
    {
        _page = Math.Clamp(page, 0, _pages.Length - 1);
        for (int i = 0; i < _pages.Length; i++) _pages[i].Visibility = i == _page ? Visibility.Visible : Visibility.Collapsed;
        if (_page == 2) RefreshVlc();
        if (_page == 4) ShowPairMode();
        if (_page == 6) NetworkLater.Visibility = _builtIn && !_host.Engine.Running ? Visibility.Visible : Visibility.Collapsed;
        DrawRail();
        UpdateButtons();
    }

    private void Next()
    {
        if (_page == 3)
        {
            string name = DeviceName.Text.Trim();
            if (!ProgressStore.IsValidDeviceId(name)) { NameError.Text = "Use lowercase letters, numbers and dashes."; return; }
            if (EngineHost.NameTakenBy(Result, name) is { } taken) { NameError.Text = taken + " Try another, like pc-2 or laptop."; return; }
            Result.DeviceId = name;
        }
        if (_page == _pages.Length - 1) { Finish(); return; }
        GoTo(_page + 1);
    }

    private void UpdateButtons()
    {
        BackButton.Visibility = _page > 0 ? Visibility.Visible : Visibility.Hidden;
        SkipButton.Visibility = _page is 4 || (_page == 5 && Result.VideoFolders.Count == 0) ? Visibility.Visible : Visibility.Collapsed;
        NextButton.Content = _page switch
        {
            0 => "Get started",
            1 => _noticeWait > 0 ? $"I understand ({_noticeWait})" : "I understand",
            6 => "Finish",
            _ => "Next",
        };
        NextButton.IsEnabled = _page switch
        {
            1 => _noticeWait == 0,
            3 => ProgressStore.IsValidDeviceId(DeviceName.Text.Trim()),
            4 => _builtIn || Result.SyncFolder.Trim().Length > 0,
            _ => true,
        };
    }

    /// <summary>Steps down the left: done ones ticked in teal, the current one in gold.</summary>
    private void DrawRail()
    {
        Rail.Children.Clear();
        for (int i = 0; i < Steps.Length; i++)
        {
            var row = new StackPanel { Orientation = Orientation.Horizontal, Margin = new Thickness(0, 0, 0, 14) };
            row.Children.Add(new TextBlock
            {
                Text = i < _page ? "✓" : (i + 1).ToString("00"),
                FontFamily = i < _page ? Brand.Sans : Brand.Mono, Width = 26,
                Foreground = (Brush)FindResource(i < _page ? "Teal" : i == _page ? "Gold" : "Dim"),
            });
            row.Children.Add(new TextBlock
            {
                Text = Steps[i],
                FontWeight = i == _page ? FontWeights.SemiBold : FontWeights.Normal,
                Foreground = (Brush)FindResource(i == _page ? "Ink" : "Dim"),
            });
            Rail.Children.Add(row);
        }
    }

    private async Task TickAsync()
    {
        if (_noticeWait > 0 && _page == 1)
        {
            _noticeWait--;
            UpdateButtons();
        }
        if (_page == 4 && _builtIn) await RefreshPairAsync();
    }

    // ------------------------------------------------------------------ VLC

    private void RefreshVlc()
    {
        var (on, _, _) = VlcSetup.Current();
        (VlcStatus.Text, VlcStatus.Foreground) =
            !VlcSetup.IsInstalled() ? ("VLC doesn't seem to be installed on this PC yet.", (Brush)FindResource("Problem"))
            : on ? ("✓ VLC's web interface is already on.", (Brush)FindResource("Teal"))
            : ("VLC is installed. Its web interface still needs switching on.", (Brush)FindResource("Ink"));
    }

    private void DoVlcSetup()
    {
        var r = VlcSetup.Enable();
        if (r.Password != null)
        {
            Result.VlcPassword = r.Password;
            Result.VlcPort = r.Port;
        }
        bool ok = r.Outcome is VlcSetup.Outcome.Done or VlcSetup.Outcome.AlreadyOn;
        VlcResult.Text = (ok ? "✓ " : "") + r.Message;
        VlcResult.Foreground = (Brush)FindResource(ok ? "Teal" : "Dim");
        RefreshVlc();
    }

    private async Task TestVlcAsync()
    {
        VlcResult.Text = "Checking…";
        using var vlc = new VlcClient(Result.VlcPort, Result.VlcPassword);
        var st = await vlc.GetStatusAsync();
        (VlcResult.Text, VlcResult.Foreground) = st.State switch
        {
            VlcState.Unreachable => ("Can't reach VLC. Is it running? If you just set it up, start (or restart) VLC and test again.", (Brush)FindResource("Problem")),
            VlcState.AuthFailed => ("VLC answered but the password doesn't match. Close VLC and press Set it up for me again.", (Brush)FindResource("Problem")),
            _ => ("✓ Connected to VLC.", (Brush)FindResource("Teal")),
        };
    }

    // ------------------------------------------------------------------ pairing

    private void ShowPairMode()
    {
        PairBuiltIn.Visibility = _builtIn ? Visibility.Visible : Visibility.Collapsed;
        PairFolder.Visibility = _builtIn ? Visibility.Collapsed : Visibility.Visible;
        ModeLink.Content = _builtIn ? "Use my own Syncthing folder instead (advanced)" : "Use built-in sync instead (recommended)";
        if (!_builtIn) FillSyncthingFolders();
        UpdateButtons();
    }

    private bool _networkExplained;

    private async Task RefreshPairAsync()
    {
        var engine = _host.Engine;
        // Sync starts on the user's word, right after reading why Windows is about to ask about the network.
        bool waiting = !engine.Running && !_networkExplained;
        NetworkIntro.Visibility = waiting ? Visibility.Visible : Visibility.Collapsed;
        PairIntro.Visibility = PairArea.Visibility = waiting ? Visibility.Collapsed : Visibility.Visible;
        if (waiting) return;
        if (!engine.Running)
        {
            PairStatus.Text = "Starting sync…";
            if (!_engineAsked)
            {
                _engineAsked = true;
                string name = ProgressStore.IsValidDeviceId(DeviceName.Text.Trim()) ? DeviceName.Text.Trim() : Result.DeviceId;
                if (!await _host.StartEngineEarlyAsync(name)) PairStatus.Text = "Sync couldn't start yet. Skip this for now and pair later from the tray icon.";
            }
            return;
        }
        if (Qr.Source == null) Qr.Source = PairWindow.QrImage(engine.Invite(Result.DeviceId, _session));
        PairStatus.Text = "Waiting for your phone or tablet to scan the code.";
        try
        {
            if (_pending == null)
            {
                var p = (await engine.PendingAsync()).FirstOrDefault();
                if (p.Id != null)
                {
                    _pending = p;
                    ConfirmText.Text = $"Pair with \"{p.Name}\"? Check that it shows the same code:";
                    Code.Text = Pairing.ConfirmationCode(engine.DeviceId, p.Id, _session);
                    Confirm.Visibility = Visibility.Visible;
                }
            }
            var devices = await engine.DevicesAsync();
            string key = string.Join("|", devices.Select(d => $"{d.Id}:{d.Name}:{d.Connected}"));
            if (key != _shownDevices)
            {
                _shownDevices = key;
                PairWindow.FillDevices(Devices, devices);
                var on = devices.FirstOrDefault(d => d.Connected);
                if (on != null)
                {
                    PairProof.Text = $"✓ Paired with {on.Name}. Your progress syncs from now on.";
                    PairWorking.Visibility = Visibility.Collapsed;
                    _joiningSince = null;
                }
            }
            if (_joiningSince is { } since && DateTime.UtcNow - since > TimeSpan.FromMinutes(1))
                PairProof.Text = "Still connecting. Both devices need to be on: on the same Wi-Fi, or each with its own internet connection. Signum keeps trying.";
        }
        catch { /* engine busy; next tick */ }
    }

    private DateTime? _joiningSince;

    private async Task AnswerAsync(bool accept)
    {
        if (_pending is not { } p) return;
        Confirm.Visibility = Visibility.Collapsed;
        _pending = null;
        try
        {
            if (accept) await _host.Engine.AcceptAsync(p.Id, p.Name);
            else await _host.Engine.RejectAsync(p.Id);
            PairProof.Text = accept ? $"Connecting to {p.Name}…" : "Not paired. Nothing was shared with that device.";
            if (accept) { PairWorking.Visibility = Visibility.Visible; _joiningSince = DateTime.UtcNow; }
        }
        catch (Exception ex)
        {
            Log.Line($"[pair] answer failed: {ex.Message}");
            PairProof.Text = "That didn't go through. Give it a moment and try again.";
        }
    }

    private void FillSyncthingFolders()
    {
        StFolders.Items.Clear();
        foreach (var f in SyncthingInfo.Folders()) StFolders.Items.Add(f);
        StFolders.Items.Add("Other folder…");
        StFolders.SelectedItem = StFolders.Items.OfType<SyncthingInfo.Folder>()
            .FirstOrDefault(f => string.Equals(f.Path.TrimEnd('\\'), Result.SyncFolder.TrimEnd('\\'), StringComparison.OrdinalIgnoreCase));
        FolderShown.Text = Result.SyncFolder.Length > 0 ? Result.SyncFolder : "No folder picked yet.";
    }

    private void FolderPicked()
    {
        if (StFolders.SelectedItem is SyncthingInfo.Folder f) Result.SyncFolder = f.Path;
        else if (Equals(StFolders.SelectedItem, "Other folder…"))
        {
            var dlg = new Microsoft.Win32.OpenFolderDialog { Title = "Pick the folder Syncthing shares between your devices" };
            if (dlg.ShowDialog(this) == true) Result.SyncFolder = dlg.FolderName;
        }
        FolderShown.Text = Result.SyncFolder.Length > 0 ? Result.SyncFolder : "No folder picked yet.";
        UpdateButtons();
    }

    // ------------------------------------------------------------------ finish

    private void ShowVideoFolders()
    {
        VideoFolderList.ItemsSource = Result.VideoFolders.ToList();
        RemoveVideoFolder.IsEnabled = Result.VideoFolders.Count > 0;
        if (IsLoaded) UpdateButtons();
    }

    private void Finish()
    {
        Result.Sync = _builtIn ? "builtin" : "folder";
        if (!_builtIn)
        {
            try { Directory.CreateDirectory(Result.SyncFolder); }
            catch (Exception ex)
            {
                Log.Line($"[settings] sync folder: {ex.Message}");
                AskWindow.Tell(this, "Signum can't use that folder", "Pick one you can save files in, like one in Documents.");
                GoTo(4);
                return;
            }
        }
        try { StartupRegistration.SetEnabled(StartWithWindows.IsChecked == true); } catch { /* registry blocked; not fatal */ }
        DialogResult = true;
    }
}
