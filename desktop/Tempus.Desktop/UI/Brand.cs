using System.Windows;
using System.Windows.Media;
using Microsoft.Win32;

namespace Tempus.Desktop.UI;

/// <summary>
/// "Projection" on Windows (docs/DESIGN.md): Windows draws its own Fluent controls, Mica and
/// light/dark; the brand shows through the type, the gold, the title-card band and the timecode
/// face. Brushes live in the app's resources and are swapped when light/dark changes.
/// </summary>
public static class Brand
{
    public static readonly FontFamily Serif = new(new Uri("pack://application:,,,/"), "./Fonts/#Instrument Serif");
    public static readonly FontFamily Sans = new(new Uri("pack://application:,,,/"), "./Fonts/#Atkinson Hyperlegible Next");
    public static readonly FontFamily Mono = new(new Uri("pack://application:,,,/"), "./Fonts/#IBM Plex Mono");

    public static bool IsDark { get; private set; }

    /// <summary>"system", "light" or "dark", from Settings.</summary>
    public static void Apply(Application app, string theme)
    {
        app.ThemeMode = theme switch
        {
            "light" => ThemeMode.Light,
            "dark" => ThemeMode.Dark,
            _ => ThemeMode.System,
        };
        IsDark = theme switch
        {
            "light" => false,
            "dark" => true,
            _ => SystemIsDark(),
        };

        var r = app.Resources;
        r["Serif"] = Serif;
        r["Sans"] = Sans;
        r["Mono"] = Mono;
        Set(r, "Gold", IsDark ? "#E9B949" : "#7A5600");
        Set(r, "GoldFill", "#E9B949");
        Set(r, "OnGold", "#241A00");
        Set(r, "GoldSoft", IsDark ? "#4A3A10" : "#FFDF9C");
        Set(r, "OnGoldSoft", IsDark ? "#F8DE9A" : "#261A00");
        Set(r, "Teal", IsDark ? "#7FC7C0" : "#1F6A64");
        Set(r, "Problem", IsDark ? "#E86A5A" : "#A3352A");
        Set(r, "Connected", IsDark ? "#7CC47F" : "#2F7D32");
        Set(r, "Dim", IsDark ? "#B3AA9A" : "#4D463C");
        Set(r, "Ink", IsDark ? "#EEE7DA" : "#1C1915");
        Set(r, "Hairline", IsDark ? "#3F3A33" : "#D6CDBD");
        Set(r, "Card", IsDark ? "#22201B" : "#F4EEE3");
        Set(r, "CardHover", IsDark ? "#2B2721" : "#E8E0D1");
        Set(r, "Track", IsDark ? "#3F3A33" : "#D6CDBD");
        // Title cards stay dark in both modes, like the frames they stand in for.
        Set(r, "BandInk", "#EEE7DA");

        // Fluent's controls (selection, radio buttons, check boxes, focus) take Windows' accent
        // colour; give them the gold instead, so the app's one accent is the brand's.
        (object colorKey, object brushKey, string hex)[] accent =
        [
            (SystemColors.AccentColorKey, SystemColors.AccentColorBrushKey, "#E9B949"),
            (SystemColors.AccentColorLight1Key, SystemColors.AccentColorLight1BrushKey, "#F0C964"),
            (SystemColors.AccentColorLight2Key, SystemColors.AccentColorLight2BrushKey, "#F5D684"),
            (SystemColors.AccentColorLight3Key, SystemColors.AccentColorLight3BrushKey, "#F8DE9A"),
            (SystemColors.AccentColorDark1Key, SystemColors.AccentColorDark1BrushKey, "#C99A2E"),
            (SystemColors.AccentColorDark2Key, SystemColors.AccentColorDark2BrushKey, "#A07A1E"),
            (SystemColors.AccentColorDark3Key, SystemColors.AccentColorDark3BrushKey, "#7A5600"),
        ];
        foreach (var (colorKey, brushKey, hex) in accent)
        {
            var c = (Color)ColorConverter.ConvertFromString(hex);
            r[colorKey] = c;
            Set(r, brushKey, hex);
        }
    }

    /// <summary>Stable tone per show name, the same rule as the phone's tiles.</summary>
    public static Brush Tile(string name)
    {
        string[] tones = IsDark
            ? ["#2A1F1D", "#2A2618", "#182826", "#1E2126", "#22241A", "#261E22"]
            : ["#5A4440", "#585030", "#2E4E4A", "#3C4350", "#464A34", "#4E3C44"];
        int h = 0;
        foreach (char c in name.ToLowerInvariant()) h = unchecked(h * 31 + c);
        var b = new SolidColorBrush((Color)ColorConverter.ConvertFromString(tones[((h % tones.Length) + tones.Length) % tones.Length]));
        b.Freeze();
        return b;
    }

    public static bool SystemIsDark()
    {
        using var key = Registry.CurrentUser.OpenSubKey(@"Software\Microsoft\Windows\CurrentVersion\Themes\Personalize");
        return key?.GetValue("AppsUseLightTheme") is int v && v == 0;
    }

    /// <summary>The taskbar has its own light/dark setting, separate from apps'.</summary>
    public static bool TaskbarIsDark()
    {
        using var key = Registry.CurrentUser.OpenSubKey(@"Software\Microsoft\Windows\CurrentVersion\Themes\Personalize");
        return key?.GetValue("SystemUsesLightTheme") is not int v || v == 0;
    }

    private static void Set(ResourceDictionary r, object key, string hex)
    {
        var b = new SolidColorBrush((Color)ColorConverter.ConvertFromString(hex));
        b.Freeze();
        r[key] = b;
    }
}
