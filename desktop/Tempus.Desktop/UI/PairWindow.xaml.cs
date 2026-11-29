using Tempus.Desktop.Diagnostics;
using System.IO;
using System.Windows;
using System.Windows.Controls;
using System.Windows.Media;
using System.Windows.Media.Imaging;
using System.Windows.Shapes;
using QRCoder;
using Tempus.Core;
using Tempus.Desktop.Sync;

namespace Tempus.Desktop.UI;

/// <summary>
/// This PC's pairing QR code; when a device scans it, the six digits to compare and Yes/No;
/// the paired devices with green (connected) and red (not right now) dots. The engine belongs
/// to the tray and keeps running when this closes.
/// </summary>
public partial class PairWindow : Window
{
    private readonly EngineHost _engine;
    private readonly string _name;
    // New every time this window shows a code: the digits differ each pairing.
    private readonly string _session = Pairing.NewSession();
    private readonly System.Windows.Threading.DispatcherTimer _poll = new() { Interval = TimeSpan.FromSeconds(1) };
    private (string Id, string Name)? _pending;
    // Said yes to, not connected yet: shown with a moving bar until it is.
    private (string Id, string Name, DateTime Since)? _joining;
    private bool _qrShown;
    private string _shownDevices = "";

    public PairWindow(EngineHost engine, string deviceName)
    {
        _engine = engine;
        _name = deviceName;
        InitializeComponent();
        App.Prepare(this);
        Yes.Click += async (_, _) => await AnswerAsync(true);
        No.Click += async (_, _) => await AnswerAsync(false);
        CloseButton.Click += (_, _) => Close();
        _poll.Tick += async (_, _) => await RefreshAsync();
        Loaded += async (_, _) => { _poll.Start(); await RefreshAsync(); };
        Closed += (_, _) => _poll.Stop();
    }

#if DEBUG
    /// <summary>The demo pictures: a made-up code and paired devices, without a running engine.</summary>
    internal void ShowForRender(Pairing.Invite invite, IReadOnlyList<EngineHost.Device> devices)
    {
        Qr.Source = QrImage(invite);
        Status.Text = $"This PC: {invite.Name}";
        FillDevices(Devices, devices);
    }
#endif

    /// <summary>The QR code as a picture for any invite; also used by the first-run window.</summary>
    public static BitmapImage QrImage(Pairing.Invite invite)
    {
        using var gen = new QRCodeGenerator();
        using var data = gen.CreateQrCode(Pairing.Encode(invite), QRCodeGenerator.ECCLevel.M);
        var png = new PngByteQRCode(data).GetGraphic(8);
        var img = new BitmapImage();
        img.BeginInit();
        img.CacheOption = BitmapCacheOption.OnLoad;
        img.StreamSource = new MemoryStream(png);
        img.EndInit();
        img.Freeze();
        return img;
    }

    private async Task RefreshAsync()
    {
        if (!_engine.Running) { Status.Text = "Sync is starting…"; return; }
        if (!_qrShown)
        {
            Qr.Source = QrImage(_engine.Invite(_name, _session));
            _qrShown = true;
            Status.Text = $"This PC: {_name}";
        }
        try
        {
            if (_pending == null)
            {
                var p = (await _engine.PendingAsync()).FirstOrDefault();
                if (p.Id != null)
                {
                    _pending = p;
                    ConfirmText.Text = $"Pair with \"{p.Name}\"? Check that it shows the same code:";
                    Code.Text = Pairing.ConfirmationCode(_engine.DeviceId, p.Id, _session);
                    Message.Text = "";
                    Confirm.Visibility = Visibility.Visible;
                }
            }
            var devices = await _engine.DevicesAsync();
            if (_joining is { } j)
            {
                if (devices.Any(d => d.Id == j.Id && d.Connected))
                {
                    _joining = null;
                    Working.Visibility = Visibility.Collapsed;
                    Message.Text = $"Paired with {j.Name} ✓ Your progress syncs from now on.";
                }
                else if (DateTime.UtcNow - j.Since > TimeSpan.FromMinutes(1))
                    Message.Text = $"Still connecting to {j.Name}. Both devices need to be on: on the same Wi-Fi, or each with its own internet connection. Signum keeps trying.";
            }
            ShowDevices(devices);
        }
        catch { /* engine busy or restarting; next tick */ }
    }

    private async Task AnswerAsync(bool accept)
    {
        if (_pending is not { } p) return;
        Confirm.Visibility = Visibility.Collapsed;
        _pending = null;
        try
        {
            if (accept) await _engine.AcceptAsync(p.Id, p.Name);
            else await _engine.RejectAsync(p.Id);
            if (accept)
            {
                _joining = (p.Id, p.Name, DateTime.UtcNow);
                Working.Visibility = Visibility.Visible;
                Message.Text = $"Connecting to {p.Name}…";
            }
            else Message.Text = "Not paired. Nothing was shared with that device.";
        }
        catch (Exception ex)
        {
            Log.Line($"[pair] answer failed: {ex.Message}");
            Message.Text = "That didn't go through. Give it a moment and try again.";
        }
        await RefreshAsync();
    }

    /// <summary>One row per device; rebuilt only when something changed.</summary>
    /// <param name="onRemove">When given, each row gets a Remove link.</param>
    public static void FillDevices(Panel panel, IReadOnlyList<EngineHost.Device> devices, Action<EngineHost.Device>? onRemove = null)
    {
        panel.Children.Clear();
        if (devices.Count == 0)
        {
            panel.Children.Add(new TextBlock { Text = "Not paired with anything yet.", Foreground = (Brush)Application.Current.Resources["Dim"] });
            return;
        }
        foreach (var d in devices)
        {
            var row = new StackPanel { Orientation = Orientation.Horizontal, Margin = new Thickness(0, 3, 0, 3) };
            row.Children.Add(new Ellipse
            {
                Width = 9, Height = 9, VerticalAlignment = VerticalAlignment.Center,
                Fill = (Brush)Application.Current.Resources[d.Connected ? "Connected" : "Problem"],
            });
            row.Children.Add(new TextBlock { Text = d.Name.Length > 0 ? d.Name : d.Id[..7], Margin = new Thickness(10, 0, 0, 0), FontFamily = Brand.Mono });
            row.Children.Add(new TextBlock
            {
                Text = d.Connected ? "  ·  connected" : "  ·  not connected right now",
                Foreground = (Brush)Application.Current.Resources["Dim"],
            });
            if (onRemove != null)
            {
                var remove = new Button { Content = "Remove…", Style = (Style)Application.Current.Resources["Link"], Margin = new Thickness(14, 0, 0, 0), VerticalAlignment = VerticalAlignment.Center };
                remove.Click += (_, _) => onRemove(d);
                row.Children.Add(remove);
            }
            panel.Children.Add(row);
        }
    }

    private void ShowDevices(IReadOnlyList<EngineHost.Device> devices)
    {
        string key = string.Join("|", devices.Select(d => $"{d.Id}:{d.Name}:{d.Connected}"));
        if (key == _shownDevices) return;
        _shownDevices = key;
        FillDevices(Devices, devices, RemoveAsync);
    }

    private async void RemoveAsync(EngineHost.Device d)
    {
        string name = d.Name.Length > 0 ? d.Name : d.Id[..7];
        if (!AskWindow.Ask(this, $"Remove {name}?",
                $"{name} stops syncing with all your devices. Its watch history stays. To use it with Signum again, pair it once more.",
                $"Remove {name}", danger: true))
            return;
        try
        {
            await _engine.RemoveAsync(d.Id);
            Message.Text = $"Removed {name}.";
        }
        catch (Exception ex)
        {
            Log.Line($"[pair] remove failed: {ex.Message}");
            Message.Text = "That didn't go through. Give it a moment and try again.";
        }
        _shownDevices = "";
        await RefreshAsync();
    }
}
