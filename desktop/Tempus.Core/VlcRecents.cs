namespace Tempus.Core;

/// <summary>
/// VLC's own "recent media" list on Windows (vlc-qt-interface.ini, section [RecentsMRL]): the files it
/// opened lately, newest first, with where it would resume each. Read once so a first run isn't empty.
/// </summary>
public static class VlcRecents
{
    public sealed record Entry(string Path, long PosMs);

    /// <summary>VLC's file; TEMPUS_VLC_INI points a test copy at another one.</summary>
    public static string IniPath => Environment.GetEnvironmentVariable("TEMPUS_VLC_INI") is { Length: > 0 } test ? test
        : System.IO.Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.ApplicationData), "vlc", "vlc-qt-interface.ini");

    /// <summary>
    /// Local files with a position, newest first. VLC keeps 0 both for finished files and ones it has nothing
    /// to resume, so those are left out: there's no telling which.
    /// </summary>
    public static List<Entry> Parse(string ini)
    {
        string? list = null, times = null;
        bool inSection = false;
        foreach (string raw in ini.Split('\n'))
        {
            string line = raw.Trim();
            if (line.StartsWith('[')) { inSection = line.Equals("[RecentsMRL]", StringComparison.OrdinalIgnoreCase); continue; }
            if (!inSection) continue;
            int eq = line.IndexOf('=');
            if (eq < 0) continue;
            string key = line[..eq].Trim(), value = line[(eq + 1)..].Trim();
            if (key == "list") list = value;
            else if (key == "times") times = value;
        }
        if (list == null || times == null) return [];
        var mrls = Split(list);
        var positions = Split(times);
        var entries = new List<Entry>();
        for (int i = 0; i < Math.Min(mrls.Count, positions.Count); i++)
        {
            if (!long.TryParse(positions[i], out long pos) || pos <= 0) continue;
            if (!Uri.TryCreate(mrls[i], UriKind.Absolute, out var uri) || !uri.IsFile) continue;
            entries.Add(new Entry(uri.LocalPath, pos));
        }
        return entries;
    }

    /// <summary>Qt writes lists as comma-separated values, quoted when a value holds a comma.</summary>
    private static List<string> Split(string value)
    {
        var parts = new List<string>();
        var cur = new System.Text.StringBuilder();
        bool quoted = false;
        foreach (char c in value)
        {
            if (c == '"') { quoted = !quoted; continue; }
            if (c == ',' && !quoted) { parts.Add(cur.ToString().Trim()); cur.Clear(); continue; }
            cur.Append(c);
        }
        if (cur.Length > 0 || parts.Count > 0) parts.Add(cur.ToString().Trim());
        return parts;
    }
}
