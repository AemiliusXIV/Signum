using System.Diagnostics;
using System.Globalization;
using Microsoft.Win32;
using Tempus.Desktop.Diagnostics;

namespace Tempus.Desktop.Library;

/// <summary>Opens a file in VLC. The tracker takes it from there, as for any file opened in VLC.</summary>
public static class Player
{
    /// <summary>vlc.exe from VLC's own registry entry, else the usual install folders.</summary>
    public static string? FindVlc()
    {
        foreach (var view in new[] { RegistryView.Registry64, RegistryView.Registry32 })
        {
            try
            {
                using var hk = RegistryKey.OpenBaseKey(RegistryHive.LocalMachine, view);
                using var key = hk.OpenSubKey(@"SOFTWARE\VideoLAN\VLC");
                if (key?.GetValue(null) is string exe && File.Exists(exe)) return exe;
                if (key?.GetValue("InstallDir") is string dir && File.Exists(Path.Combine(dir, "vlc.exe"))) return Path.Combine(dir, "vlc.exe");
            }
            catch { /* not there in this view */ }
        }
        foreach (var pf in new[] { Environment.SpecialFolder.ProgramFiles, Environment.SpecialFolder.ProgramFilesX86 })
        {
            string exe = Path.Combine(Environment.GetFolderPath(pf), "VideoLAN", "VLC", "vlc.exe");
            if (File.Exists(exe)) return exe;
        }
        return null;
    }

    /// <summary>
    /// Plays <paramref name="file"/> in VLC's open window (or a new one), starting at <paramref name="startMs"/>
    /// when given so there's no visible jump. False when VLC can't be found or started.
    /// </summary>
    public static bool Play(string file, long? startMs = null)
    {
        string? vlc = FindVlc();
        if (vlc == null)
        {
            Log.Line("[play] VLC not found");
            return false;
        }
        try
        {
            var psi = new ProcessStartInfo(vlc) { UseShellExecute = false };
            psi.ArgumentList.Add("--one-instance");
            psi.ArgumentList.Add(file);
            if (startMs is > 0) psi.ArgumentList.Add(":start-time=" + (startMs.Value / 1000).ToString(CultureInfo.InvariantCulture));
            Process.Start(psi);
            Log.Line($"[play] {Path.GetFileName(file)}" + (startMs is > 0 ? $" from {startMs / 1000}s" : ""));
            return true;
        }
        catch (Exception ex)
        {
            Log.Line($"[play] couldn't start VLC: {ex.Message}");
            return false;
        }
    }
}
