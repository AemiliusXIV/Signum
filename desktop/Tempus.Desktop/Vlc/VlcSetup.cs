using System.Diagnostics;
using System.Security.Cryptography;
using System.Text;
using System.Text.RegularExpressions;
using Tempus.Desktop.Diagnostics;

namespace Tempus.Desktop.Vlc;

/// <summary>
/// "Set up VLC for me": turns on VLC's web interface with a password by editing
/// its settings file (vlcrc), after a backup. VLC must be closed, or it would
/// write its own copy back over ours on exit.
/// </summary>
public static class VlcSetup
{
    public enum Outcome { Done, AlreadyOn, VlcRunning, NeverStarted, Failed }

    public sealed record Result(Outcome Outcome, int Port, string? Password, string Message);

    public static string ConfigPath => Path.Combine(
        Environment.GetFolderPath(Environment.SpecialFolder.ApplicationData), "vlc", "vlcrc");

    public static bool IsRunning()
    {
        try { return Process.GetProcessesByName("vlc").Length > 0; }
        catch { return false; }
    }

    public static bool IsInstalled() =>
        File.Exists(Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.ProgramFiles), "VideoLAN", "VLC", "vlc.exe"))
        || File.Exists(Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.ProgramFilesX86), "VideoLAN", "VLC", "vlc.exe"));

    // Anchored per line; [^\r\n]* so a CRLF file keeps its \r untouched.
    private static readonly Regex ExtraIntf = new(@"(?m)^(#?)extraintf=([^\r\n]*)");
    private static readonly Regex HttpPassword = new(@"(?m)^(#?)http-password=([^\r\n]*)");
    private static readonly Regex HttpPort = new(@"(?m)^(#?)http-port=([^\r\n]*)");
    private static readonly Regex HttpHost = new(@"(?m)^(#?)http-host=([^\r\n]*)");

    /// <summary>Read-only look: is the web interface already on, and with which port and password?</summary>
    public static (bool on, int port, string? password) Current(string? configPath = null)
    {
        string path = configPath ?? ConfigPath;
        try
        {
            if (!File.Exists(path)) return (false, 8080, null);
            string text = File.ReadAllText(path);
            var intf = ExtraIntf.Match(text);
            var pw = HttpPassword.Match(text);
            bool on = intf.Success && intf.Groups[1].Value == "" && intf.Groups[2].Value.Split(':').Contains("http")
                      && pw.Success && pw.Groups[1].Value == "" && pw.Groups[2].Value.Length > 0;
            return (on, ReadPort(text), on ? pw.Groups[2].Value : null);
        }
        catch { return (false, 8080, null); }
    }

    /// <summary>[configPath] is for tests; the app always edits VLC's real file.</summary>
    public static Result Enable(string? configPath = null)
    {
        string path = configPath ?? ConfigPath;
        if (IsRunning())
            return new(Outcome.VlcRunning, 8080, null, "Close VLC first (check the tray by the clock too), then try again.");
        if (!File.Exists(path))
            return new(Outcome.NeverStarted, 8080, null, "Start VLC once and close it again, so it creates its settings. Then try again.");

        var current = Current(path);
        if (current.on)
            return new(Outcome.AlreadyOn, current.port, current.password, "VLC's web interface was already on. Signum will use it.");

        try
        {
            byte[] raw = File.ReadAllBytes(path);
            bool bom = raw.Length >= 3 && raw[0] == 0xEF && raw[1] == 0xBB && raw[2] == 0xBF;
            string text = new UTF8Encoding(false).GetString(raw, bom ? 3 : 0, raw.Length - (bom ? 3 : 0));

            var intf = ExtraIntf.Match(text);
            var pw = HttpPassword.Match(text);
            if (!intf.Success || !pw.Success)
                return new(Outcome.Failed, 8080, null, "VLC's settings file doesn't look as expected. Use the manual steps below instead.");

            // Keep any other extra interfaces the user already runs; add http to the list.
            string existing = intf.Groups[1].Value == "" ? intf.Groups[2].Value : "";
            var parts = existing.Split(':', StringSplitOptions.RemoveEmptyEntries).ToList();
            if (!parts.Contains("http")) parts.Add("http");

            string password = Convert.ToHexStringLower(RandomNumberGenerator.GetBytes(8));
            text = ExtraIntf.Replace(text, "extraintf=" + string.Join(':', parts), 1);
            text = HttpPassword.Replace(text, "http-password=" + password, 1);
            // VLC's web interface listens on every network by default; Signum only ever talks to it on this PC.
            // A host the user picked themselves stays as it is.
            var host = HttpHost.Match(text);
            if (host.Success && (host.Groups[1].Value == "#" || host.Groups[2].Value.Trim().Length == 0))
                text = HttpHost.Replace(text, "http-host=127.0.0.1", 1);

            string backup = path + $".before-tempus-{DateTime.Now:yyyyMMdd-HHmmss}.bak";
            File.Copy(path, backup, overwrite: false);
            File.WriteAllBytes(path, (bom ? Encoding.UTF8.GetPreamble() : []).Concat(new UTF8Encoding(false).GetBytes(text)).ToArray());

            Log.Line($"[vlc-setup] web interface enabled, backup at {backup}");
            return new(Outcome.Done, ReadPort(text), password, "Done. Start VLC now; Signum connects to it by itself.");
        }
        catch (Exception ex)
        {
            Log.Line($"[vlc-setup] failed: {ex.Message}");
            return new(Outcome.Failed, 8080, null, "Couldn't change VLC's settings. Close VLC completely and try again.");
        }
    }

    /// <summary>The oldest backup Signum made: VLC's settings from before Signum ever touched them.</summary>
    public static string? OriginalBackup(string? configPath = null)
    {
        string path = configPath ?? ConfigPath;
        string? dir = Path.GetDirectoryName(path);
        if (dir == null || !Directory.Exists(dir)) return null;
        return Directory.GetFiles(dir, Path.GetFileName(path) + ".before-tempus-*.bak").OrderBy(f => f, StringComparer.Ordinal).FirstOrDefault();
    }

    /// <summary>
    /// "Undo the VLC change": put VLC's settings back as they were before Signum changed them. The current file
    /// is kept as a backup too, in case anything else changed since.
    /// </summary>
    public static (bool ok, string message) Undo(string? configPath = null)
    {
        string path = configPath ?? ConfigPath;
        if (IsRunning()) return (false, "Close VLC first (check the tray by the clock too), then try again.");
        string? original = OriginalBackup(path);
        if (original == null) return (false, "Signum never changed VLC's settings on this PC, so there's nothing to undo.");
        try
        {
            if (File.Exists(path)) File.Copy(path, path + $".undone-{DateTime.Now:yyyyMMdd-HHmmss}.bak", overwrite: false);
            File.Copy(original, path, overwrite: true);
            Log.Line($"[vlc-setup] restored {original}");
            return (true, "VLC's settings are back as they were. Signum can't see VLC until it's set up again.");
        }
        catch (Exception ex)
        {
            Log.Line($"[vlc-setup] undo failed: {ex.Message}");
            return (false, "Couldn't put VLC's settings back. Close VLC completely and try again.");
        }
    }

    private static int ReadPort(string text)
    {
        var m = HttpPort.Match(text);
        return m.Success && m.Groups[1].Value == "" && int.TryParse(m.Groups[2].Value, out int p) && p is > 0 and < 65536 ? p : 8080;
    }
}
