# Changelog

## 1.0.1

### Both apps
- Films get a place of their own. A film sits under the series it belongs to, below that series' episodes, with its specials; a folder of only films becomes its own tab. Names lose the part the tab already says, so "Paper Moons the Movie - Moonrise" reads "Moonrise" under Paper Moons.
- Videos without an episode number are told apart by length when their name and folder don't say: over an hour is a film, under five minutes an extra, anything between a special. The length is read once and remembered.
- Move to Films, Specials or Extras, when Signum guessed wrong. Now on Windows too.
- A quick skip right after Signum resumed an episode is yours: it's no longer pulled back.
- Marking the episode that's playing as watched sticks; the next save no longer undoes it.
- Opening another cut of an episode from Signum asks before jumping, like opening it in VLC does.
- Favourites, joins and other shared choices can't lose to a device whose clock runs behind.

### Windows
- A settings file that can't be read is kept aside, and Signum starts as if new instead of overwriting it.
- Videos added while Signum is still looking through your folders are picked up when it's done.

### Android
- Locking and unlocking the phone mid-episode no longer counts as opening it again, so there are no jumps to the start or end and no repeated notifications.
- Signum keeps its own history file tidy, so it doesn't grow without end.
- Two shows with the same name open the one you tapped.

## 1.0.0 (2026-11-29)

The first public release.

### Both apps
- Resume where you stopped, on any of your devices. The newest position from any device wins, even over VLC's own memory, and one late jump by VLC to its own remembered position is undone.
- Watched marks, at 90% by default (85 or 95% if you prefer). Finished episodes start from the beginning when you open them again, which you can turn off.
- Ask first, jump, or leave VLC alone: your choice. An optional step back of a few seconds when resuming.
- Built-in sync, with one-QR-code pairing and a six-digit code to confirm. New devices learn about your others automatically.
- Episodes recognised by name in many styles: `S01E03`, `1x03`, `Show - 03`, `Episode 3`, and plain trailing numbers in a show's folder. Movies and odd names are matched by a file fingerprint.
- A show's folder holds the show. Its seasons, arcs and spin-off series become one show you can step through, with specials (OVAs, movies) and extras (openings, menus, trailers) on their own. A franchise folder with several series inside works the same way. You can turn this off.
- Next up carries on from the last episode you watched, so finishing an episode goes on in that series.
- Shows made of several series say how far you are in the one you're watching, as well as in all.
- Artwork for your shows if you turn it on, with pictures for each season or series where there are any. The same picture for a show on every device, and on or off for all of them at once if you like.
- Favourites, starred on one device and shown on all of them.
- "Same show as…" joins two names for one show, on all your devices.
- Forget an episode or a whole show's history, on all your devices.
- Pairing shows how far it is (waiting for a yes, connecting, paired), gives up cleanly when the other device says no, and explains what the network needs. A paired device can be removed again, from all your devices at once.
- Mark a whole show, or one season or series of it, as watched or not watched, or everything up to an episode. Signum asks before clearing more than one position.
- Last watched and "Recently watched" leave extras out, so watching an opening doesn't count as the last thing you watched.
- Videos under five minutes (trailers, openings) only get watched or not, no position.
- When the length of the file you're playing differs a lot from the one the position came from, the jump is offered instead of made.
- Device clocks that run behind can't make your newest action lose.
- Checks once a day for a newer version (can be turned off).

### Windows
- The first time, Signum reads VLC's own recent list, so episodes VLC was in the middle of show up straight away.
- Your video folders: Shows lists every episode on this PC, watched or not, with a Play or Continue button for the next one. Games and other programs inside those folders are skipped, and a season copied in while Signum runs shows up by itself.
- Filters: recently watched first, in progress, not started, finished and favourites.
- The Shows window grows with its window: the list, the banner and the columns all use the room. Drag the divider to make the show list wider, and episode columns you resize keep their width.
- "Continue watching" in the tray menu, and your last-watched episode when you hover over the icon. One click on the icon opens Shows.
- "Play next episode with Signum" for a show's folder, or a season's: under Send to when you right-click it, or in the classic menu (Shift + right-click).
- Optional: a notification when you open a show's folder in Explorer, with a Play button.
- Settings in groups you pick from the side.
- Update now: downloads, checks and installs a new version, then starts again.
- Tray app with a shows window, settings, pairing and help, in light or dark.
- One-click VLC setup, with an undo.
- Notifications with Start over, Undo and Jump buttons.
- Installer for your user only. It says when Signum is open and only closes it once you click Install.

### Android
- Shows from your video folders with a tab for each season or series, plus Specials and Extras. Search, filters and favourites.
- Phone and tablet layouts.
- A resume notification with Start over and Undo.
- Optional: come back to Signum when you leave the player.
- Update now: downloads and checks a new version, then Android asks you to confirm.
