using System.Globalization;
using System.Windows;
using System.Windows.Media;
using Tempus.Core;
using Tempus.Desktop.Diagnostics;
using Tempus.Desktop.Library;
using Tempus.Desktop.Tracking;

using K = Tempus.Core.Shelf.Kind;

namespace Tempus.Desktop.UI;

/// <summary>
/// Shows on the left, the open show's title-card band and episodes on the right. Built from this
/// PC's video folders and the merged progress of every device, refreshed when files arrive.
/// </summary>
public partial class ShowsWindow : Window
{
    private readonly TrayHost _host;
    private List<ShowItem> _all = [];

    public ShowsWindow(TrayHost host)
    {
        _host = host;
        InitializeComponent();
        if (Program.TestCopy) TestCopyBadge.Visibility = Visibility.Visible;
        App.Prepare(this);
        Search.TextChanged += (_, _) => { SearchHint.Visibility = Search.Text.Length == 0 ? Visibility.Visible : Visibility.Collapsed; Filter(); };
        SortRecent.IsChecked = _host.Settings.SortRecent;
        SortRecent.Click += (_, _) => { _host.RememberSort(SortRecent.IsChecked == true); Filter(); };
        foreach (var f in new[] { FilterAll, FilterProgress, FilterNew, FilterDone, FilterFav }) f.Checked += (_, _) => Filter();
        ShowFavourite.Click += (_, _) => { if (ShowList.SelectedItem is ShowItem s) ToggleFavourite(s); };
        FavButton.Click += (_, _) => { if (ShowList.SelectedItem is ShowItem s) ToggleFavourite(s); };
        ShowList.SelectionChanged += (_, _) => ShowSelected();
        SectionBar.SelectionChanged += (_, _) =>
        {
            if (_filling || ShowList.SelectedItem is not ShowItem s || SectionBar.SelectedItem is not SectionChip c) return;
            _sectionFor[s.Group] = c.Name;
            ShowChip(s, c);
        };
        MarkWatched.Click += (_, _) => Mark(true);
        MarkUpTo.Click += (_, _) => { if (UpToHere() is { Count: > 0 } eps) Mark(eps, true); };
        MarkUnwatched.Click += (_, _) => Mark(Episodes.SelectedItems.Cast<EpisodeItem>().ToList(), false, $"these {Episodes.SelectedItems.Count} episodes");
        ForgetEpisodes.Click += (_, _) => Forget(Episodes.SelectedItems.Cast<EpisodeItem>().ToList(),
            Episodes.SelectedItems.Count == 1 ? $"{(ShowList.SelectedItem as ShowItem)?.Name}, {((EpisodeItem)Episodes.SelectedItems[0]!).Full}" : $"{Episodes.SelectedItems.Count} episodes");
        ShowMarkWatched.Click += (_, _) => { if (ShowList.SelectedItem is ShowItem s) Mark(s.Episodes.Concat(s.Specials), true); };
        ShowMarkUnwatched.Click += (_, _) => { if (ShowList.SelectedItem is ShowItem s) Mark(s.Episodes.Concat(s.Specials), false, $"all of {s.Name}"); };
        ShowForget.Click += (_, _) => { if (ShowList.SelectedItem is ShowItem s) Forget(s.All.ToList(), s.Name); };
        SectionMarkWatched.Click += (_, _) => { if (SectionBar.SelectedItem is SectionChip c) Mark(c.Items, true); };
        SectionMarkUnwatched.Click += (_, _) => { if (SectionBar.SelectedItem is SectionChip c && ShowList.SelectedItem is ShowItem s) Mark(c.Items, false, $"all of {ChipTitle(s, c)}"); };
        SectionForget.Click += (_, _) => { if (SectionBar.SelectedItem is SectionChip c && ShowList.SelectedItem is ShowItem s) Forget(c.Items, ChipTitle(s, c)); };
        // Right-clicking a season or series button acts on that one, so pick it first (like the show list below).
        SectionBar.PreviewMouseRightButtonDown += (_, e) =>
        {
            if (e.OriginalSource is DependencyObject d && System.Windows.Controls.ItemsControl.ContainerFromElement(SectionBar, d) is System.Windows.Controls.ListBoxItem item) item.IsSelected = true;
        };
        SectionBar.ContextMenuOpening += (_, e) =>
        {
            if (SectionBar.SelectedItem is not SectionChip c) { e.Handled = true; return; }
            SectionMarkWatched.Header = $"Mark all of {c.Name} as watched";
            SectionMarkUnwatched.Header = $"Mark all of {c.Name} as not watched";
            SectionForget.IsEnabled = c.Items.Any(i => i.Known);
            SectionForget.Header = $"Forget {c.Name}…";
        };
        // Right-clicking a show acts on that show, so select it first.
        ShowList.PreviewMouseRightButtonDown += (_, e) =>
        {
            if (e.OriginalSource is DependencyObject d && System.Windows.Controls.ItemsControl.ContainerFromElement(ShowList, d) is System.Windows.Controls.ListBoxItem item) item.IsSelected = true;
        };
        ShowList.ContextMenuOpening += (_, e) =>
        {
            if (ShowList.SelectedItem is not ShowItem s) { e.Handled = true; return; }
            ShowFavourite.Header = s.Favourite ? "Remove from favourites" : "Add to favourites";
            ShowMarkWatched.Header = $"Mark all of {s.Name} as watched";
            ShowMarkUnwatched.Header = $"Mark all of {s.Name} as not watched";
            FillJoinMenus(s);
        };
        Episodes.ContextMenuOpening += (_, e) =>
        {
            if (Episodes.SelectedItems.Count == 0) { e.Handled = true; return; }
            PlayEpisode.IsEnabled = Episodes.SelectedItems.Count == 1 && Episodes.SelectedItem is EpisodeItem { Ep.Files.Count: > 0 };
            MarkUpTo.Visibility = UpToHere().Count > 1 ? Visibility.Visible : Visibility.Collapsed;
            ForgetEpisodes.Header = Episodes.SelectedItems.Count == 1 ? "Forget this episode…" : $"Forget these {Episodes.SelectedItems.Count} episodes…";
            // Episodes are placed by their number; films, specials and extras can be moved between those three.
            var picked = Episodes.SelectedItems.Cast<EpisodeItem>().ToList();
            bool movable = picked.All(i => i.Ep.Kind is K.Film or K.Special or K.Extra && i.Ep.Files.Count > 0);
            MoveSeparator.Visibility = movable ? Visibility.Visible : Visibility.Collapsed;
            MoveFilms.Visibility = movable && picked.Any(i => i.Ep.Kind != K.Film) ? Visibility.Visible : Visibility.Collapsed;
            MoveSpecials.Visibility = movable && picked.Any(i => i.Ep.Kind != K.Special) ? Visibility.Visible : Visibility.Collapsed;
            MoveExtras.Visibility = movable && picked.Any(i => i.Ep.Kind != K.Extra) ? Visibility.Visible : Visibility.Collapsed;
        };
        MoveFilms.Click += (_, _) => MoveTo(K.Film);
        MoveSpecials.Click += (_, _) => MoveTo(K.Special);
        MoveExtras.Click += (_, _) => MoveTo(K.Extra);
        PlayNextButton.Click += (_, _) => { if (_playing is { } e) _host.Play(e, this); };
        PlayEpisode.Click += (_, _) => { if (Episodes.SelectedItem is EpisodeItem e) _host.Play(e.Ep, this); };
        Episodes.MouseDoubleClick += (_, e) =>
        {
            if (e.OriginalSource is DependencyObject d && System.Windows.Controls.ItemsControl.ContainerFromElement(Episodes, d) is System.Windows.Controls.ListViewItem { Content: EpisodeItem item })
                _host.Play(item.Ep, this);
        };
        EmptyAction.Click += (_, _) => _host.OpenSettings("PageLibrary");
        PairButton.Click += (_, _) => _host.OpenPair();
        SettingsButton.Click += (_, _) => _host.OpenSettings();
        HelpButton.Click += (_, _) => _host.OpenHelp();
        Loaded += (_, _) => { RefreshData(); ShowTrackerStatus(_host.TrackerStatus); };
        ShowPanel.SizeChanged += (_, _) => FitToWidth();
        Episodes.SizeChanged += (_, _) => FitColumns();
        // Until the divider is used, the list keeps its old size: a share of the window, never wider than 440.
        if (_host.Settings.ShowListWidth is double listWidth) ListColumn.Width = new GridLength(listWidth);
        else ListColumn.MaxWidth = 440;
        Divider.DragStarted += (_, _) => ListColumn.MaxWidth = 720;
        Divider.DragCompleted += (_, _) => _host.RememberListWidth(ListColumn.ActualWidth);
        // A column the person dragged keeps its width; FitColumns only spreads the others.
        var widthOf = System.ComponentModel.DependencyPropertyDescriptor.FromProperty(System.Windows.Controls.GridViewColumn.WidthProperty, typeof(System.Windows.Controls.GridViewColumn));
        foreach (var col in new[] { EpisodeColumn, StatusColumn, PositionColumn, DeviceColumn, WhenColumn })
            widthOf.AddValueChanged(col, (_, _) =>
            {
                if (_fitting) return;
                if (double.IsNaN(col.Width)) _pinned.Remove(col); else _pinned.Add(col);
                FitColumns();
            });
    }

    public static void OpenFolder(ProgressStore? store)
    {
        if (store == null || !Directory.Exists(store.Folder)) return;
        System.Diagnostics.Process.Start(new System.Diagnostics.ProcessStartInfo(store.Folder) { UseShellExecute = true });
    }

    public void ShowTrackerStatus(TrackerStatus s)
    {
        (StatusText.Text, StatusDot.Fill) = s.State switch
        {
            TrackerState.NotConfigured => ("Not set up yet: finish the introduction to start.", Res("Problem")),
            TrackerState.VlcUnreachable => (_lastWatched ?? "Nothing watched yet. Open a video in VLC and Signum picks it up.", Brushes.Transparent),
            TrackerState.VlcAuthFailed => ("VLC rejected the password in Settings.", Res("Problem")),
            TrackerState.Idle => (_lastWatched ?? "VLC is open, nothing playing yet.", Brushes.Transparent),
            _ => ($"Watching {s.Title} at {TrayHost.Clock(s.PosMs)}", Res("GoldFill")),
        };
        StatusDot.Stroke = Res("Dim");
        StatusDot.StrokeThickness = StatusDot.Fill == Brushes.Transparent ? 1.5 : 0;
    }

    /// <summary>Row height and separators from Settings > Look > Episode list.</summary>
    private void ApplyListStyle(string style)
    {
        if (style == _listStyle) return;
        _listStyle = style;
        // Rows of a GridView have their own default style; base on that so the columns survive.
        var basedOn = TryFindResource(System.Windows.Controls.GridView.GridViewItemContainerStyleKey) as Style
                      ?? TryFindResource(typeof(System.Windows.Controls.ListViewItem)) as Style;
        var s = new Style(typeof(System.Windows.Controls.ListViewItem), basedOn);
        bool compact = style == "compact";
        s.Setters.Add(new Setter(MinHeightProperty, compact ? 26.0 : 40.0));
        s.Setters.Add(new Setter(PaddingProperty, compact ? new Thickness(4, 0, 4, 0) : new Thickness(4, 4, 4, 4)));
        s.Setters.Add(new Setter(ToolTipProperty, new System.Windows.Data.Binding(nameof(EpisodeItem.FileTip))));
        if (style == "lined")
        {
            s.Setters.Add(new Setter(BorderBrushProperty, Res("Hairline")));
            s.Setters.Add(new Setter(BorderThicknessProperty, new Thickness(0, 0, 0, 1)));
        }
        Episodes.ItemContainerStyle = s;
    }

    private string _listStyle = "";

    public void RefreshData()
    {
        ApplyListStyle(_host.Settings.ListStyle);
        var store = _host.Store;
        if (store == null)
        {
            Summary.Text = "Finish the introduction to start.";
            ShowList.ItemsSource = null;
            ShowEmpty(false);
            return;
        }
        List<LibShow> built;
        try { built = _host.CurrentShows(); }
        catch (Exception ex)
        {
            Log.Line($"[shows] load failed: {ex.Message}");
            Summary.Text = "Couldn't read your watch history just now. It tries again when something changes.";
            return;
        }

        string? selected = (ShowList.SelectedItem as ShowItem)?.Group;
        // Most recently watched on any device first, like the phone's option; never-watched shows after.
        var favs = store.Favourites();
        _all = built.Select(s => new ShowItem(s, s.Episodes.Select(e => new EpisodeItem(e, store.DeviceId)).ToList())
        {
            Favourite = favs.GetValueOrDefault(EpisodeKeys.Normalise(s.Group)),
            Specials = s.Specials.Select(e => new EpisodeItem(e, store.DeviceId)).ToList(),
            Extras = s.Extras.Select(e => new EpisodeItem(e, store.DeviceId)).ToList(),
        }).ToList();
        Filter();
        ShowList.SelectedItem = ShowList.Items.Cast<ShowItem>().FirstOrDefault(s => s.Group == selected) ?? (ShowList.Items.Count > 0 ? ShowList.Items[0] : null);
        ShowEmpty(_all.Count == 0);
        _lastWatched = _host.LastWatched(built) is { } last ? $"Last watched: {last.Full}" : null;
        ShowTrackerStatus(_host.TrackerStatus);
    }

    private string? _lastWatched;

    private void ShowEmpty(bool empty)
    {
        EmptyPanel.Visibility = empty ? Visibility.Visible : Visibility.Collapsed;
        ShowPanel.Visibility = empty ? Visibility.Collapsed : Visibility.Visible;
        if (!empty) return;
        bool folders = _host.Settings.VideoFolders.Count > 0;
        EmptyBody.Text = folders
            ? "Signum didn't find any videos in your folders. Start watching something in VLC and it appears here, "
              + "along with anything you watch on your other devices."
            : "Start watching something in VLC and it appears here, along with anything you watch on your other devices.\n\n"
              + "Add the folders with your videos too, and Signum lists every episode with a button to play the next one.";
        EmptyAction.Content = folders ? "Check my folders" : "Add a folder";
    }

    private void Filter()
    {
        if (!IsInitialized || FilterAll == null) return;
        string q = Search.Text.Trim();
        var list = _all.Where(s => q.Length == 0 || s.Name.Contains(q, StringComparison.CurrentCultureIgnoreCase)
                                   || s.Show.Sections.Any(sec => sec.Contains(q, StringComparison.CurrentCultureIgnoreCase)));
        if (FilterProgress.IsChecked == true) list = list.Where(s => s.Episodes.Any(e => e.Ep.InProgress) || s.Episodes.Count(e => e.Record.Watched) is var w && w > 0 && w < s.Episodes.Count);
        else if (FilterNew.IsChecked == true) list = list.Where(s => s.Episodes.Count > 0 && s.Episodes.All(e => !e.Record.Watched && !e.Ep.InProgress));
        else if (FilterDone.IsChecked == true) list = list.Where(s => s.Episodes.Count > 0 && s.Episodes.All(e => e.Record.Watched));
        else if (FilterFav.IsChecked == true) list = list.Where(s => s.Favourite);
        // Recently watched: newest spot from any device first, never-watched shows after (A to Z); off: A to Z.
        list = SortRecent.IsChecked == true
            ? list.OrderBy(s => s.Group == EpisodeLabel.OtherGroup).ThenByDescending(s => s.Favourite).ThenByDescending(s => s.LastTs).ThenBy(s => s.Name, StringComparer.CurrentCultureIgnoreCase)
            : list.OrderBy(s => s.Group == EpisodeLabel.OtherGroup).ThenByDescending(s => s.Favourite).ThenBy(s => s.Name, StringComparer.CurrentCultureIgnoreCase);
        var shown = list.ToList();
        ShowList.ItemsSource = shown;
        int all = _all.Count(s => s.Group != EpisodeLabel.OtherGroup), here = shown.Count(s => s.Group != EpisodeLabel.OtherGroup);
        Summary.Text = _all.Count == 0 ? ""
            : here == all ? $"{all} show{(all == 1 ? "" : "s")}"
            : $"Showing {here} of {all} shows";
    }

    private void ShowSelected()
    {
        if (ShowList.SelectedItem is not ShowItem s)
        {
            Band.Background = Res("Card");
            BandName.Text = "";
            BandSeries.Text = BandNumbers.Text = "";
            Ticks.ItemsSource = null;
            Episodes.ItemsSource = null;
            SectionBar.ItemsSource = null;
            SectionBar.Visibility = Visibility.Collapsed;
            return;
        }
        SetBand(s, s.Art);
        BandName.Text = s.Group == EpisodeLabel.OtherGroup ? s.Name : s.Name.ToUpper(CultureInfo.CurrentCulture);
        BandSeries.Text = s.SeriesName;
        BandNumbers.Text = s.Numbers;
        BandNumbers.Margin = s.NumbersGap;
        BandCountsRow.ToolTip = s.Counts;
        FavButton.Visibility = s.Group == EpisodeLabel.OtherGroup ? Visibility.Collapsed : Visibility.Visible;
        FavButton.Content = s.Favourite ? "♥" : "♡";
        FavButton.ToolTip = s.Favourite ? "Remove from favourites" : "Add to favourites (on all your devices)";
        var next = s.Group == EpisodeLabel.OtherGroup ? null : s.Show.Next;
        // Seasons and series to pick from, then specials and extras; opens on the one with what's next.
        var chips = s.Chips();
        _filling = true;
        SectionBar.ItemsSource = chips;
        SectionBar.Visibility = chips.Count > 1 ? Visibility.Visible : Visibility.Collapsed;
        string? keep = _sectionFor.GetValueOrDefault(s.Group);
        SectionBar.SelectedItem = chips.FirstOrDefault(c => c.Name == keep)
                                  ?? chips.FirstOrDefault(c => next != null && c.Kind == Tempus.Core.Shelf.Kind.Episode && c.Section == next.Section)
                                  ?? chips.FirstOrDefault();
        _filling = false;
        ShowChip(s, SectionBar.SelectedItem as SectionChip);
    }

    private void SetBand(ShowItem s, System.Windows.Media.Imaging.BitmapImage? art)
    {
        Band.Background = art != null ? new ImageBrush(art) { Stretch = Stretch.UniformToFill } : Brand.Tile(s.Group);
        BandShade.Visibility = art != null ? Visibility.Visible : Visibility.Collapsed;
    }

    private bool _filling;
    /// <summary>The section each show was left on, so a refresh doesn't jump back.</summary>
    private readonly Dictionary<string, string> _sectionFor = new(StringComparer.Ordinal);

    private LibEpisode? _playing;

    /// <summary>"Play next" for what's picked: the show, or the season, series, specials or extras chosen above the list.</summary>
    private void SetPlay(LibEpisode? next)
    {
        _playing = next is { Files.Count: > 0 } ? next : null;
        PlayNextPanel.Visibility = _playing != null ? Visibility.Visible : Visibility.Collapsed;
        if (_playing is not { } n) return;
        // With the section chips showing, the picked chip already names the series; the button just needs the episode.
        string what = SectionBar.Visibility == Visibility.Visible && n.Section.Length > 0 && n.Title == null && n.Label.Season > 0 ? $"Episode {n.Label.Episode}" : n.Spoken;
        string label = n.InProgress ? $"Continue {what} at {TrayHost.Clock(n.State!.Pos)}" : $"Play {what}";
        // Long series names would push the button over the counts; cut them short and keep the full text on hover.
        PlayNextButton.Content = new System.Windows.Controls.TextBlock { Text = label, TextTrimming = TextTrimming.CharacterEllipsis };
        PlayNextButton.ToolTip = label;
        // The file name shows exactly what will play.
        NextFile.Text = n.Files.Count == 1 ? Path.GetFileNameWithoutExtension(n.Files[0].Name) : $"{n.Files.Count} copies on this PC";
    }

    private void ShowChip(ShowItem s, SectionChip? chip)
    {
        SetBand(s, s.ArtFor(chip) ?? s.Art);
        // The banner's numbers follow the picked tab, like its picture; the show card keeps the series being watched.
        var (series, numbers) = s.CountsFor(chip) ?? (s.SeriesName, s.Numbers);
        BandSeries.Text = series;
        BandNumbers.Text = numbers;
        BandNumbers.Margin = series.Length > 0 ? new Thickness(5, 0, 0, 0) : new Thickness(0);
        BandCountsRow.ToolTip = series.Length > 0 ? $"{series} {numbers}" : numbers;
        if (s.Group == EpisodeLabel.OtherGroup) SetPlay(null);
        else if (chip == null) SetPlay(s.Show.Next);
        else SetPlay(VideoLibrary.NextUp(chip.Counted.Select(e => e.Ep.State).ToList()) is var i and >= 0 ? chip.Counted[i].Ep : null);
        var items = chip?.Items ?? s.Episodes;
        var eps = items.Where(e => e.Ep.Kind == Tempus.Core.Shelf.Kind.Episode || e.Ep.Kind == Tempus.Core.Shelf.Kind.Other).ToList();
        Ticks.ItemsSource = eps.Count is > 0 and <= 60 ? eps.Select(e => new TickItem(e.Record)).ToList() : null;
        ShowProgressColumns(items.Any(e => e.Known));
        Episodes.ItemsSource = items;
        // A series tab with its own films or specials: those come under headings below its episodes.
        var view = System.Windows.Data.CollectionViewSource.GetDefaultView(items);
        view.GroupDescriptions.Clear();
        if (items.Select(e => e.Heading).Distinct().Count() > 1)
            view.GroupDescriptions.Add(new System.Windows.Data.PropertyGroupDescription(nameof(EpisodeItem.Heading)));
    }

#if DEBUG
    internal void SelectForRender(string name) =>
        ShowList.SelectedItem = ShowList.Items.Cast<ShowItem>().FirstOrDefault(s => s.Name.Contains(name, StringComparison.OrdinalIgnoreCase));

    internal void SelectTabForRender(string name) =>
        SectionBar.SelectedItem = SectionBar.Items.Cast<SectionChip>().FirstOrDefault(c => c.Name == name);
#endif

    /// <summary>
    /// The banner keeps the shape of a wide banner picture (about 4.75 to 1), so a bigger window shows
    /// more of it instead of a thinner slice. Between 160 and 340 px tall.
    /// </summary>
    private void FitToWidth() => Band.Height = Math.Clamp(ShowPanel.ActualWidth / 4.75, 160, 340);

    private readonly HashSet<System.Windows.Controls.GridViewColumn> _pinned = [];
    private bool _fitting;

    /// <summary>
    /// Columns share the list's width, so a wide window has no empty strip on the right. Columns the person
    /// resized keep their width (until the window closes); the rest share what's left.
    /// </summary>
    private void FitColumns()
    {
        double w = Episodes.ActualWidth - 36; // room for the scroll bar
        if (w <= 0) return;
        var shares = EpisodeColumns.Columns.Contains(PositionColumn)
            ? new[] { (EpisodeColumn, 0.24, 170.0), (StatusColumn, 0.2, 140.0), (PositionColumn, 0.18, 120.0), (DeviceColumn, 0.17, 130.0), (WhenColumn, 0.21, 130.0) }
            : new[] { (EpisodeColumn, 0.5, 170.0), (StatusColumn, 0.5, 140.0) };
        double rest = w - shares.Where(c => _pinned.Contains(c.Item1)).Sum(c => c.Item1.Width);
        double total = shares.Where(c => !_pinned.Contains(c.Item1)).Sum(c => c.Item2);
        _fitting = true;
        try
        {
            foreach (var (col, share, min) in shares)
                if (!_pinned.Contains(col)) col.Width = Math.Max(min, rest * share / total);
        }
        finally { _fitting = false; }
    }

    /// <summary>A show nobody has started has nothing for these columns yet; they come back with the first episode.</summary>
    private void ShowProgressColumns(bool show)
    {
        var cols = EpisodeColumns.Columns;
        foreach (var c in new[] { PositionColumn, DeviceColumn, WhenColumn })
        {
            if (show && !cols.Contains(c)) cols.Add(c);
            else if (!show) cols.Remove(c);
        }
        FitColumns();
    }

    /// <summary>Starred on every device: a <c>fav:</c> line in this PC's file (spec "Shared choices").</summary>
    private void ToggleFavourite(ShowItem s)
    {
        if (_host.Store is not { } store || s.Group == EpisodeLabel.OtherGroup) return;
        store.Append(KeyMap.Favourite(EpisodeKeys.Normalise(s.Group), !s.Favourite, store.DeviceId, DateTimeOffset.UtcNow));
        RefreshData();
    }

    /// <summary>
    /// The picked episode and everything before it in the list shown (its season or series), not yet
    /// watched: for catching up on a show watched somewhere Signum doesn't see.
    /// </summary>
    private List<EpisodeItem> UpToHere()
    {
        if (Episodes.SelectedItems.Count != 1 || Episodes.SelectedItem is not EpisodeItem picked
            || picked.Ep.Kind != Tempus.Core.Shelf.Kind.Episode || Episodes.ItemsSource is not IEnumerable<EpisodeItem> shown) return [];
        var list = shown.ToList();
        return list.Take(list.IndexOf(picked) + 1).Where(e => !e.Record.Watched).ToList();
    }

    private void MoveTo(K kind)
    {
        if (ShowList.SelectedItem is not ShowItem s) return;
        var paths = Episodes.SelectedItems.Cast<EpisodeItem>().SelectMany(i => i.Ep.Files.Select(f => f.RelPath)).ToList();
        if (paths.Count == 0) return;
        _host.Place(paths, s.Show.Group, kind);
        Log.Line($"[shows] moved {paths.Count} file(s) of {s.Name} to {kind}");
        RefreshData();
    }

    private void Mark(bool watched) => Mark(Episodes.SelectedItems.Cast<EpisodeItem>().ToList(), watched);

    /// <summary>A record from this PC flipping the watched flag (spec: unwatching starts over).</summary>
    /// <summary><paramref name="what"/> names the episodes in the question asked before clearing more than one position.</summary>
    private void Mark(IEnumerable<EpisodeItem> items, bool watched, string what = "these episodes")
    {
        var store = _host.Store;
        if (store == null) return;
        var todo = items.Where(e => !(e.Record.Watched == watched && (watched || e.Record.Pos == 0))).ToList();
        // Not watched clears positions on every device, so a slip on a whole show costs a lot; one episode is easy to redo.
        if (!watched && todo.Count > 1 && !AskWindow.Ask(this, $"Mark {what} as not watched?",
                $"Signum clears the position and checkmark of {todo.Count} episodes on all your devices.",
                "Mark as not watched", danger: true, warning: "This cannot be undone."))
            return;
        foreach (var e in todo)
        {
            var r = e.Record;
            store.Append(r with { Watched = watched, Pos = watched ? r.Pos : 0, Ts = DateTimeOffset.UtcNow, Device = store.DeviceId });
        }
        RefreshData();
    }

    /// <summary>"Same show as" lists the other shows; "Separate again" the ones joined into this one.</summary>
    private void FillJoinMenus(ShowItem s)
    {
        ShowJoin.Items.Clear();
        ShowSeparate.Items.Clear();
        string? slug = s.Episodes.Select(e => KeyMap.ShowOf(e.Record.Key)).FirstOrDefault(k => k != null);
        ShowJoin.IsEnabled = slug != null;
        ShowSeparate.Visibility = Visibility.Collapsed;
        if (slug == null || _host.Store is not { } store) return;
        foreach (var other in _all.Where(o => o != s && o.Group != EpisodeLabel.OtherGroup).OrderBy(o => o.Name, StringComparer.CurrentCultureIgnoreCase))
        {
            string? target = other.Episodes.Select(e => KeyMap.ShowOf(e.Record.Key)).FirstOrDefault(k => k != null);
            if (target == null) continue;
            var item = new System.Windows.Controls.MenuItem { Header = other.Name };
            item.Click += (_, _) => Join(slug, target);
            ShowJoin.Items.Add(item);
        }
        ShowJoin.IsEnabled = ShowJoin.Items.Count > 0;
        var joined = store.Keys().JoinedInto(slug);
        foreach (var j in joined)
        {
            var item = new System.Windows.Controls.MenuItem { Header = DisplayName(string.Join(' ', j.Split('-').Select(w => w.Length > 0 ? char.ToUpperInvariant(w[0]) + w[1..] : w))) };
            item.Click += (_, _) => Join(j, "");
            ShowSeparate.Items.Add(item);
        }
        ShowSeparate.Visibility = joined.Count > 0 ? Visibility.Visible : Visibility.Collapsed;
    }

    /// <summary>A "same:" record (spec "Joined shows"); an empty target separates the shows again.</summary>
    private void Join(string show, string target)
    {
        var store = _host.Store;
        if (store == null) return;
        store.Append(KeyMap.Join(show, target, store.DeviceId, DateTimeOffset.UtcNow));
        Log.Line(target.Length == 0 ? $"[shows] separated {show} again" : $"[shows] joined {show} into {target}");
        RefreshData();
    }

    /// <summary>"Faro Zero · Season 1" names itself; "Specials" or "Season 2" needs the show in front.</summary>
    private static string ChipTitle(ShowItem s, SectionChip c) =>
        c.Section.Length > 0 && !c.Name.StartsWith("Season", StringComparison.OrdinalIgnoreCase) ? c.Name : $"{s.Name}, {c.Name}";

    /// <summary>One "forget" line per key (spec "Forgetting"), after asking: it reaches every device.</summary>
    private void Forget(List<EpisodeItem> items, string name)
    {
        var store = _host.Store;
        if (store == null || items.Count == 0) return;
        string what = items.Count == 1 ? "this episode" : $"these {items.Count} videos";
        if (!AskWindow.Ask(this, $"Forget {name}?",
                $"Signum forgets you ever watched {what}, on all your devices: no position, no checkmark, no last watched. " +
                "The video files stay where they are.",
                name.Length <= 24 ? $"Forget {name}" : "Forget", danger: true, warning: "This cannot be undone."))
            return;
        var now = DateTimeOffset.UtcNow;
        foreach (var e in items.Where(i => i.Known)) store.Append(ProgressRecord.Forget(e.Record.Key, store.DeviceId, now));
        Log.Line($"[shows] forgot {name} ({items.Count})");
        RefreshData();
    }

    private static Brush Res(string key) => (Brush)Application.Current.Resources[key];

    public static bool ArtOn;

    // ------------------------------------------------------------------ rows

    private static readonly string[] SmallWords = ["a", "an", "and", "as", "at", "by", "for", "in", "no", "of", "on", "or", "the", "to", "with"];

    /// <summary>"Chronicle Of A Fallen Squire" -> "Chronicle of a Fallen Squire", "Shameless Us" -> "Shameless US".</summary>
    public static string DisplayName(string title)
    {
        var w = title.Split(' ');
        for (int i = 1; i < w.Length; i++) if (SmallWords.Contains(w[i].ToLowerInvariant())) w[i] = w[i].ToLowerInvariant();
        if (w.Length > 1 && w[^1] is "Us" or "Uk" or "Au" or "Nz" or "Ca" or "Jp" or "Kr") w[^1] = w[^1].ToUpperInvariant();
        return string.Join(' ', w);
    }

    public sealed class ShowItem(LibShow show, List<EpisodeItem> episodes)
    {
        public LibShow Show { get; } = show;
        public string Group { get; } = show.Group;
        public string Name { get; } = show.Group == EpisodeLabel.OtherGroup ? show.Group : show.Title ?? NameFor(show.Group, episodes);
        public List<EpisodeItem> Episodes { get; } = episodes;
        public bool Favourite { get; init; }
        public Visibility FavVisible => Favourite ? Visibility.Visible : Visibility.Collapsed;
        public List<EpisodeItem> Specials { get; init; } = [];
        public List<EpisodeItem> Extras { get; init; } = [];
        public IEnumerable<EpisodeItem> All => Episodes.Concat(Specials).Concat(Extras);

        /// <summary>
        /// One chip per season or series (with its own films and specials below its episodes), a chip per folder
        /// of only films, then the other specials and films, then Extras. A plain show with none of those gets none.
        /// </summary>
        public List<SectionChip> Chips()
        {
            var chips = new List<SectionChip>();
            var sections = Episodes.Select(e => e.Ep.Section).Distinct().ToList();
            var tabbed = Specials.Where(e => e.Ep.Section.Length > 0).ToList();
            var general = Specials.Where(e => e.Ep.Section.Length == 0).ToList();
            List<EpisodeItem> With(string sec, List<EpisodeItem> eps) => eps.Concat(tabbed.Where(e => e.Ep.Section == sec)).ToList();
            if (sections.Count > 1 || sections is [{ Length: > 0 }])
                chips.AddRange(sections.Select(sec => new SectionChip(sec.Length > 0 ? sec : "Episodes", sec, Tempus.Core.Shelf.Kind.Episode, With(sec, Episodes.Where(e => e.Ep.Section == sec).ToList()))));
            else if (Episodes.Count > 0 && Specials.Count + Extras.Count > 0)
                chips.Add(new SectionChip("Episodes", "", Tempus.Core.Shelf.Kind.Episode, Episodes));
            foreach (var sec in tabbed.Select(e => e.Ep.Section).Distinct().Where(x => !sections.Contains(x)))
                chips.Add(new SectionChip(sec, sec, Tempus.Core.Shelf.Kind.Film, tabbed.Where(e => e.Ep.Section == sec).ToList()));
            if (general.Count > 0)
                chips.Add(new SectionChip(general.All(e => e.Ep.Kind == Tempus.Core.Shelf.Kind.Film) ? "Films" : "Specials", "", Tempus.Core.Shelf.Kind.Special, general));
            if (Extras.Count > 0) chips.Add(new SectionChip("Extras", "", Tempus.Core.Shelf.Kind.Extra, Extras));
            return chips;
        }

        /// <summary>The show's name as a file spells it ("Clayton's Farm"), when it matches the key; else the key's words.</summary>
        private static string NameFor(string group, List<EpisodeItem> episodes)
        {
            foreach (var e in episodes)
            {
                if (e.Record.Name is not { } file || KeyMap.ShowOf(e.Record.Key) is not { } slug) continue;
                if (EpisodeKeys.ShowTitle(file) is { } t && EpisodeKeys.Normalise(t) == slug) return t;
            }
            return DisplayName(group);
        }
        /// <summary>The show's artwork when it's turned on and found; else its colour.</summary>
        public System.Windows.Media.Imaging.BitmapImage? Art =>
            ShowsWindow.ArtOn && Show.Slug is { } slug ? Tempus.Desktop.Library.Art.Cached(slug) : null;

        private Dictionary<string, (string? Slug, int Season)>? _sectionArt;

        /// <summary>A season's or series' own picture, if it has one; null for the show's.</summary>
        public System.Windows.Media.Imaging.BitmapImage? ArtFor(SectionChip? chip)
        {
            if (!ShowsWindow.ArtOn || chip is not { Kind: Tempus.Core.Shelf.Kind.Episode, Section.Length: > 0 }) return null;
            _sectionArt ??= Shows.SectionArt(Show);
            if (!_sectionArt.TryGetValue(chip.Section, out var r) || r.Slug == null) return null;
            return r.Season > 1 ? Tempus.Desktop.Library.Art.CachedSeason(r.Slug, r.Season) : Tempus.Desktop.Library.Art.Cached(r.Slug);
        }
        // 72 x 40 in the list.
        public Brush Tile => Art is { } a ? ArtCrop.Brush(a, 72.0 / 40) : Brand.Tile(Group);
        public DateTimeOffset LastTs => Show.LastTs;
        private int Watched => Episodes.Count(e => e.Record.Watched);
        private int Started => Episodes.Count(e => !e.Record.Watched && e.Record.Pos >= WatchRules.MinPositionMs);
        // "x of y" only when this PC's folders hold the show; otherwise only played episodes are known.
        /// <summary>A show made of several series: the one being watched, as "Faro Zero 9 of 27 · 19 of 52 in all".</summary>
        private (string Name, string Numbers)? SeriesCounts()
        {
            var bySeries = Episodes.GroupBy(e => Tempus.Core.Shelf.SeriesOf(e.Ep.Section)).ToList();
            if (bySeries.Count(g => g.Key != null) < 2) return null;
            var at = Show.Next ?? Episodes.Where(e => e.Known).MaxBy(e => e.Record.Ts)?.Ep;
            if (at == null || Tempus.Core.Shelf.SeriesOf(at.Section) is not { } name) return null;
            var mine = bySeries.First(g => g.Key == name).ToList();
            return (name, $"{mine.Count(e => e.Record.Watched)} of {mine.Count} · {Watched} of {Episodes.Count} in all");
        }

        /// <summary>
        /// For a show of several series: the picked tab's series (or Specials, Extras) with its numbers,
        /// as "Faro Stay Night 25 of 25 · 32 of 73 in all". Null for other shows, which keep their one line.
        /// </summary>
        public (string Name, string Numbers)? CountsFor(SectionChip? chip)
        {
            if (chip == null || SeriesName.Length == 0) return null;
            string name = chip.Kind == Tempus.Core.Shelf.Kind.Episode ? Tempus.Core.Shelf.SeriesOf(chip.Section) ?? chip.Name : chip.Name;
            var mine = chip.Kind == Tempus.Core.Shelf.Kind.Episode && Tempus.Core.Shelf.SeriesOf(chip.Section) is { } sr
                ? Episodes.Where(e => Tempus.Core.Shelf.SeriesOf(e.Ep.Section) == sr).ToList()
                : chip.Counted;
            return (name, $"{mine.Count(e => e.Record.Watched)} of {mine.Count} · {Watched} of {Episodes.Count} in all");
        }

        // The series name and its numbers are shown apart, so a long name shortens with "…" and the numbers stay in view.
        public string SeriesName => Show.OnThisPc && SeriesCounts() is { } s ? s.Name : "";
        public string Numbers => Show.OnThisPc && SeriesCounts() is { } s ? s.Numbers : Plain;
        public Thickness NumbersGap => SeriesName.Length > 0 ? new Thickness(5, 0, 0, 0) : new Thickness(0);
        public string Counts => SeriesName.Length > 0 ? $"{SeriesName} {Numbers}" : Numbers;
        private string Plain => Show.OnThisPc
            ? $"{Watched} of {Episodes.Count} watched" + (Started > 0 ? $", {Started} in progress" : "")
            : (Watched, Started) switch
        {
            (0, 0) => "Nothing watched yet",
            (_, 0) => $"{Watched} watched",
            (0, _) => $"{Started} in progress",
            _ => $"{Watched} watched, {Started} in progress",
        };
        public GridLength DoneWidth => new(Math.Max(Watched, 0), GridUnitType.Star);
        public GridLength LeftWidth => new(Math.Max(Episodes.Count - Watched, 0), GridUnitType.Star);
    }

    public sealed class EpisodeItem(LibEpisode ep, string ownDevice)
    {
        // Episodes nobody played yet have no record; a blank one keeps the columns simple.
        private readonly ProgressRecord r = ep.State ?? new ProgressRecord(ep.Key, 0, 0, false, DateTimeOffset.MinValue, "", Name: ep.FileName);
        public LibEpisode Ep { get; } = ep;
        public ProgressRecord Record => r;
        public bool Known => ep.State != null;
        // The section chip already names the season or series.
        public string Label { get; } = ep.Title ?? (ep.Section.Length > 0 && ep.Label.Season > 0 ? $"Episode {ep.Label.Episode}" : ep.Label.Spoken);
        public string Full => ep.Spoken;
        public string Heading => ep.Kind switch
        {
            Tempus.Core.Shelf.Kind.Film => "Films",
            Tempus.Core.Shelf.Kind.Special => "Specials",
            _ => "",
        };
        public string FileTip => ep.Files.Count switch
        {
            0 => "Not on this PC",
            1 => ep.Files[0].FullPath + "\nDouble-click to play",
            _ => string.Join("\n", ep.Files.Select(f => f.FullPath)) + "\nDouble-click to play",
        };
        private double Done => r.Watched ? 1 : r.Dur > 0 ? Math.Clamp((double)r.Pos / r.Dur, 0, 1) : 0;
        public string Status => r.Watched ? "✓ Watched" : r.Dur > 0 ? $"{(int)(Done * 100)}%" : r.Pos > 0 ? "In progress" : "Not started";
        public Brush StatusInk => r.Watched ? Res("Teal") : Res("Ink");
        public Brush Ink => r.Watched ? Res("Dim") : Res("Ink");
        public Visibility BarVisible => r.Watched || r.Dur <= 0 ? Visibility.Collapsed : Visibility.Visible;
        public GridLength DoneWidth => new(Done, GridUnitType.Star);
        public GridLength LeftWidth => new(1 - Done, GridUnitType.Star);
        public string Position => !Known ? "" : r.Dur > 0 ? $"{TrayHost.Clock(r.Pos)} / {TrayHost.Clock(r.Dur)}" : TrayHost.Clock(r.Pos);
        public string Device => !Known ? "" : r.Device == ownDevice ? $"{r.Device} (this PC)" : r.Device;
        public string When => !Known ? "" : WhenText(r.Ts);
    }

    /// <summary>A season, series, Specials or Extras above the episode list, with how far along it is.</summary>
    public sealed class SectionChip(string name, string section, Tempus.Core.Shelf.Kind kind, List<EpisodeItem> items)
    {
        public string Name { get; } = name;
        public string Section { get; } = section;
        public Tempus.Core.Shelf.Kind Kind { get; } = kind;
        public List<EpisodeItem> Items { get; } = items;
        /// <summary>What the numbers and Play go by: a series' episodes, not the films and specials under it.</summary>
        public List<EpisodeItem> Counted => Kind == Tempus.Core.Shelf.Kind.Episode && Items.Any(e => e.Ep.Kind is Tempus.Core.Shelf.Kind.Episode or Tempus.Core.Shelf.Kind.Other)
            ? Items.Where(e => e.Ep.Kind is Tempus.Core.Shelf.Kind.Episode or Tempus.Core.Shelf.Kind.Other).ToList() : Items;
        public string Counts => Counted.Count(e => e.Record.Watched) is var w && w == Counted.Count ? "✓" : $"{w}/{Counted.Count}";
    }

    /// <summary>Edge-code tick: full gold = watched, half = in progress, outline = not started.</summary>
    public sealed class TickItem(ProgressRecord r)
    {
        private bool InProgress => !r.Watched && r.Pos >= WatchRules.MinPositionMs;
        public double Height => InProgress ? 5 : 10;
        public Brush Fill => r.Watched || InProgress ? Res("GoldFill") : Brushes.Transparent;
        public Thickness Outline => r.Watched || InProgress ? new Thickness(0) : new Thickness(1);
    }

    public static string WhenText(DateTimeOffset ts)
    {
        var local = ts.ToLocalTime();
        if (local.Date == DateTime.Today) return "Today at " + local.ToString("HH:mm", CultureInfo.InvariantCulture);
        if (local.Date == DateTime.Today.AddDays(-1)) return "Yesterday at " + local.ToString("HH:mm", CultureInfo.InvariantCulture);
        return local.ToString("d MMM", CultureInfo.CurrentCulture);
    }
}
