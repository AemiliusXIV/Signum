#if DEBUG
using System.Windows;
using System.Windows.Media;
using System.Windows.Media.Imaging;
using System.Windows.Threading;
using Tempus.Core;
using Tempus.Desktop.Settings;

namespace Tempus.Desktop.UI;

/// <summary>
/// Debug builds only: `Signum.exe --render &lt;dir&gt;` draws every window with sample data to
/// PNGs (dark, then light) and exits, so the look can be checked without clicking through the app.
/// Uses a throwaway data folder; never touches the real settings.
/// </summary>
internal static class RenderHarness
{
    public static int Run(string outDir)
    {
        string data = Path.Combine(Path.GetTempPath(), "tempus-render-" + Guid.NewGuid().ToString("N"));
        Environment.SetEnvironmentVariable("TEMPUS_DATA_DIR", data);
        Directory.CreateDirectory(outDir);
        _trace = Path.Combine(outDir, "trace.txt");
        Trace("start");
        string folder = Path.Combine(data, "progress");
        Directory.CreateDirectory(folder);
        WriteSample(folder);

        var app = new App(showOnStartup: false);
        var settings = new AppSettings { Sync = "folder", SyncFolder = folder, DeviceId = "pc", VlcPort = 8080, VlcPassword = "x" };
        var host = new TrayHost(app, settings, new ProgressStore(folder, "pc"));
        // This PC holds Faro Zero season 1 (13 files), so the list shows unwatched ones and "x of y".
        // A franchise folder: Faro Zero and Unending Glass Towers become one "Faro" show with sections.
        static VideoFile V(string rel) => new(@"D:\" + rel.Replace('/', '\\'), rel, 1);
        host.UseLibraryForRender(new VideoLibrary([.. Enumerable.Range(1, 13).Select(e => V($"Anime/Faro/(2011) Faro Zero/Season 1/Faro Zero - S01E{e:00}.mkv")),
            .. Enumerable.Range(1, 12).Select(e => V($"Anime/Faro/(2014) Faro Stay Night - Unending Glass Towers/Season 1/Faro Stay Night Unending Glass Towers - S01E{e:00}.mkv")),
            V("Anime/Faro/(2014) Faro Stay Night - Unending Glass Towers/Specials/Faro Stay Night Unending Glass Towers - S00E01 - Prologue.mkv"),
            V("Anime/Faro/(2011) Faro Zero/Specials/[Kiln-Studio] Faro Zero [2nd Season Trailer][Ma10p_1080p].mkv"),
            // Nobody has started this one: no progress columns.
            .. Enumerable.Range(1, 6).Select(e => new VideoFile($@"D:\Anime\Akame ga Kill!\Akame ga Kill! - S01E{e:00}.mkv", $"Anime/Akame ga Kill!/Akame ga Kill! - S01E{e:00}.mkv", 1))]));
        ShowsWindow.ArtOn = Environment.GetEnvironmentVariable("TEMPUS_RENDER_ART") == "1";
        settings.VideoFolders = [@"D:\Anime"];

        foreach (string style in new[] { "compact", "lined" })
        {
            Brand.Apply(app, "dark");
            settings.ListStyle = style;
            var w = new ShowsWindow(host);
            Shoot(w, Path.Combine(outDir, $"shows-{style}.png"), () => w.RefreshData());
        }
        settings.ListStyle = "comfortable";
        foreach (string theme in new[] { "dark", "light" })
        {
            Brand.Apply(app, theme);
            if (Environment.GetEnvironmentVariable("TEMPUS_RENDER_NOFLUENT") == "1") app.ThemeMode = ThemeMode.None;
            Shoot(new HelpWindow(host), Path.Combine(outDir, $"help-{theme}.png"));
            Shoot(new PairWindow(host.Engine, "pc"), Path.Combine(outDir, $"pair-{theme}.png"));
            Shoot(AskWindow.ForRender("Forget 47?", "Signum forgets you ever watched these 23 videos, on all your devices: no position, no checkmark, no last watched. The video files stay where they are.", "Forget 47", true, "This cannot be undone."), Path.Combine(outDir, $"ask-{theme}.png"));
            { var sw = new SettingsWindow(host, settings); Shoot(sw, Path.Combine(outDir, $"settings-{theme}.png")); var lib = new SettingsWindow(host, settings); Shoot(lib, Path.Combine(outDir, $"settings-library-{theme}.png"), () => lib.ShowPage("PageLibrary")); }
            var shows = new ShowsWindow(host);
            Shoot(shows, Path.Combine(outDir, $"shows-{theme}.png"), () => { shows.RefreshData(); shows.ShowTrackerStatus(new Tracking.TrackerStatus(Tracking.TrackerState.Watching, "Faro Zero S01E10", 640_000, 1_429_000)); });
            foreach (int step in new[] { 0, 1, 2, 4, 5, 6 })
            {
                var w = new WelcomeWindow(host, new AppSettings { DeviceId = "pc" });
                Shoot(w, Path.Combine(outDir, $"welcome{step}-{theme}.png"), () => w.ShowStep(step));
            }
        }
        // List tiles cut from real artwork (TEMPUS_RENDER_ART_DIR = a folder of downloaded pictures).
        if (Environment.GetEnvironmentVariable("TEMPUS_RENDER_ART_DIR") is { Length: > 0 } artDir)
            foreach (string f in Directory.GetFiles(artDir, "*.img"))
            {
                var img = new System.Windows.Media.Imaging.BitmapImage();
                img.BeginInit(); img.CacheOption = System.Windows.Media.Imaging.BitmapCacheOption.OnLoad; img.UriSource = new Uri(f); img.EndInit();
                var tile = new System.Windows.Controls.Border { Width = 216, Height = 120, Background = ArtCrop.Brush(img, 72.0 / 40) };
                var centre = new System.Windows.Controls.Border { Width = 216, Height = 120, Margin = new Thickness(8, 0, 0, 0), Background = new System.Windows.Media.ImageBrush(img) { Stretch = System.Windows.Media.Stretch.UniformToFill } };
                var row = new System.Windows.Controls.StackPanel { Orientation = System.Windows.Controls.Orientation.Horizontal, Children = { tile, centre } };
                row.Measure(new Size(440, 120)); row.Arrange(new Rect(0, 0, 440, 120)); row.UpdateLayout();
                var bmp = new System.Windows.Media.Imaging.RenderTargetBitmap(440, 120, 96, 96, System.Windows.Media.PixelFormats.Pbgra32);
                bmp.Render(row);
                var enc = new System.Windows.Media.Imaging.PngBitmapEncoder();
                enc.Frames.Add(System.Windows.Media.Imaging.BitmapFrame.Create(bmp));
                using var o = File.Create(Path.Combine(outDir, "tile-" + Path.GetFileNameWithoutExtension(f) + ".png"));
                enc.Save(o);
            }

        Brand.Apply(app, "dark");
        var unstarted = new ShowsWindow(host);
        Shoot(unstarted, Path.Combine(outDir, "shows-unstarted.png"), () => { unstarted.RefreshData(); unstarted.SelectForRender("Akame"); unstarted.ShowTrackerStatus(new Tracking.TrackerStatus(Tracking.TrackerState.VlcUnreachable, "", 0, 0)); });

        // Full screen: the list, the banner and the columns grow with the window.
        var wide = new ShowsWindow(host) { Width = 1920, Height = 1080 };
        Shoot(wide, Path.Combine(outDir, "shows-wide.png"), () => wide.RefreshData());
        // Narrow: the season buttons wrap and long series names shorten instead of running off.
        var narrow = new ShowsWindow(host) { Width = 820, Height = 600 };
        Shoot(narrow, Path.Combine(outDir, "shows-narrow.png"), () => narrow.RefreshData());

        // A fresh PC: no history, no folders.
        string none = Path.Combine(data, "empty");
        Directory.CreateDirectory(none);
        var emptyHost = new TrayHost(app, new AppSettings { Sync = "folder", SyncFolder = none, DeviceId = "pc", VlcPort = 8080, VlcPassword = "x" }, new ProgressStore(none, "pc"));
        emptyHost.UseLibraryForRender(VideoLibrary.Empty);
        Brand.Apply(app, "dark");
        var bare = new ShowsWindow(emptyHost);
        Shoot(bare, Path.Combine(outDir, "shows-empty.png"), () => bare.RefreshData());
        try { Directory.Delete(data, true); } catch { }
        return 0;
    }

    private static string _trace = "";

    internal static void Trace(string line)
    {
        try { File.AppendAllText(_trace, DateTime.Now.ToString("HH:mm:ss.fff ") + line + Environment.NewLine); } catch { }
    }

    /// <summary>
    /// Lays the window's contents out in memory at the window's size and saves a picture. No real
    /// window: Mica and an off-screen window kept WPF's dispatcher from ever settling.
    /// </summary>
    internal static void Shoot(Window w, string path, Action? before = null, double scale = 1)
    {
        Trace("render " + Path.GetFileName(path));
        before?.Invoke();
        var content = (UIElement)w.Content;
        w.Content = null;
        var root = new System.Windows.Controls.Border
        {
            Child = content,
            Width = w.Width,
            Height = w.Height,
            // Mica doesn't render off-screen; paint the plain backdrop it stands on.
            Background = new SolidColorBrush(Brand.IsDark ? Color.FromRgb(0x20, 0x20, 0x20) : Color.FromRgb(0xF3, 0xF3, 0xF3)),
        };
        System.Windows.Documents.TextElement.SetFontFamily(root, Brand.Sans);
        System.Windows.Documents.TextElement.SetForeground(root, (Brush)Application.Current.Resources["Ink"]);
        var size = new Size(w.Width, w.Height);
        for (int i = 0; i < 3; i++)
        {
            root.Measure(size);
            root.Arrange(new Rect(size));
            root.UpdateLayout();
        }
        var bmp = new RenderTargetBitmap((int)(w.Width * scale), (int)(w.Height * scale), 96 * scale, 96 * scale, PixelFormats.Pbgra32);
        bmp.Render(root);
        var enc = new PngBitmapEncoder();
        enc.Frames.Add(BitmapFrame.Create(bmp));
        using (var f = File.Create(path)) enc.Save(f);
        Trace("saved");
    }

    /// <summary>Lets layout, bindings and loading run for a moment (the dispatcher never quite goes idle under the Fluent theme).</summary>
    private static void Settle()
    {
        var frame = new DispatcherFrame();
        var t = new DispatcherTimer { Interval = TimeSpan.FromMilliseconds(900) };
        t.Tick += (_, _) => { Trace("tick"); t.Stop(); frame.Continue = false; };
        t.Start();
        Dispatcher.PushFrame(frame);
    }

    private static void WriteSample(string folder)
    {
        var now = DateTimeOffset.UtcNow;
        var lines = new List<string>();
        void Add(string key, long pos, long dur, bool watched, double hoursAgo, string device, string name) =>
            lines.Add(new ProgressRecord(key, pos, dur, watched, now.AddHours(-hoursAgo), device, null, null, name).ToJsonLine());
        for (int e = 1; e <= 9; e++) Add($"show:faro-zero|s01e{e:00}", 1_420_000, 1_429_000, true, 200 - e * 10, "phone", $"Faro Zero - S01E{e:00}.mkv");
        Add("show:faro-zero|s01e10", 640_000, 1_429_000, false, 1.5, "tablet", "Faro Zero - S01E10.mkv");
        // A long series name in the band: the case where the counts used to run under the Play button.
        Add("show:faro-stay-night-unending-glass-towers|s01e05", 1_420_000, 1_433_000, true, 0.5, "pc", "Faro Stay Night Unending Glass Towers - S01E05.mkv");
        Add("show:faro-zero|s02e01", 0, 1_429_000, false, 400, "pc", "Faro Zero - S02E01.mkv");
        Add("show:chronicle-of-a-fallen-squire|s01e03", 480_000, 1_429_000, false, 26, "pc", "Chronicle of a Fallen Squire - S01E03.mkv");
        for (int e = 1; e <= 12; e++) Add($"show:hushfield|s01e{e:00}", 1_400_000, 1_429_000, true, 500 - e, "phone", $"Hushfield - S01E{e:00}.mkv");
        Add("show:sevrin|s01e02", 1_700_000, 3_300_000, false, 50, "pc", "Sevrin - S01E02.mkv");
        File.WriteAllLines(Path.Combine(folder, "progress-pc.jsonl"), lines);
    }
}
#endif
