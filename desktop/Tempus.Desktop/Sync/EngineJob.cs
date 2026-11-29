using System.Diagnostics;
using System.Runtime.InteropServices;

namespace Tempus.Desktop.Sync;

/// <summary>
/// A Windows job object that ends the sync engine together with Signum, however Signum ends: quit,
/// crash, or killed at shutdown. Only the engine joins it, so VLC started from Signum is never affected.
/// </summary>
internal static class EngineJob
{
    private const int ExtendedLimitInformation = 9;
    private const uint KillOnJobClose = 0x2000;

    // Kept for Signum's whole life: when Windows closes this last handle, every process in the job ends.
    private static readonly IntPtr Handle = Create();

    public static void Add(Process p)
    {
        if (Handle == IntPtr.Zero) return;
        try { AssignProcessToJobObject(Handle, p.Handle); } catch { /* exited already */ }
    }

    /// <summary>Engine processes from <paramref name="exePath"/> that aren't in the job yet (the worker the first one started).</summary>
    public static void AddLeftoversOf(string exePath)
    {
        if (Handle == IntPtr.Zero) return;
        foreach (var p in Process.GetProcessesByName(Path.GetFileNameWithoutExtension(exePath)))
        {
            try
            {
                if (string.Equals(p.MainModule?.FileName, exePath, StringComparison.OrdinalIgnoreCase)
                    && IsProcessInJob(p.Handle, Handle, out bool inJob) && !inJob)
                    AssignProcessToJobObject(Handle, p.Handle);
            }
            catch { /* not ours, or gone */ }
            finally { p.Dispose(); }
        }
    }

    private static IntPtr Create()
    {
        IntPtr job = CreateJobObject(IntPtr.Zero, null);
        if (job == IntPtr.Zero) return job;
        var info = new ExtendedLimit { Basic = new BasicLimit { LimitFlags = KillOnJobClose } };
        int size = Marshal.SizeOf<ExtendedLimit>();
        IntPtr buf = Marshal.AllocHGlobal(size);
        try
        {
            Marshal.StructureToPtr(info, buf, false);
            if (!SetInformationJobObject(job, ExtendedLimitInformation, buf, (uint)size)) { CloseHandle(job); return IntPtr.Zero; }
        }
        finally { Marshal.FreeHGlobal(buf); }
        return job;
    }

    [StructLayout(LayoutKind.Sequential)]
    private struct BasicLimit
    {
        public long PerProcessUserTimeLimit, PerJobUserTimeLimit;
        public uint LimitFlags;
        public UIntPtr MinimumWorkingSetSize, MaximumWorkingSetSize;
        public uint ActiveProcessLimit;
        public UIntPtr Affinity;
        public uint PriorityClass, SchedulingClass;
    }

    [StructLayout(LayoutKind.Sequential)]
    private struct IoCounters { public ulong A, B, C, D, E, F; }

    [StructLayout(LayoutKind.Sequential)]
    private struct ExtendedLimit
    {
        public BasicLimit Basic;
        public IoCounters Io;
        public UIntPtr ProcessMemoryLimit, JobMemoryLimit, PeakProcessMemoryUsed, PeakJobMemoryUsed;
    }

    [DllImport("kernel32.dll", CharSet = CharSet.Unicode)] private static extern IntPtr CreateJobObject(IntPtr attributes, string? name);
    [DllImport("kernel32.dll")] private static extern bool SetInformationJobObject(IntPtr job, int infoClass, IntPtr info, uint length);
    [DllImport("kernel32.dll")] private static extern bool AssignProcessToJobObject(IntPtr job, IntPtr process);
    [DllImport("kernel32.dll")] private static extern bool IsProcessInJob(IntPtr process, IntPtr job, out bool result);
    [DllImport("kernel32.dll")] private static extern bool CloseHandle(IntPtr handle);
}
