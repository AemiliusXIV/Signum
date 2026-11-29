using Tempus.Core;

namespace Tempus.Core.Tests;

public sealed class EpisodeLabelTests
{
    [Theory]
    [InlineData("show:faro-zero|s01e03", "S01E03", "Season 1, Episode 3")]
    [InlineData("show:faro-zero|s02e12", "S02E12", "Season 2, Episode 12")]
    [InlineData("show:owaru-no-kishi|s00e02", "S00E02", "Special 2")]
    public void ShortAndSpoken(string key, string item, string spoken)
    {
        var l = EpisodeLabel.From(key, null);
        Assert.Equal(item, l.Item);
        Assert.Equal(spoken, l.Spoken);
    }

    [Fact]
    public void FilmsKeepTheirName()
    {
        var l = EpisodeLabel.From("file:8e245d9679d31e12", "Some Film (2019).mkv");
        Assert.Equal("Some Film (2019)", l.Spoken);
    }
}
