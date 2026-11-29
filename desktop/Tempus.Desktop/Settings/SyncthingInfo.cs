using System.Diagnostics;
using System.Xml.Linq;

namespace Tempus.Desktop.Settings;

/// <summary>
/// What we can learn about a local Syncthing without its API key: is it here, and
/// which folders does it share. Read-only; Signum never changes Syncthing.
/// </summary>
public static class SyncthingInfo
{
    public sealed record Folder(string Label, string Path)
    {
        public override string ToString() => $"{Label}  ({Path})";
    }

    private static string ConfigPath => System.IO.Path.Combine(
        Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData), "Syncthing", "config.xml");

    public static bool IsInstalled() => File.Exists(ConfigPath) || IsRunning();

    public static bool IsRunning()
    {
        try { return Process.GetProcessesByName("syncthing").Length > 0; }
        catch { return false; }
    }

    public static IReadOnlyList<Folder> Folders()
    {
        try
        {
            if (!File.Exists(ConfigPath)) return [];
            var doc = XDocument.Load(ConfigPath);
            return doc.Root?.Elements("folder")
                .Select(f => new Folder(
                    (string?)f.Attribute("label") is { Length: > 0 } l ? l : (string?)f.Attribute("id") ?? "folder",
                    ExpandHome((string?)f.Attribute("path") ?? "")))
                .Where(f => f.Path.Length > 0)
                .ToList() ?? [];
        }
        catch { return []; }
    }

    private static string ExpandHome(string path) =>
        path.StartsWith('~') ? System.IO.Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.UserProfile), path[1..].TrimStart('\\', '/')) : path;
}
