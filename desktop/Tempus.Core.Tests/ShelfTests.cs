using System.Text.Json;
using Tempus.Core;

namespace Tempus.Core.Tests;

/// <summary>testdata/shelf: real folder layouts and the shows they should make. The Android port runs the same file.</summary>
public sealed class ShelfTests
{
    private static readonly JsonElement Fixture = Load();

    private static JsonElement Load()
    {
        for (var dir = new DirectoryInfo(AppContext.BaseDirectory); dir != null; dir = dir.Parent)
        {
            string f = Path.Combine(dir.FullName, "testdata", "shelf", "folders.json");
            if (File.Exists(f)) return JsonDocument.Parse(File.ReadAllText(f)).RootElement;
        }
        throw new FileNotFoundException("testdata/shelf/folders.json");
    }

    private static List<Shelf.Show> Arranged()
    {
        // Lengths in minutes, only for the videos a test needs them for (films vs specials).
        var minutes = Fixture.TryGetProperty("durations", out var d)
            ? d.EnumerateObject().ToDictionary(p => p.Name, p => p.Value.GetInt32() * 60_000L) : [];
        var items = Fixture.GetProperty("paths").EnumerateArray().Select(p => p.GetString()!)
            .Select(p => new VideoFile(p, p, 1000, null))
            .Select(f => (File: f, Key: f.Key ?? EpisodeKeys.FromHash(Guid.NewGuid().ToString("N")[..16])))
            .Select(x => new Shelf.Item(x.Key, EpisodeLabel.From(x.Key, x.File.Name), x.File.RelPath,
                DurationMs: minutes.TryGetValue(x.File.RelPath, out var m) ? m : null))
            .GroupBy(i => i.Key).Select(g => g.First()).ToList();
        return Shelf.Arrange(items);
    }

    public static TheoryData<string> Titles()
    {
        var d = new TheoryData<string>();
        foreach (var s in Fixture.GetProperty("shows").EnumerateArray()) d.Add(s.GetProperty("title").GetString()!);
        return d;
    }

    [Theory]
    [MemberData(nameof(Titles))]
    public void Folders(string title)
    {
        var want = Fixture.GetProperty("shows").EnumerateArray().First(s => s.GetProperty("title").GetString() == title);
        var shows = Arranged();
        var s = shows.FirstOrDefault(x => x.Title == title)
                ?? throw new Xunit.Sdk.XunitException($"no show {title}; have {string.Join(", ", shows.Select(x => x.Title))}");
        Assert.Equal(want.GetProperty("sections").EnumerateArray().Select(x => x.GetString()), s.Episodes.Select(e => e.Section).Distinct().Where(x => x.Length > 0));
        string sides = string.Join(", ", s.Specials.Select(r => $"{r.Kind}:{r.Title}@{r.Section}"));
        Assert.True(want.GetProperty("specials").GetInt32() == s.Specials.Count(r => r.Kind == Shelf.Kind.Special), "specials " + sides);
        int films = want.TryGetProperty("films", out var f) ? f.GetInt32() : 0;
        Assert.True(films == s.Specials.Count(r => r.Kind == Shelf.Kind.Film), "films " + sides);
        Assert.Equal(want.GetProperty("extras").GetInt32(), s.Extras.Count);
    }

    public static TheoryData<string, string> Sides()
    {
        var d = new TheoryData<string, string>();
        if (Fixture.TryGetProperty("sides", out var list))
            foreach (var x in list.EnumerateArray()) d.Add(x.GetProperty("show").GetString()!, x.GetProperty("title").GetString()!);
        return d;
    }

    [Theory]
    [MemberData(nameof(Sides))]
    public void SpecialsAndFilmsSitUnderTheirTab(string show, string title)
    {
        var want = Fixture.GetProperty("sides").EnumerateArray()
            .First(x => x.GetProperty("show").GetString() == show && x.GetProperty("title").GetString() == title);
        var s = Arranged().First(x => x.Title == show);
        var row = s.Specials.FirstOrDefault(r => r.Title == title)
                  ?? throw new Xunit.Sdk.XunitException($"no {title} in {string.Join(", ", s.Specials.Select(r => r.Title))}");
        Assert.Equal(want.GetProperty("kind").GetString(), row.Kind.ToString().ToLowerInvariant());
        Assert.Equal(want.GetProperty("tab").GetString(), Shelf.SideTab(s, row));
    }

    [Fact]
    public void NoOtherShows()
    {
        var shows = Arranged();
        var wanted = Fixture.GetProperty("shows").EnumerateArray().Select(s => s.GetProperty("title").GetString()!).ToHashSet();
        Assert.Equal(wanted.Order(), shows.Select(s => s.Title).Where(t => t != EpisodeLabel.OtherGroup).Order());
        Assert.Equal(Fixture.GetProperty("other").GetInt32(), shows.FirstOrDefault(s => s.Title == EpisodeLabel.OtherGroup)?.Episodes.Count ?? 0);
    }

    [Fact]
    public void SeasonsCountAlongAndSeriesKeepTheirOwnName()
    {
        var shows = Arranged();
        Dictionary<string, Shelf.ArtRef> Art(string title)
        {
            var s = shows.First(x => x.Title == title);
            return Shelf.SectionArt(s.Title, s.ArtTitle, s.Episodes.Select(e => (e.Section, e.Item.Label.Group)));
        }
        var qxr = Art("High School QxR");
        Assert.Equal(new Shelf.ArtRef("High School QxR", 1), qxr["Season 1"]);
        Assert.Equal(new Shelf.ArtRef("High School QxR", 4), qxr["Season 4"]); // its own number, though season 3 isn't here
        var faro = Art("Faro");
        Assert.Equal(new Shelf.ArtRef("Faro Zero", 1), faro["Faro Zero"]);
        Assert.Equal(1, faro["Faro Stay Night - Unending Glass Towers"].Season);
        Assert.NotEqual("Faro Zero", faro["Faro Stay Night - Unending Glass Towers"].Name);
        var sins = Art("The Seven Quiet Bells");
        Assert.Equal(1, sins["Season 2 - Return of the Lanterns"].Season); // its own name
        var blood = Art("Strike the Tide");
        Assert.Equal(2, blood["Strike the Tide II"].Season);
        Assert.Equal(new Shelf.ArtRef("47", 2), Art("47")["Season 1 Part 2"]);
    }

    [Fact]
    public void HistoryNamedAfterAShowFolderJoinsIt()
    {
        // The phone's history for 47 under a key name the PC's files don't use: still one show.
        var items = new List<Shelf.Item>
        {
            new("show:season-1-part-1|s01e01", EpisodeLabel.From("show:season-1-part-1|s01e01", null), "Anime/47/Season 1 Part 1/S01E01-Lookout.mkv"),
            new("show:season-1-part-2|s01e12", EpisodeLabel.From("show:season-1-part-2|s01e12", null), "Anime/47/Season 1 Part 2/S01E12-Welcome.mkv"),
            new("show:47|s01e05", EpisodeLabel.From("show:47|s01e05", null), null, "S01E05-Stay Close.mkv"),
        };
        var s = Assert.Single(Shelf.Arrange(items));
        Assert.Equal("47", s.Title);
        Assert.Equal(3, s.Episodes.Count);
    }

    [Fact]
    public void MovingAVideoChangesWhatItIs()
    {
        var items = new List<Shelf.Item>
        {
            new("show:northbound|s01e01", EpisodeLabel.From("show:northbound|s01e01", null), "Videos/Northbound/Northbound - S01E01.mkv"),
            new("file:00000000000000a1", EpisodeLabel.From("file:00000000000000a1", "Northbound - Lantern Night.mkv"), "Videos/Northbound/Specials/Northbound - Lantern Night.mkv"),
        };
        Assert.Equal(Shelf.Kind.Special, Assert.Single(Assert.Single(Shelf.Arrange(items)).Specials).Kind);
        var moved = new Dictionary<string, Shelf.Placement> { ["Videos/Northbound/Specials/Northbound - Lantern Night.mkv"] = new("Northbound", Shelf.Kind.Film) };
        var s = Assert.Single(Shelf.Arrange(items, moved));
        Assert.Equal(Shelf.Kind.Film, Assert.Single(s.Specials).Kind);
        moved["Videos/Northbound/Specials/Northbound - Lantern Night.mkv"] = new("Northbound", Shelf.Kind.Extra);
        Assert.Single(Assert.Single(Shelf.Arrange(items, moved)).Extras);
    }

    [Theory]
    [InlineData("Faro Zero", "Faro Zero")]
    [InlineData("Faro Zero · Season 2", "Faro Zero")]
    [InlineData("Strike the Tide II", "Strike the Tide II")]
    [InlineData("Season 2", null)]
    [InlineData("Season 1 Part 2", null)]
    [InlineData("Season 3 - Imperial Rise of the Tides", null)]
    [InlineData("", null)]
    public void SeriesOfASection(string section, string? series) => Assert.Equal(series, Shelf.SeriesOf(section));

    [Fact]
    public void HistoryWithoutAFileStillJoinsItsShow()
    {
        var items = new List<Shelf.Item>
        {
            new("show:faro-zero|s01e01", EpisodeLabel.From("show:faro-zero|s01e01", null), "Anime/Faro/(2011) Faro Zero/Faro Zero - E01.mkv"),
            new("show:faro-zero|s01e02", EpisodeLabel.From("show:faro-zero|s01e02", null), null, "Faro Zero - E02.mkv"),
        };
        var s = Assert.Single(Shelf.Arrange(items));
        Assert.Equal(2, s.Episodes.Count);
    }

    [Theory]
    [InlineData("47 S01P01+SP 1080p Dual Audio BDRip 10 bits DD+ x265-LANTERN", "Season 1 Part 1")]
    [InlineData("47 - S01P02 - SP 1080p Dual Audio BDRip 10 bits DD+ x265-LANTERN", "Season 1 Part 2")]
    [InlineData("[LANTERN] 47 S02 [1080p] [Dual Audio]", "Season 2")]
    [InlineData("Season 1 Part 1", "Season 1 Part 1")]
    [InlineData("Season 1 - The Animation", "Season 1 - The Animation")]
    [InlineData("(2011) Faro Zero", "Faro Zero")]
    [InlineData("Driftmoor 3 - Dusk Arc", "Driftmoor 3 - Dusk Arc")]
    public void SeasonTabsReadAsSeasons(string folder, string tab) => Assert.Equal(tab, Shelf.SectionName(folder));
}
