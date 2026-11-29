using System.Windows;
using System.Windows.Controls;
using Tempus.Core;

namespace Tempus.Desktop.UI;

/// <summary>An episode has several copies on this PC (720p and 1080p, say): which one to play. Asked once; remembered.</summary>
public static class ChooseFileWindow
{
    public static VideoFile? Ask(Window? owner, string episode, List<VideoFile> choices)
    {
        VideoFile? picked = null;
        var list = new ListBox { MinHeight = 120, MaxHeight = 280, Margin = new Thickness(0, 12, 0, 12) };
        foreach (var f in choices)
            list.Items.Add(new ListBoxItem { Content = $"{f.Name}   ({f.Size / 1_000_000:N0} MB)", ToolTip = f.FullPath, Tag = f });
        list.SelectedIndex = 0;

        var play = new Button { Content = "Play this one", Style = (Style)Application.Current.Resources["Primary"], Margin = new Thickness(0, 0, 8, 0), IsDefault = true };
        var cancel = new Button { Content = "Cancel", IsCancel = true };
        var buttons = new StackPanel { Orientation = Orientation.Horizontal, HorizontalAlignment = HorizontalAlignment.Right };
        buttons.Children.Add(play);
        buttons.Children.Add(cancel);

        var panel = new StackPanel { Margin = new Thickness(20) };
        panel.Children.Add(new TextBlock { Text = $"{episode} is on this PC more than once", FontSize = 16, FontWeight = FontWeights.SemiBold });
        panel.Children.Add(new TextBlock
        {
            Text = "Pick the copy to play. Signum remembers it for this episode.",
            TextWrapping = TextWrapping.Wrap, Margin = new Thickness(0, 6, 0, 0), Foreground = (System.Windows.Media.Brush)Application.Current.Resources["Dim"],
        });
        panel.Children.Add(list);
        panel.Children.Add(buttons);

        var w = new Window
        {
            Title = "Which copy?",
            Content = panel,
            Width = 560,
            SizeToContent = SizeToContent.Height,
            ResizeMode = ResizeMode.NoResize,
            WindowStartupLocation = owner != null ? WindowStartupLocation.CenterOwner : WindowStartupLocation.CenterScreen,
            Owner = owner,
        };
        App.Prepare(w);
        play.Click += (_, _) => { picked = (list.SelectedItem as ListBoxItem)?.Tag as VideoFile; w.DialogResult = true; };
        list.MouseDoubleClick += (_, _) => { picked = (list.SelectedItem as ListBoxItem)?.Tag as VideoFile; w.DialogResult = true; };
        return w.ShowDialog() == true ? picked : null;
    }
}
