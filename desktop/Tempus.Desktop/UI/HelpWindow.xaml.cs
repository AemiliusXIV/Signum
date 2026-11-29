using System.Text;
using System.Windows;
using Tempus.Desktop.Diagnostics;
using Tempus.Desktop.Settings;
using Tempus.Desktop.Vlc;

namespace Tempus.Desktop.UI;

/// <summary>Report a problem, the introduction again, and About (genuine-copy notice, licences).</summary>
public partial class HelpWindow : Window
{
    private readonly TrayHost _host;

    public HelpWindow(TrayHost host)
    {
        _host = host;
        InitializeComponent();
        App.Prepare(this);
        Version.Text = "Version " + typeof(HelpWindow).Assembly.GetName().Version?.ToString(3);
        NoticeTitle.Text = Official.NoticeTitle;
        NoticeSubtitle.Text = Official.NoticeSubtitle;
        NoticeBody.Text = Official.NoticeBody;
        ProjectLink.Content = Official.ProjectPage.Replace("https://", "");
        ProjectLink.Click += (_, _) => Official.Open(Official.ProjectPage);
        ShowUpdate();
        Loaded += async (_, _) => { await _host.CheckForUpdateAsync(quiet: true); ShowUpdate(); };
        GetUpdate.Click += async (_, _) =>
        {
            if (_host.AvailableUpdate is not { } r) return;
            if (!Updates.CanInstall(r)) { Official.Open(r.Url); return; }
            GetUpdate.IsEnabled = false;
            var progress = new Progress<int>(p => UpdateText.Text = $"Downloading version {r.Version}… {p}%");
            string? error = await _host.UpdateNowAsync(progress);
            UpdateText.Text = error ?? "Installing; Signum restarts by itself in a moment.";
            GetUpdate.IsEnabled = error != null;
        };

        Report.Click += async (_, _) =>
        {
            string text = await BuildReportAsync();
            try
            {
                Clipboard.SetText(text);
                ReportResult.Text = "✓ Copied. Paste it into an email or a message.";
            }
            catch { ReportResult.Text = "The clipboard is busy; try again in a moment."; }
        };
        Logs.Click += (_, _) => OpenPath(Log.LogDir());
        Intro.Click += (_, _) => { Close(); _host.OpenWelcome(); };
        Licence.Click += (_, _) => OpenPath(Path.Combine(AppContext.BaseDirectory, "LICENSE.txt"));
        Notice.Click += (_, _) => OpenPath(Path.Combine(AppContext.BaseDirectory, "NOTICE.txt"));
        Licences.Click += (_, _) => OpenPath(Path.Combine(AppContext.BaseDirectory, "licenses"));
    }

    private void ShowUpdate()
    {
        var r = _host.AvailableUpdate;
        UpdateText.Text = !_host.Settings.CheckUpdates ? "Update checks are off (Settings > Signum on this PC)."
            : r == null ? $"You have the newest version ({Updates.Installed})." : $"Version {r.Version} is out.";
        GetUpdate.Content = r == null ? "" : Updates.CanInstall(r) ? "Update now" : "Get it";
        GetUpdate.Visibility = r == null ? Visibility.Collapsed : Visibility.Visible;
    }

    private static void OpenPath(string path)
    {
        try
        {
            if (Directory.Exists(path) || File.Exists(path))
                System.Diagnostics.Process.Start(new System.Diagnostics.ProcessStartInfo(path) { UseShellExecute = true });
        }
        catch { /* nothing to open it with */ }
    }

    /// <summary>The same contents as the phone's report, for a PC.</summary>
    private async Task<string> BuildReportAsync()
    {
        var s = _host.Settings;
        var sb = new StringBuilder();
        sb.AppendLine($"{Program.AppName} {typeof(HelpWindow).Assembly.GetName().Version?.ToString(3)} on Windows {Environment.OSVersion.Version}");
        sb.AppendLine($"device {s.DeviceId}, sync {s.Sync}, engine running {_host.Engine.Running}");
        sb.AppendLine($"resume {s.Resume}, rewind {s.RewindSeconds}s, watched at {s.WatchedAtPercent}%, restart finished {s.RestartFinished}, notices {s.NotifyOnResume}");
        sb.AppendLine($"vlc port {s.VlcPort}, web interface on {VlcSetup.Current().on}, tracker {_host.TrackerStatus.State}");
        sb.AppendLine($"folder entries {(s.FolderMenu ? _host.FolderMenuProblem is { } fm ? "MISSING: " + fm : "in place" : "off")}");
        // A device with its clock set wrong wins every "newest" comparison; worth spotting.
        try
        {
            var ahead = _host.Store?.AheadOfClock(DateTimeOffset.UtcNow) ?? [];
            if (ahead.Count > 0) sb.AppendLine($"clock: {ahead.Count} records more than a day in the future, from {string.Join(", ", ahead.Select(r => r.Device).Distinct())}");
        }
        catch { }
        if (_host.Engine.Running)
        {
            try
            {
                foreach (var d in await _host.Engine.DevicesAsync())
                    sb.AppendLine($"paired {d.Name} {d.Id[..7]} connected={d.Connected}");
            }
            catch { sb.AppendLine("paired: (engine busy)"); }
        }
        sb.AppendLine();
        sb.AppendLine("--- recent activity");
        foreach (var line in Log.Snapshot()) sb.AppendLine(line);
        string engineLog = Path.Combine(_host.Engine.Home, "engine.log");
        if (File.Exists(engineLog))
        {
            sb.AppendLine();
            sb.AppendLine("--- sync engine log");
            try
            {
                using var fs = new FileStream(engineLog, FileMode.Open, FileAccess.Read, FileShare.ReadWrite);
                using var r = new StreamReader(fs);
                foreach (var line in r.ReadToEnd().Split('\n').TakeLast(80)) sb.AppendLine(line.TrimEnd('\r'));
            }
            catch { sb.AppendLine("(couldn't read it)"); }
        }
        return sb.ToString();
    }
}
