namespace Tempus.Core;

public static class ProgressMerger
{
    /// <summary>
    /// Latest record per key. Feed records in file order (files sorted, lines in
    /// order) so "later line wins" falls out of the >= comparison.
    /// </summary>
    public static Dictionary<string, ProgressRecord> Merge(IEnumerable<ProgressRecord> records)
    {
        var best = new Dictionary<string, ProgressRecord>(StringComparer.Ordinal);
        foreach (var r in records)
        {
            if (!best.TryGetValue(r.Key, out var cur) || Beats(r, cur))
                best[r.Key] = r;
        }
        return best;
    }

    private static bool Beats(ProgressRecord challenger, ProgressRecord current)
    {
        int byTime = challenger.Ts.CompareTo(current.Ts);
        if (byTime != 0) return byTime > 0;
        return string.CompareOrdinal(challenger.Device, current.Device) >= 0;
    }
}
