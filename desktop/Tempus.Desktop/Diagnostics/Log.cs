namespace Tempus.Desktop.Diagnostics;

/// <summary>
/// Rolling in-memory log, mirrored to a file only with --devlog / TEMPUS_DEVLOG=1
/// (or a DEBUG build). Crash reports include the recent lines.
/// </summary>
public static class Log
{
    private const int Capacity = 1000;

    private static readonly LinkedList<string> _buffer = new();
    private static readonly object _lock = new();
    private static string? _devFile;

    public const string ReportContentsNotice =
        "The report lists what Signum did recently: file names of videos VLC played, "
        + "positions it saved or resumed, and the sync folder it used. Nothing else is recorded.";

    public static string LogDir() => Path.Combine(Settings.AppSettings.DataDir, "logs");

    public static IReadOnlyList<string> Snapshot()
    {
        lock (_lock) return _buffer.ToList();
    }

    public static void EnableDevLogging()
    {
        lock (_lock)
        {
            if (_devFile != null) return;
            Directory.CreateDirectory(LogDir());
            _devFile = Path.Combine(LogDir(), $"dev-{DateTime.Now:yyyyMMdd-HHmmss}.log");
        }
        Line("[log] dev logging enabled");
    }

    public static void Line(string msg)
    {
        string entry = $"{DateTime.Now:HH:mm:ss.fff}  {msg}";
        lock (_lock)
        {
            _buffer.AddLast(entry);
            while (_buffer.Count > Capacity) _buffer.RemoveFirst();
            if (_devFile != null)
            {
                try { File.AppendAllText(_devFile, entry + Environment.NewLine); } catch { /* best effort */ }
            }
        }
        System.Diagnostics.Debug.WriteLine(entry);
    }
}
