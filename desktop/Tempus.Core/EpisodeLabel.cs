using System.Globalization;
using System.Text.RegularExpressions;

namespace Tempus.Core;

/// <summary>Human-readable bits of a key, for lists and notifications.</summary>
public sealed record EpisodeLabel(string Group, string Item, int Season, int Episode)
{
    private static readonly Regex ShowKey = new(@"^show:(.+)\|s([0-9]+)e([0-9]+)$", RegexOptions.CultureInvariant);

    public const string OtherGroup = "Other videos";

    public string Full => Season >= 0 ? $"{Group} {Item}" : Item;

    /// <summary>"Season 1, Episode 3", or "Special 2" for season 0; for lists, where there's room.</summary>
    public string Spoken => Season switch
    {
        0 => $"Special {Episode}",
        > 0 => $"Season {Season}, Episode {Episode}",
        _ => Item,
    };

    public static EpisodeLabel From(string key, string? fileName)
    {
        var m = ShowKey.Match(key);
        if (m.Success)
        {
            int s = int.Parse(m.Groups[2].Value, CultureInfo.InvariantCulture);
            int e = int.Parse(m.Groups[3].Value, CultureInfo.InvariantCulture);
            return new EpisodeLabel(Prettify(m.Groups[1].Value), $"S{s:00}E{e:00}", s, e);
        }
        string item = string.IsNullOrEmpty(fileName) ? key : Path.GetFileNameWithoutExtension(fileName);
        return new EpisodeLabel(OtherGroup, item, -1, -1);
    }

    // "the-office-us" -> "The Office Us". Loses original casing; good enough for a list.
    private static string Prettify(string slug)
        => string.Join(' ', slug.Split('-', StringSplitOptions.RemoveEmptyEntries)
            .Select(w => char.ToUpperInvariant(w[0]) + w[1..]));
}
