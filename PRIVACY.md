# Privacy

Short version: Signum has no account, no server of its own and no tracking. What you watch stays on your devices.

## What Signum keeps

For each episode or video you play: a name for it (like `show:northbound|s01e03`), where you stopped, its length, whether you finished it, when, on which of your devices, and the file name. For files without an episode name, a short fingerprint of the file so your other devices can recognise the same file.

The same files carry the few choices you share between your devices: favourite shows, shows you joined with "Same show as…", which artwork to use, and whether artwork is on.

This sits in small files on each of your devices. Next to them, on the same device only: a list of the videos in the folders you picked, the artwork you turned on (on Android also still frames from your videos, used as pictures), and short activity logs from Signum and its sync engine for "Report a problem". Those logs name the videos you played, your devices and their network addresses. Nothing else.

## Who it talks to

- **Your own devices.** The bundled Syncthing engine sends the history files directly between devices you paired, encrypted. When they can't reach each other directly (say, your phone is on mobile data), the encrypted data may pass through a public Syncthing relay. Relays can't read it. To find each other, devices announce their address to Syncthing's discovery servers and on your local network, as every Syncthing does. To connect directly across different networks, the engine may also ask your router to open its port (UPnP or NAT-PMP) and asks public STUN servers what your public address is. Syncthing's own usage reports, crash reports and automatic upgrades are switched off.
- **VLC, on the same device.** On Windows through VLC's web interface on `127.0.0.1`; on Android through the system's media controls.
- **GitHub, once a day** (and on Windows also when you open Help & About), to see whether a newer version is out. Only the newest release is read. "Update now" downloads that release and checks it against the release's checksums before installing. You can turn the check off (Windows: Settings > Signum on this PC; Android: Help & About).
- **TVmaze, AniList and Kitsu, only if you turn on artwork** (both apps). Signum sends them the names of your shows to find a picture and the show's id there. Off by default. Turning it on can also turn it on for your other devices, if you tick that; each of them tells you when it happens.

On Windows, two more things stay on your PC: the video folders you add in Settings are read for file names (and a short fingerprint of files without an episode name), and if you turn on the Explorer notification, Signum checks which folders Explorer windows show. Neither leaves the PC.

That's the complete list. No analytics, no ads, no crash reporting service.

## Reports

"Report a problem" puts together a text: your settings, your paired devices, and what Signum and its sync engine did lately, which includes the names of videos it followed and network addresses from the sync log. On Android it also gives the phone or tablet's model and the names of videos Signum couldn't place. It never sends anything by itself: on Windows it goes on your clipboard, on Android you pick where it goes, and either way you see it first.

## Removing it

Uninstalling the Windows app asks whether to delete its data and artwork too. VLC's settings stay as they are: to switch its web interface back off, use Settings > VLC > Undo the VLC change before uninstalling. On Android, uninstalling removes everything the app kept. History that already reached your other devices stays there until you forget it ("Forget watch history") or remove the app on those too.
