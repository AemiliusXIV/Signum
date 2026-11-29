# Security

## Reporting a problem

Please don't open a public issue for a security problem. Use GitHub's private reporting instead: the **Security** tab of this repository, then **Report a vulnerability**. I'll answer as soon as I can, usually within a week.

Only the latest release gets fixes.

## What's exposed, and how it's protected

- **The sync engine** (Syncthing) listens on port 22100 for your other devices. Connections are TLS, and only devices you paired are accepted. Pairing shows a six-digit code on both screens, worked out from both devices' ids and a one-off session number, so a device in the middle would show a different code. Accept only when the codes match. Like every Syncthing, it also announces itself on your local network (UDP port 21027) so your devices nearby find each other, and may ask your router to forward its port (UPnP or NAT-PMP).
- **The engine's control interface** is on `127.0.0.1` only, with a random key that changes every start. Its web page is locked with a login nobody has, so other apps on your phone, or other accounts on your PC, can't use it to change sync.
- **VLC's web interface** (Windows) is VLC's own. When Signum switches it on for you, it listens on `127.0.0.1` only (port 8080 unless you changed it), behind a random password. If you had switched it on yourself before, Signum leaves those settings as they are.
- **On Android**, notification access is used only to see VLC's media session. Signum doesn't read notifications.
- **The engine itself** is Syncthing, built from Syncthing's signed source on both platforms; the source's signature is checked against pinned keys before building. On Windows only its file labels and icon are changed, to "Signum sync". The exact version is in `engine/versions.json`.

## What Signum changes on your device

Everything here can be seen and undone. Nothing needs administrator rights.

**Windows**
- Installs for your account only, in `%LOCALAPPDATA%\Programs\Signum`, and keeps its data in `%APPDATA%\Signum` and `%LOCALAPPDATA%\Signum`.
- **Start with Windows** (if ticked) adds one value, `Signum`, under `HKEY_CURRENT_USER\Software\Microsoft\Windows\CurrentVersion\Run`.
- **Folder menu** (if on) adds a "Play next episode with Signum" entry for folders under `HKEY_CURRENT_USER\Software\Classes\Directory`, and a shortcut in your Send to folder.
- **VLC:** only when you press "Set it up for me", it switches on VLC's web interface in VLC's settings file, after saving a backup next to it. "Undo the VLC change" puts the backup back.
- **Sync engine:** runs `signum-sync.exe` from its install folder while Signum runs, and stops it when Signum quits. If an earlier copy of that same program was left running, Signum ends it; it never touches other programs.
- **Updates:** "Update now" downloads the newest release from this repository into your temp folder, checks it against the release's `SHA256SUMS.txt`, and only then runs the installer. Signum deletes the download afterwards.
- **Notifications:** registers Signum with Windows' notification system (under `HKEY_CURRENT_USER\Software\Classes`), so its notifications can have buttons.
- **Network permission:** the first time sync starts, Windows asks whether "Signum sync" may use the network. Your answer is a Windows Firewall rule, kept by Windows; you can remove it under Windows Security > Firewall & network protection > Allow an app through firewall.
- Uninstalling removes the startup value, the folder entries, the shortcut and the notification registration, and asks before deleting Signum's data and artwork. VLC's settings and the firewall rule stay as they are (use "Undo the VLC change" first if you want VLC back the way it was).

**Android**
- **Notification access**, only to read VLC's media session (what's playing and where). Notifications themselves aren't read.
- **Camera**, only while you scan a pairing code.
- **Notifications**, for the "Resumed at…" notice and the one that shows sync is on.
- **Your video folders**: read access to the folders you pick, and only those. Settings > Library lets you remove them.
- **Running in the background, starting after a restart and battery settings**, so sync can keep going (you choose all the time or only while watching).
- **Installing apps**, only when you press "Update now"; Android asks you each time.
- Uninstalling removes everything the app kept.

## Genuine copies

Releases come only from this repository. Android releases are signed with the same key every time; Android refuses to update an installed copy from an APK signed with another key. If a download asks for payment, it isn't ours.
