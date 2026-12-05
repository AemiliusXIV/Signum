using Tempus.Core;
using Tempus.Desktop.Diagnostics;
using Tempus.Desktop.Settings;
using Tempus.Desktop.Vlc;

namespace Tempus.Desktop.Tracking;

public enum TrackerState { NotConfigured, VlcUnreachable, VlcAuthFailed, Idle, Watching }

public sealed record TrackerStatus(TrackerState State, string? Title = null, long PosMs = 0, long DurMs = 0);

/// <summary>
/// Polls VLC every couple of seconds, resumes episodes from the synced position,
/// and writes progress records per spec/FORMAT.md ("When to write").
/// Runs on the thread pool; events fire there too, so UI handlers must marshal.
/// </summary>
public sealed class PlaybackTracker : IDisposable
{
    private static readonly TimeSpan PollInterval = TimeSpan.FromSeconds(2);
    private static readonly TimeSpan WriteInterval = TimeSpan.FromSeconds(60);
    private static readonly TimeSpan SeekSettle = TimeSpan.FromSeconds(3);
    private const long JumpThresholdMs = 15_000;
    private const long ResumeToleranceMs = 10_000;
    // VLC saves its spot when it stops; ours every minute, so they can be this far apart.
    private const long VlcMemoryToleranceMs = 75_000;
    private static readonly TimeSpan ResumeGuard = TimeSpan.FromSeconds(10);

    private readonly CancellationTokenSource _cts = new();
    private readonly object _configLock = new();
    private VlcClient? _vlc;
    private ProgressStore? _store;
    private AppSettings _settings = new();

    private Item? _current;
    private int _ignoredPlaylistId = -1;
    private TrackerStatus _status = new(TrackerState.NotConfigured);

    public event Action<TrackerStatus>? StatusChanged;
    /// <summary>Title, position moved to, device it came from, where VLC was before (for Undo).</summary>
    public event Action<string, long, string, long>? Resumed;
    /// <summary>"Ask first": title, position on offer, device it came from.</summary>
    public event Action<string, long, string>? Offered;
    public event Action? ProgressWritten;

    public TrackerStatus Status => _status;

    private sealed class Item
    {
        public required int PlaylistId;
        public required string Key;
        public required string Title;
        public required string Name;
        public string? Hash;
        public long? Size;
        public bool WasWatched;
        public bool WroteWatched;
        public DateTimeOffset? LastSavedTs;
        public long LastPos;
        public long LastDur;
        public long LastWrittenPos = -1;
        public bool WasPlaying;
        public DateTime LastWriteUtc = DateTime.UtcNow;
        public DateTime? WriteAfterUtc;

        // VLC's "continue playback" can land a moment after our first look; until
        // GuardUntilUtc one such jump away from ResumeTarget is undone.
        public long? ResumeTarget;
        public string ResumeFrom = "";
        public DateTime GuardUntilUtc;
        public double WatchedAt = WatchRules.WatchedAt;
        // Where VLC here may remember stopping: this PC's own last save, and where it stood at open.
        public List<long> VlcMemory = [];
    }

    /// <summary>From the notice's buttons (Start over, Undo, Jump): move VLC and stop guarding the resume.</summary>
    public async Task SeekAsync(long posMs)
    {
        VlcClient? vlc;
        lock (_configLock) vlc = _vlc;
        if (_current is { } cur) cur.ResumeTarget = null;
        if (vlc != null) await vlc.SeekAsync(posMs, _cts.Token);
    }

    public void Configure(AppSettings settings)
    {
        lock (_configLock)
        {
            _vlc?.Dispose();
            _settings = settings.Clone();
            if (!settings.IsComplete)
            {
                _vlc = null;
                _store = null;
                return;
            }
            _vlc = new VlcClient(settings.VlcPort, settings.VlcPassword);
            _store = new ProgressStore(settings.ProgressFolder, settings.DeviceId);
        }
    }

    public void Start() => _ = Task.Run(LoopAsync);

    private async Task LoopAsync()
    {
        using var timer = new PeriodicTimer(PollInterval);
        do
        {
            try { await PollAsync(); }
            catch (OperationCanceledException) when (_cts.IsCancellationRequested) { break; } // shutting down
            catch (Exception ex) { Log.Line($"[tracker] poll failed: {ex.Message}"); }
        }
        while (await timer.WaitForNextTickAsync(_cts.Token).ConfigureAwait(false));
    }

    private async Task PollAsync()
    {
        VlcClient? vlc; ProgressStore? store; AppSettings settings;
        lock (_configLock) { vlc = _vlc; store = _store; settings = _settings; }

        if (vlc == null || store == null)
        {
            Publish(new TrackerStatus(TrackerState.NotConfigured));
            return;
        }

        var st = await vlc.GetStatusAsync(_cts.Token);
        if (st.State is VlcState.Unreachable or VlcState.AuthFailed or VlcState.Stopped)
        {
            // VLC reports time 0 once stopped, so flush the last position we saw.
            Flush(store);
            _current = null;
            // VLC numbers its playlist afresh each run: a stream skipped last time says nothing about the next item.
            _ignoredPlaylistId = -1;
            Publish(new TrackerStatus(st.State switch
            {
                VlcState.Unreachable => TrackerState.VlcUnreachable,
                VlcState.AuthFailed => TrackerState.VlcAuthFailed,
                _ => TrackerState.Idle,
            }));
            return;
        }

        bool justOpened = false;
        if (_current?.PlaylistId != st.PlaylistId)
        {
            Flush(store);
            _current = null;
            if (st.PlaylistId != _ignoredPlaylistId)
            {
                _current = await OpenAsync(vlc, store, settings, st);
                justOpened = true;
            }
        }

        var cur = _current;
        if (cur == null)
        {
            Publish(new TrackerStatus(TrackerState.Idle));
            return;
        }

        // `st` predates any resume seek we just sent; start tracking from the next poll.
        if (!justOpened && !await UndoLateVlcResumeAsync(vlc, cur, st)) Track(store, cur, st);
        Publish(new TrackerStatus(TrackerState.Watching, cur.Title, cur.LastPos, cur.LastDur));
    }

    private async Task<Item?> OpenAsync(VlcClient vlc, ProgressStore store, AppSettings settings, VlcStatus st)
    {
        string? path = await vlc.GetLocalPathAsync(st.PlaylistId, _cts.Token);
        if (path == null || !File.Exists(path))
        {
            Log.Line($"[tracker] item {st.PlaylistId} isn't a local file; not tracking it");
            _ignoredPlaylistId = st.PlaylistId;
            return null;
        }

        string? hash = null; long? size = null;
        try
        {
            hash = FileHash.Compute(path);
            size = new FileInfo(path).Length;
        }
        catch (Exception ex) { Log.Line($"[tracker] couldn't hash {Path.GetFileName(path)}: {ex.Message}"); }

        string? key = EpisodeKeys.FromPath(path)
                      ?? EpisodeKeys.FromMetadata(st.ShowName, st.Season, st.Episode)
                      ?? (hash != null ? EpisodeKeys.FromHash(hash) : null);
        if (key == null)
        {
            _ignoredPlaylistId = st.PlaylistId;
            return null;
        }
        // History saved under the old rules' key still belongs to this file (spec "Key moves").
        string? legacy = EpisodeKeys.LegacyFromPath(path)
                         ?? EpisodeKeys.FromMetadata(st.ShowName, st.Season, st.Episode)
                         ?? (hash != null ? EpisodeKeys.FromHash(hash) : null);
        if (legacy != null) store.NoteMove(legacy, key);

        string name = Path.GetFileName(path);
        var item = new Item
        {
            PlaylistId = st.PlaylistId,
            Key = key,
            Name = name,
            Title = EpisodeLabel.From(key, name).Full,
            Hash = hash,
            Size = size,
            LastPos = st.TimeMs,
            LastDur = st.LengthMs,
        };

        // Under the joined name too ("Same show as…"): that's where the other devices' records are.
        var merged = store.LoadMerged();
        if (!merged.TryGetValue(key, out var state)) merged.TryGetValue(store.Keys().Canonical(key), out state);
        // Where VLC opened only counts as its memory when it's somewhere in: at 0:00 it remembers nothing,
        // and a skip near the start right after a restart is the user's.
        item.VlcMemory = st.TimeMs > ResumeToleranceMs ? [st.TimeMs] : [];
        if (store.OwnLatest(key) is { } own) item.VlcMemory.Add(own.Pos);
        item.WasWatched = item.WroteWatched = state?.Watched ?? false;
        item.WatchedAt = Math.Clamp(settings.WatchedAtPercent, 50, 100) / 100.0;
        Log.Line($"[tracker] opened {name} as {key}; synced state: {(state == null ? "none" : $"{state.Pos}ms watched={state.Watched} from {state.Device}")}");

        string mode = settings.Resume;
        if (mode == "off" || state == null) return item;

        // Finished on any device: from the beginning, even if VLC remembers an older spot.
        // Always 0: a hand-marked "watched" keeps whatever position it had.
        long? target = null;
        if (state.Watched && settings.RestartFinished) target = 0;
        // Newest synced position wins, even over VLC's own "continue playback", which
        // only knows where this PC stopped. Within 10 s means VLC already got it right.
        else if (WatchRules.ShouldResume(state)) target = Math.Max(0, state.Pos - settings.RewindSeconds * 1000L);
        if (target is not { } to) return item;

        bool off = Math.Abs(st.TimeMs - (to == 0 ? 0 : state.Pos)) > ResumeToleranceMs
                   || (settings.RewindSeconds > 0 && to > 0 && st.TimeMs > to + 1000);
        if (to > 0 && WatchRules.DifferentCut(state.Dur, st.LengthMs))
        {
            Log.Line($"[tracker] lengths differ ({state.Dur}ms synced, {st.LengthMs}ms here): offering, not jumping");
            mode = "ask";
        }
        if (mode == "ask")
        {
            if (off) Offered?.Invoke(item.Title, to, state.Device);
            return item;
        }
        item.ResumeTarget = to;
        item.ResumeFrom = state.Device;
        item.GuardUntilUtc = DateTime.UtcNow + ResumeGuard;
        if (off)
        {
            await vlc.SeekAsync(to, _cts.Token);
            long before = st.TimeMs;
            item.LastPos = item.LastWrittenPos = to;
            Log.Line($"[tracker] moved {name} to {to}ms (from {state.Device})");
            Resumed?.Invoke(item.Title, to, state.Device, before);
        }
        return item;
    }

    /** True when VLC jumped to its own remembered spot just after opening and we moved it back. */
    private async Task<bool> UndoLateVlcResumeAsync(VlcClient vlc, Item cur, VlcStatus st)
    {
        if (cur.ResumeTarget is not { } target) return false;
        if (DateTime.UtcNow >= cur.GuardUntilUtc)
        {
            cur.ResumeTarget = null;
            return false;
        }
        if (Math.Abs(st.TimeMs - cur.LastPos) <= JumpThresholdMs || Math.Abs(st.TimeMs - target) <= ResumeToleranceMs)
            return false;
        // VLC's own late jump lands where VLC here stopped last or opened (or, after restarting a finished
        // episode, near the end, where finished episodes stop). A skip anywhere else in those seconds is the user's.
        long dur = st.LengthMs > 0 ? st.LengthMs : cur.LastDur;
        if (!(target == 0 && WatchRules.NearEnd(st.TimeMs, dur, cur.WatchedAt)) &&
            !cur.VlcMemory.Any(m => Math.Abs(st.TimeMs - m) <= VlcMemoryToleranceMs))
        {
            cur.ResumeTarget = null;
            return false;
        }

        // Once only: a second jump in these seconds is the user's.
        cur.ResumeTarget = null;
        await vlc.SeekAsync(target, _cts.Token);
        Log.Line($"[tracker] VLC jumped to its own spot {st.TimeMs}ms; back to {target}ms");
        long before = st.TimeMs;
        cur.LastPos = cur.LastWrittenPos = target;
        cur.WriteAfterUtc = null;
        Resumed?.Invoke(cur.Title, target, cur.ResumeFrom, before);
        return true;
    }

    private void Track(ProgressStore store, Item cur, VlcStatus st)
    {
        var now = DateTime.UtcNow;
        bool playing = st.State == VlcState.Playing;

        if (Math.Abs(st.TimeMs - cur.LastPos) > JumpThresholdMs)
            cur.WriteAfterUtc = now + SeekSettle; // let a scrub settle before saving

        bool pausedNow = cur.WasPlaying && !playing;
        cur.LastPos = st.TimeMs;
        if (st.LengthMs > 0) cur.LastDur = st.LengthMs;
        cur.WasPlaying = playing;

        bool due =
            pausedNow
            || (!cur.WroteWatched && WatchRules.ReachedEnd(cur.LastPos, cur.LastDur, cur.WatchedAt))
            || (playing && now - cur.LastWriteUtc >= WriteInterval)
            || (cur.WriteAfterUtc is { } after && now >= after);

        if (due) Write(store, cur);
    }

    private void Flush(ProgressStore store)
    {
        if (_current is { } cur && cur.LastPos != cur.LastWrittenPos) Write(store, cur);
    }

    private void Write(ProgressStore store, Item cur)
    {
        cur.WriteAfterUtc = null;
        cur.LastWriteUtc = DateTime.UtcNow;
        if (cur.LastPos == cur.LastWrittenPos) return;

        // Marked watched (or not) in Shows while this plays, or on another device: newer than our own last
        // save, so that mark is where this one starts from.
        try
        {
            if (store.LoadMerged().TryGetValue(cur.Key, out var latest) && (cur.LastSavedTs is not { } mine || latest.Ts > mine))
                cur.WroteWatched = latest.Watched;
        }
        catch (Exception ex) { Log.Line($"[tracker] couldn't read the newest state: {ex.Message}"); }
        // Watched once in this session stays watched: skipping back over the credits doesn't unwatch it.
        bool watched = WatchRules.WatchedAfter(cur.LastPos, cur.LastDur, cur.WroteWatched, cur.WatchedAt);
        if (!WatchRules.WorthWriting(cur.LastPos, watched, cur.WroteWatched, cur.LastDur)) return;

        try
        {
            var now = DateTimeOffset.UtcNow;
            store.Append(new ProgressRecord(cur.Key, cur.LastPos, cur.LastDur, watched, now,
                store.DeviceId, cur.Hash, cur.Size, cur.Name));
            cur.LastSavedTs = now;
            cur.LastWrittenPos = cur.LastPos;
            cur.WroteWatched |= watched;
            Log.Line($"[tracker] saved {cur.Name} at {cur.LastPos}ms watched={watched}");
            ProgressWritten?.Invoke();
        }
        catch (Exception ex)
        {
            Log.Line($"[tracker] couldn't write progress: {ex.Message}");
        }
    }

    private void Publish(TrackerStatus status)
    {
        if (status == _status) return;
        if (status.State != _status.State) Log.Line($"[tracker] state {_status.State} -> {status.State}");
        _status = status;
        StatusChanged?.Invoke(status);
    }

    /// <summary>Save the position being watched right now; a local file write, nothing on the network.</summary>
    public void SaveNow()
    {
        lock (_configLock)
            if (_store != null) Flush(_store);
    }

    public void Dispose()
    {
        _cts.Cancel();
        // Last chance to save where we were.
        lock (_configLock)
        {
            if (_store != null) Flush(_store);
            _vlc?.Dispose();
        }
        _cts.Dispose();
    }
}
