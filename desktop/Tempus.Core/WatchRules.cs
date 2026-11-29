namespace Tempus.Core;

/// <summary>The watched / resume / write thresholds from spec/FORMAT.md.</summary>
public static class WatchRules
{
    public const long MinPositionMs = 30_000;
    /// <summary>Shorter videos (trailers, openings) are only watched or not: no position, no resume.</summary>
    public const long ShortVideoMs = 5 * 60_000;
    /// <summary>Default share of an episode that counts as watched; a per-device setting can change it.</summary>
    public const double WatchedAt = 0.9;

    public static bool ReachedEnd(long pos, long dur, double at = WatchedAt) => dur > 0 && pos >= dur * at;

    /// <summary>A short re-watch of something already watched must not unwatch it.</summary>
    public static bool WatchedAfter(long pos, long dur, bool alreadyWatched, double at = WatchedAt)
        => alreadyWatched || ReachedEnd(pos, dur, at);

    public static bool IsShort(long dur) => dur > 0 && dur < ShortVideoMs;

    /// <summary>
    /// Where VLC's own memory of a finished episode sits: around the end. A jump landing anywhere
    /// else, right after Signum restarted a finished episode, is the user's (spec "Guard window").
    /// </summary>
    public static bool NearEnd(long pos, long dur, double at = WatchedAt) => dur > 0 && pos >= dur * (at - 0.1);

    /// <summary>
    /// Lengths more than 10% apart: likely another cut, or a name that matched the wrong file.
    /// A resume from it is offered, not made (spec "Resume rule").
    /// </summary>
    public static bool DifferentCut(long syncedDur, long playingDur)
        => syncedDur > 0 && playingDur > 0 && Math.Abs(syncedDur - playingDur) > Math.Max(syncedDur, playingDur) / 10;

    /// <summary>
    /// Up to the highest watched share a device can be set to: a device set to 95% leaves an episode at 92%
    /// in progress, and it should carry on from there everywhere.
    /// </summary>
    public const double ResumeUpTo = 0.95;

    public static bool ShouldResume(ProgressRecord? state)
        => state is { Watched: false, Pos: >= MinPositionMs } && !IsShort(state.Dur)
           && (state.Dur == 0 || !ReachedEnd(state.Pos, state.Dur, ResumeUpTo));

    /// <summary>Skip tiny positions and short videos unless the watched flag is what changed. <paramref name="dur"/> 0 = unknown.</summary>
    public static bool WorthWriting(long pos, bool watched, bool previouslyWatched, long dur = 0)
        => watched != previouslyWatched || (pos >= MinPositionMs && !IsShort(dur));
}
