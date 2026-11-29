using System.Windows;
using System.Windows.Controls;

namespace Tempus.Desktop.UI;

/// <summary>
/// Signum's own question and notice boxes, in place of Windows' MessageBox. A risky question gets a red button
/// named after what it does, and Enter means Cancel, so nothing is removed out of habit.
/// </summary>
public static class AskWindow
{
    /// <summary>True when the person pressed the action button. <paramref name="warning"/> is a bold line under the text.</summary>
    public static bool Ask(Window? owner, string title, string message, string action, bool danger = false, string? warning = null)
    {
        var go = new Button { Content = action, Style = (Style)Application.Current.Resources[danger ? "Danger" : "Primary"], Margin = new Thickness(0, 0, 8, 0) };
        var cancel = new Button { Content = "Cancel", IsCancel = true, Padding = new Thickness(18, 8, 18, 8) };
        if (danger) cancel.IsDefault = true; else go.IsDefault = true;
        var w = Build(owner, title, message, warning, go, cancel);
        go.Click += (_, _) => w.DialogResult = true;
        w.Loaded += (_, _) => (danger ? cancel : go).Focus();
        return w.ShowDialog() == true;
    }

    public static void Tell(Window? owner, string title, string message)
    {
        var ok = new Button { Content = "OK", Style = (Style)Application.Current.Resources["Primary"], IsDefault = true, IsCancel = true };
        var w = Build(owner, title, message, null, ok);
        w.ShowDialog();
    }

    /// <summary>The same box, unshown, with a fixed height so the render harness can lay it out.</summary>
    internal static Window ForRender(string title, string message, string action, bool danger, string? warning)
    {
        var go = new Button { Content = action, Style = (Style)Application.Current.Resources[danger ? "Danger" : "Primary"], Margin = new Thickness(0, 0, 8, 0) };
        var w = Build(null, title, message, warning, go, new Button { Content = "Cancel", Padding = new Thickness(18, 8, 18, 8) });
        w.Height = 250;
        return w;
    }

    private static Window Build(Window? owner, string title, string message, string? warning, params Button[] buttons)
    {
        var row = new StackPanel { Orientation = Orientation.Horizontal, HorizontalAlignment = HorizontalAlignment.Right, Margin = new Thickness(0, 20, 0, 0) };
        foreach (var b in buttons) row.Children.Add(b);

        var panel = new StackPanel { Margin = new Thickness(24, 20, 24, 20) };
        panel.Children.Add(new TextBlock { Text = title, FontSize = 18, FontWeight = FontWeights.SemiBold, TextWrapping = TextWrapping.Wrap });
        panel.Children.Add(new TextBlock { Text = message, TextWrapping = TextWrapping.Wrap, Margin = new Thickness(0, 10, 0, 0), LineHeight = 20 });
        if (warning != null)
            panel.Children.Add(new TextBlock { Text = warning, FontWeight = FontWeights.SemiBold, TextWrapping = TextWrapping.Wrap, Margin = new Thickness(0, 12, 0, 0) });
        panel.Children.Add(row);

        var w = new Window
        {
            Title = Program.AppName,
            Content = panel,
            Width = 460,
            SizeToContent = SizeToContent.Height,
            ResizeMode = ResizeMode.NoResize,
            ShowInTaskbar = owner == null,
            Owner = owner is { IsLoaded: true } ? owner : null,
        };
        App.Prepare(w);
        if (w.Owner != null) w.WindowStartupLocation = WindowStartupLocation.CenterOwner;
        return w;
    }
}
