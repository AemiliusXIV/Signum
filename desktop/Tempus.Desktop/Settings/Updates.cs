using System.Diagnostics;
using System.Security.Cryptography;
using System.Text.Json;
using Tempus.Core;
using Tempus.Desktop.Diagnostics;

namespace Tempus.Desktop.Settings;

/// <summary>
/// Asks GitHub once a day whether a newer release is out (Settings can turn it off). Only the
/// latest release is read; nothing about the user or their videos is sent. "Update now" downloads
/// the release's installer, checks it against the release's SHA256SUMS.txt, and runs it in update
/// mode: it closes Signum cleanly, replaces the files and starts Signum again.
/// </summary>
public static class Updates
{
    /// <summary><paramref name="Installer"/> and <paramref name="Sums"/>: download links, null when the release lacks them.</summary>
    public sealed record Release(string Version, string Url, string? Installer = null, string? InstallerName = null, string? Sums = null);

    private static readonly HttpClient Http = new() { Timeout = TimeSpan.FromSeconds(10) };
    private static readonly HttpClient Download = new() { Timeout = TimeSpan.FromMinutes(10) };

    public static string Installed => typeof(Updates).Assembly.GetName().Version?.ToString(3) ?? "0";

    /// <summary>The newest release, or null when there's none yet or GitHub can't be reached.</summary>
    public static async Task<Release?> LatestAsync()
    {
        try
        {
            using var req = new HttpRequestMessage(HttpMethod.Get, $"https://api.github.com/repos/{Official.Owner}/{Official.Repo}/releases/latest");
            req.Headers.UserAgent.ParseAdd("Signum-Windows");
            req.Headers.Accept.ParseAdd("application/vnd.github+json");
            using var resp = await Http.SendAsync(req);
            if (!resp.IsSuccessStatusCode) return null; // 404 until the first release
            using var doc = JsonDocument.Parse(await resp.Content.ReadAsStringAsync());
            var o = doc.RootElement;
            if (o.TryGetProperty("draft", out var d) && d.GetBoolean()) return null;
            if (o.TryGetProperty("prerelease", out var p) && p.GetBoolean()) return null;
            string tag = o.GetProperty("tag_name").GetString()?.TrimStart('v', 'V') ?? "";
            string url = o.GetProperty("html_url").GetString() ?? "";
            if (!url.StartsWith("https://github.com/", StringComparison.Ordinal)) return null;

            string? installer = null, installerName = null, sums = null;
            if (o.TryGetProperty("assets", out var assets))
            {
                foreach (var a in assets.EnumerateArray())
                {
                    string name = a.GetProperty("name").GetString() ?? "";
                    string link = a.GetProperty("browser_download_url").GetString() ?? "";
                    if (!link.StartsWith("https://github.com/", StringComparison.Ordinal)) continue;
                    if (name.Contains("-Setup-", StringComparison.OrdinalIgnoreCase) && name.EndsWith(".exe", StringComparison.OrdinalIgnoreCase))
                        (installer, installerName) = (link, name);
                    else if (name.Equals("SHA256SUMS.txt", StringComparison.OrdinalIgnoreCase)) sums = link;
                }
            }
            return new Release(tag, url, installer, installerName, sums);
        }
        catch (Exception ex)
        {
            Log.Line($"[update] check failed: {ex.Message}");
            return null;
        }
    }

    /// <summary>A release to tell the user about: newer than this one and not put off with "Later".</summary>
    public static bool WorthMentioning(Release r, AppSettings s)
        => Versions.IsNewer(r.Version, Installed) && r.Version != s.UpdateLater;

    /// <summary>"Update now" is possible: the release has an installer and the checksums to check it against.</summary>
    public static bool CanInstall(Release r) => r.Installer != null && r.InstallerName != null && r.Sums != null;

    /// <summary>
    /// Downloads, checks and starts the installer. Returns an error to show, or null when the installer
    /// is running (it will close this copy). Nothing runs when the checksum doesn't match.
    /// </summary>
    public static async Task<string?> InstallAsync(Release r, IProgress<int>? progress = null)
    {
        if (!CanInstall(r)) return "This release can't be installed from here. Get it from Signum's GitHub page instead.";
        try
        {
            string sumsText = await Download.GetStringAsync(r.Sums);
            if (Versions.ChecksumFor(sumsText, r.InstallerName!) is not { } expected) return "The release has no checksum for its installer, so it wasn't run.";

            string dir = Path.Combine(Path.GetTempPath(), "Signum-update");
            Directory.CreateDirectory(dir);
            string file = Path.Combine(dir, r.InstallerName!);
            using (var resp = await Download.GetAsync(r.Installer, HttpCompletionOption.ResponseHeadersRead))
            {
                resp.EnsureSuccessStatusCode();
                long total = resp.Content.Headers.ContentLength ?? 0;
                await using var input = await resp.Content.ReadAsStreamAsync();
                await using var output = File.Create(file);
                var buffer = new byte[81920];
                long done = 0;
                int n;
                while ((n = await input.ReadAsync(buffer)) > 0)
                {
                    await output.WriteAsync(buffer.AsMemory(0, n));
                    done += n;
                    if (total > 0) progress?.Report((int)(done * 100 / total));
                }
            }

            string actual;
            await using (var f = File.OpenRead(file)) actual = Convert.ToHexString(await SHA256.HashDataAsync(f)).ToLowerInvariant();
            if (actual != expected)
            {
                File.Delete(file);
                Log.Line($"[update] checksum mismatch for {r.InstallerName}: {actual} vs {expected}");
                return "The download didn't match the release's checksum, so it wasn't run. Try again later.";
            }

            Log.Line($"[update] running {r.InstallerName}");
            // /UPDATE: the installer keeps this PC's choices and starts Signum again afterwards.
            Process.Start(new ProcessStartInfo(file, "/SILENT /SUPPRESSMSGBOXES /NORESTART /UPDATE") { UseShellExecute = true });
            return null;
        }
        catch (Exception ex)
        {
            Log.Line($"[update] install failed: {ex.Message}");
            return "The update couldn't be downloaded. Check your internet connection and try again, or get it from Signum's GitHub page.";
        }
    }
}
