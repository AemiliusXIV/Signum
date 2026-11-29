using System.Globalization;
using System.Text;
using System.Text.Json;
using System.Text.RegularExpressions;

namespace Tempus.Core;

/// <summary>One line of a progress file. See spec/FORMAT.md.</summary>
public sealed record ProgressRecord(
    string Key,
    long Pos,
    long Dur,
    bool Watched,
    DateTimeOffset Ts,
    string Device,
    string? Hash = null,
    long? Size = null,
    string? Name = null,
    bool Forgotten = false)
{
    public const int Version = 1;

    // Strict on purpose: "2026-10-04T21:00:00+02:00" or a bare date would parse
    // fine in .NET but not necessarily in the Kotlin port.
    private static readonly Regex TsShape = new(
        @"^[0-9]{4}-[0-9]{2}-[0-9]{2}T[0-9]{2}:[0-9]{2}:[0-9]{2}(\.[0-9]{1,7})?Z$",
        RegexOptions.CultureInvariant);

    /// <summary>Parse one line. Null for anything the spec says to skip.</summary>
    public static ProgressRecord? TryParse(string line)
    {
        if (string.IsNullOrWhiteSpace(line)) return null;
        try
        {
            using var doc = JsonDocument.Parse(line);
            var o = doc.RootElement;
            if (o.ValueKind != JsonValueKind.Object) return null;

            if (!TryInt(o, "v", out long v) || v != Version) return null;
            if (!TryString(o, "key", out var key)) return null;
            if (!TryString(o, "device", out var device)) return null;
            if (!TryInt(o, "pos", out long pos) || pos < 0) return null;
            if (!TryInt(o, "dur", out long dur) || dur < 0) return null;
            if (!o.TryGetProperty("watched", out var w) ||
                w.ValueKind is not (JsonValueKind.True or JsonValueKind.False)) return null;
            if (!TryString(o, "ts", out var tsText) || !TryParseTs(tsText, out var ts)) return null;

            string? hash = TryString(o, "hash", out var h) ? h : null;
            long? size = TryInt(o, "size", out long s) ? s : null;
            string? name = TryString(o, "name", out var n) ? n : null;

            bool forgotten = o.TryGetProperty("forgotten", out var f) && f.ValueKind == JsonValueKind.True;

            return new ProgressRecord(key, pos, dur, w.GetBoolean(), ts, device, hash, size, name, forgotten);
        }
        catch (JsonException)
        {
            return null;
        }
    }

    public string ToJsonLine()
    {
        using var ms = new MemoryStream();
        using (var j = new Utf8JsonWriter(ms, new JsonWriterOptions
               {
                   // Keep non-ASCII names readable in the file instead of \uXXXX.
                   Encoder = System.Text.Encodings.Web.JavaScriptEncoder.UnsafeRelaxedJsonEscaping,
               }))
        {
            j.WriteStartObject();
            j.WriteNumber("v", Version);
            j.WriteString("key", Key);
            j.WriteNumber("pos", Pos);
            j.WriteNumber("dur", Dur);
            j.WriteBoolean("watched", Watched);
            j.WriteString("ts", FormatTs(Ts));
            j.WriteString("device", Device);
            if (Hash != null) j.WriteString("hash", Hash);
            if (Size != null) j.WriteNumber("size", Size.Value);
            if (Name != null) j.WriteString("name", Name);
            if (Forgotten) j.WriteBoolean("forgotten", true);
            j.WriteEndObject();
        }
        return Encoding.UTF8.GetString(ms.ToArray());
    }

    /// <summary>The line that makes every device forget <paramref name="key"/> up to now; watching again starts fresh.</summary>
    public static ProgressRecord Forget(string key, string device, DateTimeOffset ts) => new(key, 0, 0, false, ts, device, Forgotten: true);

    public static string FormatTs(DateTimeOffset ts)
        => ts.UtcDateTime.ToString("yyyy-MM-dd'T'HH:mm:ss.fff'Z'", CultureInfo.InvariantCulture);

    public static bool TryParseTs(string text, out DateTimeOffset ts)
    {
        ts = default;
        return TsShape.IsMatch(text) && DateTimeOffset.TryParse(text, CultureInfo.InvariantCulture,
            DateTimeStyles.AssumeUniversal | DateTimeStyles.AdjustToUniversal, out ts);
    }

    private static bool TryString(JsonElement o, string name, out string value)
    {
        value = "";
        if (!o.TryGetProperty(name, out var p) || p.ValueKind != JsonValueKind.String) return false;
        value = p.GetString()!;
        return true;
    }

    private static bool TryInt(JsonElement o, string name, out long value)
    {
        value = 0;
        return o.TryGetProperty(name, out var p) && p.ValueKind == JsonValueKind.Number && p.TryGetInt64(out value);
    }
}
