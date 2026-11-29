using Tempus.Desktop.Diagnostics;
using Tempus.Desktop.UI;

namespace Tempus.Desktop;

internal static class Program
{
    public const string AppName = "Signum";
    private const string MutexName = "Signum.SingleInstance";
    // ".test" for a debug copy with its own data folder, so it never signals the real one.
    private static string _suffix = "";
    /// <summary>A debug copy with its own data folder: it leaves the real install's registry entries alone.</summary>
    public static bool TestCopy => _suffix.Length > 0;
    public static string ShowEventName => "Signum.Show" + _suffix;
    /// <summary>Set by the installer before it replaces the files: close cleanly, engine included.</summary>
    public static string QuitEventName => "Signum.Quit" + _suffix;
    /// <summary>A second copy started from a folder's right-click leaves the folder in a file and sets this.</summary>
    public static string PlayEventName => "Signum.PlayNext" + _suffix;
    private static string PlayRequestFile => Path.Combine(Settings.AppSettings.DataDir, "play-next.txt");

    /// <summary>The folder a right-click asked for, once.</summary>
    public static string? TakePlayRequest()
    {
        try
        {
            if (!File.Exists(PlayRequestFile)) return null;
            string folder = File.ReadAllText(PlayRequestFile).Trim();
            File.Delete(PlayRequestFile);
            return folder.Length > 0 ? folder : null;
        }
        catch { return null; }
    }

    [System.Runtime.InteropServices.DllImport("user32.dll")]
    private static extern bool AllowSetForegroundWindow(int processId);

    [STAThread]
    private static int Main(string[] args)
    {
        bool devLog = args.Contains("--devlog", StringComparer.OrdinalIgnoreCase)
                      || Environment.GetEnvironmentVariable("TEMPUS_DEVLOG") == "1";
#if DEBUG
        devLog = true;
        // Draws every window with sample data to PNGs and exits; for checking the look without clicking around.
        int r = Array.FindIndex(args, a => a.Equals("--render", StringComparison.OrdinalIgnoreCase));
        if (r >= 0 && r + 1 < args.Length) return RenderHarness.Run(args[r + 1]);
        int rd = Array.FindIndex(args, a => a.Equals("--render-demo", StringComparison.OrdinalIgnoreCase));
        if (rd >= 0 && rd + 1 < args.Length) return RenderDemo.Run(args[rd + 1]);
#endif
        if (devLog) Log.EnableDevLogging();

#if DEBUG
        // A test copy with its own data folder may run beside the real one (its own mutex and signals).
        if (Environment.GetEnvironmentVariable("TEMPUS_DATA_DIR") is { Length: > 0 }) _suffix = ".test";
#endif
        string mutexName = MutexName + _suffix;

        // Switches for the installer; each does its one job and exits.
        if (args.Contains("--quit", StringComparer.OrdinalIgnoreCase))
        {
            // Ask a running copy to exit before files are replaced or removed.
            try { EventWaitHandle.OpenExisting(QuitEventName).Set(); } catch (WaitHandleCannotBeOpenedException) { }
            return 0;
        }
        if (args.Contains("--startup-on", StringComparer.OrdinalIgnoreCase))
        {
            try { Settings.StartupRegistration.SetEnabled(true); } catch { }
            return 0;
        }
        if (args.Contains("--uninstalling", StringComparer.OrdinalIgnoreCase))
        {
            // Leave nothing behind: the startup entry and Windows' notification registration.
            try { Settings.StartupRegistration.SetEnabled(false); } catch { }
            try { Library.FolderMenu.SetEnabled(false); } catch { }
            try { Microsoft.Toolkit.Uwp.Notifications.ToastNotificationManagerCompat.Uninstall(); } catch { }
            return 0;
        }

        // "Play next episode with Signum" from a folder's right-click menu.
        int p = Array.FindIndex(args, a => a.Equals("--play-next", StringComparison.OrdinalIgnoreCase));
        string? playFolder = p >= 0 && p + 1 < args.Length ? Path.TrimEndingDirectorySeparator(args[p + 1].Trim('"')) : null;
        // Send to also offers itself on files: a video sent there means its folder.
        if (playFolder != null && File.Exists(playFolder)) playFolder = Path.GetDirectoryName(playFolder);

        using var mutex = new Mutex(true, mutexName, out bool isNew);
        if (!isNew && playFolder != null)
        {
            // Already running: hand the folder over and let that copy play it.
            try
            {
                Directory.CreateDirectory(Settings.AppSettings.DataDir);
                File.WriteAllText(PlayRequestFile, playFolder);
                AllowSetForegroundWindow(-1);
                EventWaitHandle.OpenExisting(PlayEventName).Set();
            }
            catch { /* first copy still starting up */ }
            return 0;
        }
        if (!isNew)
        {
            // Already running: ask that copy to show its window instead. We were started by the user, so
            // pass on the right to come to the front; without it Windows only flashes the taskbar button.
            AllowSetForegroundWindow(-1);
            try { EventWaitHandle.OpenExisting(ShowEventName).Set(); }
            catch (WaitHandleCannotBeOpenedException) { /* first copy still starting up */ }
            return 0;
        }

        // The Windows startup entry passes --tray so sign-in stays quiet; a manual launch opens the window.
        bool quiet = args.Contains("--tray", StringComparer.OrdinalIgnoreCase) || playFolder != null;
        var app = new App(showOnStartup: !quiet, playNextFolder: playFolder);
        CrashHandler.Install(app);
        return app.Run();
    }
}
