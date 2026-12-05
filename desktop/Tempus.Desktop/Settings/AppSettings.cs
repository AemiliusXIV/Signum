using System.Text.Json;
using System.Text.Json.Serialization;
using Tempus.Core;
using Tempus.Desktop.Diagnostics;

namespace Tempus.Desktop.Settings;

public sealed class AppSettings
{
    // "builtin" (Signum's own engine) or "folder" (a Syncthing folder the user runs).
    // Settings saved before built-in sync existed have no value and stay on their folder.
    public string Sync { get; set; } = "folder";
    public string SyncFolder { get; set; } = "";

    [JsonIgnore] public bool BuiltInSync => Sync == "builtin";

    /// <summary>Where the progress files live for the chosen kind of sync.</summary>
    [JsonIgnore] public string ProgressFolder => BuiltInSync ? EngineSyncDir : SyncFolder;
    public string DeviceId { get; set; } = "";
    public int VlcPort { get; set; } = 8080;

    // Plain text on purpose: it only guards VLC's localhost web interface, and
    // the user picks it just for this. Not worth DPAPI plumbing.
    public string VlcPassword { get; set; } = "";

    public bool AutoResume { get; set; } = true;

    // Same choices as the phone. "jump", "ask" or "off"; empty in older settings, which only had AutoResume.
    public string ResumeMode { get; set; } = "";
    [JsonIgnore] public string Resume => ResumeMode is "jump" or "ask" or "off" ? ResumeMode : AutoResume ? "jump" : "off";
    public int RewindSeconds { get; set; }
    public int WatchedAtPercent { get; set; } = 90;
    /// <summary>Watched on any device: start from 0:00, even if VLC remembers an older spot.</summary>
    public bool RestartFinished { get; set; } = true;
    /// <summary>Episode list rows: "comfortable" (default), "compact" or "lined" (a line between rows).</summary>
    public string ListStyle { get; set; } = "comfortable";
    /// <summary>"system", "light" or "dark".</summary>
    public string Theme { get; set; } = "system";
    public bool NotifyOnResume { get; set; } = true;
    // Same-device jumps (VLC's memory vs our last save) are correct but not news.
    public bool NotifyOnlyFromOtherDevices { get; set; } = true;
    /// <summary>Ask GitHub once a day whether a newer release is out.</summary>
    public bool CheckUpdates { get; set; } = true;
    /// <summary>The release the user said "Later" to.</summary>
    public string UpdateLater { get; set; } = "";

    /// <summary>Where this PC's videos are; scanned for the shows list and "play next".</summary>
    public List<string> VideoFolders { get; set; } = [];
    /// <summary>Key -> file, when an episode has several copies here and the user picked one.</summary>
    public Dictionary<string, string> PickedFiles { get; set; } = [];

    /// <summary>"Move to Films / Specials / Extras" per file (relative path, as the library has it): this PC only, like the phone.</summary>
    public Dictionary<string, Tempus.Core.Shelf.Placement> Placements { get; set; } = [];
    /// <summary>"Play next episode with Signum" on folders' right-click menu.</summary>
    public bool FolderMenu { get; set; } = true;
    /// <summary>A notice when Explorer opens a show's folder. Off until asked for.</summary>
    public bool ExplorerCard { get; set; }
    /// <summary>Shows window: most recently watched first (else A to Z).</summary>
    public bool SortRecent { get; set; } = true;
    /// <summary>The show list's width after the person dragged the divider; null = the default share of the window.</summary>
    public double? ShowListWidth { get; set; }
    /// <summary>A show folder's seasons, series, specials and extras as one show (Settings > Library).</summary>
    public bool GroupShows { get; set; } = true;
    /// <summary>VLC's recent list has been read once (first run, after the first look through the folders).</summary>
    public bool VlcHistoryImported { get; set; }
    /// <summary>Show artwork, looked up online (TVmaze, AniList, Kitsu). Off until asked for, here or from another device.</summary>
    public bool FetchArt { get; set; }
    /// <summary>The newest shared "artwork" choice from another device this PC has followed.</summary>
    public DateTimeOffset ArtSyncSeen { get; set; }

    public bool IsComplete =>
        (BuiltInSync || !string.IsNullOrWhiteSpace(SyncFolder)) && ProgressStore.IsValidDeviceId(DeviceId) && VlcPort is > 0 and < 65536;

    public AppSettings Clone()
    {
        var c = (AppSettings)MemberwiseClone();
        // Lists are edited in the Settings window before Save; the live settings mustn't change with them.
        c.VideoFolders = [.. VideoFolders];
        c.PickedFiles = new Dictionary<string, string>(PickedFiles);
        c.Placements = new Dictionary<string, Tempus.Core.Shelf.Placement>(Placements);
        return c;
    }

    // Enums by name ("Film"), so a choice survives the order of the list changing.
    private static readonly JsonSerializerOptions Opts = new() { WriteIndented = true, Converters = { new System.Text.Json.Serialization.JsonStringEnumConverter() } };

    /// <summary>%APPDATA%\Signum, or TEMPUS_DATA_DIR so a test copy can't touch real settings.</summary>
    public static string DataDir =>
        Environment.GetEnvironmentVariable("TEMPUS_DATA_DIR") is { Length: > 0 } dir
            ? dir
            : Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.ApplicationData), "Signum");

    public static string FilePath => Path.Combine(DataDir, "settings.json");

    public static string EngineSyncDir => Path.Combine(DataDir, "engine-sync");

    /// <summary>Saved settings, or sensible defaults on first run (fresh = true).</summary>
    public static AppSettings Load(out bool fresh)
    {
        fresh = !File.Exists(FilePath);
        if (!fresh)
        {
            try
            {
                if (JsonSerializer.Deserialize<AppSettings>(File.ReadAllText(FilePath), Opts) is { } s) return s;
                throw new JsonException("empty");
            }
            catch (Exception ex)
            {
                // Kept aside rather than overwritten by the next save, and the introduction runs again: the
                // defaults would otherwise quietly replace the name, the VLC password and the folders.
                string aside = FilePath + $".unreadable-{DateTime.Now:yyyyMMdd-HHmmss}";
                try { File.Copy(FilePath, aside, overwrite: true); } catch { }
                Log.Line($"[settings] unreadable ({ex.Message}); kept a copy as {Path.GetFileName(aside)}, starting the introduction");
                fresh = true;
            }
        }
        return Defaults();
    }

    public void Save()
    {
        Directory.CreateDirectory(Path.GetDirectoryName(FilePath)!);
        // Written next to it and swapped in, so a shutdown mid-save leaves the old file, never half a new one.
        string tmp = FilePath + ".tmp";
        using (var fs = new FileStream(tmp, FileMode.Create, FileAccess.Write))
        {
            fs.Write(System.Text.Encoding.UTF8.GetBytes(JsonSerializer.Serialize(this, Opts)));
            fs.Flush(flushToDisk: true);
        }
        File.Move(tmp, FilePath, overwrite: true);
    }

    private static AppSettings Defaults() => new()
    {
        Sync = "builtin",
        SyncFolder = Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.MyDocuments), "Signum"),
        DeviceId = ProgressStore.SuggestDeviceId(Environment.MachineName),
    };
}
