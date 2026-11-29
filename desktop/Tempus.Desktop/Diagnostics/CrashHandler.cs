using System.Text;
using System.Windows;
using System.Windows.Threading;

namespace Tempus.Desktop.Diagnostics;

/// <summary>Writes a local crash report and says where it is. Nothing leaves the machine.</summary>
public static class CrashHandler
{
    private static bool _handling;

    public static void Install(Application app)
    {
        app.DispatcherUnhandledException += (_, e) =>
        {
            Handle(e.Exception, fatal: false);
            e.Handled = true;
        };
        AppDomain.CurrentDomain.UnhandledException += (_, e) => Handle(e.ExceptionObject as Exception, fatal: true);
        TaskScheduler.UnobservedTaskException += (_, e) =>
        {
            Log.Line($"[task-error] {e.Exception.GetBaseException().Message}");
            e.SetObserved();
        };
    }

    private static void Handle(Exception? ex, bool fatal)
    {
        if (ex == null || _handling) { if (fatal) Environment.Exit(1); return; }
        _handling = true;
        try
        {
            string path = Write(ex);
            Log.Line($"[crash] {ex.GetType().Name}: {ex.Message} -> {path}");
            string msg = Program.AppName + " ran into a problem"
                + (fatal ? " and has to close.\n\n" : ".\n\n")
                + "A report was saved here:\n" + path + "\n\nOpen it now?";
            if (MessageBox.Show(msg, Program.AppName, MessageBoxButton.YesNo, MessageBoxImage.Error) == MessageBoxResult.Yes)
                System.Diagnostics.Process.Start(new System.Diagnostics.ProcessStartInfo(path) { UseShellExecute = true });
        }
        catch { /* never let the crash handler crash */ }
        finally
        {
            if (fatal) Environment.Exit(1);
            _handling = false;
        }
    }

    private static string Write(Exception ex)
    {
        Directory.CreateDirectory(Log.LogDir());
        string path = Path.Combine(Log.LogDir(), $"crash-{DateTime.Now:yyyyMMdd-HHmmss}.log");

        var sb = new StringBuilder();
        sb.AppendLine($"{Program.AppName} crash report - {DateTime.Now}");
        sb.AppendLine($"Version : {typeof(CrashHandler).Assembly.GetName().Version?.ToString(3)}");
        sb.AppendLine($"Windows : {Environment.OSVersion.Version}");
        sb.AppendLine($".NET    : {Environment.Version}");
        sb.AppendLine(Log.ReportContentsNotice);
        sb.AppendLine(new string('-', 72));
        sb.AppendLine(ex.ToString());
        sb.AppendLine();
        sb.AppendLine("Recent activity:");
        foreach (var line in Log.Snapshot()) sb.AppendLine(line);

        File.WriteAllText(path, sb.ToString());
        return path;
    }
}
