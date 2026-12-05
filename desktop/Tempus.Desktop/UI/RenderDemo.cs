#if DEBUG
using System.Globalization;
using System.Text.Json;
using System.Text.RegularExpressions;
using Tempus.Core;
using Tempus.Desktop.Settings;
using Tempus.Desktop.Sync;

namespace Tempus.Desktop.UI;

/// <summary>
/// `Signum.exe --render-demo &lt;dir&gt;`: the README pictures, drawn from the made-up shows in testdata/demo
/// (names, history, artwork), so no real show, release name or personal folder ends up in them.
/// </summary>
internal static class RenderDemo
{
    private const double Scale = 1.5;

    public static int Run(string outDir)
    {
        string demoDir = FindDemo();
        string data = Path.Combine(Path.GetTempPath(), "signum-demo-" + Guid.NewGuid().ToString("N"));
        Environment.SetEnvironmentVariable("TEMPUS_DATA_DIR", data);
        Directory.CreateDirectory(outDir);
        string folder = Path.Combine(data, "progress");
        Directory.CreateDirectory(folder);
        var demo = Demo.Load(demoDir);
        File.WriteAllLines(Path.Combine(folder, "progress-desktop.jsonl"), demo.Records(DateTimeOffset.UtcNow).Select(r => r.ToJsonLine()));
        demo.CopyArt(Path.Combine(data, "art"));

        var app = new App(showOnStartup: false);
        var settings = new AppSettings
        {
            Sync = "folder", SyncFolder = folder, DeviceId = "desktop", VlcPort = 8080, VlcPassword = "x",
            FetchArt = true, VideoFolders = [Demo.Root],
        };
        var host = new TrayHost(app, settings, new ProgressStore(folder, "desktop"));
        host.UseLibraryForRender(new VideoLibrary(demo.Files()));
        ShowsWindow.ArtOn = true;
        var idle = new Tracking.TrackerStatus(Tracking.TrackerState.VlcUnreachable, "", 0, 0);

        foreach (string theme in new[] { "dark", "light" })
        {
            Brand.Apply(app, theme);
            var shows = new ShowsWindow(host) { Width = 1280, Height = 800 };
            RenderHarness.Shoot(shows, Path.Combine(outDir, $"pc-shows-{theme}.png"), () => { shows.RefreshData(); shows.ShowTrackerStatus(idle); }, Scale);
            var grouped = new ShowsWindow(host) { Width = 1280, Height = 800 };
            RenderHarness.Shoot(grouped, Path.Combine(outDir, $"pc-grouped-{theme}.png"), () =>
            {
                grouped.RefreshData();
                grouped.SelectForRender("Paper Moons");
                grouped.ShowTrackerStatus(idle);
            }, Scale);
            var films = new ShowsWindow(host) { Width = 1280, Height = 1100 };
            RenderHarness.Shoot(films, Path.Combine(outDir, $"pc-films-{theme}.png"), () =>
            {
                films.RefreshData();
                films.SelectForRender("Paper Moons");
                films.SelectTabForRender("Paper Moons");
                films.ShowTrackerStatus(idle);
            }, Scale);
            var pair = new PairWindow(host.Engine, "desktop");
            RenderHarness.Shoot(pair, Path.Combine(outDir, $"pc-pair-{theme}.png"), () => pair.ShowForRender(
                new Pairing.Invite("DEMODEV-ICE0000-NOTREAL-0000000-0000000-0000000-0000000-0000000", "desktop", [], "demo"),
                [new EngineHost.Device("PHONE00", "phone", true), new EngineHost.Device("TABLET0", "tablet", true)]), Scale);
            var lib = new SettingsWindow(host, settings);
            RenderHarness.Shoot(lib, Path.Combine(outDir, $"pc-settings-{theme}.png"), () => lib.ShowPage("PageLibrary"), Scale);
        }
        try { Directory.Delete(data, true); } catch { }
        return 0;
    }

    private static string FindDemo()
    {
        for (var dir = new DirectoryInfo(AppContext.BaseDirectory); dir != null; dir = dir.Parent)
        {
            string d = Path.Combine(dir.FullName, "testdata", "demo");
            if (File.Exists(Path.Combine(d, "demo.json"))) return d;
        }
        throw new FileNotFoundException("testdata/demo/demo.json");
    }
}

/// <summary>The made-up shows in testdata/demo/demo.json, as files, history and artwork.</summary>
internal sealed class Demo
{
    public const string Root = @"D:\Videos";
    private readonly JsonElement _json;
    private readonly string _dir;

    private Demo(JsonElement json, string dir) { _json = json; _dir = dir; }

    public static Demo Load(string dir) => new(JsonDocument.Parse(File.ReadAllText(Path.Combine(dir, "demo.json"))).RootElement, dir);

    /// <summary>Relative paths of every demo episode.</summary>
    public IEnumerable<string> RelPaths()
    {
        foreach (var f in _json.GetProperty("files").EnumerateObject())
        {
            string pattern = f.Value.GetProperty("pattern").GetString()!;
            int e = 0;
            foreach (var t in f.Value.GetProperty("titles").EnumerateArray())
            {
                e++;
                yield return "Videos/" + f.Name + "/" + pattern.Replace("{e:02}", e.ToString("00", CultureInfo.InvariantCulture)).Replace("{t}", t.GetString());
            }
        }
    }

    public IReadOnlyList<VideoFile> Files() =>
        // Paths start with the added folder's own name ("Videos/..."), as a real scan has them.
        // Films and other unnumbered videos need a fingerprint for a key; a made-up one from the path does here.
        RelPaths().Select(rel => new VideoFile(Path.Combine(@"D:\", rel.Replace('/', '\\')), rel, 1,
            EpisodeKeys.FromPath(rel) == null ? Convert.ToHexString(System.Security.Cryptography.SHA1.HashData(System.Text.Encoding.UTF8.GetBytes(rel)))[..16].ToLowerInvariant() : null)).ToList();

    public IEnumerable<ProgressRecord> Records(DateTimeOffset now)
    {
        var lengths = _json.GetProperty("lengthMinutes").EnumerateObject().ToDictionary(p => p.Name, p => (long)(p.Value.GetDouble() * 60_000));
        var names = RelPaths().ToList();
        foreach (var r in _json.GetProperty("records").EnumerateArray())
        {
            string pattern = r.GetProperty("key").GetString()!;
            var range = Regex.Match(pattern, @"\{(\d+)-(\d+)\}");
            var keys = range.Success
                ? Enumerable.Range(int.Parse(range.Groups[1].Value, CultureInfo.InvariantCulture),
                        int.Parse(range.Groups[2].Value, CultureInfo.InvariantCulture) - int.Parse(range.Groups[1].Value, CultureInfo.InvariantCulture) + 1)
                    .Select(n => pattern.Replace(range.Value, n.ToString("00", CultureInfo.InvariantCulture)))
                : [pattern];
            foreach (string key in keys)
            {
                long dur = lengths[KeyMap.ShowOf(key)!];
                bool watched = r.TryGetProperty("watched", out var w) && w.GetBoolean();
                long pos = watched ? dur - 60_000 : (long)(r.GetProperty("posMinutes").GetDouble() * 60_000);
                var ts = now.AddHours(-r.GetProperty("hoursAgo").GetDouble());
                string? rel = names.FirstOrDefault(n => EpisodeKeys.FromPath(n) == key);
                yield return new ProgressRecord(key, pos, dur, watched, ts, r.GetProperty("device").GetString()!, Name: rel?[(rel.LastIndexOf('/') + 1)..]);
            }
        }
        foreach (var f in _json.GetProperty("favourites").EnumerateArray())
            yield return KeyMap.Favourite(f.GetString()!, true, "phone", now.AddHours(-300));
    }

    public void CopyArt(string artDir)
    {
        Directory.CreateDirectory(artDir);
        foreach (var a in _json.GetProperty("art").EnumerateArray())
        {
            string name = a.GetString()!;
            File.Copy(Path.Combine(_dir, "art", name.Replace('#', '_') + ".jpg"), Path.Combine(artDir, name + ".img"), true);
        }
    }
}
#endif
