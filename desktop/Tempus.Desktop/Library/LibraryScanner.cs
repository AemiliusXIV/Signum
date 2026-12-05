using System.Text.Json;
using System.Text.RegularExpressions;
using Tempus.Core;
using Tempus.Desktop.Diagnostics;
using Tempus.Desktop.Settings;

namespace Tempus.Desktop.Library;

/// <summary>
/// Walks the video folders from Settings. Names only, except a fingerprint for files the old rules
/// couldn't name (their only cross-device identity), kept in a cache so a rescan doesn't reread them.
/// </summary>
public static class LibraryScanner
{
    private static string CachePath => Path.Combine(AppSettings.DataDir, "library.json");

    // Dur: null = never read, 0 = read but Windows didn't know.
    private sealed record Cached(string Path, long Size, long Mtime, string? Hash, long? Dur = null);

    /// <summary><paramref name="keepCache"/> false: a one-off look at a folder, leaving the library's cache alone.</summary>
    public static VideoLibrary Scan(IEnumerable<string> folders, bool keepCache = true)
    {
        var previous = LoadCache();
        var found = new List<VideoFile>();
        var cache = new List<Cached>();
        foreach (string root in folders.Where(Directory.Exists).Distinct(StringComparer.OrdinalIgnoreCase))
        {
            // Paths start with the folder's own name, like the phone's ("Anime/Faro Zero/…").
            string parent = Path.GetDirectoryName(Path.GetFullPath(root).TrimEnd('\\')) ?? root;
            foreach (string file in Walk(root))
            {
                try
                {
                    var info = new FileInfo(file);
                    string rel = Path.GetRelativePath(parent, file).Replace('\\', '/');
                    long mtime = info.LastWriteTimeUtc.Ticks;
                    var same = previous.TryGetValue(file, out var c) && c.Size == info.Length && c.Mtime == mtime ? c : null;
                    string? hash = null;
                    if (EpisodeKeys.LegacyFromPath(rel) == null)
                        hash = same?.Hash ?? FileHash.Compute(file);
                    var video = new VideoFile(file, rel, info.Length, hash);
                    long? dur = null;
                    if (video.Unnumbered) dur = same?.Dur ?? MediaLength.Of(file) ?? 0;
                    found.Add(video with { DurationMs = dur > 0 ? dur : null });
                    cache.Add(new Cached(file, info.Length, mtime, hash, dur));
                }
                catch (Exception ex) { Log.Line($"[library] skipped {Path.GetFileName(file)}: {ex.Message}"); }
            }
        }
        if (keepCache) SaveCache(cache);
        Log.Line($"[library] {found.Count} videos in {folders.Count()} folders");
        return new VideoLibrary(found);
    }

    /// <summary>Every video under a folder (see VideoFolders.Walk).</summary>
    public static IEnumerable<string> Walk(string root) => VideoFolders.Walk(root);

    private static Dictionary<string, Cached> LoadCache()
    {
        try
        {
            if (File.Exists(CachePath))
                return (JsonSerializer.Deserialize<List<Cached>>(File.ReadAllText(CachePath)) ?? [])
                    .GroupBy(c => c.Path, StringComparer.OrdinalIgnoreCase).ToDictionary(g => g.Key, g => g.First(), StringComparer.OrdinalIgnoreCase);
        }
        catch (Exception ex) { Log.Line($"[library] cache unreadable, rebuilding: {ex.Message}"); }
        return new(StringComparer.OrdinalIgnoreCase);
    }

    private static void SaveCache(List<Cached> cache)
    {
        try
        {
            Directory.CreateDirectory(AppSettings.DataDir);
            File.WriteAllText(CachePath, JsonSerializer.Serialize(cache));
        }
        catch (Exception ex) { Log.Line($"[library] couldn't save the cache: {ex.Message}"); }
    }
}
