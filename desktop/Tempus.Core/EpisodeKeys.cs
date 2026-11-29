using System.Globalization;
using System.Text;
using System.Text.RegularExpressions;

namespace Tempus.Core;

/// <summary>Episode identity from a file name. Rules live in spec/FORMAT.md; keep them in step.</summary>
public static class EpisodeKeys
{
    private const RegexOptions Opts = RegexOptions.IgnoreCase | RegexOptions.CultureInvariant;

    // Word edges spelled out, the same as the phone's: .NET's \b also counts other connector marks
    // (a full-width underscore, say) and combining marks as part of a word, and then the two disagree.
    private const string NB = @"(?<![\p{L}\p{N}_])";
    private const string NA = @"(?![\p{L}\p{N}_])";

    // [0-9] rather than \d: .NET's \d also matches non-ASCII digits.
    private static readonly Regex PatA = new(NB + @"S([0-9]{1,2})\s*[-.]?\s*E([0-9]{1,3})", Opts);
    private static readonly Regex PatB = new(NB + @"([0-9]{1,2})x([0-9]{2,3})" + NA, Opts);
    private static readonly Regex PatC = new(NB + @"Season\s*([0-9]{1,2})\s*Episode\s*([0-9]{1,3})" + NA, Opts);
    private static readonly Regex PatE = new(NB + @"(?:Episode|Ep|E)\s*\.?\s*([0-9]{1,4})" + NA, Opts);
    private static readonly Regex SeasonNumber = new(@"^(?:Season\s*([0-9]+)|S([0-9]{1,2}))$", Opts);
    private static readonly Regex PatD = new(@"^(.+?)\s+-\s+([0-9]{1,4})(?:v[0-9])?(?:\s|$)", Opts);

    private static readonly Regex Groups = new(@"\[[^\]]*\]|\([^)]*\)", Opts);
    private static readonly Regex SquareGroups = new(@"\[[^\]]*\]", Opts);
    private static readonly Regex Year = new(@"^(19|20)[0-9]{2}$", Opts);
    private static readonly Regex SeasonDir = new(@"^(Season\s*[0-9]+|S[0-9]{1,2}|Specials|Extras)$", Opts);

    // Name reader v2 (spec "Loose names"): technical words dropped before looking for a bare
    // number, the way Anitomy and GuessIt do. Only used where the rules above find nothing,
    // so keys that already worked never change.
    private static readonly Regex Tech = new(
        NB + @"(?:[0-9]{3,4}[pi]|4k|uhd|x26[45]|h\s?26[45]|hevc|avc|av1|xvid|divx|10\s?bits?|8\s?bits?|hi10p?|" +
        @"blu\s?ray|bdrip|brrip|bd|web(?:(?:-|\s)?(?:dl|rip))?|hdtv|dvd(?:\s?rip)?|remux|hdr(?:10)?|" +
        @"(?:dd|ddp|e?ac3|aac|dts|truehd|opus|flac)(?:[0-9]+(?:\s[0-9])?)?|atmos|dual\s?audio|multi\s?subs?|[0-9a-f]{8})" + NA, Opts);
    private static readonly Regex Loose = new(@"^(.+?)\s+#?([0-9]{1,4})(?:v[0-9])?$", Opts);
    private static readonly Regex FolderCut = new(NB + @"(?:S[0-9]{1,2}(?:[EP][0-9]{1,3})?|Season\s*[0-9]{1,2})" + NA, Opts);
    private static readonly Regex YearAnywhere = new(@"(?<![0-9])(19|20)[0-9]{2}(?![0-9])", Opts);

    /// <summary>`show:...` key for a path, or null when the name doesn't look like an episode.</summary>
    public static string? FromPath(string path) => Key(path, legacy: false);

    /// <summary>The rules before name reader v2, kept so old keys can be mapped onto new ones.</summary>
    public static string? LegacyFromPath(string path) => Key(path, legacy: true);

    private static string? Key(string path, bool legacy)
    {
        var parts = path.Replace('\\', '/').Split('/', StringSplitOptions.RemoveEmptyEntries);
        if (parts.Length == 0) return null;

        string file = parts[^1];
        int dot = file.LastIndexOf('.');
        string baseName = (dot > 0 ? file[..dot] : file).Normalize(NormalizationForm.FormC);
        baseName = baseName.Replace('.', ' ').Replace('_', ' ');

        if (!TryMatch(baseName, parts, out string show, out int season, out int episode)
            && (legacy || !TryLoose(baseName, parts, out show, out season, out episode))) return null;

        string norm = Normalise(show);
        if (norm.Length == 0)
        {
            for (int i = parts.Length - 2; i >= 0; i--)
            {
                if (SeasonDir.IsMatch(parts[i]) || (!legacy && SameSeason(parts[i], season))) continue;
                norm = Normalise(legacy ? parts[i] : CleanFolder(parts[i]));
                break;
            }
        }
        return norm.Length == 0 ? null : Build(norm, season, episode);
    }

    private static readonly Regex SeasonPart = new(@"^Season\s*([0-9]+)(?![0-9])", Opts);

    /// <summary>
    /// "Season 1 Part 2" or "Season 1 - The Animation" above a file of season 1: a season of the show
    /// the folder above it is named after, not a show of its own. Only when the season numbers agree,
    /// so a season 2 file in such a folder can't turn into the show's season 1.
    /// </summary>
    private static bool SameSeason(string folder, int season)
        => SeasonPart.Match(folder) is { Success: true } m && int.Parse(m.Groups[1].Value, System.Globalization.CultureInfo.InvariantCulture) == season;

    /// <summary>Key from VLC's embedded meta (rule 2), or null.</summary>
    public static string? FromMetadata(string? showName, string? season, string? episode)
    {
        if (string.IsNullOrWhiteSpace(showName)) return null;
        if (!int.TryParse(season, NumberStyles.None, CultureInfo.InvariantCulture, out int s)) return null;
        if (!int.TryParse(episode, NumberStyles.None, CultureInfo.InvariantCulture, out int e)) return null;
        string norm = Normalise(showName);
        return norm.Length == 0 ? null : Build(norm, s, e);
    }

    public static string FromHash(string hash) => "file:" + hash;

    /// <summary>
    /// The show's name as the file spells it, for lists: "Clayton's Farm - S02E01.mkv" gives
    /// "Clayton's Farm" where the key only has "clayton-s-farm". Null when the name has none, or
    /// it's all lower case (then the key's words, capitalised, read better).
    /// </summary>
    public static string? ShowTitle(string fileName)
    {
        int dot = fileName.LastIndexOf('.');
        string b = (dot > 0 ? fileName[..dot] : fileName).Normalize(NormalizationForm.FormC).Replace('.', ' ').Replace('_', ' ');
        if (!TryMatch(b, [fileName], out string show, out _, out _)) return null;
        show = SquareGroups.Replace(show, " ");
        show = string.Join(' ', show.Split((char[]?)null, StringSplitOptions.RemoveEmptyEntries).Where(t => !Year.IsMatch(t.Trim('(', ')'))))
            .Replace("()", "").Trim(' ', '-');
        return show.Length == 0 || show == Lower(show) ? null : show;
    }

    /// <summary>
    /// Lower case for keys, the same as the phone's: invariant culture, plus "İ" to "i", which .NET leaves
    /// alone (and Java would split into "i" and a combining dot).
    /// </summary>
    public static string Lower(string s) => s.ToLowerInvariant().Replace('İ', 'i');

    /// <summary>
    /// The letters and digits of <paramref name="s"/> as words split by single spaces, read code point by
    /// code point like the phone: a letter outside the 16-bit range (some CJK) is still a letter.
    /// </summary>
    public static string WordsOnly(string s)
    {
        var b = new StringBuilder(s.Length);
        bool gap = false;
        foreach (var r in s.EnumerateRunes())
        {
            if (!Rune.IsLetter(r) && !Rune.IsNumber(r)) { gap = true; continue; }
            if (gap && b.Length > 0) b.Append(' ');
            gap = false;
            b.Append(r.ToString());
        }
        return b.ToString();
    }

    public static string Normalise(string text)
    {
        string s = text.Normalize(NormalizationForm.FormC);
        s = SquareGroups.Replace(s, " ").Replace('(', ' ').Replace(')', ' ');
        s = string.Join(' ', s.Split((char[]?)null, StringSplitOptions.RemoveEmptyEntries).Where(t => !Year.IsMatch(t)));
        return string.Join('-', WordsOnly(Lower(s)).Split(' ', StringSplitOptions.RemoveEmptyEntries));
    }

    private static bool TryMatch(string name, string[] parts, out string show, out int season, out int episode)
    {
        foreach (var pat in new[] { PatA, PatB, PatC })
        {
            var m = pat.Match(name);
            if (!m.Success) continue;
            show = name[..m.Index];
            season = int.Parse(m.Groups[1].Value, CultureInfo.InvariantCulture);
            episode = int.Parse(m.Groups[2].Value, CultureInfo.InvariantCulture);
            return true;
        }

        var e = PatE.Match(name);
        if (e.Success && !Year.IsMatch(e.Groups[1].Value))
        {
            show = name[..e.Index];
            season = SeasonFromFolders(parts);
            episode = int.Parse(e.Groups[1].Value, CultureInfo.InvariantCulture);
            return true;
        }

        var d = PatD.Match(Groups.Replace(name, " "));
        if (d.Success && !Year.IsMatch(d.Groups[2].Value))
        {
            show = d.Groups[1].Value;
            season = SeasonFromFolders(parts);
            episode = int.Parse(d.Groups[2].Value, CultureInfo.InvariantCulture);
            return true;
        }

        show = "";
        season = episode = 0;
        return false;
    }

    /// <summary>
    /// "Chronicle of a Fallen Squire 01": a bare number at the end, once technical words are gone.
    /// Only inside a folder named after the show, so "Apollo 13" in a Movies folder stays a movie,
    /// and never when the whole name is a folder's name ("Rozen Maiden 3/Rozen Maiden 3.mkv").
    /// </summary>
    private static readonly Regex SideFolder = new(
        @"^(specials?|sps?|extras?|bonus|nc|ncop|nced|nc ?op ?ed|creditless|menus?|trailers?|pvs?|cms?|ovas?|oads?|featurettes?|soundtracks?|ost)$", Opts);

    private static bool TryLoose(string name, string[] parts, out string show, out int season, out int episode)
    {
        show = "";
        season = episode = 0;
        if (YearAnywhere.IsMatch(name)) return false; // a year usually means a film
        // In a Specials or Extras folder a trailing number counts extras, not episodes ("Faro Zero_10").
        if (parts.Length >= 2 && SideFolder.IsMatch(parts[^2])) return false;
        string clean = Strip(Groups.Replace(name, " "));
        var m = Loose.Match(clean);
        if (!m.Success) return false;
        string norm = Normalise(m.Groups[1].Value);
        if (norm.Length == 0) return false;
        var folders = parts[..^1].Select(f => Normalise(CleanFolder(f))).ToList();
        if (folders.Contains(Normalise(clean))) return false;
        if (!folders.Any(f => f == norm || f.StartsWith(norm + "-", StringComparison.Ordinal) || norm.StartsWith(f + "-", StringComparison.Ordinal))) return false;
        show = m.Groups[1].Value;
        season = SeasonFromFolders(parts);
        episode = int.Parse(m.Groups[2].Value, CultureInfo.InvariantCulture);
        return true;
    }

    private static string Strip(string text)
        => string.Join(' ', Tech.Replace(text, " ").Split((char[]?)null, StringSplitOptions.RemoveEmptyEntries)).Trim(' ', '-').Trim();

    /// <summary>"47 - S01P01 - SP 1080p BluRay x265-LANTERN" -> "47". Falls back to the plain name.</summary>
    public static string CleanFolder(string name)
    {
        string s = SquareGroups.Replace(name.Replace('.', ' ').Replace('_', ' '), " ");
        var cut = FolderCut.Match(s);
        if (cut.Success && !string.IsNullOrWhiteSpace(s[..cut.Index])) s = s[..cut.Index];
        s = Strip(s);
        return string.IsNullOrWhiteSpace(s) ? name : s;
    }

    /// <summary>For names without a season: "Season 2" / "S02" folder above the file, else 1.</summary>
    private static int SeasonFromFolders(string[] parts)
    {
        for (int i = parts.Length - 2; i >= 0; i--)
        {
            var m = SeasonNumber.Match(parts[i]);
            if (!m.Success) continue;
            string digits = m.Groups[1].Success ? m.Groups[1].Value : m.Groups[2].Value;
            return int.Parse(digits, CultureInfo.InvariantCulture);
        }
        return 1;
    }

    private static string Build(string show, int season, int episode)
        => $"show:{show}|s{season.ToString("00", CultureInfo.InvariantCulture)}e{episode.ToString("00", CultureInfo.InvariantCulture)}";
}
