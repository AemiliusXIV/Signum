using System.Diagnostics;
using System.Net;
using System.Net.Http.Json;
using System.Net.NetworkInformation;
using System.Net.Sockets;
using System.Security.Cryptography;
using System.Text.Json;
using System.Text.Json.Nodes;
using System.Text.RegularExpressions;
using Tempus.Core;
using Tempus.Desktop.Diagnostics;
using Tempus.Desktop.Settings;

namespace Tempus.Desktop.Sync;

/// <summary>
/// Signum's own Syncthing engine: started hidden, with its own settings, identity and
/// ports, so a separately installed Syncthing keeps working beside it. Driven over its
/// local REST API with a key only Signum knows.
/// </summary>
public sealed class EngineHost : IDisposable
{
    public sealed record Device(string Id, string Name, bool Connected);

    private Process? _process;
    private HttpClient? _http;
    private Task? _stopping;

    /// <summary>A device was trusted here (engine device ID), so an old removal of it no longer stands.</summary>
    public event Action<string>? Paired;
    /// <summary>The user removed a device here (engine device ID); the other devices hear of it through the progress file.</summary>
    public event Action<string>? Removed;

    public string Home => Path.Combine(AppSettings.DataDir, "engine");
    public string SyncDir => AppSettings.EngineSyncDir;
    public string DeviceId { get; private set; } = "";

    /// <summary>This PC's engine ID once started, so its own name file isn't taken for another device's.</summary>
    public static string OwnId { get; private set; } = "";

    /// <summary>
    /// Who already uses <paramref name="name"/>, or null when it's free. The name is also this PC's
    /// progress file, so two devices sharing one would write into the same file. Checks the names
    /// other devices announce and every progress file, which covers names they used before.
    /// </summary>
    public static string? NameTakenBy(Settings.AppSettings settings, string name)
    {
        if (name == settings.DeviceId) return null;
        try
        {
            if (settings.BuiltInSync && Directory.Exists(Settings.AppSettings.EngineSyncDir))
            {
                foreach (var f in Directory.GetFiles(Settings.AppSettings.EngineSyncDir, "name-*.txt"))
                {
                    string id = Path.GetFileNameWithoutExtension(f)["name-".Length..];
                    if (id != OwnId && File.ReadAllText(f).Trim() == name) return $"Your device \"{name}\" already uses this name.";
                }
            }
            if (File.Exists(Path.Combine(settings.ProgressFolder, ProgressStore.FileNameFor(name))))
                return "Another of your devices uses, or used, this name.";
        }
        catch { /* folder unreadable: don't block the user over it */ }
        return null;
    }
    public bool Running => _process is { HasExited: false } && DeviceId.Length > 0;

    public static string ExePath => Path.Combine(AppContext.BaseDirectory, "engine", "signum-sync.exe");

    // One start at a time: a second caller (setup's Start sync and the retry timer, say) waits, then finds it
    // running. Two at once would have the second kill the first's engine as a leftover.
    private readonly SemaphoreSlim _startGate = new(1, 1);

    public async Task StartAsync(CancellationToken ct = default)
    {
        await _startGate.WaitAsync(ct);
        try { await StartOnceAsync(ct); }
        finally { _startGate.Release(); }
    }

    private async Task StartOnceAsync(CancellationToken ct)
    {
        if (Running) return;
        if (!File.Exists(ExePath)) throw new FileNotFoundException("Signum's sync engine is missing. Reinstall Signum to put it back.", ExePath);
        Directory.CreateDirectory(Home);
        StopLeftovers();
        Directory.CreateDirectory(SyncDir);

        string config = Path.Combine(Home, "config.xml");
        if (!File.Exists(config)) await RunToEndAsync("generate", $"--home={Home}");
        // Also when a first start was cut short right after the engine wrote its settings.
        if (!File.ReadAllText(config).Contains($"tcp://0.0.0.0:{Pairing.ListenPort}", StringComparison.Ordinal)) PatchConfig(config);
        LockGui(config);

        string apiKey = Convert.ToHexStringLower(RandomNumberGenerator.GetBytes(16)); // new every start
        int guiPort = FreePort();
        var psi = new ProcessStartInfo(ExePath)
        {
            UseShellExecute = false,
            CreateNoWindow = true,
            RedirectStandardOutput = true,
            RedirectStandardError = true,
        };
        foreach (var a in new[] { "serve", $"--home={Home}", "--no-browser", "--no-restart", "--no-upgrade",
                                  $"--gui-address=127.0.0.1:{guiPort}", $"--gui-apikey={apiKey}",
                                  $"--log-file={Path.Combine(Home, "engine.log")}" })
            psi.ArgumentList.Add(a);
        psi.Environment["STNODEFAULTFOLDER"] = "1";
        psi.Environment["STNOUPGRADE"] = "1";
        _process = Process.Start(psi) ?? throw new InvalidOperationException("Couldn't start the sync engine.");
        EngineJob.Add(_process);
        try { File.WriteAllText(PidFile, _process.Id.ToString(System.Globalization.CultureInfo.InvariantCulture)); } catch { /* only for cleanup */ }
        _process.OutputDataReceived += (_, _) => { };
        _process.ErrorDataReceived += (_, _) => { };
        _process.BeginOutputReadLine();
        _process.BeginErrorReadLine();

        _http = new HttpClient { BaseAddress = new Uri($"http://127.0.0.1:{guiPort}/"), Timeout = TimeSpan.FromSeconds(5) };
        _http.DefaultRequestHeaders.Add("X-API-Key", apiKey);

        for (int i = 0; i < 60 && DeviceId.Length == 0; i++)
        {
            ct.ThrowIfCancellationRequested();
            try { DeviceId = OwnId = (await GetAsync("rest/system/status"))!["myID"]!.GetValue<string>(); }
            catch { await Task.Delay(500, ct); }
        }
        if (DeviceId.Length == 0) throw new TimeoutException("The sync engine didn't start.");
        // The engine runs as two processes (a watcher and the worker it starts); the worker exists by now.
        EngineJob.AddLeftoversOf(ExePath);
        await EnsureFolderAsync();
        try { await EnsureIntroducersAsync(); } catch (Exception ex) { Log.Line($"[engine] introducer update failed: {ex.Message}"); }
        Log.Line($"[engine] up as {DeviceId[..7]} on gui port {guiPort}");
    }

    /// <summary>What this PC's QR code carries; the session is new for every code shown.</summary>
    public Pairing.Invite Invite(string name, string session) => new(DeviceId, name, LanAddresses(), session);

    /// <summary>
    /// Our name for every paired device: name-&lt;id&gt;.txt in the shared folder syncs like the
    /// progress files, so a rename shows up everywhere. Also our own engine config, which is
    /// what a device asking to pair sees first.
    /// </summary>
    public async Task AnnounceNameAsync(string name)
    {
        if (!Running) return;
        string f = Path.Combine(SyncDir, $"name-{DeviceId}.txt");
        if (!File.Exists(f) || File.ReadAllText(f).Trim() != name)
        {
            File.WriteAllText(f, name);
            await ScanNowAsync(Path.GetFileName(f));
        }
        var me = (await GetAsync($"rest/config/devices/{DeviceId}"))!.AsObject();
        if ((string?)me["name"] != name)
        {
            me["name"] = name;
            await PutAsync($"rest/config/devices/{DeviceId}", me);
        }
    }

    private string? AnnouncedName(string id)
    {
        try
        {
            string f = Path.Combine(SyncDir, $"name-{id}.txt");
            string n = File.Exists(f) ? File.ReadAllText(f).Trim() : "";
            return n.Length == 0 ? null : n.Length > 40 ? n[..40] : n;
        }
        catch { return null; }
    }

    public async Task<IReadOnlyList<(string Id, string Name)>> PendingAsync()
    {
        var pending = (await GetAsync("rest/cluster/pending/devices"))?.AsObject();
        return pending == null ? [] : pending.Select(kv => (kv.Key, (string?)kv.Value?["name"] ?? "device")).ToList();
    }

    /// <summary>Trust the device and share the folder with it.</summary>
    public async Task AcceptAsync(string id, string name, IEnumerable<string>? addresses = null)
    {
        var addr = (addresses ?? []).Append("dynamic").Distinct().ToArray();
        await PutAsync($"rest/config/devices/{id}", new JsonObject
        {
            ["deviceID"] = id,
            ["name"] = name,
            ["addresses"] = new JsonArray(addr.Select(a => (JsonNode)a).ToArray()),
            // Both ways, so a new device pairs once with any device in the group and learns the rest.
            ["introducer"] = true,
            ["autoAcceptFolders"] = false,
        });
        var folder = (await GetAsync($"rest/config/folders/{Pairing.FolderId}"))!.AsObject();
        var devices = folder["devices"]!.AsArray();
        if (!devices.Any(d => (string?)d?["deviceID"] == id)) devices.Add(new JsonObject { ["deviceID"] = id });
        await PutAsync($"rest/config/folders/{Pairing.FolderId}", folder);
        Log.Line($"[engine] paired with {name} ({id[..7]})");
        Paired?.Invoke(id);
    }

    /// <summary>"Remove this device": no more syncing with it from here, and the other devices are told.</summary>
    public async Task RemoveAsync(string id)
    {
        await DropAsync(id);
        Log.Line($"[engine] removed {id[..7]}");
        Removed?.Invoke(id);
    }

    /// <summary>Devices removed on another device (spec "Shared choices", <c>gone:</c>) leave this engine too.</summary>
    public async Task ApplyRemovalsAsync(IReadOnlySet<string> gone)
    {
        if (!Running || gone.Count == 0) return;
        foreach (var d in (await GetAsync("rest/config/devices"))!.AsArray())
        {
            string id = (string)d!["deviceID"]!;
            if (id != DeviceId && gone.Contains(id))
            {
                await DropAsync(id);
                Log.Line($"[engine] removed {id[..7]} (removed on another device)");
            }
        }
    }

    private async Task DropAsync(string id)
    {
        var folder = (await GetAsync($"rest/config/folders/{Pairing.FolderId}"))!.AsObject();
        var kept = new JsonArray(folder["devices"]!.AsArray().Where(d => (string?)d?["deviceID"] != id).Select(d => d!.DeepClone()).ToArray());
        folder["devices"] = kept;
        await PutAsync($"rest/config/folders/{Pairing.FolderId}", folder);
        using var r = await _http!.DeleteAsync($"rest/config/devices/{id}");
        r.EnsureSuccessStatusCode();
    }

    public async Task RejectAsync(string id)
    {
        using var r = await _http!.DeleteAsync($"rest/cluster/pending/devices?device={id}");
        r.EnsureSuccessStatusCode();
    }

    /// <summary>Look at this file now rather than at the next periodic scan, so it goes out straight away.</summary>
    public async Task ScanNowAsync(string fileName)
    {
        try
        {
            using var r = await _http!.PostAsync($"rest/db/scan?folder={Pairing.FolderId}&sub={Uri.EscapeDataString(fileName)}", null);
        }
        catch { /* the periodic scan still catches it */ }
    }

    public async Task<IReadOnlyList<Device>> DevicesAsync()
    {
        var devices = (await GetAsync("rest/config/devices"))!.AsArray();
        var conns = (await GetAsync("rest/system/connections"))!["connections"]!.AsObject();
        return devices
            .Select(d => ((string)d!["deviceID"]!, (string?)d["name"] ?? ""))
            .Where(d => d.Item1 != DeviceId)
            .Select(d => new Device(d.Item1, AnnouncedName(d.Item1) ?? d.Item2, (bool?)conns[d.Item1]?["connected"] ?? false))
            .ToList();
    }

    public Task StopAsync() => Task.Run(() => Stop(TimeSpan.FromSeconds(10)));

    /// <summary>
    /// Asks the engine to shut down, then ends it if it's still there when <paramref name="budget"/> runs out.
    /// Ending it is safe: it only carries files between devices, and Signum writes the progress itself.
    /// Runs on whatever thread calls it and never waits for the UI thread, which may be the one waiting here.
    /// </summary>
    public void Stop(TimeSpan budget)
    {
        if (_process is not { HasExited: false } p) return;
        var sw = Stopwatch.StartNew();
        var http = _http;
        if (http != null)
            try { Task.Run(() => http.PostAsync("rest/system/shutdown", null)).Wait(TimeSpan.FromMilliseconds(Math.Min(1000, budget.TotalMilliseconds / 2))); }
            catch { /* already going */ }
        var left = budget - sw.Elapsed;
        try { if (left <= TimeSpan.Zero || !p.WaitForExit(left)) p.Kill(entireProcessTree: true); }
        catch { /* gone in the meantime */ }
        DeviceId = "";
        Log.Line($"[engine] stopped in {sw.ElapsedMilliseconds} ms");
    }

    /// <summary>Windows is logging off or shutting down: start stopping now, without holding up its question.</summary>
    public void BeginStop() => _stopping ??= Task.Run(() => Stop(TimeSpan.FromSeconds(1.5)));

    public void Dispose()
    {
        try
        {
            if (_stopping != null) _stopping.Wait(TimeSpan.FromSeconds(2));
            else Stop(TimeSpan.FromSeconds(3));
        }
        catch { /* best effort; the job ends the engine with us anyway */ }
        _process?.Dispose();
        _http?.Dispose();
    }

    // ------------------------------------------------------------------ helpers

    /// <summary>
    /// An engine left behind by a Signum that crashed or was killed still holds our
    /// database, and a new one couldn't start. Only ever ours: same exe file as ExePath.
    /// </summary>
    private string PidFile => Path.Combine(Home, "engine.pid");

    private void StopLeftovers()
    {
        var pids = new HashSet<int>();
        try { if (int.TryParse(File.ReadAllText(PidFile), out int pid)) pids.Add(pid); } catch { /* none written yet */ }
        foreach (var p in Process.GetProcessesByName("signum-sync"))
        {
            try
            {
                // The one we started last time (wherever Signum lived then), or one from this install.
                if (pids.Contains(p.Id) || string.Equals(p.MainModule?.FileName, ExePath, StringComparison.OrdinalIgnoreCase))
                {
                    Log.Line($"[engine] stopping a leftover engine (pid {p.Id})");
                    p.Kill(entireProcessTree: true);
                    p.WaitForExit(5000);
                }
            }
            catch { /* not ours to inspect, or already gone */ }
            finally { p.Dispose(); }
        }
    }

    /// <summary>Devices paired by early builds didn't have the introducer flag yet.</summary>
    private async Task EnsureIntroducersAsync()
    {
        foreach (var d in (await GetAsync("rest/config/devices"))!.AsArray())
        {
            if (d is not JsonObject o || (string?)o["deviceID"] == DeviceId || ((bool?)o["introducer"] ?? false)) continue;
            o["introducer"] = true;
            await PutAsync($"rest/config/devices/{(string)o["deviceID"]!}", o.DeepClone());
        }
    }

    private async Task EnsureFolderAsync()
    {
        try { await GetAsync($"rest/config/folders/{Pairing.FolderId}"); return; }
        catch (HttpRequestException e) when (e.StatusCode == HttpStatusCode.NotFound) { }
        await PutAsync($"rest/config/folders/{Pairing.FolderId}", new JsonObject
        {
            ["id"] = Pairing.FolderId,
            ["label"] = "Signum",
            ["path"] = SyncDir,
            ["type"] = "sendreceive",
            ["fsWatcherEnabled"] = true,
            ["fsWatcherDelayS"] = 1,
            ["rescanIntervalS"] = 60,
        });
    }

    // The engine's own web page gets a login nobody has: a hash of a random password that was thrown away.
    // Without one, other programs and other Windows accounts on this PC could open it and drive sync.
    // Signum itself never logs in; it uses the API key.
    private const string LockedGui = "<user>signum</user><password>$2a$10$bxElpxkqzfiuI9ZRyuslt.Ybc.k1kMeOHYCw1KwJrqBzrYt8K0URi</password>";

    /// <summary>Checked on every start, so an engine set up by an older Signum gets the lock too.</summary>
    private static void LockGui(string path)
    {
        string text = File.ReadAllText(path);
        if (text.Contains(LockedGui, StringComparison.Ordinal)) return;
        string x = Regex.Replace(text, "<user>[^<]*</user>", "");
        x = Regex.Replace(x, "<password>[^<]*</password>", "");
        var gui = Regex.Match(x, "<gui\\b[^>]*>");
        if (!gui.Success) return;
        File.WriteAllText(path, x.Insert(gui.Index + gui.Length, LockedGui));
    }

    /// <summary>Own port, no usage or crash reports, no self-updates: Signum ships engine updates.</summary>
    private static void PatchConfig(string path)
    {
        string x = File.ReadAllText(path);
        x = Regex.Replace(x, "<listenAddress>[^<]*</listenAddress>", "");
        x = x.Replace("<options>",
            $"<options><listenAddress>tcp://0.0.0.0:{Pairing.ListenPort}</listenAddress>" +
            $"<listenAddress>quic://0.0.0.0:{Pairing.ListenPort}</listenAddress>" +
            "<listenAddress>dynamic+https://relays.syncthing.net/endpoint</listenAddress>");
        x = Regex.Replace(x, "<urAccepted>-?\\d+</urAccepted>", "<urAccepted>-1</urAccepted>");
        x = Regex.Replace(x, "<autoUpgradeIntervalH>\\d+</autoUpgradeIntervalH>", "<autoUpgradeIntervalH>0</autoUpgradeIntervalH>");
        x = Regex.Replace(x, "<crashReportingEnabled>\\w+</crashReportingEnabled>", "<crashReportingEnabled>false</crashReportingEnabled>");
        File.WriteAllText(path, x);
    }

    private static List<string> LanAddresses() => NetworkInterface.GetAllNetworkInterfaces()
        .Where(n => n.OperationalStatus == OperationalStatus.Up && n.NetworkInterfaceType != NetworkInterfaceType.Loopback)
        .SelectMany(n => n.GetIPProperties().UnicastAddresses)
        .Where(a => a.Address.AddressFamily == AddressFamily.InterNetwork && !IPAddress.IsLoopback(a.Address)
                    && !a.Address.ToString().StartsWith("169.254."))
        .Select(a => $"tcp://{a.Address}:{Pairing.ListenPort}")
        .Distinct()
        .Take(4)
        .ToList();

    private static int FreePort()
    {
        var l = new TcpListener(IPAddress.Loopback, 0);
        l.Start();
        int port = ((IPEndPoint)l.LocalEndpoint).Port;
        l.Stop();
        return port;
    }

    private async Task RunToEndAsync(params string[] args)
    {
        var psi = new ProcessStartInfo(ExePath) { UseShellExecute = false, CreateNoWindow = true, RedirectStandardOutput = true, RedirectStandardError = true };
        foreach (var a in args) psi.ArgumentList.Add(a);
        psi.Environment["STNODEFAULTFOLDER"] = "1";
        using var p = Process.Start(psi)!;
        await p.WaitForExitAsync();
        if (p.ExitCode != 0) throw new InvalidOperationException($"sync engine '{args[0]}' failed: {await p.StandardError.ReadToEndAsync()}");
    }

    private async Task<JsonNode?> GetAsync(string path)
    {
        using var r = await _http!.GetAsync(path);
        r.EnsureSuccessStatusCode();
        return JsonNode.Parse(await r.Content.ReadAsStringAsync());
    }

    private async Task PutAsync(string path, JsonNode body)
    {
        using var r = await _http!.PutAsync(path, JsonContent.Create(body, options: new JsonSerializerOptions()));
        r.EnsureSuccessStatusCode();
    }
}
