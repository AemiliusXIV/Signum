using Tempus.Core;

namespace Tempus.Desktop.Library;

/// <summary>
/// One episode (or video): its key, the synced state if any, and this PC's copies of it. Section is the
/// season or series it sits under in a grouped show; Title replaces the label for specials and extras.
/// </summary>
public sealed record LibEpisode(string Key, EpisodeLabel Label, ProgressRecord? State, List<VideoFile> Files,
    string Section = "", string? Title = null, Shelf.Kind Kind = Shelf.Kind.Episode)
{
    public bool Watched => State?.Watched == true;
    public bool InProgress => State is { Watched: false } s && s.Pos >= WatchRules.MinPositionMs;
    /// <summary>A file name for lists: the history's, else this PC's copy.</summary>
    public string? FileName => State?.Name ?? Files.FirstOrDefault()?.Name;

    /// <summary>"Strike the Tide II, Episode 3" in a grouped show, "Season 1, Episode 3" in a plain one; specials and extras by name.</summary>
    public string Spoken => Title ?? (Section.Length > 0 && Label.Season > 0 ? $"{Section}, Episode {Label.Episode}" : Label.Spoken);
}

/// <summary>
/// A show as the lists show it: episodes in order (with their sections), specials and extras, whether this
/// PC has its files, and what's next. Group identifies it; Title is set when the name came from its folder.
/// ArtSlug names the show artwork is looked up by.
/// </summary>
public sealed record LibShow(string Group, string? Slug, List<LibEpisode> Episodes)
{
    public string? Title { get; init; }
    /// <summary>The series artwork is looked up by ("Faro Zero" for a Faro folder).</summary>
    public string? ArtTitle { get; init; }
    public List<LibEpisode> Specials { get; init; } = [];
    public List<LibEpisode> Extras { get; init; } = [];

    public IEnumerable<LibEpisode> All => Episodes.Concat(Specials).Concat(Extras);

    /// <summary>True when this PC's folders hold the show, so "x of y" is the real total.</summary>
    public bool OnThisPc => Episodes.Any(e => e.Files.Count > 0);

    public LibEpisode? Next => VideoLibrary.NextUp(Episodes.Select(e => e.State).ToList()) is var i and >= 0 ? Episodes[i] : null;

    // Extras (openings, trailers) don't move a show up the "Recently watched" list.
    public DateTimeOffset LastTs => Episodes.Concat(Specials).Select(e => e.State?.Ts ?? DateTimeOffset.MinValue).DefaultIfEmpty(DateTimeOffset.MinValue).Max();

    /// <summary>Season and series names in order; empty when the show is one plain list.</summary>
    public List<string> Sections => Episodes.Select(e => e.Section).Where(s => s.Length > 0).Distinct().ToList();
}

public static class Shows
{
    /// <summary>
    /// Every show from this PC's folders and from the synced history, merged by key: a file nobody
    /// played yet still shows (as not started), and history for files that aren't here still shows too.
    /// Grouped (the default) puts a show folder's seasons, series, specials and extras together.
    /// </summary>
    public static List<LibShow> Build(VideoLibrary library, Dictionary<string, ProgressRecord> merged, KeyMap keys, bool grouped = true,
        IReadOnlyDictionary<string, Shelf.Placement>? placements = null)
    {
        var byKey = new Dictionary<string, (ProgressRecord? State, List<VideoFile> Files)>(StringComparer.Ordinal);
        // Merged also holds old keys as lookups to the same record; list each record once.
        foreach (var (k, r) in merged)
            if (k == r.Key && !KeyMap.IsMeta(r)) byKey[k] = (r, []);
        foreach (var f in library.Files)
        {
            if (f.Key is not { } raw) continue;
            string k = keys.Canonical(raw);
            if (!byKey.TryGetValue(k, out var slot)) slot = (merged.GetValueOrDefault(k), []);
            slot.Files.Add(f);
            byKey[k] = slot;
        }
        var eps = byKey
            .Select(p => new LibEpisode(p.Key, EpisodeLabel.From(p.Key, p.Value.State?.Name ?? p.Value.Files.FirstOrDefault()?.Name), p.Value.State, p.Value.Files))
            .ToList();
        var shows = grouped ? Grouped(eps, placements) : Flat(eps);
        return shows
            .OrderBy(s => s.Group == EpisodeLabel.OtherGroup)
            .ThenByDescending(s => s.LastTs)
            .ThenBy(s => s.Group, StringComparer.CurrentCultureIgnoreCase)
            .ToList();
    }

    /// <summary>One show per name in the keys, as before grouping.</summary>
    private static IEnumerable<LibShow> Flat(List<LibEpisode> eps) => eps
        .GroupBy(e => e.Label.Group)
        .Select(g => new LibShow(g.Key, g.Select(e => KeyMap.ShowOf(e.Key)).FirstOrDefault(s => s != null),
            g.OrderBy(e => e.Label.Season).ThenBy(e => e.Label.Episode)
             .ThenBy(e => e.Label.Item, StringComparer.CurrentCultureIgnoreCase).ToList()));

    private static IEnumerable<LibShow> Grouped(List<LibEpisode> eps, IReadOnlyDictionary<string, Shelf.Placement>? placements)
    {
        var byKey = eps.ToDictionary(e => e.Key, StringComparer.Ordinal);
        var items = eps.Select(e => new Shelf.Item(e.Key, e.Label, e.Files.FirstOrDefault()?.RelPath, e.FileName, e.Files.FirstOrDefault()?.DurationMs)).ToList();
        foreach (var s in Shelf.Arrange(items, placements))
        {
            // Specials and films carry the tab they sit under ("" = the general Specials tab).
            LibEpisode Ep(Shelf.Row r) => byKey[r.Item.Key] with
            {
                Section = r.Kind is Shelf.Kind.Special or Shelf.Kind.Film ? Shelf.SideTab(s, r) : r.Section,
                Title = r.Kind == Shelf.Kind.Episode ? null : r.Title,
                Kind = r.Kind,
            };
            var main = s.Episodes.Select(Ep).ToList();
            var all = main.Concat(s.Specials.Select(Ep)).Concat(s.Extras.Select(Ep)).ToList();
            // Artwork follows the name the show is looked up by ("faro-zero" for a Faro folder, "high-school-qxr"),
            // the same slug the phone files its pictures and shared choices under.
            string? slug = s.Title == EpisodeLabel.OtherGroup ? null : EpisodeKeys.Normalise(s.ArtTitle) is { Length: > 0 } n ? n
                : all.Select(e => KeyMap.ShowOf(e.Key)).FirstOrDefault(x => x != null);
            bool own = s.Title == EpisodeLabel.OtherGroup || main.Concat(s.Specials.Select(Ep)).Any(e => e.Label.Group == s.Title);
            yield return new LibShow(s.Title, slug, main)
            {
                Title = own ? null : s.Title,
                ArtTitle = s.ArtTitle,
                Specials = s.Specials.Select(Ep).ToList(),
                Extras = s.Extras.Select(Ep).ToList(),
            };
        }
    }

    /// <summary>The show a folder holds, for Send to, the right-click and the Explorer card.</summary>
    public static LibShow? ForFolder(List<LibShow> shows, string folder) => ForFolder(shows, folder, out _);

    /// <summary>
    /// The show a folder holds: one show with (nearly) all the episodes below it. A folder of many shows
    /// (Series, Anime) belongs to none of them, else its biggest show would take it over;
    /// <paramref name="several"/> then says so. The 90% leaves room for a stray file that reads as another show.
    /// </summary>
    public static LibShow? ForFolder(List<LibShow> shows, string folder, out bool several)
    {
        string prefix = Prefix(folder);
        var here = shows.Where(s => s.Group != EpisodeLabel.OtherGroup)
            .Select(s => (Show: s, N: s.All.Sum(e => e.Files.Count(f => f.FullPath.StartsWith(prefix, StringComparison.OrdinalIgnoreCase)))))
            .Where(x => x.N > 0)
            .OrderByDescending(x => x.N)
            .ToList();
        several = false;
        if (here.Count == 0) return null;
        if (here[0].N < 0.9 * here.Sum(x => x.N)) { several = true; return null; }
        return here[0].Show;
    }

    /// <summary>
    /// What's next in that folder: a season folder of a grouped show plays its own next episode, not
    /// the show's. Falls back to the show's next when the folder holds none of its episodes.
    /// </summary>
    public static LibEpisode? NextIn(LibShow show, string folder)
    {
        string prefix = Prefix(folder);
        var here = show.Episodes.Where(e => e.Files.Any(f => f.FullPath.StartsWith(prefix, StringComparison.OrdinalIgnoreCase))).ToList();
        if (here.Count == 0 || here.Count == show.Episodes.Count) return show.Next;
        return VideoLibrary.NextUp(here.Select(e => e.State).ToList()) is var i and >= 0 ? here[i] : null;
    }

    /// <summary>Where each section's picture comes from, with the key slug of a series that has its own name.</summary>
    public static Dictionary<string, (string? Slug, int Season)> SectionArt(LibShow s)
    {
        var refs = Shelf.SectionArt(s.Title ?? s.Group, s.ArtTitle ?? s.Group, s.Episodes.Select(e => (e.Section, e.Label.Group)));
        return refs.ToDictionary(p => p.Key, p =>
        {
            if (p.Value.Season > 1) return (s.Slug, p.Value.Season);
            string? slug = s.Episodes.Where(e => e.Section == p.Key).Select(e => KeyMap.ShowOf(e.Key)).FirstOrDefault(x => x != null);
            return (slug ?? s.Slug, 1);
        }, StringComparer.Ordinal);
    }

    private static string Prefix(string folder) => Path.GetFullPath(folder).TrimEnd('\\') + "\\";
}
