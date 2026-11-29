# Signum

Pick up where you left off, on any of your devices. You keep watching in VLC; Signum remembers where you stopped and which episodes you've finished, and keeps that in step between your Windows PC and your Android phones and tablets.

No server, no account, no cloud. Your devices talk to each other directly.

![Signum's Shows window on Windows: a show with its seasons, the episode in progress and a Continue button](docs/images/pc-shows.png)

## What it does

- Stop an episode on the PC at 18:33, open it on your phone later, and VLC starts at 18:33. Works the other way round too, and with as many devices as you like.
- Episodes are matched by name, not by file. Your phone's copy and your PC's copy don't have to be the same file, or even the same quality.
- Watched marks follow you around. Past 90% (you can change that) an episode counts as watched.
- A shows view on both apps: what you're in the middle of, what's next, what you've finished, with a button to play the next one. A show's folder holds the show, so its seasons, spin-off series, specials and extras sit together. Optional artwork, and favourites that follow you to every device.
- On Windows: "Continue watching" in the tray, and "Play next episode with Signum" for a show's folder, under Send to when you right-click it.
- Pairing is one QR code. Each new device only has to pair once, with any of your others.

## In pictures

<p>
  <img src="docs/images/phone-shows.png" width="270" alt="Shows on Android, with what's next for each">
  <img src="docs/images/phone-show.png" width="270" alt="A show on Android, by season, with the episode in progress">
</p>

![One show made of two series, picked from the buttons above the episodes](docs/images/pc-grouped.png)

![Pairing a phone: scan the code once](docs/images/pc-pair.png)

The shows in these pictures are made up, and so is their artwork.

## How it works, briefly

VLC stays the player. On Windows, Signum reads VLC's position through VLC's own web interface, which Signum sets to listen on your PC only. On Android it reads what VLC reports to the system's media controls, which is why it asks for notification access (it never reads your notifications).

Each device writes its own small history file. A bundled copy of [Syncthing](https://syncthing.net) carries those files between your devices, encrypted, and every device takes the newest entry per episode. The file format is in [spec/FORMAT.md](spec/FORMAT.md).

## Get it

Only from this repository's [releases page](https://github.com/AemiliusXIV/Signum/releases). Signum is free and always will be. A copy from anywhere else may not be genuine.

- **Windows 10 or 11, 64-bit:** run `Signum-Setup-<version>.exe`. It installs for your user only, no admin needed. The installer isn't code-signed yet, so Windows may say it "protected your PC" the first time: choose More info, then Run anyway. The release's `SHA256SUMS.txt` lets you check the download is the one published here.
- **Android 8 or newer, 64-bit** (nearly every phone and tablet from the last several years): install `Signum-<version>.apk`. Android will ask you to allow installs from your browser or file manager first.

Then follow [docs/SETUP.md](docs/SETUP.md). It takes about five minutes.

## Building it yourself

- Windows app: .NET 10 SDK, then `dotnet build desktop/Tempus.slnx` and `dotnet test desktop/Tempus.slnx` (the test run alone doesn't build the app). The installer needs Inno Setup 6: `desktop/installer/build.ps1`.
- Android app: JDK 17 and the Android SDK, then `./gradlew :app:assembleDebug` in `android/`.
- The sync engine: `python engine/build.py windows` and `python engine/build.py android` build it from Syncthing's signed source (the script fetches Go and checks it against a pinned checksum; Android also needs the NDK). `python engine/licences.py` then collects the licence texts of everything inside it. See [engine/README.md](engine/README.md).

## Licence

Source-available; see [LICENSE](LICENSE). Third-party parts keep their own licences, listed in [NOTICE](NOTICE). Signum works with VLC but isn't made by, affiliated with or endorsed by VideoLAN.

Privacy: [PRIVACY.md](PRIVACY.md). Found a security problem? [SECURITY.md](SECURITY.md).
