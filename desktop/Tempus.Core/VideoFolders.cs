using System.Text.RegularExpressions;

namespace Tempus.Core;

/// <summary>Which files in the video folders count as videos.</summary>
public static class VideoFolders
{
    private static readonly Regex VideoExt = new(@"\.(mkv|mp4|m4v|avi|mov|webm|wmv|flv|ts|m2ts|mts|mpg|mpeg|ogv|3gp)$",
        RegexOptions.IgnoreCase | RegexOptions.CultureInvariant);

    /// <summary>Every video under a folder, skipping hidden and system ones (.stfolder, $RECYCLE.BIN).</summary>
    public static IEnumerable<string> Walk(string root)
    {
        var pending = new Stack<string>();
        pending.Push(root);
        while (pending.Count > 0)
        {
            string dir = pending.Pop();
            string[] subdirs, files;
            try
            {
                subdirs = Directory.GetDirectories(dir);
                files = Directory.GetFiles(dir);
            }
            catch { continue; } // no access
            foreach (string d in subdirs)
            {
                var name = Path.GetFileName(d);
                if (name.StartsWith('.') || name.StartsWith('$')) continue;
                try { if ((File.GetAttributes(d) & (FileAttributes.Hidden | FileAttributes.System)) != 0) continue; } catch { continue; }
                if (IsProgramFolder(d)) continue;
                pending.Push(d);
            }
            foreach (string f in files)
                if (VideoExt.IsMatch(f) && !Path.GetFileName(f).StartsWith('.')) yield return f;
        }
    }

    /// <summary>
    /// A game or other program (it holds an .exe or .dll): its intro movies and cutscenes aren't shows.
    /// Only checked below the picked folders, so a picked folder is always read.
    /// </summary>
    public static bool IsProgramFolder(string dir)
    {
        try
        {
            return Directory.EnumerateFiles(dir).Any(f => f.EndsWith(".exe", StringComparison.OrdinalIgnoreCase)
                                                      || f.EndsWith(".dll", StringComparison.OrdinalIgnoreCase));
        }
        catch { return false; }
    }

}
