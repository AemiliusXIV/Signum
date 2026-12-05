using System.Text;
using System.Text.RegularExpressions;

namespace Tempus.Core;

/// <summary>
/// The sync folder: reads every device's progress file, appends to our own.
/// Thread-safe; the tracker writes from a background loop while the UI reads.
/// </summary>
public sealed class ProgressStore
{
    private static readonly Regex FileName = new(@"^progress-([a-z0-9-]+)\.jsonl$", RegexOptions.CultureInvariant);
    private static readonly Regex DeviceShape = new(@"^[a-z0-9-]{1,40}$", RegexOptions.CultureInvariant);

    // One lock per file, not per store: the tray and the tracker each hold a store for the same file, and a
    // tidy-up swapping the file in while the other appends would lose that line.
    private static readonly System.Collections.Concurrent.ConcurrentDictionary<string, object> Locks = new(StringComparer.OrdinalIgnoreCase);
    private readonly object _lock;

    public string Folder { get; }
    public string DeviceId { get; }
    public string OwnFile => Path.Combine(Folder, FileNameFor(DeviceId));

    public static string FileNameFor(string deviceId) => $"progress-{deviceId}.jsonl";

    public ProgressStore(string folder, string deviceId)
    {
        if (!IsValidDeviceId(deviceId))
            throw new ArgumentException($"Device id '{deviceId}' must match [a-z0-9-]{{1,40}}.", nameof(deviceId));
        Folder = folder;
        DeviceId = deviceId;
        _lock = Locks.GetOrAdd(Path.GetFullPath(OwnFile), _ => new object());
    }

    public static bool IsValidDeviceId(string id) => DeviceShape.IsMatch(id);

    /// <summary>Turn a machine name into something that fits the device id rules.</summary>
    public static string SuggestDeviceId(string name)
    {
        string s = Regex.Replace(name.ToLowerInvariant(), "[^a-z0-9]+", "-").Trim('-');
        if (s.Length > 40) s = s[..40].TrimEnd('-');
        return s.Length == 0 ? "device" : s;
    }

    private readonly Dictionary<string, string> _moves = new(StringComparer.Ordinal);

    /// <summary>
    /// This PC's own key move (spec "Key moves"): a file whose key changed with name reader v2.
    /// Learnt when the file plays; kept for this run only.
    /// </summary>
    public void NoteMove(string oldKey, string newKey)
    {
        if (oldKey == newKey) return;
        lock (_lock)
        {
            _moves[oldKey] = newKey;
            // Let the other devices know too; they don't have this file to work it out from.
            foreach (var r in KeyMap.CarryOver(ReadAll().ToList(), new Dictionary<string, string> { [oldKey] = newKey }, DeviceId, DateTimeOffset.UtcNow))
                AppendRaw(r);
        }
    }

    /// <summary>Many key moves at once (a library scan); only new ones are carried over.</summary>
    public void NoteMoves(IReadOnlyDictionary<string, string> moves)
    {
        lock (_lock)
        {
            var fresh = moves.Where(m => m.Key != m.Value && !(_moves.TryGetValue(m.Key, out var v) && v == m.Value))
                .ToDictionary(m => m.Key, m => m.Value, StringComparer.Ordinal);
            if (fresh.Count == 0) return;
            foreach (var (k, v) in fresh) _moves[k] = v;
            foreach (var r in KeyMap.CarryOver(ReadAll().ToList(), fresh, DeviceId, DateTimeOffset.UtcNow)) AppendRaw(r);
        }
    }

    /// <summary>Choices shared by all devices (spec "Shared choices").</summary>
    public Dictionary<string, ProgressRecord> SharedSettings()
    {
        lock (_lock) return KeyMap.SettingsFrom(ReadAll());
    }

    public Dictionary<string, string> ArtChoices()
    {
        lock (_lock) return KeyMap.ArtChoicesFrom(ReadAll());
    }

    /// <summary>Starred shows from every device (spec "Shared choices"), by slug.</summary>
    public Dictionary<string, bool> Favourites()
    {
        lock (_lock) return KeyMap.FavouritesFrom(ReadAll());
    }

    /// <summary>Engine IDs of devices the user removed (spec "Shared choices", <c>gone:</c>).</summary>
    public HashSet<string> GoneDevices()
    {
        lock (_lock) return KeyMap.GoneFrom(ReadAll());
    }

    /// <summary>Joins plus this PC's key moves, for lists that group by show.</summary>
    public KeyMap Keys()
    {
        lock (_lock) return new KeyMap(KeyMap.JoinsFrom(ReadAll()), new Dictionary<string, string>(_moves));
    }

    /// <summary>
    /// Merged state of every episode across all devices; forgotten keys are left out. Joined shows and
    /// moved keys come out under their canonical key, with the old keys as extra lookups to the same record.
    /// </summary>
    public Dictionary<string, ProgressRecord> LoadMerged()
    {
        var merged = MergeAll();
        foreach (var k in merged.Where(p => p.Value.Forgotten).Select(p => p.Key).ToList()) merged.Remove(k);
        return merged;
    }

    private Dictionary<string, ProgressRecord> MergeAll()
    {
        lock (_lock)
        {
            var all = ReadAll().ToList();
            return new KeyMap(KeyMap.JoinsFrom(all), _moves).MergeKeyed(all.Where(r => !KeyMap.IsMeta(r)));
        }
    }

    /// <summary>This device's own newest record for a key: where VLC here would remember stopping.</summary>
    public ProgressRecord? OwnLatest(string key)
    {
        lock (_lock) return ReadAll().Where(r => r.Key == key && r.Device == DeviceId).MaxBy(r => r.Ts);
    }

    /// <summary>Records stamped more than a day ahead of <paramref name="now"/>: a device with its clock set wrong.</summary>
    public List<ProgressRecord> AheadOfClock(DateTimeOffset now)
    {
        lock (_lock) return ProgressMerger.Merge(ReadAll()).Values.Where(r => r.Ts > now.AddDays(1)).ToList();
    }

    public void Append(ProgressRecord record)
    {
        lock (_lock)
        {
            // Spec "Clock guard": land after the newest record seen for this key (forgets included). Shared choices
            // (favourites, joins, artwork, removals) aren't in the merged episode view, so they're looked up raw.
            var seen = KeyMap.IsMeta(record)
                ? ProgressMerger.Merge(ReadAll().Where(r => r.Key == record.Key)).Values.FirstOrDefault()
                : MergeAll().GetValueOrDefault(record.Key);
            if (seen != null && record.Ts <= seen.Ts)
                record = record with { Ts = seen.Ts.AddMilliseconds(1) };
            AppendRaw(record);
        }
    }

    /// <summary>As given, no clock guard: carried-over records keep their own time.</summary>
    private void AppendRaw(ProgressRecord record)
    {
        lock (_lock)
        {
            string line = record.ToJsonLine() + "\n";
            Directory.CreateDirectory(Folder);
            using var fs = new FileStream(OwnFile, FileMode.OpenOrCreate, FileAccess.ReadWrite, FileShare.Read);
            // A crash mid-write can leave a partial last line; don't glue onto it.
            if (fs.Length > 0)
            {
                fs.Seek(-1, SeekOrigin.End);
                if (fs.ReadByte() != '\n') line = "\n" + line;
            }
            fs.Seek(0, SeekOrigin.End);
            var bytes = Encoding.UTF8.GetBytes(line);
            fs.Write(bytes);
            fs.Flush(flushToDisk: true);
        }
    }

    /// <summary>
    /// A renamed device's own history under its new name (spec "Renaming a device"): the old
    /// file becomes progress-&lt;new&gt;.jsonl with every record relabelled, then the old one goes.
    /// Only our own file. Returns records moved.
    /// </summary>
    public static int MoveToName(string folder, string oldId, string newId)
    {
        string from = Path.Combine(folder, FileNameFor(oldId));
        if (oldId == newId || !File.Exists(from)) return 0;
        var records = File.ReadAllLines(from).Select(ProgressRecord.TryParse).OfType<ProgressRecord>()
            .Select(r => r with { Device = newId }).ToList();
        string to = Path.Combine(folder, FileNameFor(newId));
        string before = File.Exists(to) ? File.ReadAllText(to) : "";
        if (before.Length > 0 && !before.EndsWith('\n')) before += "\n";
        WriteThenSwap(to, before + string.Concat(records.Select(r => r.ToJsonLine() + "\n")));
        File.Delete(from);
        return records.Count;
    }

    /// <summary>
    /// Shrink our own file to the latest record per key. Only our own: other
    /// devices' files are theirs to manage. Returns lines removed.
    /// </summary>
    public int Compact()
    {
        lock (_lock)
        {
            if (!File.Exists(OwnFile)) return 0;
            var lines = ReadLines(OwnFile);
            var own = lines.Select(ProgressRecord.TryParse).OfType<ProgressRecord>().ToList();
            var latest = ProgressMerger.Merge(own).Values.OrderBy(r => r.Ts).ToList();
            if (latest.Count == lines.Count) return 0;

            WriteThenSwap(OwnFile, string.Concat(latest.Select(r => r.ToJsonLine() + "\n")));
            return lines.Count - latest.Count;
        }
    }

    /// <summary>The new file is on disk before it replaces the old one, so a power cut leaves one or the other whole.</summary>
    private static void WriteThenSwap(string path, string text)
    {
        string tmp = path + ".tmp";
        using (var fs = new FileStream(tmp, FileMode.Create, FileAccess.Write))
        {
            fs.Write(new UTF8Encoding(false).GetBytes(text));
            fs.Flush(flushToDisk: true);
        }
        File.Move(tmp, path, overwrite: true);
    }

    private IEnumerable<ProgressRecord> ReadAll()
    {
        if (!Directory.Exists(Folder)) yield break;

        var files = Directory.EnumerateFiles(Folder)
            .Where(p => FileName.IsMatch(Path.GetFileName(p)))
            .OrderBy(p => Path.GetFileName(p), StringComparer.Ordinal);

        foreach (var file in files)
        {
            List<string> lines;
            try { lines = ReadLines(file); }
            catch (IOException) { continue; } // mid-replace by Syncthing; next refresh picks it up
            catch (UnauthorizedAccessException) { continue; }

            foreach (var line in lines)
                if (ProgressRecord.TryParse(line) is { } r) yield return r;
        }
    }

    private static List<string> ReadLines(string path)
    {
        using var fs = new FileStream(path, FileMode.Open, FileAccess.Read, FileShare.ReadWrite | FileShare.Delete);
        using var reader = new StreamReader(fs, new UTF8Encoding(false));
        return reader.ReadToEnd().Split('\n').Select(l => l.TrimEnd('\r')).Where(l => l.Length > 0).ToList();
    }
}
