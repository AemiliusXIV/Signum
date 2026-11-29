using System.Globalization;
using System.Text;
using System.Text.Json;
using System.Text.RegularExpressions;
using System.Windows.Media.Imaging;
using Tempus.Desktop.Diagnostics;

namespace Tempus.Desktop.Library;

/// <summary>
/// Show artwork, only when the user turned it on: wide pictures from TVmaze, AniList or Kitsu (free,
/// no keys), the same sources and matching rule as the phone. Kept on this PC in the local app data
/// folder. A choice another device made ("id=anilist:12345") is fetched exactly, so every device
/// shows the same picture.
/// </summary>
public static class Art
{
    private static readonly HttpClient Http = MakeClient();
    private static readonly SemaphoreSlim Gate = new(2);
    private static readonly Dictionary<string, BitmapImage?> Memory = new(StringComparer.Ordinal);

    private static HttpClient MakeClient()
    {
        var c = new HttpClient { Timeout = TimeSpan.FromSeconds(12) };
        c.DefaultRequestHeaders.UserAgent.ParseAdd("Signum (github.com/AemiliusXIV/Signum)");
        return c;
    }

    // A test copy or a render keeps its pictures in its own data folder, away from the real ones.
    public static string Dir => Environment.GetEnvironmentVariable("TEMPUS_DATA_DIR") is { Length: > 0 }
        ? Path.Combine(Settings.AppSettings.DataDir, "art")
        : Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData), "Signum", "art");

    private static string FileFor(string slug) => Path.Combine(Dir, Safe(slug) + ".img");
    private static string MissFor(string slug) => Path.Combine(Dir, Safe(slug) + ".miss");

    // Slugs can come from other devices' keys: whatever they hold, the name stays one plain file in the art folder.
    private static string Safe(string slug)
    {
        string s = new string(slug.Select(c => char.IsLetterOrDigit(c) || c is '-' or '#' ? c : '-').ToArray()).Trim('-');
        return s.Length == 0 ? "-" : s;
    }

    public sealed record Found(string Id, string? Url);

    /// <summary>The picture if it's here already; null otherwise (no network).</summary>
    public static BitmapImage? Cached(string slug)
    {
        lock (Memory) if (Memory.TryGetValue(slug, out var m)) return m;
        var img = File.Exists(FileFor(slug)) ? Load(FileFor(slug)) : null;
        lock (Memory) Memory[slug] = img;
        return img;
    }

    /// <summary>
    /// Looks a show up and keeps its picture. <paramref name="choice"/> is the shared one for this show, if any.
    /// Returns the id it was found under (to share), or null. Misses aren't retried for two weeks.
    /// </summary>
    public static async Task<string?> FetchAsync(string slug, string title, string? choice)
    {
        if (choice == "frame") return null;
        if (File.Exists(FileFor(slug))) return null;
        if (choice == null && File.Exists(MissFor(slug)) && DateTime.UtcNow - File.GetLastWriteTimeUtc(MissFor(slug)) < TimeSpan.FromDays(14)) return null;
        await Gate.WaitAsync();
        try
        {
            Found? hit = null;
            if (choice?.StartsWith("id=", StringComparison.Ordinal) == true) hit = await ByIdAsync(choice[3..]);
            string name = choice?.StartsWith("alias=", StringComparison.Ordinal) == true ? choice[6..] : title;
            hit ??= await SearchAsync(name);
            if (hit?.Url is not { } url)
            {
                Directory.CreateDirectory(Dir);
                File.WriteAllText(MissFor(slug), name);
                Log.Line($"[art] nothing found for \"{name}\"");
                return null;
            }
            byte[] bytes = await Http.GetByteArrayAsync(url);
            Directory.CreateDirectory(Dir);
            File.WriteAllBytes(FileFor(slug), bytes);
            File.Delete(MissFor(slug));
            lock (Memory) Memory.Remove(slug);
            Log.Line($"[art] \"{name}\" from {hit.Id}");
            return hit.Id;
        }
        catch (Exception ex)
        {
            Log.Line($"[art] lookup for \"{title}\" failed: {ex.Message}");
            return null;
        }
        finally { Gate.Release(); }
    }

    /// <summary>Season <paramref name="n"/> (2 and up) of a show, if it's been fetched; else null.</summary>
    public static BitmapImage? CachedSeason(string slug, int n) => n <= 1 ? Cached(slug) : Cached($"{slug}#s{n}");

    /// <summary>
    /// Season <paramref name="n"/> of a show: AniList's chain of sequels from the show's own entry, so the
    /// picture belongs to that show and not to something with a similar name. A miss isn't retried for
    /// two weeks; the show's own picture stands in meanwhile. AniList saying "slow down" isn't a miss.
    /// </summary>
    public static async Task<bool> FetchSeasonAsync(string slug, string title, int n, string? choice)
    {
        string key = $"{slug}#s{n}";
        if (n <= 1 || choice == "frame" || File.Exists(FileFor(key))) return false;
        if (File.Exists(MissFor(key)) && DateTime.UtcNow - File.GetLastWriteTimeUtc(MissFor(key)) < TimeSpan.FromDays(14)) return false;
        await Gate.WaitAsync();
        try
        {
            string name = choice?.StartsWith("alias=", StringComparison.Ordinal) == true ? choice[6..] : title;
            var chain = await ChainAsync(slug, name, choice, n);
            string? url = chain.Count >= n ? (await ByIdAsync("anilist:" + chain[n - 1].ToString(CultureInfo.InvariantCulture)))?.Url : null;
            Directory.CreateDirectory(Dir);
            if (url == null)
            {
                File.WriteAllText(MissFor(key), name);
                return false;
            }
            File.WriteAllBytes(FileFor(key), await Http.GetByteArrayAsync(url));
            File.Delete(MissFor(key));
            lock (Memory) Memory.Remove(key);
            Log.Line($"[art] \"{name}\" season {n} from anilist:{chain[n - 1]}");
            return true;
        }
        catch (Exception ex)
        {
            Log.Line($"[art] season {n} of \"{title}\" failed: {ex.Message}");
            return false;
        }
        finally { Gate.Release(); }
    }

    private static string ChainFor(string slug) => Path.Combine(Dir, Safe(slug) + ".chain");

    /// <summary>The AniList ids of a show's seasons in order, walked as far as <paramref name="n"/> and kept, so each step is asked once.</summary>
    private static async Task<List<int>> ChainAsync(string slug, string name, string? choice, int n)
    {
        var chain = new List<int>();
        try { if (File.Exists(ChainFor(slug))) chain = File.ReadAllText(ChainFor(slug)).Split(',').Select(x => int.Parse(x, CultureInfo.InvariantCulture)).ToList(); }
        catch { chain = []; }
        if (chain.Count == 0)
        {
            int? start = choice?.StartsWith("id=anilist:", StringComparison.Ordinal) == true && int.TryParse(choice[11..], out int c) ? c : null;
            if (start == null && await AniListAsync(name) is { } f && int.TryParse(f.Id.Split(':')[1], out int found)) start = found;
            if (start == null) return chain;
            chain.Add(start.Value);
        }
        bool grew = false;
        while (chain.Count < n && await SequelOfAsync(chain[^1]) is { } next && !chain.Contains(next))
        {
            chain.Add(next);
            grew = true;
        }
        if (grew || !File.Exists(ChainFor(slug)))
        {
            Directory.CreateDirectory(Dir);
            File.WriteAllText(ChainFor(slug), string.Join(',', chain.Select(x => x.ToString(CultureInfo.InvariantCulture))));
        }
        return chain;
    }

    /// <summary>The next season on AniList: a sequel that's a series (TV first, then ONA or OVA, as some sequels are).</summary>
    private static async Task<int?> SequelOfAsync(int id)
    {
        const string query = "query($i:Int){Media(id:$i,type:ANIME){relations{edges{relationType node{id type format}}}}}";
        var body = new StringContent(JsonSerializer.Serialize(new { query, variables = new { i = id } }), Encoding.UTF8, "application/json");
        using var resp = await Http.PostAsync("https://graphql.anilist.co", body);
        resp.EnsureSuccessStatusCode(); // a refusal (too many requests) stops here without counting as "no sequel"
        var edges = JsonDocument.Parse(await resp.Content.ReadAsStringAsync()).RootElement
            .GetProperty("data").GetProperty("Media").GetProperty("relations").GetProperty("edges");
        string[] rank = ["TV", "TV_SHORT", "ONA", "OVA"];
        return edges.EnumerateArray()
            .Where(e => Str(e, "relationType") == "SEQUEL")
            .Select(e => e.GetProperty("node"))
            .Where(n => Str(n, "type") == "ANIME" && Array.IndexOf(rank, Str(n, "format")) >= 0)
            .OrderBy(n => Array.IndexOf(rank, Str(n, "format")))
            .Select(n => (int?)n.GetProperty("id").GetInt32())
            .FirstOrDefault();
    }

    /// <summary>Turning artwork off forgets every picture.</summary>
    public static void Clear()
    {
        try { if (Directory.Exists(Dir)) Directory.Delete(Dir, true); } catch { }
        lock (Memory) Memory.Clear();
    }

    private static BitmapImage? Load(string path)
    {
        try
        {
            var b = new BitmapImage();
            b.BeginInit();
            b.CacheOption = BitmapCacheOption.OnLoad; // don't hold the file open
            b.DecodePixelWidth = 1280;
            b.UriSource = new Uri(path);
            b.EndInit();
            b.Freeze();
            return b;
        }
        catch { return null; }
    }

    // ------------------------------------------------------------------ sources

    private static async Task<Found?> SearchAsync(string name)
    {
        foreach (var source in new Func<string, Task<Found?>>[] { TvmazeAsync, AniListAsync, KitsuAsync })
        {
            try { if (await source(name) is { Url: not null } f) return f; }
            catch (Exception ex) { Log.Line($"[art] {ex.Message}"); }
        }
        return null;
    }

    private static async Task<Found?> ByIdAsync(string id)
    {
        try
        {
            string[] p = id.Split(':', 2);
            if (p.Length < 2) return null;
            return p[0] switch
            {
                "tvmaze" => TvmazeShow(JsonDocument.Parse(await Http.GetStringAsync($"https://api.tvmaze.com/shows/{Uri.EscapeDataString(p[1])}?embed=images")).RootElement),
                "anilist" => await AniListQueryAsync("query($i:Int){Media(id:$i,type:ANIME){id title{romaji english native} synonyms bannerImage}}",
                    new { i = int.Parse(p[1], CultureInfo.InvariantCulture) }, null),
                "kitsu" => KitsuItem(JsonDocument.Parse(await GetKitsuAsync($"https://kitsu.io/api/edge/anime/{Uri.EscapeDataString(p[1])}")).RootElement.GetProperty("data"), null),
                _ => null,
            };
        }
        catch (Exception ex)
        {
            Log.Line($"[art] couldn't fetch {id}: {ex.Message}");
            return null;
        }
    }

    private static async Task<Found?> TvmazeAsync(string name)
    {
        var o = JsonDocument.Parse(await Http.GetStringAsync("https://api.tvmaze.com/singlesearch/shows?embed=images&q=" + Uri.EscapeDataString(name))).RootElement;
        return Same(Str(o, "name"), name) ? TvmazeShow(o) : null;
    }

    /// <summary>TVmaze's "background" pictures are wide; banners are the fallback; posters don't fit the cards.</summary>
    private static Found TvmazeShow(JsonElement o)
    {
        string? Pick(string type)
        {
            if (!o.TryGetProperty("_embedded", out var e) || !e.TryGetProperty("images", out var images)) return null;
            return images.EnumerateArray()
                .Where(i => Str(i, "type") == type)
                .OrderByDescending(i => i.TryGetProperty("main", out var m) && m.ValueKind == JsonValueKind.True)
                .Select(i => i.TryGetProperty("resolutions", out var r) && r.TryGetProperty("original", out var orig) ? Str(orig, "url") : null)
                .FirstOrDefault(u => !string.IsNullOrEmpty(u));
        }
        return new Found("tvmaze:" + o.GetProperty("id").GetInt32().ToString(CultureInfo.InvariantCulture), Pick("background") ?? Pick("banner"));
    }

    private static Task<Found?> AniListAsync(string name)
        => AniListQueryAsync("query($s:String){Media(search:$s,type:ANIME){id title{romaji english native} synonyms bannerImage}}", new { s = name }, name);

    private static async Task<Found?> AniListQueryAsync(string query, object variables, string? mustMatch)
    {
        var body = new StringContent(JsonSerializer.Serialize(new { query, variables }), Encoding.UTF8, "application/json");
        using var resp = await Http.PostAsync("https://graphql.anilist.co", body);
        if (resp.StatusCode == System.Net.HttpStatusCode.TooManyRequests) resp.EnsureSuccessStatusCode();
        if (!resp.IsSuccessStatusCode) return null;
        var m = JsonDocument.Parse(await resp.Content.ReadAsStringAsync()).RootElement.GetProperty("data").GetProperty("Media");
        if (m.ValueKind != JsonValueKind.Object) return null;
        if (mustMatch != null)
        {
            var names = new List<string?>();
            if (m.TryGetProperty("title", out var t)) names.AddRange([Str(t, "romaji"), Str(t, "english"), Str(t, "native")]);
            if (m.TryGetProperty("synonyms", out var syn) && syn.ValueKind == JsonValueKind.Array) names.AddRange(syn.EnumerateArray().Select(x => x.GetString()));
            if (!names.Any(n => n != null && Same(n, mustMatch))) return null;
        }
        string? banner = Str(m, "bannerImage");
        return new Found("anilist:" + m.GetProperty("id").GetInt32().ToString(CultureInfo.InvariantCulture),
            banner?.StartsWith("https://", StringComparison.Ordinal) == true ? banner : null);
    }

    private static async Task<Found?> KitsuAsync(string name)
    {
        var data = JsonDocument.Parse(await GetKitsuAsync("https://kitsu.io/api/edge/anime?page%5Blimit%5D=3&filter%5Btext%5D=" + Uri.EscapeDataString(name))).RootElement.GetProperty("data");
        foreach (var item in data.EnumerateArray())
            if (KitsuItem(item, name) is { } f) return f;
        return null;
    }

    private static Found? KitsuItem(JsonElement item, string? mustMatch)
    {
        if (!item.TryGetProperty("attributes", out var a)) return null;
        if (mustMatch != null)
        {
            var names = new List<string?> { Str(a, "canonicalTitle") };
            if (a.TryGetProperty("titles", out var titles) && titles.ValueKind == JsonValueKind.Object) names.AddRange(titles.EnumerateObject().Select(p => p.Value.ValueKind == JsonValueKind.String ? p.Value.GetString() : null));
            if (a.TryGetProperty("abbreviatedTitles", out var ab) && ab.ValueKind == JsonValueKind.Array) names.AddRange(ab.EnumerateArray().Select(x => x.GetString()));
            if (!names.Any(n => n != null && Same(n, mustMatch))) return null;
        }
        string? url = null;
        if (a.TryGetProperty("coverImage", out var cover) && cover.ValueKind == JsonValueKind.Object)
            url = Str(cover, "original") is { Length: > 0 } o ? o : Str(cover, "large");
        return new Found("kitsu:" + Str(item, "id"), url?.StartsWith("https://", StringComparison.Ordinal) == true ? url : null);
    }

    private static async Task<string> GetKitsuAsync(string url)
    {
        using var req = new HttpRequestMessage(HttpMethod.Get, url);
        req.Headers.Accept.ParseAdd("application/vnd.api+json"); // Kitsu answers 406 without it
        using var resp = await Http.SendAsync(req);
        resp.EnsureSuccessStatusCode();
        return await resp.Content.ReadAsStringAsync();
    }

    private static string? Str(JsonElement o, string name)
        => o.ValueKind == JsonValueKind.Object && o.TryGetProperty(name, out var v) && v.ValueKind == JsonValueKind.String ? v.GetString() : null;

    private static readonly Regex NotWord = new(@"[^\p{L}\p{N}]+", RegexOptions.CultureInvariant);

    private static string Words(string s) => NotWord.Replace(s.Normalize(NormalizationForm.FormC).ToLowerInvariant(), " ").Trim();

    /// <summary>"Faro/Zero" = "Faro Zero"; "47: Forty Seven" = "47". Starting the same way is enough, with the whole of ours. Same rule as the phone.</summary>
    private static bool Same(string theirs, string ours)
    {
        string a = Words(theirs), b = Words(ours);
        return b.Length > 0 && (a == b || a.StartsWith(b + " ", StringComparison.Ordinal));
    }
}
