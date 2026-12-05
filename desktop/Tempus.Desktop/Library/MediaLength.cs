using System.Runtime.InteropServices;
using Tempus.Desktop.Diagnostics;

namespace Tempus.Desktop.Library;

/// <summary>
/// A video's length as Windows knows it (the Length column in Explorer), read from the file's properties.
/// No decoding and no extra components: Windows' own property handlers answer, and fast.
/// </summary>
public static class MediaLength
{
    /// <summary>Milliseconds, or null when Windows can't tell (no handler for the format, unreadable file).</summary>
    public static long? Of(string path)
    {
        IPropertyStore? store = null;
        var value = new PropVariant();
        try
        {
            var iid = typeof(IPropertyStore).GUID;
            SHGetPropertyStoreFromParsingName(path, IntPtr.Zero, GpsFastPropertiesOnly, ref iid, out store);
            var key = Duration;
            store.GetValue(ref key, out value);
            // VT_UI8, in 100 ns units.
            return value.Type == 21 && value.Number > 0 ? (long)(value.Number / 10_000) : null;
        }
        catch (Exception ex)
        {
            Log.Line($"[library] no length for {Path.GetFileName(path)}: {ex.GetType().Name}");
            return null;
        }
        finally
        {
            PropVariantClear(ref value);
            if (store != null) Marshal.ReleaseComObject(store);
        }
    }

    private const int GpsFastPropertiesOnly = 0x2;

    // System.Media.Duration
    private static readonly PropertyKey Duration = new(new Guid("64440490-4C8B-11D1-8B70-080036B11A03"), 3);

    [StructLayout(LayoutKind.Sequential, Pack = 4)]
    private readonly struct PropertyKey(Guid format, uint id)
    {
        public readonly Guid Format = format;
        public readonly uint Id = id;
    }

    [StructLayout(LayoutKind.Explicit, Size = 24)]
    private struct PropVariant
    {
        [FieldOffset(0)] public ushort Type;
        [FieldOffset(8)] public ulong Number;
    }

    [ComImport, Guid("886D8EEB-8CF2-4446-8D02-CDBA1DBDCF99"), InterfaceType(ComInterfaceType.InterfaceIsIUnknown)]
    private interface IPropertyStore
    {
        void GetCount(out uint count);
        void GetAt(uint index, out PropertyKey key);
        void GetValue(ref PropertyKey key, out PropVariant value);
        void SetValue(ref PropertyKey key, ref PropVariant value);
        void Commit();
    }

    [DllImport("shell32.dll", CharSet = CharSet.Unicode, PreserveSig = false)]
    private static extern void SHGetPropertyStoreFromParsingName(
        string path, IntPtr bindContext, int flags, ref Guid iid, [MarshalAs(UnmanagedType.Interface)] out IPropertyStore store);

    [DllImport("ole32.dll")]
    private static extern int PropVariantClear(ref PropVariant value);
}
