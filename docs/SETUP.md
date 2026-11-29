# Setting up Signum

About five minutes. Start with the PC if you have one; otherwise any device can go first.

## On the PC

1. Install VLC from <https://www.videolan.org> if you haven't.
2. Run `Signum-Setup-<version>.exe`. If Windows says it protected your PC, choose **More info**, then **Run anyway**: Signum isn't code-signed yet. Leave **Start Signum with Windows** ticked: Signum waits quietly in the tray, by the clock.
3. The introduction opens. Read the short note about genuine copies, then:
   - **VLC:** close VLC and click **Set it up for me**. Signum switches on VLC's web interface (only reachable from your own PC) and gives it a password. Your old VLC settings are backed up first, and **Undo the VLC change** in Settings puts them back. Start VLC again and press **Test connection**.
   - **This PC's name:** it shows up as "last watched on pc". Lowercase letters, numbers and dashes.
   - **Pair a device:** press **Start sync** first. Windows asks whether "Signum sync" may use the network: choose Allow, and if you open Show more, keep Private networks ticked. Then pair now or later from the tray menu.
   - **Your shows:** add the folders your shows are in. Folders inside them count too; games and other programs are skipped. Shows then lists every episode with a Play button for the next one, and the tray menu gets "Continue watching". You can add folders later in Settings > Library.
4. Play something in VLC, from Signum or straight from Explorer. Signum saves your position every minute, and when you pause, stop or switch videos. Click the tray icon to see your shows. From Explorer, right-click a show's folder and choose **Send to > Play next episode with Signum**; on Windows 11 you may need to switch Send to on in the menu's settings, or hold Shift while you right-click for the classic menu.

## On Android

1. Install VLC for Android from the Play Store or F-Droid.
2. Install `Signum-<version>.apk`. Android asks you to allow installs from your browser or file manager first.
3. The introduction walks you through:
   - **Notification access.** Android only lets an app see what another app is playing when it has this. Signum never reads your notifications. On a sideloaded app, Android may grey the switch out: open Signum's app info, tap the three dots, **Allow restricted settings**, then try again.
   - **Your video folders.** Pick the folders your shows are in. Signum reads their names and lengths, and takes still frames from them as pictures when there's no artwork. Nothing is uploaded.
   - **Pairing.** On the PC, **Pair a device** shows a QR code (on another phone or tablet: Settings > Devices & sync > **Show my code**). Scan it with Signum, check that both screens show the same six digits, and confirm on the device that showed the code.
   - **Battery.** Some phones stop background apps to save battery, which pauses sync. Let Signum run unrestricted when asked.
4. Open an episode from Signum's Shows, or straight from VLC. Either way, Signum moves VLC to the newest position from any of your devices.

## More devices

Pair each new device once, with any device you already have. It learns about the others by itself.

## When something's off

- **The PC doesn't follow VLC:** VLC needs a restart after the setup step, or the password changed. Settings > VLC > **Test connection** says which.
- **Nothing happens on Android:** check notification access in Settings > Advanced.
- **A show is split in two, or named oddly:** open its menu (⋮ on Android, right-click on the PC) and use **Same show as…**. For a single video, **Belongs to…** (Android).
- Help & About > **Report a problem** puts together a short report you can send. Nothing is sent by itself.
