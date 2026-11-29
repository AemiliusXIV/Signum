using System.Globalization;

namespace Tempus.Core;

/// <summary>Release version numbers ("v1.2", "1.2.0.0"). Mirrors android's Versions.kt.</summary>
public static class Versions
{
    /// <summary>Numbers of a tag, missing parts as 0; null for anything that isn't a plain version.</summary>
    public static List<int>? Parse(string text)
    {
        string t = text.Trim().TrimStart('v', 'V');
        if (t.Length == 0) return null;
        var parts = new List<int>();
        foreach (var p in t.Split('.'))
        {
            if (!int.TryParse(p, NumberStyles.None, CultureInfo.InvariantCulture, out int n)) return null;
            parts.Add(n);
        }
        return parts;
    }

    /// <summary>The SHA-256 for <paramref name="file"/> in a SHA256SUMS.txt ("&lt;hex&gt;  &lt;name&gt;" lines), lower case, or null.</summary>
    public static string? ChecksumFor(string sums, string file)
    {
        foreach (var raw in sums.Split('\n'))
        {
            var parts = raw.Trim().Split((char[]?)null, 2, StringSplitOptions.RemoveEmptyEntries);
            if (parts.Length == 2 && parts[1].TrimStart('*') == file && parts[0].Length == 64) return parts[0].ToLowerInvariant();
        }
        return null;
    }

    /// <summary>Is <paramref name="candidate"/> a later release than <paramref name="current"/>? Anything unreadable counts as no.</summary>
    public static bool IsNewer(string candidate, string current)
    {
        if (Parse(candidate) is not { } a || Parse(current) is not { } b) return false;
        for (int i = 0; i < Math.Max(a.Count, b.Count); i++)
        {
            int x = i < a.Count ? a[i] : 0, y = i < b.Count ? b[i] : 0;
            if (x != y) return x > y;
        }
        return false;
    }
}
