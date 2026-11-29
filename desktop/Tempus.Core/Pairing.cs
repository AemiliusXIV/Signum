using System.Buffers.Binary;
using System.Security.Cryptography;
using System.Text;
using System.Text.Json;
using System.Text.Json.Nodes;

namespace Tempus.Core;

/// <summary>QR contents and confirmation code for pairing devices. Rules in spec/FORMAT.md "Pairing".</summary>
public static class Pairing
{
    public const string FolderId = "tempus-progress";
    public const int ListenPort = 22100;

    /// <summary>Session is fresh for every QR code shown, so codes differ each time and can't be worked out in advance.</summary>
    public sealed record Invite(string DeviceId, string Name, IReadOnlyList<string> Addresses, string Session = "");

    public static string NewSession() => Convert.ToHexStringLower(RandomNumberGenerator.GetBytes(8));

    public static string Encode(Invite invite)
    {
        var o = new JsonObject
        {
            ["t"] = "tempus-pair",
            ["v"] = 1,
            ["id"] = invite.DeviceId,
            ["name"] = invite.Name,
            ["addr"] = new JsonArray(invite.Addresses.Select(a => (JsonNode)a).ToArray()),
        };
        if (invite.Session.Length > 0) o["n"] = invite.Session;
        return o.ToJsonString();
    }

    public static Invite? Decode(string text)
    {
        try
        {
            var o = JsonNode.Parse(text)?.AsObject();
            if (o == null || (string?)o["t"] != "tempus-pair" || (int?)o["v"] != 1) return null;
            if ((string?)o["id"] is not { Length: > 0 } id) return null;
            var addr = o["addr"] is JsonArray a ? a.Select(n => (string?)n).OfType<string>().ToList() : [];
            return new Invite(id, (string?)o["name"] ?? "device", addr, (string?)o["n"] ?? "");
        }
        catch (JsonException) { return null; }
        catch (InvalidOperationException) { return null; }
    }

    /// <summary>"515 974": the same on both devices, different for any other pair.</summary>
    public static string ConfirmationCode(string idA, string idB, string session = "")
    {
        string a = idA.Replace("-", ""), b = idB.Replace("-", "");
        if (string.CompareOrdinal(a, b) > 0) (a, b) = (b, a);
        string text = session.Length == 0 ? $"tempus-pair:{a}:{b}" : $"tempus-pair:{session}:{a}:{b}";
        byte[] hash = SHA256.HashData(Encoding.UTF8.GetBytes(text));
        ulong n = BinaryPrimitives.ReadUInt64BigEndian(hash) % 1_000_000;
        string s = n.ToString("D6");
        return s[..3] + " " + s[3..];
    }
}
