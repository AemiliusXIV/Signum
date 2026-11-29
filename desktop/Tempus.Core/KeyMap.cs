using System.Text.RegularExpressions;

namespace Tempus.Core;

/// <summary>
/// Which keys count as the same episode (spec "Joined shows" and "Key moves"). Mirrors android's KeyMap.kt.
/// <para><see cref="Shows"/>: "Same show as…" joins, show name -> show name, synced as <c>same:</c> records.</para>
/// <para><see cref="Moves"/>: this device's own old key -> current key (name reader v2, or a movie-style
/// <c>file:</c> key that now reads as an episode). Local knowledge, never synced.</para>
/// </summary>
public sealed class KeyMap(IReadOnlyDictionary<string, string>? shows = null, IReadOnlyDictionary<string, string>? moves = null)
{
    public const string JoinPrefix = "same:";
    private static readonly Regex ShowKey = new(@"^show:(.+)\|(s[0-9]+e[0-9]+)$", RegexOptions.CultureInvariant);

    public IReadOnlyDictionary<string, string> Shows { get; } = shows ?? new Dictionary<string, string>();
    public IReadOnlyDictionary<string, string> Moves { get; } = moves ?? new Dictionary<string, string>();

    public string Canonical(string key)
    {
        string moved = Moves.TryGetValue(key, out var m) ? m : key;
        var k = ShowKey.Match(moved);
        if (!k.Success) return moved;
        string show = CanonicalShow(k.Groups[1].Value);
        return show == k.Groups[1].Value ? moved : $"show:{show}|{k.Groups[2].Value}";
    }

    /// <summary>Follows joins (A -> B -> C); a loop someone made by hand stops where it started.</summary>
    public string CanonicalShow(string show)
    {
        string cur = show;
        var seen = new HashSet<string>(StringComparer.Ordinal);
        while (seen.Add(cur))
        {
            if (!Shows.TryGetValue(cur, out var next)) return cur;
            cur = next;
        }
        return show;
    }

    /// <summary>Every show joined into <paramref name="show"/>, directly or through another.</summary>
    public List<string> JoinedInto(string show)
        => Shows.Keys.Where(k => k != show && CanonicalShow(k) == show).OrderBy(k => k, StringComparer.Ordinal).ToList();

    public static string? ShowOf(string key) => ShowKey.Match(key) is { Success: true } m ? m.Groups[1].Value : null;

    public static bool IsJoin(ProgressRecord r) => r.Key.StartsWith(JoinPrefix, StringComparison.Ordinal);

    public const string SettingPrefix = "setting:";
    public const string ArtPrefix = "art:";
    public const string FavPrefix = "fav:";
    public const string GonePrefix = "gone:";

    /// <summary>Lines that aren't about an episode (spec "Shared choices"): never listed, never merged as one.</summary>
    public static bool IsMeta(ProgressRecord r)
        => IsJoin(r) || r.Key.StartsWith(SettingPrefix, StringComparison.Ordinal) || r.Key.StartsWith(ArtPrefix, StringComparison.Ordinal)
           || r.Key.StartsWith(FavPrefix, StringComparison.Ordinal) || r.Key.StartsWith(GonePrefix, StringComparison.Ordinal);

    /// <summary>A show starred (or unstarred) on one device, for all of them; <paramref name="show"/> is the show's slug.</summary>
    public static ProgressRecord Favourite(string show, bool on, string device, DateTimeOffset ts)
        => new(FavPrefix + show, 0, 0, false, ts, device, Name: on ? "on" : "");

    /// <summary>A paired device removed on one device, for all of them; <paramref name="gone"/> false = paired again.</summary>
    public static ProgressRecord Gone(string engineId, bool gone, string device, DateTimeOffset ts)
        => new(GonePrefix + engineId, 0, 0, false, ts, device, Name: gone ? "gone" : "");

    /// <summary>Engine IDs whose newest <c>gone:</c> line says removed.</summary>
    public static HashSet<string> GoneFrom(IEnumerable<ProgressRecord> records)
        => ProgressMerger.Merge(records.Where(r => r.Key.StartsWith(GonePrefix, StringComparison.Ordinal)))
            .Values.Where(r => r.Name == "gone").Select(r => r.Key[GonePrefix.Length..]).ToHashSet(StringComparer.Ordinal);

    /// <summary>Slug -> starred, from the newest <c>fav:</c> line per show.</summary>
    public static Dictionary<string, bool> FavouritesFrom(IEnumerable<ProgressRecord> records)
        => ProgressMerger.Merge(records.Where(r => r.Key.StartsWith(FavPrefix, StringComparison.Ordinal)))
            .Values.ToDictionary(r => r.Key[FavPrefix.Length..], r => r.Name == "on", StringComparer.Ordinal);

    /// <summary>A choice for all of the user's devices ("artwork" -> "on"), newest wins.</summary>
    public static ProgressRecord Setting(string name, string value, string device, DateTimeOffset ts)
        => new(SettingPrefix + name, 0, 0, false, ts, device, Name: value);

    /// <summary>How a show's artwork is found on every device: "id=anilist:12345", "alias=Faro/Zero", "frame", or "" to clear.</summary>
    public static ProgressRecord ArtChoice(string show, string value, string device, DateTimeOffset ts)
        => new(ArtPrefix + show, 0, 0, false, ts, device, Name: value);

    /// <summary>Newest record per shared choice, by name ("artwork"), with who set it and when.</summary>
    public static Dictionary<string, ProgressRecord> SettingsFrom(IEnumerable<ProgressRecord> records)
        => ProgressMerger.Merge(records.Where(r => r.Key.StartsWith(SettingPrefix, StringComparison.Ordinal)))
            .ToDictionary(p => p.Key[SettingPrefix.Length..], p => p.Value, StringComparer.Ordinal);

    /// <summary>Newest artwork choice per show; cleared ones left out.</summary>
    public static Dictionary<string, string> ArtChoicesFrom(IEnumerable<ProgressRecord> records)
        => ProgressMerger.Merge(records.Where(r => r.Key.StartsWith(ArtPrefix, StringComparison.Ordinal))).Values
            .Where(r => !string.IsNullOrEmpty(r.Name))
            .ToDictionary(r => r.Key[ArtPrefix.Length..], r => r.Name!, StringComparer.Ordinal);

    /// <summary>"Same show as": <paramref name="show"/>'s history counts as <paramref name="target"/>'s everywhere; "" separates them again.</summary>
    public static ProgressRecord Join(string show, string target, string device, DateTimeOffset ts)
        => new(JoinPrefix + show, 0, 0, false, ts, device, Name: target);

    /// <summary>
    /// Spec "Key moves", shared: what this device appends so the others see a moved key's history
    /// under its new key too. A renamed show gets a join; a <c>file:</c> key that became an episode
    /// gets its newest record copied under the new key (same time and device) and the old key
    /// forgotten. Nothing when that's already done. Mirrors KeyMap.carryOver in Kotlin.
    /// </summary>
    public static List<ProgressRecord> CarryOver(List<ProgressRecord> records, IReadOnlyDictionary<string, string> moves, string device, DateTimeOffset now)
    {
        var joins = JoinsFrom(records);
        var raw = ProgressMerger.Merge(records.Where(r => !IsJoin(r)));
        var known = new KeyMap(joins);
        var output = new List<ProgressRecord>();
        var joined = new HashSet<string>(StringComparer.Ordinal);
        foreach (var (old, nu) in moves.OrderBy(m => m.Key, StringComparer.Ordinal))
        {
            string? a = ShowOf(old), b = ShowOf(nu);
            if (a != null && b != null)
            {
                // Any same: line for it, a separation included, is the user's say: leave it.
                bool decided = records.Any(r => r.Key == JoinPrefix + a);
                if (a != b && !decided && known.CanonicalShow(a) != known.CanonicalShow(b) && joined.Add(a) && raw.Keys.Any(k => ShowOf(k) == a))
                    output.Add(Join(a, b, device, now));
            }
            else if (old.StartsWith("file:", StringComparison.Ordinal) && b != null)
            {
                if (!raw.TryGetValue(old, out var r) || r.Forgotten) continue;
                if (!raw.TryGetValue(nu, out var there) || there.Ts < r.Ts) output.Add(r with { Key = nu });
                // After the record it retires, even one from a device whose clock runs ahead (spec "Clock guard").
                var at = r.Ts.AddMilliseconds(1);
                output.Add(ProgressRecord.Forget(old, device, at > now ? at : now));
            }
        }
        return output;
    }

    public static Dictionary<string, string> JoinsFrom(IEnumerable<ProgressRecord> records)
        => ProgressMerger.Merge(records.Where(IsJoin)).Values
            .Where(r => !string.IsNullOrEmpty(r.Name) && !r.Forgotten)
            .ToDictionary(r => r.Key[JoinPrefix.Length..], r => r.Name!, StringComparer.Ordinal);

    /// <summary>
    /// Records under their canonical key, newest wins. Old keys stay as lookups pointing at the same
    /// record (its Key is the canonical one); lists keep entries where the key equals the record's.
    /// </summary>
    public Dictionary<string, ProgressRecord> MergeKeyed(IEnumerable<ProgressRecord> records)
    {
        if (Shows.Count == 0 && Moves.Count == 0) return ProgressMerger.Merge(records);
        var aliases = new Dictionary<string, string>(StringComparer.Ordinal);
        var rekeyed = records.Select(r =>
        {
            // A forget of a moved key is about the old key only (carry-over writes one after copying).
            if (r.Forgotten && Moves.ContainsKey(r.Key)) return r;
            string c = Canonical(r.Key);
            if (c == r.Key) return r;
            aliases[r.Key] = c;
            return r with { Key = c };
        }).ToList();
        var outMap = ProgressMerger.Merge(rekeyed);
        foreach (var (from, to) in aliases)
            if (!outMap.ContainsKey(from) && outMap.TryGetValue(to, out var r)) outMap[from] = r;
        foreach (var (from, to) in Moves)
            if (!outMap.ContainsKey(from) && outMap.TryGetValue(Canonical(to), out var r)) outMap[from] = r;
        return outMap;
    }
}
