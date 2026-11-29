# Builds the Windows installer into dist\installer, the folder a release is made from:
#   Signum-Setup-<version>.exe   per-user installer (no admin), .NET included
#   Signum-<version>.apk         the Android app, copied from dist\ when it's been built for this version
#   SHA256SUMS.txt               checksums for both; the in-app updaters check every download against it
# The version comes from <Version> in Tempus.Desktop.csproj, unless -Version is given.
# Needs the sync engine built first: python engine/build.py windows

param([string]$Version)

$ErrorActionPreference = 'Stop'
$here = $PSScriptRoot
$desktop = Split-Path -Parent $here
$repo = Split-Path -Parent $desktop
$project = Join-Path $desktop 'Tempus.Desktop\Tempus.Desktop.csproj'
$out = Join-Path $repo 'dist\installer'

$dotnet = 'C:\Program Files\dotnet\dotnet.exe'
if (-not (Test-Path $dotnet)) {
    $dotnet = (Get-Command dotnet -ErrorAction SilentlyContinue).Source
    if (-not $dotnet) { throw "dotnet not found" }
}
if (-not (Test-Path (Join-Path $repo 'engine\out\windows-amd64\signum-sync.exe'))) {
    throw "The sync engine isn't built. Run: python engine/build.py windows"
}

if (-not $Version) {
    [xml]$proj = Get-Content $project
    $Version = ($proj.Project.PropertyGroup | Where-Object { $_.Version } | Select-Object -First 1).Version
}
Write-Host "Version $Version"

$publish = Join-Path $env:TEMP "Signum-publish-$Version"
if (Test-Path $publish) { Remove-Item -Recurse -Force $publish }
Write-Host "Publishing self-contained build..."
& $dotnet publish $project -c Release -r win-x64 --self-contained true `
    -p:PublishSingleFile=true -p:EnableCompressionInSingleFile=true -p:IncludeNativeLibrariesForSelfExtract=true `
    -p:DebugType=none "-p:Version=$Version" -o $publish
if ($LASTEXITCODE -ne 0) { throw "publish failed" }

New-Item -ItemType Directory -Force $out | Out-Null
# Older builds go; one that's open (an installer running right now) stays until next time.
foreach ($f in Get-ChildItem $out -File) {
    try { Remove-Item $f.FullName -ErrorAction Stop } catch { Write-Host "Kept $($f.Name): it's in use." }
}

$iscc = @(
    "$env:LOCALAPPDATA\Programs\Inno Setup 6\ISCC.exe",
    "C:\Program Files (x86)\Inno Setup 6\ISCC.exe",
    "C:\Program Files\Inno Setup 6\ISCC.exe"
) | Where-Object { Test-Path $_ } | Select-Object -First 1
if (-not $iscc) { $iscc = (Get-Command ISCC.exe -ErrorAction SilentlyContinue).Source }
if (-not $iscc) { throw "Inno Setup not found. Install it from https://jrsoftware.org/isdl.php and re-run." }

Write-Host "Compiling the installer..."
& $iscc "/DAppVersion=$Version" "/DPublishDir=$publish" (Join-Path $here 'Signum.iss')
if ($LASTEXITCODE -ne 0) { throw "ISCC failed" }
Remove-Item -Recurse -Force $publish

# The Android build for the same version joins it, so one release and one checksum file serve both apps.
$apk = Join-Path $repo "dist\Signum-$Version.apk"
if (Test-Path $apk) { Copy-Item $apk $out }
else { Write-Host "No dist\Signum-$Version.apk yet: build the Android app for $Version and run this again before releasing." }

Get-ChildItem $out -File | Where-Object { $_.Extension -in '.exe', '.apk' } | ForEach-Object {
    "$((Get-FileHash $_.FullName -Algorithm SHA256).Hash.ToLower())  $($_.Name)"
} | Set-Content (Join-Path $out 'SHA256SUMS.txt') -Encoding ascii

Get-ChildItem $out | Format-Table Name, @{ n = 'Size (MB)'; e = { [math]::Round($_.Length / 1MB, 1) } } -AutoSize
