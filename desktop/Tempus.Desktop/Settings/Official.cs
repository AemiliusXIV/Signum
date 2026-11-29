namespace Tempus.Desktop.Settings;

/// <summary>Where genuine copies come from. One place, so the notice and links never disagree.</summary>
public static class Official
{
    public const string Owner = "AemiliusXIV";
    public const string Repo = "Signum";
    public const string ProjectPage = "https://github.com/" + Owner + "/" + Repo;
    public const string ReleasesPage = ProjectPage + "/releases/latest";
    public const string SyncthingPage = "https://syncthing.net/downloads/";

    public const string NoticeTitle = "Please read this first";
    public const string NoticeSubtitle = "Make sure you have a genuine copy";
    public const string NoticeBody =
        "Signum is free. It will never cost money.\n\n" +
        "If you paid for it, or downloaded it from anywhere other than the official page below, " +
        "you don't have a genuine copy. A build from another source could contain malware or quietly " +
        "track what you watch. Please stop and get it from the official page instead.\n\n" +
        "The only official download is:";

    public static void Open(string url)
    {
        try { System.Diagnostics.Process.Start(new System.Diagnostics.ProcessStartInfo(url) { UseShellExecute = true }); }
        catch { /* no browser registered; nothing useful to do */ }
    }
}
