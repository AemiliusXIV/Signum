using Tempus.Core;

namespace Tempus.Core.Tests;

public sealed class VideoFoldersTests : IDisposable
{
    private readonly string _dir = Path.Combine(Path.GetTempPath(), "tempus-folders-" + Guid.NewGuid().ToString("N"));

    public void Dispose()
    {
        try { Directory.Delete(_dir, recursive: true); } catch { }
    }

    private string Touch(string rel)
    {
        string p = Path.Combine(_dir, rel.Replace('/', Path.DirectorySeparatorChar));
        Directory.CreateDirectory(Path.GetDirectoryName(p)!);
        File.WriteAllText(p, "");
        return p;
    }

    [Fact]
    public void OnlyVideosAndNoGames()
    {
        string episode = Touch("Media/Shows/Faro Zero/Faro Zero - S01E01.mkv");
        Touch("Media/Music/song.mp3");
        Touch("Media/Games/SomeGame/game.exe");
        Touch("Media/Games/SomeGame/cutscene.mp4");
        Touch("Media/Games/SomeGame/Movies/intro.webm");
        Touch("Media/Games/Other/bin/engine.dll");
        string notAGameFolder = Touch("Media/Games/Trailers/trailer.mp4");

        var found = VideoFolders.Walk(Path.Combine(_dir, "Media")).ToHashSet();
        Assert.Equal(new HashSet<string> { episode, notAGameFolder }, found);
    }

    [Fact]
    public void APickedFolderIsAlwaysRead()
    {
        // Someone picked the game's folder on purpose: read it.
        string video = Touch("SomeGame/cutscene.mp4");
        Touch("SomeGame/game.exe");
        Assert.Equal([video], VideoFolders.Walk(Path.Combine(_dir, "SomeGame")));
    }
}
