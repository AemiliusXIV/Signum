using Tempus.Core;

namespace Tempus.Core.Tests;

public sealed class KeyMapTests : IDisposable
{
    private readonly string _dir = Path.Combine(Path.GetTempPath(), "tempus-keymap-" + Guid.NewGuid().ToString("N"));

    public void Dispose()
    {
        try { Directory.Delete(_dir, recursive: true); } catch { }
    }

    private static DateTimeOffset At(int minute) => new(2026, 10, 14, 20, minute, 0, TimeSpan.Zero);
    private static ProgressRecord Rec(string key, long pos, int minute, string device = "pc") => new(key, pos, 1_400_000, false, At(minute), device);

    private void Write(string device, params ProgressRecord[] lines)
    {
        Directory.CreateDirectory(_dir);
        File.WriteAllText(Path.Combine(_dir, ProgressStore.FileNameFor(device)), string.Concat(lines.Select(l => l.ToJsonLine() + "\n")));
    }

    [Fact]
    public void JoinedShowsShareHistoryNewestWins()
    {
        Write("pc", Rec("show:owaru-no-kishi|s01e01", 600_000, 1), Rec("show:owaru-no-kishi|s01e02", 300_000, 2));
        Write("phone", Rec("show:seraph-of-the-end|s01e01", 900_000, 5, "phone"), KeyMap.Join("owaru-no-kishi", "seraph-of-the-end", "phone", At(6)));
        var merged = new ProgressStore(_dir, "pc").LoadMerged();

        var e1 = merged["show:seraph-of-the-end|s01e01"];
        Assert.Equal(900_000, e1.Pos);
        Assert.Equal(e1, merged["show:owaru-no-kishi|s01e01"]);
        Assert.DoesNotContain(merged.Keys, k => k.StartsWith("same:"));
        Assert.Equal(2, merged.Count(kv => kv.Key == kv.Value.Key));
    }

    [Fact]
    public void SeparatingAgainRestoresBothShows()
    {
        Write("pc", Rec("show:a|s01e01", 600_000, 1), KeyMap.Join("a", "b", "pc", At(2)), KeyMap.Join("a", "", "pc", At(3)));
        var merged = new ProgressStore(_dir, "pc").LoadMerged();
        Assert.Equal(600_000, merged["show:a|s01e01"].Pos);
        Assert.False(merged.ContainsKey("show:b|s01e01"));
    }

    [Fact]
    public void ChainsResolveAndLoopsStop()
    {
        var m = new KeyMap(new Dictionary<string, string> { ["a"] = "b", ["b"] = "c" });
        Assert.Equal("show:c|s01e02", m.Canonical("show:a|s01e02"));
        Assert.Equal(["a", "b"], m.JoinedInto("c"));
        Assert.Equal("a", new KeyMap(new Dictionary<string, string> { ["a"] = "b", ["b"] = "a" }).CanonicalShow("a"));
    }

    [Fact]
    public void NoteMoveTellsTheOtherDevices()
    {
        Write("phone", Rec("file:00000000000000aa", 500_000, 1, "phone"));
        new ProgressStore(_dir, "pc").NoteMove("file:00000000000000aa", "show:chronicle-of-a-fallen-squire|s01e01");
        // Another device, knowing no moves, now sees it under the episode.
        var other = new ProgressStore(_dir, "tablet").LoadMerged();
        Assert.Equal(500_000, other["show:chronicle-of-a-fallen-squire|s01e01"].Pos);
        Assert.Equal("phone", other["show:chronicle-of-a-fallen-squire|s01e01"].Device);
        Assert.False(other.ContainsKey("file:00000000000000aa"));
    }

    [Fact]
    public void SharedChoicesStayOutOfTheEpisodes()
    {
        Write("pc", Rec("show:a|s01e01", 600_000, 1), KeyMap.Setting("artwork", "on", "pc", At(2)), KeyMap.ArtChoice("a", "id=anilist:12345", "pc", At(3)));
        Write("phone", KeyMap.Setting("artwork", "off", "phone", At(4)));
        var store = new ProgressStore(_dir, "pc");
        Assert.Equal(["show:a|s01e01"], store.LoadMerged().Keys);
        Assert.Equal("off", store.SharedSettings()["artwork"].Name);
        Assert.Equal("id=anilist:12345", store.ArtChoices()["a"]);
    }

    [Fact]
    public void KeyMovesCarryOldHistoryOver()
    {
        Write("phone", Rec("file:00000000000000aa", 500_000, 1, "phone"));
        var store = new ProgressStore(_dir, "pc");
        store.NoteMove("file:00000000000000aa", "show:chronicle-of-a-fallen-squire|s01e01");
        var merged = store.LoadMerged();
        Assert.Equal(500_000, merged["show:chronicle-of-a-fallen-squire|s01e01"].Pos);
    }
}

public sealed class VersionsTests
{
    [Theory]
    [InlineData("v1.0.0", "0.9.7", true)]
    [InlineData("0.9.10", "0.9.9", true)]
    [InlineData("1.0", "1.0.0.0", false)]
    [InlineData("v0.9.6", "0.9.7", false)]
    [InlineData("1.0.0-beta", "0.9.7", false)]
    [InlineData("", "0.9.7", false)]
    public void ComparesReleaseTags(string candidate, string current, bool newer)
        => Assert.Equal(newer, Versions.IsNewer(candidate, current));

    [Fact]
    public void FindsAChecksumByFileName()
    {
        string sums = new string('a', 64) + "  Signum-Setup-1.0.0.exe\r\n" + new string('B', 64) + " *Signum-1.0.0.apk\n";
        Assert.Equal(new string('a', 64), Versions.ChecksumFor(sums, "Signum-Setup-1.0.0.exe"));
        Assert.Equal(new string('b', 64), Versions.ChecksumFor(sums, "Signum-1.0.0.apk"));
        Assert.Null(Versions.ChecksumFor(sums, "other.exe"));
    }

    [Fact]
    public void FavouritesFollowTheNewestLineAndAreNeverEpisodes()
    {
        var t = DateTimeOffset.Parse("2026-10-18T10:00:00Z", System.Globalization.CultureInfo.InvariantCulture);
        var records = new[]
        {
            KeyMap.Favourite("faro", true, "phone", t),
            KeyMap.Favourite("faro", false, "desktop", t.AddMinutes(1)),
            KeyMap.Favourite("47", true, "desktop", t),
        };
        var favs = KeyMap.FavouritesFrom(records);
        Assert.False(favs["faro"]);
        Assert.True(favs["47"]);
        Assert.All(records, r => Assert.True(KeyMap.IsMeta(r)));
    }

    [Fact]
    public void ARemovedDeviceComesBackWhenPairedAgain()
    {
        var t = DateTimeOffset.Parse("2026-11-07T10:00:00Z", System.Globalization.CultureInfo.InvariantCulture);
        var records = new[]
        {
            KeyMap.Gone("AAAA", true, "phone", t),
            KeyMap.Gone("AAAA", false, "desktop", t.AddMinutes(1)),
            KeyMap.Gone("BBBB", true, "desktop", t),
        };
        Assert.Equal(["BBBB"], KeyMap.GoneFrom(records));
        Assert.All(records, r => Assert.True(KeyMap.IsMeta(r)));
    }
}
