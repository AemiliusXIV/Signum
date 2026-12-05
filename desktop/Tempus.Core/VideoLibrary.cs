namespace Tempus.Core;

/// <summary>
/// A video in one of the PC's video folders. <see cref="RelPath"/> starts with the picked folder's own
/// name ("Anime/Faro Zero/Season 1/…"), the same shape as the phone's library, so keys come out alike.
/// </summary>
public sealed record VideoFile(string FullPath, string RelPath, long Size, string? Hash = null, long? DurationMs = null)
{
    /// <summary>No episode number in its name: the videos whose length tells a film from a special.</summary>
    public bool Unnumbered => Key is not { } k || EpisodeLabel.From(k, Name).Season < 0;

    public string Name => System.IO.Path.GetFileName(FullPath);

    public string? Key => EpisodeKeys.FromPath(RelPath) ?? (Hash != null ? EpisodeKeys.FromHash(Hash) : null);

    /// <summary>What the rules before name reader v2 made of it.</summary>
    public string? LegacyKey => EpisodeKeys.LegacyFromPath(RelPath) ?? (Hash != null ? EpisodeKeys.FromHash(Hash) : null);
}

/// <summary>The PC's own video folders: which file is which episode, and what to play next. Mirrors android's Library.</summary>
public sealed class VideoLibrary(IReadOnlyList<VideoFile> files)
{
    public static readonly VideoLibrary Empty = new([]);

    public IReadOnlyList<VideoFile> Files { get; } = files;

    /// <summary>Old key -> current key for files whose key changed with name reader v2 (spec "Key moves").</summary>
    public Dictionary<string, string> Moves { get; } = files
        .Select(f => (Old: f.LegacyKey, New: f.Key))
        .Where(p => p.Old != null && p.New != null && p.Old != p.New)
        .GroupBy(p => p.Old!)
        .ToDictionary(g => g.Key, g => g.First().New!, StringComparer.Ordinal);

    /// <summary>Files on this PC for a (canonical) key; 720p and 1080p copies of one episode both count.</summary>
    public List<VideoFile> FilesFor(string key, KeyMap keys)
        => Files.Where(f => f.Key is { } k && keys.Canonical(k) == key).ToList();

    /// <summary>
    /// The one file to play for a key, never a guess: the only copy, the one picked before, the one the
    /// history names, or the one with the same fingerprint. Null with <paramref name="choices"/> filled
    /// when the user has to pick.
    /// </summary>
    public VideoFile? Pick(string key, KeyMap keys, ProgressRecord? state, IReadOnlyDictionary<string, string> picked, out List<VideoFile> choices)
    {
        choices = FilesFor(key, keys);
        if (choices.Count == 1) return choices[0];
        if (choices.Count == 0) return null;
        if (picked.TryGetValue(key, out var p) && choices.FirstOrDefault(f => string.Equals(f.FullPath, p, StringComparison.OrdinalIgnoreCase)) is { } chosen) return chosen;
        if (state?.Name is { } n && choices.Where(f => f.Name == n).ToList() is [var byName]) return byName;
        if (state?.Hash is { } h && choices.Where(f => f.Hash == h).ToList() is [var byHash]) return byHash;
        return null;
    }

    /// <summary>
    /// What to watch next in a show's episodes (in order): the last one touched if still going, or the one
    /// after it if finished; else the most recently touched unfinished one,
    /// else the first unwatched after the last watched, else the first unwatched. Same rule as the phone.
    /// </summary>
    public static int NextUp(IReadOnlyList<ProgressRecord?> episodes)
    {
        // Carry on from the last thing watched: still going, that one; finished, the next one after it
        // (so finishing a series in a show with several goes on in that series, not an older half-watched one).
        int last = -1;
        for (int i = 0; i < episodes.Count; i++)
            if (episodes[i] is { } r && (last < 0 || r.Ts > episodes[last]!.Ts)) last = i;
        if (last >= 0 && episodes[last] is { Watched: false } l && l.Pos >= WatchRules.MinPositionMs) return last;
        if (last >= 0 && episodes[last]!.Watched)
            for (int i = last + 1; i < episodes.Count; i++) if (episodes[i]?.Watched != true) return i;

        int best = -1;
        for (int i = 0; i < episodes.Count; i++)
        {
            var s = episodes[i];
            if (s is { Watched: false } && s.Pos >= WatchRules.MinPositionMs && (best < 0 || s.Ts > episodes[best]!.Ts)) best = i;
        }
        if (best >= 0) return best;
        int lastWatched = -1;
        for (int i = 0; i < episodes.Count; i++) if (episodes[i]?.Watched == true) lastWatched = i;
        for (int i = lastWatched + 1; i < episodes.Count; i++) if (episodes[i]?.Watched != true) return i;
        for (int i = 0; i < episodes.Count; i++) if (episodes[i]?.Watched != true) return i;
        return -1;
    }
}
