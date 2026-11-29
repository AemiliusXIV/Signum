using System.Runtime.InteropServices;
using Tempus.Desktop.Diagnostics;

namespace Tempus.Desktop.Library;

/// <summary>
/// Which folders Explorer windows (and tabs) show, from Windows' own list of them (Shell.Application
/// Windows, documented and read-only). Polled every few seconds while the option is on; a folder that
/// wasn't open at the last look raises <see cref="FolderOpened"/>.
/// </summary>
public sealed class ExplorerWatcher
{
    private readonly System.Windows.Threading.DispatcherTimer _timer = new() { Interval = TimeSpan.FromSeconds(3) };
    private HashSet<string> _open = new(StringComparer.OrdinalIgnoreCase);
    private bool _first = true;

    public event Action<string>? FolderOpened;

    public ExplorerWatcher() => _timer.Tick += (_, _) => Look();

    public void Start() => _timer.Start();
    public void Stop() => _timer.Stop();

    private void Look()
    {
        var now = OpenFolders();
        // Folders already open when the option was switched on aren't news.
        if (!_first) foreach (var f in now) if (!_open.Contains(f)) FolderOpened?.Invoke(f);
        _first = false;
        _open = now;
    }

    public static HashSet<string> OpenFolders()
    {
        var found = new HashSet<string>(StringComparer.OrdinalIgnoreCase);
        object? shell = null;
        try
        {
            var type = Type.GetTypeFromProgID("Shell.Application");
            if (type == null) return found;
            shell = Activator.CreateInstance(type);
            dynamic windows = ((dynamic)shell!).Windows();
            foreach (dynamic w in windows)
            {
                try
                {
                    string? path = w.Document?.Folder?.Self?.Path;
                    if (!string.IsNullOrEmpty(path) && Path.IsPathRooted(path) && Directory.Exists(path)) found.Add(path);
                }
                catch { /* a browser window, or one closing */ }
            }
        }
        catch (Exception ex) { Log.Line($"[explorer] couldn't list folder windows: {ex.Message}"); }
        finally { if (shell != null) Marshal.FinalReleaseComObject(shell); }
        return found;
    }
}
