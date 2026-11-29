using System.Globalization;
using Microsoft.Toolkit.Uwp.Notifications;
using Tempus.Desktop.Diagnostics;
using Tempus.Desktop.Settings;

namespace Tempus.Desktop.UI;

/// <summary>
/// Windows notifications, the same wording and buttons as the phone's: "Resumed at 18:33
/// (from tablet)" with Start over / Undo, and the "Ask first" offer with Jump to.
/// </summary>
public static class Notices
{
    // The tray host wires these up; notification buttons call them (Seek: Start over / Undo / Jump,
    // Open: the notification itself, PlayFolder: Play on the Explorer card).
    public static Action<long>? Seek;
    public static Action? Open;
    public static Action<string>? Later;
    public static Action? UpdateNow;
    public static Action<string>? PlayFolder;

    static Notices()
    {
        try
        {
            ToastNotificationManagerCompat.OnActivated += e =>
            {
                var a = ToastArguments.Parse(e.Argument);
                if (a.TryGetValue("seek", out string? v) && long.TryParse(v, NumberStyles.Integer, CultureInfo.InvariantCulture, out long pos)) Seek?.Invoke(pos);
                else if (a.TryGetValue("later", out string? later)) Later?.Invoke(later);
                else if (a.Contains("updatenow")) UpdateNow?.Invoke();
                else if (a.TryGetValue("playfolder", out string? folder)) PlayFolder?.Invoke(folder);
                else if (a.TryGetValue("url", out string? url) && url.StartsWith("https://github.com/", StringComparison.Ordinal)) Official.Open(url);
                else Open?.Invoke();
            };
        }
        catch (Exception ex) { Log.Line($"[notice] toasts unavailable: {ex.Message}"); }
    }

    public static void Resumed(AppSettings s, string title, long pos, string device, long before)
    {
        if (!s.NotifyOnResume) return;
        if (s.NotifyOnlyFromOtherDevices && device == s.DeviceId) return;
        string from = device == s.DeviceId ? "" : $" (from {device})";
        string head = pos == 0 ? $"Started from the beginning{from}" : $"Resumed at {TrayHost.Clock(pos)}{from}";
        Show(b => b.AddText(head).AddText(title)
            .AddButton(new ToastButton().SetContent("Start over").AddArgument("seek", "0").SetBackgroundActivation())
            .AddButton(new ToastButton().SetContent("Undo").AddArgument("seek", before.ToString(CultureInfo.InvariantCulture)).SetBackgroundActivation()));
    }

    /// <summary>"Ask first": VLC stays put until the button is pressed.</summary>
    public static void Offer(AppSettings s, string title, long pos, string device)
    {
        string from = device == s.DeviceId ? "" : $" (from {device})";
        string head = pos == 0 ? $"Start from the beginning{from}?" : $"Pick up at {TrayHost.Clock(pos)}{from}?";
        string button = pos == 0 ? "Start from the beginning" : $"Jump to {TrayHost.Clock(pos)}";
        Show(b => b.AddText(head).AddText(title)
            .AddButton(new ToastButton().SetContent(button).AddArgument("seek", pos.ToString(CultureInfo.InvariantCulture)).SetBackgroundActivation()));
    }

    public static void UpdateAvailable(Updates.Release r) => Show(b => b
        .AddText($"Version {r.Version} is out").AddText($"You have {Updates.Installed}.")
        .AddButton(Updates.CanInstall(r)
            ? new ToastButton().SetContent("Update now").AddArgument("updatenow", "1").SetBackgroundActivation()
            : new ToastButton().SetContent("Get it").AddArgument("url", r.Url).SetBackgroundActivation())
        .AddButton(new ToastButton().SetContent("Later").AddArgument("later", r.Version).SetBackgroundActivation()));

    /// <summary>The Explorer card: a show's folder was opened; Play starts its next episode.</summary>
    public static void ShowCard(string show, string text, string folder) => Show(b => b
        .AddText(show).AddText(text)
        .AddButton(new ToastButton().SetContent("Play").AddArgument("playfolder", folder).SetBackgroundActivation()));

    public static void Plain(string title, string text) => Show(b => b.AddText(title).AddText(text));

    private static void Show(Action<ToastContentBuilder> build)
    {
        try
        {
            var b = new ToastContentBuilder().AddArgument("open", "1");
            build(b);
            b.Show(t => t.ExpirationTime = DateTimeOffset.Now.AddMinutes(2));
        }
        catch (Exception ex) { Log.Line($"[notice] couldn't show: {ex.Message}"); }
    }
}
