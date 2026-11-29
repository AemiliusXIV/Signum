using Tempus.Core;

namespace Tempus.Core.Tests;

public sealed class VideoLibraryTests
{
    private static VideoFile F(string rel, string? hash = null) => new(@"D:\Videos\" + rel.Replace('/', '\\'), rel, 1, hash);
    private static ProgressRecord R(string key, long pos, bool watched, int minute, string? name = null)
        => new(key, pos, 1_400_000, watched, new DateTimeOffset(2026, 10, 18, 20, minute, 0, TimeSpan.Zero), "pc", Name: name);

    [Fact]
    public void KeysMatchThePhonesForTheSamePaths()
    {
        var f = F("Anime/Chronicle of a Fallen Squire/Chronicle of a Fallen Squire 01.mkv");
        Assert.Equal("show:chronicle-of-a-fallen-squire|s01e01", f.Key);
    }

    [Fact]
    public void PicksTheOnlyCopyOrAsks()
    {
        var lib = new VideoLibrary([
            F("TV/Sevrin/Sevrin - S01E01 720p.mkv"),
            F("TV/Sevrin/Sevrin - S01E01 1080p.mkv"),
            F("TV/Sevrin/Sevrin - S01E02.mkv"),
        ]);
        var keys = new KeyMap();
        var none = new Dictionary<string, string>();
        Assert.Equal("Sevrin - S01E02.mkv", lib.Pick("show:sevrin|s01e02", keys, null, none, out _)!.Name);

        Assert.Null(lib.Pick("show:sevrin|s01e01", keys, null, none, out var choices));
        Assert.Equal(2, choices.Count);
        // The history names one of them: that one, no question.
        var state = R("show:sevrin|s01e01", 600_000, false, 1, "Sevrin - S01E01 1080p.mkv");
        Assert.Equal("Sevrin - S01E01 1080p.mkv", lib.Pick("show:sevrin|s01e01", keys, state, none, out _)!.Name);
        // Picked before: remembered.
        var picked = new Dictionary<string, string> { ["show:sevrin|s01e01"] = choices[0].FullPath };
        Assert.Equal(choices[0], lib.Pick("show:sevrin|s01e01", keys, null, picked, out _));
    }

    [Fact]
    public void JoinedShowsFindTheirFiles()
    {
        var lib = new VideoLibrary([F("Anime/Owaru no Kishi/Owaru no Kishi - 01.mkv")]);
        var keys = new KeyMap(new Dictionary<string, string> { ["owaru-no-kishi"] = "seraph-of-the-end" });
        Assert.Single(lib.FilesFor("show:seraph-of-the-end|s01e01", keys));
    }

    [Fact]
    public void NextUpMatchesThePhone()
    {
        // Watched 1-2, 3 untouched, 4 half-watched: 4 (in progress wins).
        Assert.Equal(3, VideoLibrary.NextUp([R("a", 1, true, 1), R("b", 1, true, 2), null, R("d", 600_000, false, 3)]));
        // Watched 1-2: 3.
        Assert.Equal(2, VideoLibrary.NextUp([R("a", 1, true, 1), R("b", 1, true, 2), null, null]));
        // Only 3 watched: 4, not 1.
        Assert.Equal(3, VideoLibrary.NextUp([null, null, R("c", 1, true, 1), null]));
        // All watched: none.
        Assert.Equal(-1, VideoLibrary.NextUp([R("a", 1, true, 1)]));
        // Two series in one show: an older half-watched episode in the first, the newest one finished in the
        // second. Next is the second series' next episode, not the old half-watched one.
        Assert.Equal(4, VideoLibrary.NextUp([R("a1", 1, true, 1), R("a2", 600_000, false, 2), null, R("b1", 1, true, 5), null]));
    }

    [Fact]
    public void MovesComeFromTheOldRules()
    {
        var lib = new VideoLibrary([F("Anime/47 - S01P01 - SP 1080p BluRay x265-LANTERN/S01E05-Stay Close [ABCD1234].mkv")]);
        Assert.Equal("show:47|s01e05", lib.Moves.Values.Single());
    }
}
