using System.Globalization;
using System.Net;
using System.Net.Http.Headers;
using System.Text;
using System.Text.Json;

namespace Tempus.Desktop.Vlc;

public enum VlcState { Unreachable, AuthFailed, Stopped, Playing, Paused }

public sealed record VlcStatus(
    VlcState State,
    int PlaylistId,
    long TimeMs,
    long LengthMs,
    string? ShowName = null,
    string? Season = null,
    string? Episode = null,
    string? Error = null);

/// <summary>
/// Talks to VLC's Lua web interface on localhost: status.json for what's playing,
/// playlist.json for the file path, status.json?command=seek to jump.
/// </summary>
public sealed class VlcClient : IDisposable
{
    private readonly HttpClient _http;

    public VlcClient(int port, string password)
    {
        _http = new HttpClient
        {
            BaseAddress = new Uri($"http://127.0.0.1:{port}/requests/"),
            Timeout = TimeSpan.FromSeconds(3),
        };
        // VLC wants Basic auth with an empty user name.
        _http.DefaultRequestHeaders.Authorization = new AuthenticationHeaderValue(
            "Basic", Convert.ToBase64String(Encoding.UTF8.GetBytes(":" + password)));
    }

    public async Task<VlcStatus> GetStatusAsync(CancellationToken ct = default)
    {
        string json;
        try
        {
            using var resp = await _http.GetAsync("status.json", ct);
            if (resp.StatusCode is HttpStatusCode.Unauthorized or HttpStatusCode.Forbidden)
                return new VlcStatus(VlcState.AuthFailed, -1, 0, 0, Error: "VLC rejected the password");
            resp.EnsureSuccessStatusCode();
            json = await resp.Content.ReadAsStringAsync(ct);
        }
        catch (Exception ex) when (ex is HttpRequestException or TaskCanceledException && !ct.IsCancellationRequested)
        {
            return new VlcStatus(VlcState.Unreachable, -1, 0, 0, Error: ex.Message);
        }
        return ParseStatus(json);
    }

    internal static VlcStatus ParseStatus(string json)
    {
        using var doc = JsonDocument.Parse(json);
        var o = doc.RootElement;

        var state = Str(o, "state") switch
        {
            "playing" => VlcState.Playing,
            "paused" => VlcState.Paused,
            _ => VlcState.Stopped,
        };
        int plid = o.TryGetProperty("currentplid", out var p) && p.TryGetInt32(out int id) ? id : -1;
        long time = Seconds(o, "time");
        long length = Seconds(o, "length");

        string? show = null, season = null, episode = null;
        if (o.TryGetProperty("information", out var info) &&
            info.TryGetProperty("category", out var cat) &&
            cat.TryGetProperty("meta", out var meta))
        {
            show = Str(meta, "showName");
            season = Str(meta, "season");
            episode = Str(meta, "episode");
        }

        return new VlcStatus(plid < 0 ? VlcState.Stopped : state, plid, time, length, show, season, episode);
    }

    /// <summary>Local file path of a playlist item, or null for streams and anything else.</summary>
    public async Task<string?> GetLocalPathAsync(int playlistId, CancellationToken ct = default)
    {
        string json = await _http.GetStringAsync("playlist.json", ct);
        using var doc = JsonDocument.Parse(json);
        string? uri = FindUri(doc.RootElement, playlistId.ToString(CultureInfo.InvariantCulture));
        if (uri == null || !Uri.TryCreate(uri, UriKind.Absolute, out var u) || !u.IsFile) return null;
        return u.LocalPath;
    }

    public async Task SeekAsync(long positionMs, CancellationToken ct = default)
    {
        long seconds = positionMs / 1000;
        using var resp = await _http.GetAsync($"status.json?command=seek&val={seconds}", ct);
        resp.EnsureSuccessStatusCode();
    }

    private static string? FindUri(JsonElement node, string id)
    {
        if (Str(node, "id") == id && Str(node, "uri") is { } uri) return uri;
        if (node.TryGetProperty("children", out var kids) && kids.ValueKind == JsonValueKind.Array)
            foreach (var k in kids.EnumerateArray())
                if (FindUri(k, id) is { } found) return found;
        return null;
    }

    // VLC reports some meta as strings and some as numbers depending on version.
    private static string? Str(JsonElement o, string name)
    {
        if (!o.TryGetProperty(name, out var v)) return null;
        return v.ValueKind switch
        {
            JsonValueKind.String => v.GetString(),
            JsonValueKind.Number => v.GetRawText(),
            _ => null,
        };
    }

    private static long Seconds(JsonElement o, string name)
        => o.TryGetProperty(name, out var v) && v.ValueKind == JsonValueKind.Number && v.TryGetDouble(out double d)
            ? (long)(d * 1000)
            : 0;

    public void Dispose() => _http.Dispose();
}
