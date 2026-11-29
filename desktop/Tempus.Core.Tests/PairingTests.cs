using System.Text.Json;
using Tempus.Core;

namespace Tempus.Core.Tests;

public class PairingTests
{
    public static IEnumerable<object[]> Cases()
    {
        string dir = AppContext.BaseDirectory;
        while (!File.Exists(Path.Combine(dir, "testdata", "pairing", "cases.json"))) dir = Path.GetDirectoryName(dir)!;
        using var doc = JsonDocument.Parse(File.ReadAllText(Path.Combine(dir, "testdata", "pairing", "cases.json")));
        var ids = doc.RootElement.GetProperty("ids");
        foreach (var c in doc.RootElement.GetProperty("codes").EnumerateArray())
            yield return [ids.GetProperty(c.GetProperty("x").GetString()!).GetString()!,
                          ids.GetProperty(c.GetProperty("y").GetString()!).GetString()!,
                          c.TryGetProperty("n", out var n) ? n.GetString()! : "",
                          c.GetProperty("code").GetString()!];
    }

    [Theory]
    [MemberData(nameof(Cases))]
    public void ConfirmationCodeMatchesFixture(string a, string b, string session, string expected)
        => Assert.Equal(expected, Pairing.ConfirmationCode(a, b, session));

    [Fact]
    public void InviteRoundTrips()
    {
        var invite = new Pairing.Invite("OP4BE5N-JZXKFTJ", "pc", ["tcp://192.168.1.20:22100"]);
        Assert.Equal(invite.DeviceId, Pairing.Decode(Pairing.Encode(invite))!.DeviceId);
        Assert.Equal("tcp://192.168.1.20:22100", Pairing.Decode(Pairing.Encode(invite))!.Addresses.Single());
    }

    [Theory]
    [InlineData("not json")]
    [InlineData("{\"t\":\"something-else\",\"v\":1,\"id\":\"X\"}")]
    [InlineData("{\"t\":\"tempus-pair\",\"v\":2,\"id\":\"X\"}")]
    [InlineData("{\"t\":\"tempus-pair\",\"v\":1}")]
    public void RejectsOtherCodes(string text) => Assert.Null(Pairing.Decode(text));
}
