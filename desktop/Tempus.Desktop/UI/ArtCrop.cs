using System.Runtime.CompilerServices;
using System.Windows;
using System.Windows.Media;
using System.Windows.Media.Imaging;

namespace Tempus.Desktop.UI;

/// <summary>
/// Where to cut a small tile out of a wide banner. Banners run to 5:1 and the character often stands
/// to one side, so the middle can be empty sky; take the stretch with the most detail and colour instead.
/// </summary>
internal static class ArtCrop
{
    private static readonly ConditionalWeakTable<BitmapSource, StrongBox<Rect>> Seen = new();

    public static ImageBrush Brush(BitmapSource art, double aspect)
    {
        var box = Seen.GetValue(art, a => new StrongBox<Rect>(Busiest(a, aspect)));
        return new ImageBrush(art) { Stretch = Stretch.UniformToFill, Viewbox = box.Value, ViewboxUnits = BrushMappingMode.RelativeToBoundingBox };
    }

    internal static Rect Busiest(BitmapSource art, double aspect)
    {
        var whole = new Rect(0, 0, 1, 1);
        try
        {
            // A small copy is plenty to find where things happen.
            double scale = 128.0 / art.PixelWidth;
            BitmapSource small = new FormatConvertedBitmap(new TransformedBitmap(art, new ScaleTransform(scale, scale)), PixelFormats.Bgra32, null, 0);
            int w = small.PixelWidth, h = small.PixelHeight;
            int win = (int)Math.Round(h * aspect);
            if (w < 4 || h < 4 || win >= w) return whole;

            var px = new byte[w * h * 4];
            small.CopyPixels(px, w * 4, 0);
            double Luma(int x, int y) { int i = (y * w + x) * 4; return 0.114 * px[i] + 0.587 * px[i + 1] + 0.299 * px[i + 2]; }

            var column = new double[w];
            for (int x = 1; x < w; x++)
                for (int y = 1; y < h; y++)
                {
                    int i = (y * w + x) * 4;
                    int max = Math.Max(px[i], Math.Max(px[i + 1], px[i + 2])), min = Math.Min(px[i], Math.Min(px[i + 1], px[i + 2]));
                    column[x] += Math.Abs(Luma(x, y) - Luma(x - 1, y)) + Math.Abs(Luma(x, y) - Luma(x, y - 1)) + 0.25 * (max - min);
                }

            int best = (w - win) / 2;
            double bestScore = double.MinValue, sum = column.Take(win).Sum();
            for (int x = 0; x + win <= w; x++)
            {
                if (x > 0) sum += column[x + win - 1] - column[x - 1];
                // A light pull towards the middle, so a flat picture stays centred.
                double offCentre = Math.Abs(x + win / 2.0 - w / 2.0) / (w / 2.0);
                double score = sum * (1 - 0.15 * offCentre);
                if (score > bestScore) { bestScore = score; best = x; }
            }
            return new Rect((double)best / w, 0, (double)win / w, 1);
        }
        catch { return whole; }
    }
}
