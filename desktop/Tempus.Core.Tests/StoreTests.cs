using Tempus.Core;

namespace Tempus.Core.Tests;

public sealed class StoreTests : IDisposable
{
    private readonly string _dir = Path.Combine(Path.GetTempPath(), "tempus-test-" + Guid.NewGuid().ToString("N"));

    public void Dispose()
    {
        try { Directory.Delete(_dir, recursive: true); } catch { }
    }

    private static ProgressRecord Rec(string key, long pos, int minute, bool watched = false, string device = "pc")
        => new(key, pos, 3_300_000, watched, new DateTimeOffset(2026, 10, 4, 20, minute, 0, TimeSpan.Zero), device,
               Name: "Pokémon S01E01.mkv");

    [Fact]
    public void AppendThenReadRoundTrips()
    {
        var store = new ProgressStore(_dir, "pc");
        var r = Rec("show:pokémon|s01e01", 120_000, 1);
        store.Append(r);

        var merged = store.LoadMerged();
        Assert.Equal(r, merged["show:pokémon|s01e01"]);
        Assert.Contains("Pokémon", File.ReadAllText(store.OwnFile)); // not \u-escaped
    }

    [Fact]
    public void ForgetHidesOlderHistorySurvivesCompactionAndWatchingAgainWins()
    {
        var store = new ProgressStore(_dir, "pc");
        store.Append(Rec("show:a|s01e01", 100_000, 1, watched: true));
        var forget = ProgressRecord.Forget("show:a|s01e01", "pc", new DateTimeOffset(2026, 10, 4, 20, 5, 0, TimeSpan.Zero));
        store.Append(forget);
        Assert.EndsWith(",\"forgotten\":true}", forget.ToJsonLine());
        Assert.Equal(forget, ProgressRecord.TryParse(forget.ToJsonLine()));

        Assert.Empty(store.LoadMerged());
        store.Compact();
        Assert.Empty(store.LoadMerged());
        Assert.Contains("forgotten", File.ReadAllText(store.OwnFile));

        store.Append(Rec("show:a|s01e01", 60_000, 9));
        Assert.Equal(60_000, store.LoadMerged()["show:a|s01e01"].Pos);
    }

    [Fact]
    public void ClockGuardLandsAfterWhatWasSeen()
    {
        var store = new ProgressStore(_dir, "pc");
        var phone = Rec("show:a|s01e01", 600_000, 10, device: "phone");
        Directory.CreateDirectory(_dir);
        File.WriteAllText(Path.Combine(_dir, "progress-phone.jsonl"), phone.ToJsonLine() + "\n");
        store.Append(Rec("show:a|s01e01", 0, 7, watched: true)); // this PC's clock runs 3 minutes behind

        var merged = store.LoadMerged()["show:a|s01e01"];
        Assert.Equal("pc", merged.Device);
        Assert.Equal(phone.Ts.AddMilliseconds(1), merged.Ts);
    }

    [Fact]
    public void ClockGuardCoversSharedChoices()
    {
        // The phone starred a show with its clock 5 minutes fast; this PC unstars it a minute later.
        var store = new ProgressStore(_dir, "pc");
        var t = DateTimeOffset.Parse("2026-12-01T20:00:00Z", System.Globalization.CultureInfo.InvariantCulture);
        Directory.CreateDirectory(_dir);
        File.WriteAllText(Path.Combine(_dir, "progress-phone.jsonl"), KeyMap.Favourite("northbound", true, "phone", t.AddMinutes(5)).ToJsonLine() + "\n");
        store.Append(KeyMap.Favourite("northbound", false, "pc", t.AddMinutes(1)));

        Assert.False(store.Favourites()["northbound"]);
    }

    [Fact]
    public void ShortVideosOnlyKeepWatched()
    {
        const long trailer = 90_000;
        Assert.False(WatchRules.WorthWriting(60_000, false, false, trailer));
        Assert.True(WatchRules.WorthWriting(85_000, true, false, trailer));
        Assert.True(WatchRules.WorthWriting(60_000, false, false));
        Assert.False(WatchRules.ShouldResume(Rec("k", 60_000, 1) with { Dur = trailer }));
        Assert.True(WatchRules.ShouldResume(Rec("k", 60_000, 1)));
        Assert.True(WatchRules.DifferentCut(1_576_785, 1_200_000));
        Assert.False(WatchRules.DifferentCut(1_420_000, 1_429_000));
        Assert.False(WatchRules.DifferentCut(0, 1_429_000));
    }

    [Fact]
    public void AppendAfterPartialLineKeepsBothReadable()
    {
        var store = new ProgressStore(_dir, "pc");
        store.Append(Rec("show:a|s01e01", 100_000, 1));
        File.AppendAllText(store.OwnFile, "{\"v\":1,\"key\":\"show:a|s01e01\",\"pos\":99"); // torn write
        store.Append(Rec("show:a|s01e02", 200_000, 2));

        var merged = store.LoadMerged();
        Assert.Equal(100_000, merged["show:a|s01e01"].Pos);
        Assert.Equal(200_000, merged["show:a|s01e02"].Pos);
    }

    [Fact]
    public void CompactKeepsLatestPerKeyAndLeavesOtherDevicesAlone()
    {
        var store = new ProgressStore(_dir, "pc");
        store.Append(Rec("show:a|s01e01", 100_000, 1));
        store.Append(Rec("show:a|s01e01", 200_000, 2));
        store.Append(Rec("show:a|s01e02", 300_000, 3));
        // Arrives by sync (an Append would get the clock guard and land after the PC's record).
        File.WriteAllText(Path.Combine(_dir, "progress-phone-a.jsonl"), Rec("show:a|s01e01", 50_000, 0, device: "phone-a").ToJsonLine() + "\n");
        string phoneBefore = File.ReadAllText(Path.Combine(_dir, "progress-phone-a.jsonl"));

        Assert.Equal(1, store.Compact());
        Assert.Equal(2, File.ReadAllLines(store.OwnFile).Length);
        Assert.Equal(phoneBefore, File.ReadAllText(Path.Combine(_dir, "progress-phone-a.jsonl")));
        Assert.Equal(200_000, store.LoadMerged()["show:a|s01e01"].Pos);
        Assert.False(File.Exists(store.OwnFile + ".tmp"));
    }

    [Theory]
    [InlineData("DESKTOP-AB12CD", "desktop-ab12cd")]
    [InlineData("Pixel 8 Pro", "pixel-8-pro")]
    [InlineData("  ", "device")]
    public void SuggestDeviceId(string name, string expected)
    {
        Assert.Equal(expected, ProgressStore.SuggestDeviceId(name));
        Assert.True(ProgressStore.IsValidDeviceId(ProgressStore.SuggestDeviceId(name)));
    }

    [Fact]
    public void RejectsBadDeviceId()
        => Assert.Throws<ArgumentException>(() => new ProgressStore(_dir, "My PC"));
}

public class WatchRuleTests
{
    private static ProgressRecord State(long pos, long dur, bool watched)
        => new("k", pos, dur, watched, DateTimeOffset.UnixEpoch, "pc");

    [Theory]
    [InlineData(1_200_000, 3_300_000, false, true)]   // normal mid-episode
    [InlineData(29_999, 3_300_000, false, false)]     // too early to bother
    [InlineData(3_000_000, 3_300_000, false, true)]   // 91%: a device set to 95% hasn't finished it
    [InlineData(3_200_000, 3_300_000, false, false)]  // past 95%
    [InlineData(1_200_000, 3_300_000, true, false)]   // already watched: start over
    [InlineData(1_200_000, 0, false, true)]           // unknown duration (Android)
    public void ShouldResume(long pos, long dur, bool watched, bool expected)
        => Assert.Equal(expected, WatchRules.ShouldResume(State(pos, dur, watched)));

    [Fact]
    public void ShortRewatchDoesNotUnwatch()
        => Assert.True(WatchRules.WatchedAfter(60_000, 3_300_000, alreadyWatched: true));

    [Fact]
    public void TinyPositionsAreNotWritten()
    {
        Assert.False(WatchRules.WorthWriting(5_000, watched: false, previouslyWatched: false));
        Assert.True(WatchRules.WorthWriting(5_000, watched: false, previouslyWatched: true));
    }

    [Fact]
    public void RenameMovesOurOwnHistoryToTheNewName()
    {
        string dir = Path.Combine(Path.GetTempPath(), "tempus-rename-" + Guid.NewGuid().ToString("N"));
        Directory.CreateDirectory(dir);
        try
        {
            var r = new ProgressRecord("show:x|s01e01", 600_000, 1_400_000, false, DateTimeOffset.Parse("2026-10-06T20:00:00Z"), "desktop-ab12cd3");
            File.WriteAllText(Path.Combine(dir, "progress-desktop-ab12cd3.jsonl"), r.ToJsonLine() + "\n");
            Assert.Equal(1, ProgressStore.MoveToName(dir, "desktop-ab12cd3", "pc"));
            Assert.False(File.Exists(Path.Combine(dir, "progress-desktop-ab12cd3.jsonl")));
            var moved = ProgressRecord.TryParse(File.ReadAllLines(Path.Combine(dir, "progress-pc.jsonl")).Single())!;
            Assert.Equal("pc", moved.Device);
            Assert.Equal(r.Ts, moved.Ts);
        }
        finally { Directory.Delete(dir, true); }
    }
}
