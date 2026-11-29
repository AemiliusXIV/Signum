using System.Buffers.Binary;

namespace Tempus.Core;

/// <summary>OpenSubtitles-style hash: size + 64-bit word sums of the first and last 64 KiB.</summary>
public static class FileHash
{
    private const int Chunk = 65536;

    public static string Compute(string path)
    {
        using var fs = new FileStream(path, FileMode.Open, FileAccess.Read, FileShare.ReadWrite | FileShare.Delete);
        return Compute(fs);
    }

    public static string Compute(Stream seekable)
    {
        long size = seekable.Length;
        ulong h = unchecked((ulong)size);

        h = unchecked(h + SumWords(Read(seekable, 0, (int)Math.Min(Chunk, size))));
        h = unchecked(h + SumWords(Read(seekable, Math.Max(0, size - Chunk), (int)Math.Min(Chunk, size))));
        return h.ToString("x16");
    }

    private static byte[] Read(Stream s, long offset, int count)
    {
        var buf = new byte[count];
        s.Seek(offset, SeekOrigin.Begin);
        s.ReadExactly(buf);
        return buf;
    }

    private static ulong SumWords(byte[] data)
    {
        ulong sum = 0;
        int i = 0;
        for (; i + 8 <= data.Length; i += 8)
            sum = unchecked(sum + BinaryPrimitives.ReadUInt64LittleEndian(data.AsSpan(i, 8)));
        if (i < data.Length)
        {
            Span<byte> tail = stackalloc byte[8];
            data.AsSpan(i).CopyTo(tail);
            sum = unchecked(sum + BinaryPrimitives.ReadUInt64LittleEndian(tail));
        }
        return sum;
    }
}
