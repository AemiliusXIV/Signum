using System.Text.Json;
using Tempus.Core;

namespace Tempus.Core.Tests;

/// <summary>The shared testdata/ fixtures. The Android port runs the same ones.</summary>
public class FixtureTests
{
    private static readonly string TestData = FindTestData();

    private static string FindTestData()
    {
        for (var dir = new DirectoryInfo(AppContext.BaseDirectory); dir != null; dir = dir.Parent)
        {
            string candidate = Path.Combine(dir.FullName, "testdata");
            if (File.Exists(Path.Combine(candidate, "parse", "cases.json"))) return candidate;
        }
        throw new DirectoryNotFoundException("testdata/ not found above " + AppContext.BaseDirectory);
    }

    public static IEnumerable<object?[]> ParseCases()
    {
        using var doc = JsonDocument.Parse(File.ReadAllText(Path.Combine(FindTestData(), "parse", "cases.json")));
        foreach (var c in doc.RootElement.EnumerateArray())
            yield return new object?[] { c.GetProperty("path").GetString(), c.GetProperty("key").GetString(),
                c.TryGetProperty("moved", out var m) && m.GetBoolean() };
    }

    [Theory]
    [MemberData(nameof(ParseCases))]
    public void Parse(string path, string? expected, bool moved)
    {
        Assert.Equal(expected, EpisodeKeys.FromPath(path));
        // Name reader v2 only adds: a key the old rules gave stays, except where a case says it moved on purpose
        // (a cleaned-up folder name); history under the old key carries over (spec "Key moves").
        string? old = EpisodeKeys.LegacyFromPath(path);
        if (old != null && !moved) Assert.Equal(old, EpisodeKeys.FromPath(path));
    }

    public static IEnumerable<object[]> HashCases()
    {
        using var doc = JsonDocument.Parse(File.ReadAllText(Path.Combine(FindTestData(), "hash", "cases.json")));
        foreach (var c in doc.RootElement.GetProperty("cases").EnumerateArray())
            yield return new object[] { c.GetProperty("size").GetInt32(), c.GetProperty("hash").GetString()! };
    }

    [Theory]
    [MemberData(nameof(HashCases))]
    public void Hash(int size, string expected)
        => Assert.Equal(expected, FileHash.Compute(new MemoryStream(Generate(size))));

    [Fact]
    public void HashGeneratorMatchesFixture()
    {
        using var doc = JsonDocument.Parse(File.ReadAllText(Path.Combine(TestData, "hash", "cases.json")));
        Assert.Equal(doc.RootElement.GetProperty("first8BytesHex").GetString(), Convert.ToHexStringLower(Generate(8)));
    }

    private static byte[] Generate(int size)
    {
        var data = new byte[size];
        long s = 12345;
        for (int i = 0; i < size; i++)
        {
            s = (s * 1103515245 + 12345) & 0x7FFFFFFF;
            data[i] = (byte)((s >> 16) & 0xFF);
        }
        return data;
    }

    public static IEnumerable<object[]> MergeCases()
        => Directory.GetDirectories(Path.Combine(FindTestData(), "merge"))
            .Select(d => new object[] { Path.GetFileName(d) })
            .OrderBy(c => (string)c[0]);

    [Theory]
    [MemberData(nameof(MergeCases))]
    public void Merge(string caseName)
    {
        string dir = Path.Combine(TestData, "merge", caseName);
        var merged = new ProgressStore(dir, "test-reader").LoadMerged();

        using var doc = JsonDocument.Parse(File.ReadAllText(Path.Combine(dir, "expected.json")));
        var expected = doc.RootElement.EnumerateObject().ToList();

        Assert.Equal(expected.Select(e => e.Name).Order(StringComparer.Ordinal),
                     merged.Keys.Order(StringComparer.Ordinal));
        foreach (var e in expected)
        {
            var got = merged[e.Name];
            Assert.Equal(e.Value.GetProperty("pos").GetInt64(), got.Pos);
            Assert.Equal(e.Value.GetProperty("dur").GetInt64(), got.Dur);
            Assert.Equal(e.Value.GetProperty("watched").GetBoolean(), got.Watched);
            Assert.Equal(e.Value.GetProperty("device").GetString(), got.Device);
            Assert.True(ProgressRecord.TryParseTs(e.Value.GetProperty("ts").GetString()!, out var ts));
            Assert.Equal(ts, got.Ts);
        }
    }
}
