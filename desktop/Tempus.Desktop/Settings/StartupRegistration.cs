using Microsoft.Win32;

namespace Tempus.Desktop.Settings;

/// <summary>
/// Start with Windows via the per-user Run key. Signum never needs elevation, so there's no
/// scheduled task or UAC prompt involved.
/// </summary>
public static class StartupRegistration
{
    private const string RunKey = @"Software\Microsoft\Windows\CurrentVersion\Run";
    private const string ValueName = "Signum";

    private static string Command => $"\"{Environment.ProcessPath}\" --tray";

    public static bool IsEnabled()
    {
        using var key = Registry.CurrentUser.OpenSubKey(RunKey);
        return key?.GetValue(ValueName) is string;
    }

    public static void SetEnabled(bool enabled)
    {
        // A test copy must never take over (or remove) the real install's start-with-Windows entry.
        if (Program.TestCopy) return;
        using var key = Registry.CurrentUser.CreateSubKey(RunKey);
        if (enabled) key.SetValue(ValueName, Command);
        else key.DeleteValue(ValueName, throwOnMissingValue: false);
    }
}
