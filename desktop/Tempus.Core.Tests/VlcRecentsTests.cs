using Tempus.Core;

namespace Tempus.Core.Tests;

public sealed class VlcRecentsTests
{
    [Fact]
    public void ReadsFilesWithAPositionNewestFirst()
    {
        const string ini = """
            [General]
            filedialog-path=file:///D:/Anime

            [RecentsMRL]
            list=file:///D:/Anime/Faro%20Zero/Faro%20Zero%20-%20E10.mkv, file:///D:/Anime/Hushfield/Hushfield%20-%2001.mkv, "file:///D:/Films/Up,%20Down.mkv", https://example.com/stream.m3u8
            times=600000, 0, 125000, 9000

            [MainWindow]
            geometry=@ByteArray()
            """;
        var entries = VlcRecents.Parse(ini.Replace("\r", ""));
        Assert.Equal(2, entries.Count); // the 0 (finished or nothing to resume) and the stream are left out
        Assert.Equal(@"D:\Anime\Faro Zero\Faro Zero - E10.mkv", entries[0].Path);
        Assert.Equal(600000, entries[0].PosMs);
        Assert.Equal(@"D:\Films\Up, Down.mkv", entries[1].Path);
    }

    [Fact]
    public void NoListNoEntries() => Assert.Empty(VlcRecents.Parse("[General]\nx=1\n"));
}
