using Tempus.Desktop.Diagnostics;
using System.Windows;
using Tempus.Core;
using Tempus.Desktop.Settings;
using Tempus.Desktop.Sync;
using Tempus.Desktop.Vlc;

namespace Tempus.Desktop.UI;

/// <summary>Settings in the same groups as the phone: Playback, VLC, Devices &amp; sync, Look, Startup.</summary>
public partial class SettingsWindow : Window
{
    private readonly TrayHost _host;
    public AppSettings Result { get; }
    /// <summary>The artwork choice should reach the other devices too.</summary>
    public bool ArtForAll { get; private set; }

    private static string _lastPage = "PagePlayback";

    /// <summary>Opens on one group: "PageLibrary" for the folders, and so on.</summary>
    public void ShowPage(string page) =>
        Nav.SelectedItem = Nav.Items.Cast<System.Windows.Controls.ListBoxItem>().FirstOrDefault(i => (string)i.Tag == page) ?? Nav.Items[0];

    public SettingsWindow(TrayHost host, AppSettings current)
    {
        _host = host;
        Result = current.Clone();
        InitializeComponent();
        App.Prepare(this);

        // One group at a time; reopening Settings goes back to the last one.
        Nav.SelectionChanged += (_, _) =>
        {
            if (Nav.SelectedItem is not System.Windows.Controls.ListBoxItem { Tag: string page }) return;
            foreach (var p in new FrameworkElement[] { PagePlayback, PageVlc, PageLibrary, PageDevices, PageLook, PageSignum })
                p.Visibility = p.Name == page ? Visibility.Visible : Visibility.Collapsed;
            Pages.ScrollToTop();
            _lastPage = page;
        };
        ShowPage(_lastPage);

        ModeJump.IsChecked = Result.Resume == "jump";
        ModeAsk.IsChecked = Result.Resume == "ask";
        ModeOff.IsChecked = Result.Resume == "off";
        foreach (var r in new[] { ModeJump, ModeAsk, ModeOff }) r.Checked += (_, _) => UpdateHints();
        Rewind.ItemsSource = new[] { "No", "5 s", "10 s", "30 s" };
        Rewind.SelectedIndex = Array.IndexOf(new[] { 0, 5, 10, 30 }, Result.RewindSeconds) is int i and >= 0 ? i : 0;
        WatchedAt.ItemsSource = new[] { "85%", "90%", "95%" };
        WatchedAt.SelectedIndex = Array.IndexOf(new[] { 85, 90, 95 }, Result.WatchedAtPercent) is int j and >= 0 ? j : 1;
        RestartOn.IsChecked = Result.RestartFinished;
        RestartOff.IsChecked = !Result.RestartFinished;
        Notify.IsChecked = Result.NotifyOnResume;
        OnlyOthers.IsChecked = Result.NotifyOnlyFromOtherDevices;
        Notify.Checked += (_, _) => UpdateHints();
        Notify.Unchecked += (_, _) => UpdateHints();

        Port.Text = Result.VlcPort.ToString();
        Password.Password = Result.VlcPassword;
        SetUpVlc.Click += (_, _) => DoVlcSetup();
        TestVlc.Click += async (_, _) => await TestAsync();
        UndoVlc.Click += (_, _) =>
        {
            if (!AskWindow.Ask(this, "Undo the VLC change?",
                    "VLC's settings go back to how they were before Signum changed them. Signum then can't see VLC " +
                    "until you use Set it up for me again.",
                    "Undo the change"))
                return;
            var (ok, msg) = VlcSetup.Undo();
            VlcResult.Text = msg;
            VlcResult.Foreground = (System.Windows.Media.Brush)FindResource(ok ? "Teal" : "Problem");
        };
        UndoVlc.IsEnabled = VlcSetup.OriginalBackup() != null;

        DeviceName.Text = Result.DeviceId;
        DeviceName.TextChanged += (_, _) => NameError.Text = "";
        Folder.Text = Result.SyncFolder;
        BrowseFolder.Click += (_, _) =>
        {
            var dlg = new Microsoft.Win32.OpenFolderDialog { Title = "Pick the folder Syncthing shares between your devices" };
            if (dlg.ShowDialog(this) == true) Folder.Text = dlg.FolderName;
        };
        PairButton.Click += (_, _) => _host.OpenPair();
        OpenFolderButton.Click += (_, _) => ShowsWindow.OpenFolder(_host.Store);
        QuitButton.Click += (_, _) => _host.Exit();
        SwitchButton.Click += (_, _) =>
        {
            if (_host.SwitchToBuiltIn(this)) { Result.Sync = "builtin"; UpdateHints(); }
        };

        ThemeSystem.IsChecked = Result.Theme is not ("light" or "dark");
        ThemeLight.IsChecked = Result.Theme == "light";
        ThemeDark.IsChecked = Result.Theme == "dark";
        StartWithWindows.IsChecked = StartupRegistration.IsEnabled();
        CheckUpdates.IsChecked = Result.CheckUpdates;

        FolderList.ItemsSource = Result.VideoFolders.ToList();
        AddFolder.Click += (_, _) =>
        {
            var dlg = new Microsoft.Win32.OpenFolderDialog { Title = "Pick a folder with your shows or films", Multiselect = true };
            if (dlg.ShowDialog(this) != true) return;
            foreach (var f in dlg.FolderNames)
                if (!Result.VideoFolders.Contains(f, StringComparer.OrdinalIgnoreCase)) Result.VideoFolders.Add(f);
            FolderList.ItemsSource = Result.VideoFolders.ToList();
            LibraryText.Text = "Signum looks through it when you press Save.";
        };
        RemoveFolder.Click += (_, _) =>
        {
            if (FolderList.SelectedItem is not string f) return;
            Result.VideoFolders.RemoveAll(x => string.Equals(x, f, StringComparison.OrdinalIgnoreCase));
            FolderList.ItemsSource = Result.VideoFolders.ToList();
        };
        ScanNow.Click += async (_, _) => await _host.RescanAsync();
        FolderMenuBox.IsChecked = Result.FolderMenu;
        if (Result.FolderMenu && _host.FolderMenuProblem is { } missing)
        {
            FolderMenuWarning.Text = $"Windows didn't keep {missing}. Turn this off, press Save, then turn it on and Save again. If it's still missing, Help > Report a problem says more.";
            FolderMenuWarning.Visibility = Visibility.Visible;
        }
        GroupShowsBox.IsChecked = Result.GroupShows;
        ArtBox.IsChecked = Result.FetchArt;
        ExplorerCardBox.IsChecked = Result.ExplorerCard;
        _host.LibraryChanged += ShowLibraryCounts;
        Closed += (_, _) => _host.LibraryChanged -= ShowLibraryCounts;
        ShowLibraryCounts();
        ListComfortable.IsChecked = Result.ListStyle is not ("compact" or "lined");
        ListCompact.IsChecked = Result.ListStyle == "compact";
        ListLined.IsChecked = Result.ListStyle == "lined";

        SaveButton.Click += (_, _) => Save();
        UpdateHints();
    }

    private void ShowLibraryCounts()
    {
        if (_host.Scanning) { LibraryText.Text = "Looking through your folders…"; return; }
        int videos = _host.Library.Files.Count;
        int shows = _host.Library.Files.Select(f => f.Key is { } k ? KeyMap.ShowOf(k) : null).Where(s => s != null).Distinct().Count();
        LibraryText.Text = _host.Settings.VideoFolders.Count == 0 ? "No folders yet."
            : $"{videos} video{(videos == 1 ? "" : "s")}, {shows} show{(shows == 1 ? "" : "s")}.";
    }

    private void UpdateHints()
    {
        ModeHint.Text = ModeAsk.IsChecked == true ? "A notification offers the jump. VLC stays put until you click it."
            : ModeOff.IsChecked == true ? "Signum still saves your progress, but never moves VLC."
            : "VLC jumps to the newest position from any of your devices.";
        OnlyOthers.IsEnabled = Notify.IsChecked == true;
        bool builtIn = Result.BuiltInSync;
        SyncText.Text = builtIn
            ? "Sync is built in. Pair a phone or tablet once and it finds your other devices by itself."
            : "Signum uses a folder your own Syncthing shares. It can also sync by itself: switch below.";
        FolderRow.Visibility = builtIn ? Visibility.Collapsed : Visibility.Visible;
        SwitchButton.Visibility = builtIn ? Visibility.Collapsed : Visibility.Visible;
        PairButton.Visibility = builtIn ? Visibility.Visible : Visibility.Collapsed;
    }

    private void DoVlcSetup()
    {
        var r = VlcSetup.Enable();
        if (r.Password != null)
        {
            Password.Password = r.Password;
            Port.Text = r.Port.ToString();
        }
        VlcResult.Text = r.Message;
        VlcResult.Foreground = (System.Windows.Media.Brush)FindResource(r.Outcome is VlcSetup.Outcome.Done or VlcSetup.Outcome.AlreadyOn ? "Teal" : "Dim");
        UndoVlc.IsEnabled = VlcSetup.OriginalBackup() != null;
    }

    private async Task TestAsync()
    {
        if (!int.TryParse(Port.Text, out int port) || port is < 1 or > 65535)
        {
            VlcResult.Text = "The port is a number from 1 to 65535 (VLC's own is 8080).";
            VlcResult.Foreground = (System.Windows.Media.Brush)FindResource("Problem");
            return;
        }
        VlcResult.Text = "Checking…";
        using var vlc = new VlcClient(port, Password.Password);
        var st = await vlc.GetStatusAsync();
        (VlcResult.Text, VlcResult.Foreground) = st.State switch
        {
            VlcState.Unreachable => ("Can't reach VLC. Is it running? If you just set it up, start (or restart) VLC.", (System.Windows.Media.Brush)FindResource("Problem")),
            VlcState.AuthFailed => ("VLC answered but the password doesn't match. Close VLC and use Set it up for me.", (System.Windows.Media.Brush)FindResource("Problem")),
            _ => ("Connected to VLC.", (System.Windows.Media.Brush)FindResource("Teal")),
        };
    }

    private void Save()
    {
        string name = DeviceName.Text.Trim();
        if (!ProgressStore.IsValidDeviceId(name)) { ShowPage("PageDevices"); NameError.Text = "Use lowercase letters, numbers and dashes."; DeviceName.Focus(); return; }
        if (EngineHost.NameTakenBy(Result, name) is { } taken) { ShowPage("PageDevices"); NameError.Text = taken + " Try another, like pc-2 or laptop."; DeviceName.Focus(); return; }
        if (!int.TryParse(Port.Text, out int port) || port is < 1 or > 65535) { ShowPage("PageVlc"); VlcResult.Text = "The port is a number from 1 to 65535."; Port.Focus(); return; }
        if (!Result.BuiltInSync)
        {
            if (string.IsNullOrWhiteSpace(Folder.Text)) { ShowPage("PageDevices"); SyncText.Text = "Pick the shared folder first."; return; }
            try { Directory.CreateDirectory(Folder.Text.Trim()); }
            catch (Exception ex)
            {
                Log.Line($"[settings] sync folder: {ex.Message}");
                SyncText.Text = "Signum can't use that folder. Pick one you can save files in, like one in Documents.";
                return;
            }
            Result.SyncFolder = Folder.Text.Trim();
        }

        Result.ResumeMode = ModeAsk.IsChecked == true ? "ask" : ModeOff.IsChecked == true ? "off" : "jump";
        Result.AutoResume = Result.ResumeMode != "off";
        Result.RewindSeconds = new[] { 0, 5, 10, 30 }[Math.Max(Rewind.SelectedIndex, 0)];
        Result.WatchedAtPercent = new[] { 85, 90, 95 }[Math.Max(WatchedAt.SelectedIndex, 0)];
        Result.RestartFinished = RestartOn.IsChecked == true;
        Result.NotifyOnResume = Notify.IsChecked == true;
        Result.NotifyOnlyFromOtherDevices = OnlyOthers.IsChecked == true;
        Result.VlcPort = port;
        Result.VlcPassword = Password.Password;
        Result.DeviceId = name;
        Result.Theme = ThemeLight.IsChecked == true ? "light" : ThemeDark.IsChecked == true ? "dark" : "system";
        Result.CheckUpdates = CheckUpdates.IsChecked == true;
        Result.FolderMenu = FolderMenuBox.IsChecked == true;
        Result.GroupShows = GroupShowsBox.IsChecked == true;
        Result.FetchArt = ArtBox.IsChecked == true;
        ArtForAll = ArtAllBox.IsChecked == true;
        Result.ExplorerCard = ExplorerCardBox.IsChecked == true;
        Result.ListStyle = ListCompact.IsChecked == true ? "compact" : ListLined.IsChecked == true ? "lined" : "comfortable";
        try { StartupRegistration.SetEnabled(StartWithWindows.IsChecked == true); } catch { /* registry blocked; not fatal */ }
        DialogResult = true;
    }
}
