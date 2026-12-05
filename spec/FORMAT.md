# Signum progress format, v1

This is the contract between the desktop companion and the Android app. If the code and this file disagree, the code is wrong. Both implementations run the fixtures in `testdata/`.

## Files

All progress lives in one folder that Syncthing shares between devices.

```
<sync folder>/progress-<deviceId>.jsonl
```

- `deviceId` matches `^[a-z0-9-]{1,40}$`. Default is the machine or phone model name, lowercased, with anything else turned into `-`.
- A device only ever writes its own file. It reads every file.
- Readers only pick up names matching `^progress-([a-z0-9-]+)\.jsonl$`. Syncthing conflict copies (`progress-pc.sync-conflict-....jsonl`) contain extra dots, so they get skipped. With one writer per file they shouldn't show up anyway.
- UTF-8, one JSON object per line, `\n` line endings. Readers tolerate `\r\n` and a trailing partial line (Syncthing may deliver a file mid-write; the next sync fixes it).

## Record

```json
{"v":1,"key":"show:sevrin|s01e03","pos":1200000,"dur":3300000,"watched":false,"ts":"2026-10-04T21:14:00.000Z","device":"phone-a","hash":"8e245d9679d31e12","size":1234567,"name":"Sevrin.S01E03.1080p.mkv"}
```

| field | type | required | notes |
|---|---|---|---|
| `v` | int | yes | always `1`. Lines with any other value are skipped |
| `key` | string | yes | episode identity, see below |
| `pos` | int | yes | position in ms, `>= 0` |
| `dur` | int | yes | duration in ms, `0` when unknown |
| `watched` | bool | yes | |
| `ts` | string | yes | UTC ISO-8601, `Z` suffix. Milliseconds optional on read, always written |
| `device` | string | yes | writer's deviceId |
| `hash` | string | no | 16 lowercase hex chars, see Hash |
| `size` | int | no | file size in bytes |
| `name` | string | no | original file name, for humans and debugging |
| `forgotten` | bool | no | `true` on a "forget" line, see Forgetting. Written only when true |

Readers skip a line when it isn't valid JSON, a required field is missing or the wrong type, `pos < 0`, or `dur < 0`. Unknown fields are ignored, so later versions can add fields without bumping `v`.

## Episode key

Tried in order. The first rule that produces a key wins.

### 1. File name

Input is the file path relative to the media root, using `/` separators.

1. Take the file name without its extension (everything after the last `.`), Unicode-normalised to NFC. Windows and Android usually hand out NFC already; macOS-copied names can be NFD, and `é` written as `e` + combining accent would otherwise split into two words.
2. Replace `.` and `_` with spaces.
3. Match these patterns, case-insensitive, first hit wins:
   - **A** `\bS(\d{1,2})\s*[-.]?\s*E(\d{1,3})` → season, episode (`S01E03`, `s1e3`, `S01 E03`, `S01-E03`). For `S01E01E02` or `S01E01-E02`, the first episode is used.
   - **B** `\b(\d{1,2})x(\d{2,3})\b` → season, episode (`1x03`)
   - **C** `\bSeason\s*(\d{1,2})\s*Episode\s*(\d{1,3})\b`
   - **E** (episode number only) `\b(?:Episode|Ep|E)\s*\.?\s*(\d{1,4})\b` → episode = group 1, no season (`Faro Zero - E09`, `Show Ep 3`, `Episode 12`). Not a match when the number looks like a year, so `WALL E 2008` stays a movie
   - **D** (anime style) after deleting every `[...]` and `(...)` group: `^(.+?)\s+-\s+(\d{1,4})(?:v\d)?(?:\s|$)` → episode = group 2, no season. Not a match when group 2 looks like a year (`^(19|20)\d{2}$`), so `Some Film - 2019` stays a movie
4. **Show text** = everything before the match. For pattern D that's group 1.
   **Season** for E and D, which have none in the name: the number from the nearest parent folder matching `^Season\s*(\d+)$` or `^S(\d{1,2})$` (case-insensitive), else 1. So `Faro Zero/Season 2/Faro Zero - E09.mkv` is `s02e09`.
   **F** (loose names, name reader v2) only when A to D find nothing, and only for names inside folders:
   1. Skip when the name holds a year (`(19|20)\d{2}` not next to other digits): that usually means a film.
   2. Delete `[...]` and `(...)` groups, then technical words (whole words, case-insensitive): resolutions (`1080p`, `720i`, `4K`, `UHD`), codecs (`x264`, `x265`, `H 264`, `HEVC`, `AVC`, `AV1`, `XviD`, `DivX`, `10bit`, `Hi10p`), sources (`BluRay`, `BDRip`, `BRRip`, `BD`, `WEB`, `WEB-DL`, `WEBRip`, `HDTV`, `DVD`, `DVDRip`, `REMUX`, `HDR`, `HDR10`), audio (`AAC2 0`, `DD`, `DDP5 1`, `AC3`, `EAC3`, `DTS`, `TrueHD`, `Opus`, `FLAC`, `Atmos`, `Dual Audio`, `Multi Subs`) and 8-character hex checksums. Trim spaces and dashes.
   3. Match `^(.+?)\s+#?(\d{1,4})(?:v\d)?$`: show text = group 1, episode = group 2, season from folders as for E and D.
   4. Only when some parent folder (cleaned as in step 5) normalises to the show text, starts with it plus `-`, or is the start of it. So `Movies/Apollo 13.mkv` stays a movie.
   5. Never when the whole cleaned name is a parent folder's name: `Rozen Maiden 3/Rozen Maiden 3.mkv` is a title, not episode 3.
   6. Never in a folder of extras (`Specials`, `Extras`, `SPs`, `Bonus`, `NC`, `Menus`, `Trailers`, `PVs`, `CMs`, `OVAs`, `Featurettes`, `Soundtrack`): there the number counts extras, so `Faro Zero/Specials/Faro Zero[Ma10p_1080p]_10.mkv` is not episode 10.
5. If the show text normalises to empty (e.g. `Season 1/S01E03.mkv`), use the nearest parent folder whose name doesn't match `^(Season\s*\d+|S\d{1,2}|Specials|Extras)$` (case-insensitive), cleaned first: `.` and `_` become spaces, `[...]` groups go, the name is cut at the first `S01`, `S01E05`, `S01P01` or `Season 1` (when something comes before it), technical words go as in F, and spaces and dashes are trimmed. `47 - S01P01 - SP 1080p BluRay x265-LANTERN` gives `47`. A name that cleans to nothing is used as it is. No usable folder means no key from this rule. A folder that starts with `Season N` and has more after it (`Season 1 Part 2`, `Season 1 - The Animation`) is passed over too, but only when N is the file's own season, so `47/Season 1 Part 2/S01E12.mkv` gives `47`; a season 2 file in such a folder keeps the folder's name.

   Name reader v2 (rule F and the folder clean-up) only adds keys. Every name the earlier rules turned into a key keeps it, except where the show name came from a folder that the clean-up changes. Those, and files that used to fall back to a hash, are handled as **key moves** (below).
6. **Normalise** the show text:
   1. Delete `[...]` groups (release-group tags). Keep the text inside `(...)` but drop the brackets: `The Office (US)` → `The Office US`
   2. Delete standalone years: tokens matching `^(19|20)\d{2}$`
   3. Lowercase one character at a time (Unicode simple case mapping, as .NET's invariant culture does), with `İ` becoming `i`. So a word-final `Σ` becomes `σ`, never `ς`
   4. Turn each run of characters that aren't letters or digits (`[^\p{L}\p{N}]+`) into one space, then trim
   5. Join the words with `-`
7. Key = `show:<normalised>|s<season, 2+ digits>e<episode, 2+ digits>`, e.g. `show:the-office-us|s02e05`, `show:one-piece|s01e1071`.

Known trade-off: deleting years means `Doctor Who (1963)` and `Doctor Who (2005)` share a show key. Accepted, since it's rare, and copies of the same show with and without the year match more often.

### 2. Embedded metadata (desktop only)

If rule 1 gives nothing and VLC reports `showName`, `season` and `episode` meta: NFC-normalise `showName`, run it through step 6 and build the same `show:` key.

Implementations use `[0-9]` wherever these rules say `\d`, so non-ASCII digits never count as episode numbers.

### 3. Hash

Otherwise: `file:<hash>`. This covers movies and anything else unnamed. It only matches byte-identical copies.

## Key moves

A device that knows a file's old key (from the rules before name reader v2, or its earlier `file:<hash>` key) and new key treats records under the old key as records for the new one when merging. The old key stays available as a lookup to the same state. This is local knowledge: Android works it out from its library index, the PC when a file plays. So the device that knows also writes it down for the others ("carry-over"), in its own file: a show whose name changed gets a join (see Joined shows), unless any `same:` record for that show already exists, since a separation is the user's say; a `file:<hash>` key that became an episode gets its newest record copied under the new key, keeping that record's `ts` and `device` (no clock guard), followed by a forget of the old key. When merging with known moves, a forget of a moved key applies to the old key only.

## Joined shows

"Same show as…" appends a record with `key` = `same:<show>` (the show part of a `show:` key) and `name` = the show it joins, `pos`/`dur` 0, `watched` false. The newest record per `same:` key wins like any other; an empty `name` separates the shows again.

When merging, a `show:<a>|sXXeYY` record counts as `show:<b>|sXXeYY` when `a` is joined into `b`. Joins chain (`a` into `b` into `c`); a loop stops where it started. Records then merge as usual, newest wins per episode, and the old keys stay available as lookups. `same:` records never show as episodes. A reader from before this section shows them as unknown videos, which is harmless.

Artwork lookups (Android, opt-in) keep each show's ids at TVmaze, AniList and Kitsu. Shows sharing an id are *suggested* for joining; the user decides.

## Shared choices

Three more kinds of line that aren't about an episode. Like `same:` lines they're never listed and never merged as episodes; newest wins per key, as always.

- `setting:<name>`, `name` = the value. Only `setting:artwork` (`on` / `off`) so far: written when the user turns artwork on or off and also ticks "on my other devices too". Each device follows a newer one from another device once (remembering the newest it followed, so its own switch still decides afterwards) and says so with a notification.
- `art:<show>` (the show part of a `show:` key), `name` = how its artwork is found: `id=<source>:<id>` (`tvmaze:82`, `anilist:12345`, `kitsu:42`), `alias=<other name>`, `frame` (use a frame from the videos), or empty to clear. The first device to find a picture writes the `id=` it found, unless a choice exists; the others then fetch exactly that entry, so every device shows the same picture. "Search with another name" writes `alias=`, "Use a frame instead" writes `frame`. The pictures themselves are never synced.
- `fav:<show>` (the show's name normalised like a key's show part: `faro`, `the-seven-quiet-bells`), `name` = `on` when starred, empty when not. Written when the user stars or unstars a show; every device shows the newest. A device with stars from before this line existed writes `on` for each once.
- `gone:<engine device ID>`, `name` = `gone` when the user removed that device, empty when it was paired again. Written by "Remove this device" and by every pairing (empty, so an old removal doesn't undo a new pairing). Each device takes a device marked `gone` out of its sync engine and never introduces it again; the removed device itself ignores its own line. Its watch history stays.

## Hash

The OpenSubtitles hash, as 16 lowercase hex chars:

```
h = size (as unsigned 64-bit)
for each 8-byte little-endian word in the first 65536 bytes: h += word (mod 2^64)
for each 8-byte little-endian word in the last 65536 bytes:  h += word (mod 2^64)
```

When the file is smaller than 65536 bytes, both reads cover the whole file. A final chunk shorter than 8 bytes is zero-padded. Head and tail overlap on files under 128 KiB. That's intended, and every implementation must do it the same way. The fixtures cover it.

## Merging

1. Read every valid record from every progress file.
2. Group by `key`.
3. Per key, the winner is the record with the latest `ts` (compared as instants, not strings). On a tie, the higher `device` (ordinal string compare) wins. If that's also tied, the later line in the file wins.
4. The winner's `pos`, `dur`, `watched`, `device` and `ts` are the episode's current state.

The latest record wins for `watched` too, which is how "mark unwatched" works.

5. If the winner has `forgotten: true`, the key is left out of the merged view altogether.

## Forgetting

"Forget this episode" (or a whole show, one line per key) appends a line with `forgotten: true`, `pos` 0, `dur` 0, `watched` false. It wins like any other record, so every device drops the older history for that key, including records still on a device that was offline at the time. Watching the episode again writes a newer record, which simply wins over the forget.

Devices can't delete each other's lines, which is why forgetting is a record and not a deletion. Compaction keeps forget lines (they're the latest for their key), so a device that comes back after a long time can't bring the old history back. A reader from before this field sees a forget line as "not watched, at 0:00", which is close enough.

Limitation: a show forget covers the keys the forgetting device knows about. An episode watched only on a device that hasn't synced yet comes back when it arrives.

## When to write

- **Desktop:** every 60 s while playing, plus on pause, stop, item change and seek-settle. Don't write while the position hasn't moved since the last write.
- **Android:** every 30 s while playing (phones stop background apps without warning, so less is lost), plus on pause, close, item change and seek-settle.
- **Android, VLC unloading the file:** leaving the player (Home, closing picture-in-picture, locking the screen) can make VLC report about 0:00 while not playing before it lets go. That isn't a position: the last real one is saved and kept. If VLC then plays again more than 10 s away from it (from the start, or from its own older memory), it's moved back there, with a notification that offers Undo. A position the user picks while still paused is theirs.
- **Never** while `pos < 30000` unless the record changes `watched`. Opening an episode and closing it after a few seconds shouldn't wipe a real position from another device (same threshold as the resume rule).
- **Short videos** (`0 < dur < 300000`, under 5 minutes: trailers, commercials, openings) are only ever watched or not. Write them only when `watched` changes, and never resume them. Jellyfin and Emby draw the same line.
- **Manual mark watched:** `watched:true`, keep `pos`. **Manual unwatch:** `watched:false`, `pos:0`.

### Clock guard

"Newest wins" trusts device clocks, so a device whose clock runs behind would lose its own later actions. Before appending, a device looks up the newest record it has for that key (forget lines included; for shared choices such as `fav:`, `same:`, `art:`, `setting:` and `gone:` lines, the newest line with that exact key). If the new record's `ts` isn't later, it is written at that record's `ts` plus 1 ms. A new action then always beats the record it was based on. Reports ("Report a problem") also list records stamped more than a day in the future, which point at a device with its clock set wrong.

## Watched rule

`watched = dur > 0 && pos >= 0.9 * dur`, applied when writing. A watched episode stays watched until a later record says otherwise. A record from a short re-watch doesn't unwatch it: if the merged state is already watched and the new position doesn't reach 90%, write `watched:true`.

## Resume rule

Checked once, on the first look at a newly opened episode. When its merged state is `watched == false`, `pos >= 30000`, not a short video, and (`dur == 0` or `pos < 0.95 * dur`, the highest watched share a device can be set to), and the player is more than 10 s away from `pos`: seek to `pos`.

"Newly opened" means a different episode. On Android, VLC lets go of its session when the screen locks and can come back with a new id; the same title back within 30 minutes, or under a new id, carries on the same session, with no resume, restart or guard.

The newest synced position wins over the player's own memory. VLC (both versions) resumes from where *this* device last stopped, which is stale after watching on another device: phone, then tablet, then phone again should land on the tablet's position. When the player already sits within 10 s of the synced position (it remembered the same spot), Signum leaves it alone. Only on open, so it never fights a scrub made while watching.

**Length check.** When the synced record's `dur` and the playing file's length are both known and more than 10% apart, the jump is offered ("Jump to 18:33?") instead of made, whatever the resume setting. It's likely another cut, or a name that matched the wrong file. Opening an episode from Signum's own lists follows the same rule: the start position (`:start-time` on Windows, the `position` extra on Android) is left out when the file's length is more than 10% off, so the tracker can offer it.

**Guard window.** VLC applies its own remembered spot a moment after playback starts, sometimes after that first look (and VLC for Android keeps a separate memory per way of opening a file). So for 10 s after opening, one jump that lands where VLC on this device could remember stopping is moved back: close to this device's own last saved position, or to where VLC stood when the episode opened (if that was more than 10 s in), or, after restarting a finished episode from 0:00, near the end (from 10 points below the watched share). Only once: a second jump in those seconds is the user's, and so is a skip anywhere else. Signum's own Undo / Start over buttons switch the guard off.

## Compaction

On startup a device may rewrite **its own** file so it holds only its latest record per key (its own records only, not the merged view). Write to `progress-<deviceId>.jsonl.tmp`, then rename over the original. The `.tmp` name doesn't match the reader pattern.

## VLC for Android intent behaviour

Measured with the spike on 2026-10-05 (VLC for Android, one phone).

- Launch: `ACTION_VIEW`, package `org.videolan.vlc`, content URI + `FLAG_GRANT_READ_URI_PERMISSION`, extras `title` and `position` (ms). VLC accepts `position` as either Long or Int; Signum sends Long.
- VLC only returns a result when started for a result. All results so far came back as `RESULT_OK` with `extra_position` (Long, ms), `extra_duration` (Long, ms) and `extra_uri` (String).
- **Swipe back:** real position and real duration.
- **Played to the end:** position at or near the end, but `extra_duration` is **0**. The launcher reads the length from the file (`MediaMetadataRetriever`) and uses that whenever VLC says 0, so the watched rule still applies.
- **Picture-in-picture, then closing the PiP window:** no result, and the launcher was left started but never resumed (no input, but not crashed) until force-closed.
- **Home gesture, then back to the launcher:** the result arrives as soon as the launcher is in front again. Returning to VLC from recents showed "UNKNOWN" as its title and stuttered.
- **Cause:** a VLC started for a result runs inside the launcher's task, and PiP and recents don't cope with another app's player there. Not fixable from our side.

### Media session (spike 0.1.3, 2026-10-05)

With notification access, `MediaSessionManager.getActiveSessions` exposes VLC's session (package `org.videolan.vlc`):

- `PlaybackState`: state and position (extrapolate from `lastPositionUpdateTime` while playing). Correct during PiP.
- Metadata: `TITLE` is the file name including extension when Signum passed it as the `title` extra; `DURATION` in ms; `MEDIA_ID` is an opaque VLC id (`//org.videolan.vlc/r/media/0`), not a path. Album/artist/genre are placeholders.
- `transportControls.seekTo(ms)` works, including in PiP.
- Closing the PiP window stops VLC and the session disappears, so the last polled position is the final one.
- VLC started in its own task (`FLAG_ACTIVITY_NEW_TASK`) behaves normally for PiP and recents.
- Opened directly from VLC's own library: `TITLE` is the file name **without** extension (`Faro Zero - E09`), `MEDIA_ID` a library id (`//org.videolan.vlc/r/media/723`). So never strip an "extension" from a session title: append a dummy one before calling the path parser, or `Show.Name.S01E01` would lose `.S01E01`.
- Files with an embedded title tag will likely report that tag instead of the file name. The library index (file name and tag -> path) covers this; until then those files fall back to no key.

So Android follows the desktop model: watch the session, seek on open, write progress while playing. The launcher becomes an optional way to browse and open episodes, not the only way to track them.

## Pairing (built-in sync engine)

Signum runs its own Syncthing engine. Devices pair by QR code plus a confirmation code; nobody types device IDs.

**QR contents**, UTF-8 JSON:

```json
{"t":"tempus-pair","v":1,"id":"<Syncthing device ID>","name":"pc","addr":["tcp://192.168.1.20:22100"],"n":"9f2c41d07a3be815"}
```

`addr` lists the showing device's LAN addresses for a quick first connection; the scanner adds `dynamic` too, so discovery and relays still work across networks. Unknown fields are ignored; `t` and `v` must match.

**Flow:** the scanning device adds the shown device and shares the folder `tempus-progress` with it. The showing device sees it as a pending device. Both screens show the confirmation code; the showing device only accepts after the user confirms the codes match, and only while its QR screen is open.

**Confirmation code:** strip the dashes from both device IDs, sort the two strings, SHA-256 the UTF-8 text `tempus-pair:<session>:<first>:<second>`, read the first 8 bytes as a big-endian unsigned integer, take it modulo 1,000,000 and print it as 6 digits with a space after the third (`078 319`). `<session>` is the QR's `n` field: 8 random bytes in lowercase hex, new every time a device shows a code, so the code differs each pairing and a stranger can't prepare a device that matches in advance. A QR without `n` (older builds) uses `tempus-pair:<first>:<second>`. Same on both sides because of the sorting. Cases in `testdata/pairing/cases.json`.

**When it counts as paired:** the scanning side keeps showing the code and "waiting for it to confirm" until the connection has held for two polls (about 3 s). Before the other side accepts, Syncthing connects and is turned away again, which must not read as "connected".

**Renaming a device:** the device rewrites its own file under the new name (`progress-<new>.jsonl`, every record's `device` set to the new name, times unchanged) and deletes the old file; then it announces the new name. Only its own file, so single-writer still holds, and every device shows the new name for its whole history. A name another device announces, or any existing progress file's name, can't be taken: two devices writing one file would conflict.

**Names:** each device writes its own name to `name-<device ID>.txt` in the shared folder (and its own engine config), at start and on every rename. Devices show that announced name for each other, falling back to the name given at pairing.

**Engine settings:** listen on port 22100 (TCP and QUIC) so a separately installed Syncthing on 22000 keeps working; relays on; usage reporting, crash reporting and auto-upgrade off (Signum ships engine updates itself).

**Introductions:** both sides mark each other as Syncthing introducers when pairing. A new device therefore pairs once, with any device already in the group, and learns the others from it; they connect to each other directly from then on. Checked with three engines on one PC (dev-tools/intro_spike.py): the tablet paired only with the phone, knew the PC 2 s later, and still got files to the PC with the phone off.

**Where the files live:** in built-in mode the progress files sit in the engine's own folder (`%APPDATA%\Signum\engine-sync` on Windows, app storage on Android), same names and rules as above. Switching from a Syncthing folder copies only this device's own file across (lines the new file doesn't have yet); other devices bring theirs when they switch.

### Late arrivals (Android)

An Android engine may only start when VLC does, so a newer position from another device can land a few seconds after an episode opened. When another device's file changes within 30 s of opening, and the user hasn't moved VLC further than playback alone explains and nothing has been saved yet, the newest synced position is applied after all (once, with the usual notification and guard). The PC's engine runs all the time, so it doesn't need this.
