using System.Runtime.InteropServices;
using Microsoft.Win32;

namespace Tempus.Desktop.Library;

/// <summary>
/// "Play next episode with Signum" for a folder, in two places:
/// the classic right-click menu (plain per-user registry verbs, on a folder and on the empty space inside one;
/// on Windows 11 they're under Shift + right-click, or "Show more options" when that's turned on), and
/// Send to, which Windows 11's own menu keeps showing. Neither needs an Explorer add-on or admin rights.
/// </summary>
public static class FolderMenu
{
    private const string Verb = "Signum.PlayNext";
    private const string Label = "Play next episode with Signum";
    private static readonly (string Key, string Arg)[] Places =
    [
        (@"Software\Classes\Directory\shell\" + Verb, "%1"),
        (@"Software\Classes\Directory\Background\shell\" + Verb, "%V"),
    ];

    private static string SendToLink => Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.SendTo), Label + ".lnk");

    /// <summary>Both entries on or off. Each is tried on its own, so one failing doesn't cost the other.</summary>
    public static void SetEnabled(bool on)
    {
        Exception? failed = null;
        try { SetVerbs(on); } catch (Exception ex) { failed = ex; }
        try
        {
            if (on) WriteSendTo();
            else File.Delete(SendToLink);
        }
        catch (Exception ex) { failed ??= ex; }
        if (failed != null) throw failed;
    }

    /// <summary>
    /// Read back after switching on: which entries really are there and point at this Signum.
    /// Null when both are; otherwise what's missing, for Settings and Report a problem.
    /// </summary>
    public static string? Problem()
    {
        string exe = Environment.ProcessPath ?? "";
        var missing = new List<string>();
        bool verbsOk = Places.All(p =>
        {
            using var cmd = Registry.CurrentUser.OpenSubKey(p.Key + @"\command");
            return cmd?.GetValue(null) is string v && v.Contains(exe, StringComparison.OrdinalIgnoreCase);
        });
        if (!verbsOk) missing.Add("the right-click entry");
        if (!File.Exists(SendToLink)) missing.Add("the Send to entry");
        return missing.Count == 0 ? null : string.Join(" and ", missing);
    }

    private static void SetVerbs(bool on)
    {
        foreach (var (key, arg) in Places)
        {
            if (!on)
            {
                Registry.CurrentUser.DeleteSubKeyTree(key, throwOnMissingSubKey: false);
                continue;
            }
            string exe = Environment.ProcessPath ?? throw new InvalidOperationException("no exe path");
            using var k = Registry.CurrentUser.CreateSubKey(key);
            k.SetValue(null, Label);
            k.SetValue("Icon", $"\"{exe}\",0");
            using var cmd = k.CreateSubKey("command");
            cmd.SetValue(null, $"\"{exe}\" --play-next \"{arg}\"");
        }
    }

    /// <summary>Send to adds the chosen folder (or folders) after the arguments; Signum takes the first.</summary>
    private static void WriteSendTo()
    {
        string exe = Environment.ProcessPath ?? throw new InvalidOperationException("no exe path");
        var type = Type.GetTypeFromProgID("WScript.Shell") ?? throw new InvalidOperationException("no shell link support");
        dynamic shell = Activator.CreateInstance(type)!;
        try
        {
            dynamic link = shell.CreateShortcut(SendToLink);
            try
            {
                link.TargetPath = exe;
                link.Arguments = "--play-next";
                link.IconLocation = exe + ",0";
                link.Description = "Plays the next episode of the show in this folder, from where you stopped.";
                link.Save();
            }
            finally { Marshal.FinalReleaseComObject(link); }
        }
        finally { Marshal.FinalReleaseComObject(shell); }
    }
}
