using System.Globalization;
using System.Text;
using System.Text.RegularExpressions;

namespace Tempus.Core;

/// <summary>
/// How the library is laid out on screen: which show a video belongs to, whether it's an episode, a
/// special or an extra, and what it's called there. Display only: progress keys (and so syncing) never
/// depend on any of this. Mirrors android's Shelf.kt; both run testdata/shelf.
/// </summary>
public static class Shelf
{
    public enum Kind { Episode, Special, Film, Extra, Other }

    /// <summary>
    /// One video: its key and label, and where it sits under the picked folder (null when it's only in the history).
    /// <paramref name="DurationMs"/>: its length, known only for videos without an episode number (films vs specials).
    /// </summary>
    public sealed record Item(string Key, EpisodeLabel Label, string? RelPath, string? FileName = null, long? DurationMs = null)
    {
        public string Name => RelPath is { } p ? p[(p.LastIndexOf('/') + 1)..] : FileName ?? Label.Item;
    }

    public sealed record Row(Item Item, Kind Kind, string Title, string Section);

    /// <summary>[Episodes] count for progress, in order with their sections; specials and extras are listed but not counted.</summary>
    public sealed record Show(string Title, string ArtTitle, List<Row> Episodes, List<Row> Specials, List<Row> Extras);

    // Words that mark an extra or a special. Extras are checked first: "Special Trailer" is a trailer.
    private static readonly Regex Extra = new(
        @"(?i)\b(trailers?|teasers?|promos?|previews?|next ?up|pv ?[0-9]*|cm ?[0-9]*|spots?|nc ?op ?[0-9]*|nc ?ed ?[0-9]*|creditless|non-?credit|" +
        @"clean ?(opening|ending)|menus?|openings?|endings?|op ?[0-9]*|ed ?[0-9]*|making ?of|behind the scenes|bts|interviews?|bonus|documentary|" +
        @"panel|soundtracks?|ost)\b", RegexOptions.CultureInvariant);
    private static readonly Regex Special = new(
        @"(?i)\b(ova ?[0-9]*|ovas|oad ?[0-9]*|ona|specials?|sp ?[0-9]*|sps|s00(e[0-9]+)?|recap|picture drama)\b", RegexOptions.CultureInvariant);
    private static readonly Regex Film = new(@"(?i)\b(movies?|films?)\b", RegexOptions.CultureInvariant);

    // Bracket contents that are release details, not names.
    private static readonly Regex Tech = new(
        @"(?i)^(.*\b([0-9]{3,4}p|ma10p|hi10p|x26[45]|h\.?26[45]|hevc|avc|aac|flac|ac3|opus|dts|bd|bdrip|blu-?ray|" +
        @"web(-?dl|rip)?|dual[- ]audio|multi[- ]?subs?|10[- ]?bits?|[0-9]+bit|remux|uncensored)\b.*|[0-9a-f]{8}|(19|20)[0-9]{2})$", RegexOptions.CultureInvariant);
    private static readonly Regex Bracket = new(@"[\[(]([^\])]*)[\])]", RegexOptions.CultureInvariant);
    // "Season 2", "Season 1 Part 2", "Season 3 - Imperial Rise of the Tides", "Overseer Season 4", "2nd Season".
    private static readonly Regex SeasonDir = new(@"(?i)^(season|series|s|part)[ ._-]*[0-9]+\b.*$|^[0-9]+(st|nd|rd|th) season$|^.+ season [0-9]+$", RegexOptions.CultureInvariant);
    private static readonly Regex SideDir = new(
        @"(?i)^(specials?|sps?|extras?|bonus|ova|ovas|oads?|nc|nc ?op ?ed|ncoped|creditless|menus?|trailers?|pvs?|cms?|movies?|films?|" +
        @"soundtracks?|ost|recaps?|.*\b(openings?|endings?|non-?credit|promotional|specials?|ovas?|movies?)\b.*)$", RegexOptions.CultureInvariant);
    private static readonly Regex SeasonMark = new(@"(?i)^(s ?[0-9]+|season [0-9]+|[0-9]+(st|nd|rd|th) season|part [0-9]+|[ivx]+)$", RegexOptions.CultureInvariant);
    private static readonly Regex SeasonTitle = new(@"(?i)^(season|part|series) [0-9]+\b.*$", RegexOptions.CultureInvariant);
    private static readonly Regex Spaces = new(@"\s+", RegexOptions.CultureInvariant);
    private static readonly Regex Runs = new(@"[0-9]+|[^0-9]+", RegexOptions.CultureInvariant);

    /// <summary>"[Kiln-Studio] Faro Zero [CM01 30sec. ver.][Ma10p_1080p].mkv" -> "Faro Zero CM01 30sec. ver."</summary>
    public static string CleanName(string fileName)
    {
        int dot = fileName.LastIndexOf('.');
        string s = dot >= 0 ? fileName[..dot] : fileName;
        if (!s.Contains(' ')) s = s.Replace('.', ' ');
        s = s.Replace('_', ' ');
        bool first = true;
        string src = s;
        s = Bracket.Replace(s, m =>
        {
            string inner = m.Groups[1].Value.Trim().Replace('_', ' ');
            bool atStart = first && string.IsNullOrWhiteSpace(src[..m.Index]);
            first = false;
            return atStart || inner.Length == 0 || Tech.IsMatch(inner) ? " " : $" {inner} ";
        });
        return Spaces.Replace(s, " ").Trim().Trim('-', ' ').Trim();
    }

    // Where release details start in a folder name: "1080p", "Dual Audio", "BDRip", "x265-LANTERN".
    private static readonly Regex ReleaseDetail = new(@"(?i)\b([0-9]{3,4}p|ma10p|hi10p|x26[45]|h\.?26[45]|hevc|avc|aac|flac|ac3|opus|dts|bdrip|blu-?ray|web(-?dl|rip)?|dual[- ]audio|multi[- ]?subs?|10[- ]?bits?|[0-9]+bit|remux)\b", RegexOptions.CultureInvariant);
    private static readonly Regex SeasonCode = new(@"(?i)\bS([0-9]{1,2})(?:\s*P(?:art)?\s*([0-9]{1,2}))?\b", RegexOptions.CultureInvariant);
    private static readonly Regex SpecialsToo = new(@"(?i)\s*[+-]\s*SP\b", RegexOptions.CultureInvariant);
    private static readonly Regex FromSeason = new(@"(?i)\bSeason\s+[0-9]+.*$", RegexOptions.CultureInvariant);

    /// <summary>
    /// A season or series tab named after its folder: "47 S01P01+SP 1080p Dual Audio BDRip x265-LANTERN" reads
    /// "Season 1 Part 1". Release details go, season codes are spelled out, and a season inside the show is named
    /// by the season alone. Other names ("Faro Zero", "Season 1 - The Animation") only get <see cref="CleanFolder"/>.
    /// </summary>
    public static string SectionName(string folder)
    {
        string s = CleanFolder(folder);
        if (ReleaseDetail.Match(s) is { Success: true } m && s[..m.Index].Trim().Length > 0) s = s[..m.Index];
        s = SpecialsToo.Replace(s, " ");
        s = SeasonCode.Replace(s, c => $"Season {int.Parse(c.Groups[1].Value, CultureInfo.InvariantCulture)}"
            + (c.Groups[2].Success ? $" Part {int.Parse(c.Groups[2].Value, CultureInfo.InvariantCulture)}" : ""));
        if (FromSeason.Match(s) is { Success: true, Index: > 0 } f) s = f.Value;
        s = Spaces.Replace(s, " ").Trim().Trim('-', ' ').Trim();
        return s.Length > 0 ? s : CleanFolder(folder);
    }

    /// <summary>"(2011) Faro Zero" -> "Faro Zero", "[Reel Time] Strike the Tide II" -> "Strike the Tide II".</summary>
    public static string CleanFolder(string name)
    {
        string s = Bracket.Replace(name.Replace('_', ' '), m =>
        {
            string inner = m.Groups[1].Value.Trim();
            return inner.Length == 0 || Tech.IsMatch(inner) || m.Index == 0 ? " " : m.Value;
        });
        return Spaces.Replace(s, " ").Trim().Trim('-', ' ').Trim();
    }

    /// <summary>From the name first, then the folders it sits in (deepest first; the picked folder itself doesn't count).</summary>
    public static Kind? KindOf(string cleanName, IReadOnlyList<string> dirs)
    {
        if (Extra.IsMatch(cleanName)) return Kind.Extra;
        if (Film.IsMatch(cleanName)) return Kind.Film;
        if (Special.IsMatch(cleanName)) return Kind.Special;
        for (int i = dirs.Count - 1; i >= 1; i--)
        {
            string d = dirs[i];
            if (!SideDir.IsMatch(d)) continue;
            if (Extra.IsMatch(d)) return Kind.Extra;
            if (Film.IsMatch(d)) return Kind.Film;
            return Special.IsMatch(d) ? Kind.Special : Kind.Extra;
        }
        return null;
    }

    /// <summary>
    /// Only for a video with no episode number whose name and folders say nothing: over an hour is a film,
    /// under five minutes an extra, anything between a special. Null when the length isn't known.
    /// </summary>
    public static Kind? KindByLength(long? durationMs) => durationMs switch
    {
        null or <= 0 => null,
        > 60 * 60_000L => Kind.Film,
        < 5 * 60_000L => Kind.Extra,
        _ => Kind.Special,
    };

    /// <summary>Lowercase words only, for comparing names.</summary>
    public static string Words(string s) => EpisodeKeys.WordsOnly(EpisodeKeys.Lower(s.Normalize(NormalizationForm.FormC)));

    /// <summary>
    /// Shows as the lists show them. A show folder holds the show: what's inside it joins, whatever the
    /// files call themselves (a franchise folder holding several series, arcs, "Season 1 Part 2"), as
    /// long as the folder's name goes with at least one show in it. Seasons and series become sections;
    /// openings, menus and trailers go to extras; OVAs, movies and season 0 to specials.
    /// </summary>
    /// <summary>The user's choice for one file (by path): the show it's in and what it is. Null show = not part of a show.</summary>
    public sealed record Placement(string? Show, Kind? Kind = null);

    public static List<Show> Arrange(IReadOnlyList<Item> items, IReadOnlyDictionary<string, Placement>? placements = null)
    {
        placements ??= new Dictionary<string, Placement>();
        Placement? PlacedAs(Item i) => i.RelPath is { } rp && placements.TryGetValue(rp, out var p) ? p : null;
        var episodic = items.Where(i => i.Label.Season >= 0 && PlacedAs(i) == null).ToList();
        var loose = items.Where(i => i.Label.Season < 0 || PlacedAs(i) != null).ToList();

        // 1. Episodes, by the show name in their key.
        var buckets = new List<Bucket>();
        var byName = new Dictionary<string, Bucket>(StringComparer.Ordinal);
        foreach (var r in episodic)
        {
            if (!byName.TryGetValue(r.Label.Group, out var b)) { b = new Bucket(r.Label.Group); byName[r.Label.Group] = b; buckets.Add(b); }
            b.Eps.Add(r);
        }
        foreach (var b in buckets)
        {
            var dirs = b.Eps.Where(e => e.RelPath != null).Select(e => DirOf(e.RelPath!)).ToList();
            b.Home = HomeOf(dirs);
            b.Dir = CommonOf(dirs);
            ShelfOf(b);
        }

        // 2. Same show folder, one show. Then a folder that goes with its show takes in the shows inside it.
        var groups = new List<Group>();
        foreach (var b in buckets)
        {
            var g = b.Shelf is { } s ? groups.FirstOrDefault(x => x.Shelf == s) : null;
            if (g == null) { g = new Group(b.Shelf); groups.Add(g); }
            g.Buckets.Add(b);
            g.Absorbs |= b.Related;
        }
        foreach (var g in groups.OrderByDescending(x => x.Shelf?.Count(c => c == '/') ?? -1).ToList())
        {
            if (g.Shelf is not { } s) continue;
            var into = groups.Where(x => x != g && x.Absorbs && x.Shelf != null && s.StartsWith(x.Shelf + "/", StringComparison.Ordinal))
                .MaxBy(x => x.Shelf!.Length);
            if (into == null) continue;
            into.Buckets.AddRange(g.Buckets);
            g.Buckets.Clear();
        }
        // History of episodes that aren't on this device: with the show whose folder carries its name.
        foreach (var g in groups.Where(x => x.Shelf == null && x.Buckets.All(b => b.Dir == null)).ToList())
        {
            var names = g.Buckets.Select(b => Words(b.Title)).ToList();
            var into = groups.FirstOrDefault(o => o != g && o.Shelf is { } sh &&
                (names.Any(n => StartsWithWords(n, Words(CleanFolder(sh[(sh.LastIndexOf('/') + 1)..])))) || o.Buckets.Any(b => names.Contains(Words(b.Title)))));
            if (into == null) continue;
            into.Buckets.AddRange(g.Buckets);
            g.Buckets.Clear();
        }
        groups.RemoveAll(g => g.Buckets.Count == 0);
        foreach (var g in groups) Settle(g);

        // 3. Everything else: the folder, then the name, then its own folder.
        var other = new List<Row>();
        foreach (var r in loose)
        {
            var dirs = r.RelPath is { } rp ? rp.Split('/')[..^1] : [];
            string clean = CleanName(r.Name);
            Group? target = null;
            var placed = PlacedAs(r);
            if (placed != null)
            {
                if (placed.Show != null)
                {
                    target = groups.FirstOrDefault(g => Words(g.Title) == Words(placed.Show));
                    if (target == null) { target = new Group(null) { Title = placed.Show }; groups.Add(target); }
                }
            }
            else if (dirs.Length > 0)
            {
                string dir = string.Join('/', dirs);
                target = groups.Where(g => g.Place is { } h && (dir == h || dir.StartsWith(h + "/", StringComparison.Ordinal))).MaxBy(g => g.Place!.Length);
            }
            if (target == null && placed == null)
            {
                string w = Words(clean);
                target = groups.Where(g => g.Names().Any(n => StartsWithWords(w, Words(n)))).MaxBy(g => g.Title.Length);
            }
            // Specials and extras with no show of their own in the library: their folder is the show.
            if (target == null && placed == null && dirs.Length >= 2 && KindOf(clean, dirs) != null)
            {
                string? folder = dirs.LastOrDefault(d => !SideDir.IsMatch(d) && !SeasonDir.IsMatch(d));
                if (folder != null && folder != dirs[0])
                {
                    string title = CleanName(folder);
                    target = groups.FirstOrDefault(g => Words(g.Title) == Words(title));
                    if (target == null) { target = new Group(null) { Title = title }; groups.Add(target); }
                }
            }
            if (target == null) { other.Add(new Row(r, Kind.Other, clean.Length > 0 ? clean : r.Label.Item, "")); continue; }
            var kind = placed?.Kind ?? (r.Label.Season == 0 ? Kind.Special : KindOf(clean, dirs) ?? KindByLength(r.DurationMs) ?? Kind.Special);
            target.Loose.Add(new Row(r, kind, WithoutShow(clean, target.Names()), ""));
        }

        var shows = groups.Where(g => g.Main.Count > 0 || g.Side.Count > 0 || g.Loose.Count > 0).Select(g =>
        {
            var zero = g.Main.SelectMany(b => b.Eps.Where(e => e.Label.Season == 0).Select(e => new Row(e, Kind.Special, SideTitle(e, g, b.Title), "")));
            var sideRows = g.Side.SelectMany(b => b.Eps.Select(e => new Row(e, b.Kind!.Value, SideTitle(e, g), ""))).ToList();
            var episodes = Sections(g);
            // Films stay in the specials list (neither counts), told apart by their kind.
            var side = zero.Concat(sideRows).Concat(g.Loose).Where(x => x.Kind is Kind.Special or Kind.Film).ToList();
            var specials = PlaceSides(g, episodes, side).Order(Natural).ToList();
            var extras = sideRows.Where(x => x.Kind == Kind.Extra).Concat(g.Loose.Where(x => x.Kind == Kind.Extra)).Order(Natural).ToList();
            return new Show(g.Title, g.ArtTitle ?? g.Title, episodes, specials, extras);
        }).OrderBy(s => s.Title.ToLowerInvariant(), StringComparer.Ordinal).ToList();

        // Loose videos keep the old place at the bottom, as the "episodes" of Other videos.
        if (other.Count > 0) shows.Add(new Show(EpisodeLabel.OtherGroup, EpisodeLabel.OtherGroup, other.Order(Natural).ToList(), [], []));
        return shows;
    }

    /// <summary>
    /// Specials and films under the tab of the series whose folder they're in, and a folder below the show that
    /// holds only films as a tab of its own. Anything else keeps section "" (the show's general Specials or Films).
    /// A placed row's name loses its tab's name ("Faro stay night Heaven's Edge I" under "Faro Stay Night").
    /// </summary>
    private static List<Row> PlaceSides(Group g, List<Row> episodes, List<Row> side)
    {
        if (g.Shelf is not { } shelf) return side;
        string? SubOf(Row r)
        {
            string dir = DirOf(r.Item.RelPath ?? "");
            return dir.StartsWith(shelf + "/", StringComparison.Ordinal) ? dir[(shelf.Length + 1)..].Split('/')[0] : null;
        }
        // Which folder each series tab comes from, as the episodes name it.
        var bySub = new Dictionary<string, string>(StringComparer.Ordinal);
        foreach (var e in episodes)
        {
            if (e.Section.Length == 0 || SubOf(e) is not { } sub) continue;
            bySub.TryAdd(sub, SeriesOf(e.Section) ?? e.Section);
        }
        var filmFolders = side.GroupBy(SubOf)
            .Where(x => x.Key is { } sub && !bySub.ContainsKey(sub) && !SideDir.IsMatch(sub) && !SeasonDir.IsMatch(sub) && x.All(r => r.Kind == Kind.Film))
            .Select(x => x.Key!).ToHashSet(StringComparer.Ordinal);
        return side.Select(r =>
        {
            string? sub = SubOf(r);
            string tab = sub == null ? "" : bySub.TryGetValue(sub, out var t) ? t : filmFolders.Contains(sub) ? SectionName(sub) : "";
            return tab.Length == 0 ? r : r with { Section = tab, Title = TrimTab(r, tab) };
        }).ToList();
    }

    private static string TrimTab(Row r, string tab)
    {
        string clean = CleanName(r.Item.Name);
        string t = WithoutShow(clean, new[] { tab, tab.Split(" - ")[0] }.Distinct());
        // The tab already says whose it is: "the Movie - Moonrise" and "S00E01 - Prologue" lose their lead-in.
        string tidy = SideLeadIn.Replace(t, "");
        if (tidy.Length > 0) t = tidy;
        return t != clean && t.Length > 0 ? t : r.Title;
    }

    private static readonly Regex SideLeadIn = new(@"^(?:(?:the\s+)?(?:movie|film)|s[0-9]{1,2}e[0-9]{1,3})\s*[-:]\s*", RegexOptions.IgnoreCase);

    /// <summary>
    /// The tab a special or film is listed under: the last tab of its series, its own film tab, or "" for the
    /// show's general Specials and Films. Both apps' show pages use this.
    /// </summary>
    public static string SideTab(Show show, Row row)
    {
        if (row.Section.Length == 0) return "";
        return show.Episodes.Select(e => e.Section).Distinct().LastOrDefault(s => s == row.Section || SeriesOf(s) == row.Section) ?? row.Section;
    }

    /// <summary>Episodes under one show name: Home above season folders, Dir where they all sit, Shelf the show's folder.</summary>
    private sealed class Bucket(string title)
    {
        public string Title { get; } = title;
        public List<Item> Eps { get; } = [];
        public string? Home, Dir, Shelf;
        /// <summary>The shelf folder's name goes with this show's name (or the show is only "Season 1 Part 2").</summary>
        public bool Related;
        public Kind? Kind;
    }

    private sealed class Group(string? shelf)
    {
        public string? Shelf { get; } = shelf;
        public List<Bucket> Buckets { get; } = [];
        public bool Absorbs;
        public string Title = "";
        public string? ArtTitle;
        public List<Bucket> Main { get; } = [];
        public List<Bucket> Side { get; } = [];
        public List<Row> Loose { get; } = [];
        /// <summary>Where a loose video's folder places it in this show.</summary>
        public string? Place => Absorbs && Shelf != null ? Shelf
            : Buckets.Count == 1 && Buckets[0].Home is { } h && GoesWith(h[(h.LastIndexOf('/') + 1)..], Title) ? h : null;
        public IEnumerable<string> Names() => Buckets.Select(b => b.Title).Append(Title);
    }

    /// <summary>The highest folder above a show whose name goes with it; else where its episodes are.</summary>
    private static void ShelfOf(Bucket b)
    {
        if (b.Home is not { } home) return;
        var segs = home.Split('/');
        for (int depth = 2; depth <= segs.Length; depth++)
        {
            if (!GoesWith(segs[depth - 1], b.Title)) continue;
            b.Shelf = string.Join('/', segs[..depth]);
            b.Related = true;
            return;
        }
        b.Shelf = home;
        b.Related = SeasonTitle.IsMatch(Words(b.Title));
    }

    /// <summary>"Faro" goes with "Faro Zero", "The Seven Quiet Bells" with itself; "Anime" goes with nothing.</summary>
    private static bool GoesWith(string folder, string title)
    {
        static string FirstWord(string w)
        {
            if (w.StartsWith("the ", StringComparison.Ordinal)) w = w[4..];
            int sp = w.IndexOf(' ');
            return sp < 0 ? w : w[..sp];
        }
        string f = FirstWord(Words(CleanFolder(folder)));
        return f.Length > 0 && f == FirstWord(Words(title));
    }

    /// <summary>Which buckets are the show and which are its specials or extras; the show's name and art name.</summary>
    private static void Settle(Group g)
    {
        string? shelf = g.Shelf;
        foreach (var b in g.Buckets)
        {
            string[] below = shelf != null && b.Dir is { } d && d.StartsWith(shelf + "/", StringComparison.Ordinal) ? d[(shelf.Length + 1)..].Split('/') : [];
            b.Kind = g.Buckets.Count > 1 ? KindOf(b.Title, ["", .. below]) : null;
        }
        g.Main.AddRange(g.Buckets.Where(b => b.Kind == null));
        g.Side.AddRange(g.Buckets.Where(b => b.Kind != null));
        if (g.Main.Count == 0)
        {
            g.Main.AddRange(g.Side);
            g.Side.Clear();
            foreach (var b in g.Main) b.Kind = null;
        }
        string? folder = shelf != null ? CleanFolder(shelf[(shelf.LastIndexOf('/') + 1)..]) : null;
        if (g.Main.Count == 1 || folder == null) g.Title = g.Main.MinBy(b => b.Title.Length)!.Title;
        else
        {
            // The folder's name, or a show's own shorter name when the folder adds to it ("Code Lantern - Kaze no Rowan").
            string fw = Words(folder);
            g.Title = g.Main.Select(b => b.Title).Where(t => StartsWithWords(fw, Words(t)) && Words(t).Length < fw.Length).MinBy(t => t.Length) ?? folder;
        }
        var first = SectionsOf(g).FirstOrDefault()?.Bucket;
        var same = g.Main.FirstOrDefault(b => Words(b.Title) == Words(g.Title));
        g.ArtTitle = same != null ? same.Title
            // "High School QxR S1" in a High School QxR folder: the show's own name finds its art.
            : first != null && SeasonMark.IsMatch(Words(WithoutShow(first.Title, [g.Title]))) ? g.Title
            : first != null && !SeasonTitle.IsMatch(Words(first.Title)) ? first.Title
            : g.Title;
    }

    private sealed record Sec(Bucket Bucket, string Name, string SortKey, bool InFolder);

    /// <summary>Each main bucket with its section name, in show order: seasons first, then by folder name.</summary>
    private static List<Sec> SectionsOf(Group g)
    {
        string? shelf = g.Shelf;
        return g.Main.Select(b =>
            {
                string? sub = shelf != null && b.Dir is { } d && d.StartsWith(shelf + "/", StringComparison.Ordinal) ? d[(shelf.Length + 1)..].Split('/')[0] : null;
                return sub != null ? new Sec(b, SectionName(sub), sub, true) : new Sec(b, b.Title, b.Title, false);
            })
            .OrderBy(s => SeasonTitle.IsMatch(Words(s.Name)) ? 0 : 1)
            .ThenBy(s => s.SortKey, Comparer<string>.Create(NaturalCompare))
            .ToList();
    }

    private static List<Row> Sections(Group g)
    {
        var list = SectionsOf(g);
        bool many = list.Count > 1;
        var rows = new List<Row>();
        foreach (var sec in list)
        {
            var b = sec.Bucket;
            var eps = b.Eps.Where(e => e.Label.Season != 0)
                .OrderBy(e => e.Label.Season).ThenBy(e => e.Label.Episode).ThenBy(e => e.Label.Item.ToLowerInvariant(), StringComparer.Ordinal).ToList();
            int seasons = eps.Select(e => e.Label.Season).Distinct().Count();
            // One season over several folders ("Season 1 Part 1", "Season 1 Part 2"): the folders are the sections.
            string? d = b.Dir;
            string? FolderOf(Item r)
            {
                if (d == null || r.RelPath == null) return null;
                string rest = DirOf(r.RelPath);
                rest = rest.StartsWith(d, StringComparison.Ordinal) ? rest[d.Length..].TrimStart('/') : rest;
                int slash = rest.IndexOf('/');
                rest = slash < 0 ? rest : rest[..slash];
                return rest.Length == 0 ? null : rest;
            }
            bool byFolder = seasons == 1 && d != null && eps.Select(FolderOf).Where(f => f != null).Distinct().Count() > 1;
            foreach (var r in eps)
            {
                string section;
                if (byFolder) section = FolderOf(r) is { } f ? SectionName(f) : sec.Name;
                else if (sec.InFolder && seasons > 1) section = $"{sec.Name} · Season {r.Label.Season}";
                else if (sec.InFolder && many) section = sec.Name;
                else if (seasons > 1) section = $"Season {r.Label.Season}";
                else if (many)
                {
                    string rest = WithoutShow(b.Title, [g.Title]);
                    section = Words(rest) == Words(b.Title) || Words(rest) == Words(g.Title) ? $"Season {r.Label.Season}" : rest;
                }
                else section = "";
                rows.Add(new Row(r, Kind.Episode, r.Label.Item, section));
            }
        }
        return rows;
    }

    /// <summary>
    /// The series a section belongs to, when it's named after one ("Faro Zero", "Faro Zero · Season 2" -> "Faro Zero");
    /// null for plain seasons ("Season 2", "Season 1 Part 2") and the unnamed section.
    /// </summary>
    public static string? SeriesOf(string section)
    {
        int dot = section.IndexOf(" · ", StringComparison.Ordinal);
        string name = (dot >= 0 ? section[..dot] : section).Trim();
        return name.Length > 0 && !SeasonTitle.IsMatch(Words(name)) ? name : null;
    }

    /// <summary>Where a section's picture comes from: a show name and which season of it (1 = the show's own).</summary>
    public sealed record ArtRef(string Name, int Season);

    /// <summary>
    /// A picture per section. A series with its own name ("Unending Glass Towers", "Revival of the
    /// Commandments") is looked up by that name; numbered seasons ("Season 2", "S3", "II", "Part 2")
    /// count along from the show's own entry, so the picture is that show's and not a namesake's.
    /// Rows give each episode's section and the show name in its key, in show order.
    /// </summary>
    public static Dictionary<string, ArtRef> SectionArt(string title, string artTitle, IEnumerable<(string Section, string Group)> rows)
    {
        var refs = new Dictionary<string, ArtRef>(StringComparer.Ordinal);
        int n = 0;
        foreach (var (section, group) in rows)
        {
            if (section.Length == 0 || refs.ContainsKey(section)) continue;
            string rest = Words(WithoutShow(group, [title, artTitle]));
            bool ownName = Words(group) != Words(artTitle) && !SeasonMark.IsMatch(rest) && !SeasonTitle.IsMatch(Words(group));
            n++;
            refs[section] = ownName ? new ArtRef(group, 1) : new ArtRef(artTitle, NumberIn(Words(section)) ?? NumberIn(rest) ?? n);
        }
        return refs;
    }

    // ASCII digits, at most four: .NET's \d takes any script's digits, which int.Parse then refuses.
    private static readonly Regex Numbered = new(@"^(?:season ([0-9]{1,4})|s ?([0-9]{1,4})|([0-9]{1,4})(?:st|nd|rd|th) season|([ivx]+))$", RegexOptions.CultureInvariant);

    /// <summary>"season 4" / "s4" / "2nd season" / "iii" -> the number; "part 2" and anything else: null (count along).</summary>
    private static int? NumberIn(string words)
    {
        var m = Numbered.Match(words);
        if (!m.Success) return null;
        for (int g = 1; g <= 3; g++) if (m.Groups[g].Success) return int.Parse(m.Groups[g].Value, System.Globalization.CultureInfo.InvariantCulture);
        string r = m.Groups[4].Value;
        return r switch { "i" => 1, "ii" => 2, "iii" => 3, "iv" => 4, "v" => 5, "vi" => 6, "vii" => 7, "viii" => 8, "ix" => 9, "x" => 10, _ => null };
    }

    /// <summary>"High School QxR S1 - OVA 1" in High School QxR -> "S1 - OVA 1"; a season 0 file loses its own series' name.</summary>
    private static string SideTitle(Item r, Group g, string? own = null)
    {
        string clean = CleanName(r.Name);
        string t = WithoutShow(clean, own != null ? [own, g.Title] : [g.Title]);
        if (t == clean) t = WithoutShow(clean, g.Main.Select(b => b.Title));
        return t.Length > 0 ? t : r.Label.Item;
    }

    private static bool StartsWithWords(string text, string prefix) =>
        prefix.Length > 0 && (text == prefix || text.StartsWith(prefix + " ", StringComparison.Ordinal));

    /// <summary>"Owaru No Kishi Special - 01-04" under Owaru No Kishi -> "Special - 01-04".</summary>
    private static string WithoutShow(string clean, IEnumerable<string> names)
    {
        var tokens = clean.Split(' ');
        foreach (string n in names.OrderByDescending(n => n.Length))
        {
            var want = Words(n).Split(' ');
            if (tokens.Length <= want.Length) continue;
            if (!tokens.Take(want.Length).Select(Words).SequenceEqual(want)) continue;
            string rest = string.Join(' ', tokens.Skip(want.Length)).Trim().TrimStart('-', ':', '–', ' ').Trim();
            if (rest.Length > 0) return rest;
        }
        return clean;
    }

    private static string DirOf(string path) => path.LastIndexOf('/') is var i and >= 0 ? path[..i] : "";

    /// <summary>The deepest folder all of the given folders share.</summary>
    private static string? CommonOf(List<string> dirs)
    {
        if (dirs.Count == 0) return null;
        var common = dirs[0].Split('/').ToList();
        foreach (var d in dirs.Skip(1))
        {
            var p = d.Split('/');
            int i = 0;
            while (i < common.Count && i < p.Length && common[i] == p[i]) i++;
            common = common.Take(i).ToList();
        }
        return string.Join('/', common);
    }

    /// <summary>Deepest folder holding all of a show's episodes, above "Season 2"-style folders. Null when that's only the picked folder.</summary>
    private static string? HomeOf(List<string> dirs)
    {
        if (CommonOf(dirs) is not { } c) return null;
        var common = c.Split('/').ToList();
        while (common.Count > 0 && (SeasonDir.IsMatch(common[^1]) || SideDir.IsMatch(common[^1]))) common.RemoveAt(common.Count - 1);
        return common.Count >= 2 ? string.Join('/', common) : null;
    }

    /// <summary>"Special 2" before "Special 10".</summary>
    private static readonly IComparer<Row> Natural = Comparer<Row>.Create((a, b) => NaturalCompare(a.Title, b.Title));

    private static int NaturalCompare(string a, string b)
    {
        var ra = Runs.Matches(a.ToLowerInvariant()).Select(m => m.Value).ToList();
        var rb = Runs.Matches(b.ToLowerInvariant()).Select(m => m.Value).ToList();
        for (int i = 0; i < Math.Min(ra.Count, rb.Count); i++)
        {
            string x = ra[i], y = rb[i];
            int c = char.IsDigit(x[0]) && char.IsDigit(y[0])
                ? string.CompareOrdinal(x.TrimStart('0').PadLeft(20, '0'), y.TrimStart('0').PadLeft(20, '0'))
                : string.CompareOrdinal(x, y);
            if (c != 0) return c;
        }
        return ra.Count - rb.Count;
    }
}
