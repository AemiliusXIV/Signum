using System.Windows;

namespace Tempus.Desktop.UI;

/// <summary>The WPF application: a tray app first, with windows opened from it.</summary>
public sealed class App : Application
{
    private readonly bool _showOnStartup;
    private readonly string? _playNextFolder;
    private TrayHost? _host;

    public App(bool showOnStartup, string? playNextFolder = null)
    {
        _showOnStartup = showOnStartup;
        _playNextFolder = playNextFolder;
        ShutdownMode = ShutdownMode.OnExplicitShutdown;
        Resources.MergedDictionaries.Add(new ResourceDictionary { Source = new Uri("pack://application:,,,/Signum;component/UI/Styles.xaml") });
    }

    protected override void OnStartup(StartupEventArgs e)
    {
        base.OnStartup(e);
        _host = new TrayHost(this, _showOnStartup, _playNextFolder);
    }

    // WPF answers Windows' "can you end?" with yes and shuts down right after; this runs just before.
    protected override void OnSessionEnding(SessionEndingCancelEventArgs e)
    {
        _host?.EndSession();
        base.OnSessionEnding(e);
    }

    protected override void OnExit(ExitEventArgs e)
    {
        _host?.Dispose();
        base.OnExit(e);
    }

    /// <summary>Every Signum window: the brand fonts and the app icon, ready before it shows.</summary>
    public static void Prepare(Window w)
    {
        w.FontFamily = Brand.Sans;
        // A test copy (its own data folder) says so in every title bar, so it's never taken for the real one.
        if (Program.TestCopy && !w.Title.Contains("test copy", StringComparison.Ordinal)) w.Title += " (test copy)";
        w.Icon = System.Windows.Media.Imaging.BitmapFrame.Create(new Uri("pack://application:,,,/Signum;component/Assets/app.ico"));
        w.WindowStartupLocation = WindowStartupLocation.CenterScreen;
    }
}
