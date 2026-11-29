# Design: "Projection"

Decided 2026-10-07: build the Projection direction, with Calm as a user setting. Windows moves to WPF (.NET 10, built-in Fluent theme). Public name still open (candidates Stillmark, Halfmark; trademark search pending); "Signum" stays the working name in all copy until then.

Projection is the moment the house lights drop and the title card comes up. Warm near-black surfaces, marquee-gold accents, show cards built from still frames of the user's own videos, set like reel title cards.

## Rules

1. No baseline Material purple, no purple/indigo/blue gradients, no Inter/Roboto/Segoe as the brand face. Segoe UI only where Windows draws its own chrome (menus, tooltips, toasts).
2. Imagery comes only from the user's frames or typographic tiles. No blobs, no generated art.
3. Small, mixed radii: frames 2 dp, cards/containers 6, buttons/chips/fields 4, sheets and dialogs 16 (top only), progress 0.
4. No drop shadows. Tonal surfaces, 1 dp hairlines, image scrims.
5. Left-aligned, asymmetric layouts like a title card: name bottom-left, timecode top-right.
6. One icon set (Material Symbols Rounded, weight 400). No emoji.
7. Numbers that change are always in the mono face, so live timecodes don't jitter.
8. Material 3 Expressive pieces only where stable, and sparingly. Cinema cuts: no bouncy motion everywhere.
9. Windows uses its own Fluent controls, Mica and system light/dark. The brand shows only through type, gold, the frame band and the timecode face.
10. Never colour text from a frame. Frame colour only tints scrims and backdrops.

## Colour

Fixed brand palette, dark first, with a real light mode. "Use my wallpaper colours" (Android 12+) is opt-in and replaces only the primary/secondary/tertiary families; frame tints are off while it's on.

| Role (M3) | Dark | Light | Use |
| --- | --- | --- | --- |
| background | #11100E | #F6F1E7 | |
| surface | #171512 | #FBF7EF | |
| surfaceContainerLowest | #0C0B0A | #FFFFFF | |
| surfaceContainerLow | #1C1A16 | #F4EEE3 | Calm cards |
| surfaceContainer | #221F1A | #EFE8DB | cards |
| surfaceContainerHigh | #2B2721 | #E8E0D1 | row hover |
| surfaceContainerHighest | #35302A | #E1D8C7 | selected row |
| onSurface | #EEE7DA | #1C1915 | |
| onSurfaceVariant | #B3AA9A | #4D463C | dimmed / watched rows |
| outline | #6E665A | #7C7366 | |
| outlineVariant | #3F3A33 | #D6CDBD | hairlines |
| primary (marquee gold) | #E9B949 | #7A5600 | next up, cue mark |
| onPrimary | #241A00 | #FFFFFF | |
| primaryContainer | #4A3A10 | #FFDF9C | |
| onPrimaryContainer | #F8DE9A | #261A00 | |
| secondary (safelight red) | #E86A5A | #A3352A | problems, live "watching" dot |
| onSecondary | #2A0805 | #FFFFFF | |
| tertiary (telecine teal) | #7FC7C0 | #1F6A64 | "synced / arrived" proof |
| onTertiary | #00201E | #FFFFFF | |
| error | #FFB4AB | #BA1A1A | |
| onError | #690005 | #FFFFFF | |
| scrim over frames | #11100E at 72-88% | same | frames stay dark in both modes |

Checked contrast (WCAG 2.x): onSurface on background 15.5:1; onSurfaceVariant on surface 7.9:1; primary on background 10.4:1; onPrimary on primary 9.4:1; secondary on surface 5.8:1; tertiary on surface 9.4:1; outline 3.2:1 (non-text); #EEE7DA on a 72% scrim over pure white about 6.2:1. Light: onSurface 16.4:1, onSurfaceVariant 7.1:1, primary/secondary/tertiary 6.0-6.3:1 on surface. Watched rows switch to onSurfaceVariant; never dim text by alpha (38% alpha fails AA).

Typographic tile tones (stable hash of the show name): curtain #2A1F1D, tungsten #2A2618, teal #182826, slate #1E2126, olive #22241A, plum-brown #261E22; tone-90 equivalents in light mode.

## Type

All SIL OFL 1.1; ship the licence texts in About > Licences. Don't rename modified builds of IBM Plex (reserved name).

| Role | Family |
| --- | --- |
| Display (show names, app name, window titles) | Instrument Serif Regular + Italic (never for numbers or long text) |
| Text (all UI) | Atkinson Hyperlegible Next, variable 200-800 (tabular figures available) |
| Timecodes, S01E10 labels, device names, log | IBM Plex Mono Regular/Medium |

Android scale (sp, line height): displaySmall Serif 36 (40) empty-state titles · headlineMedium Serif 30 (34) episode list series name · headlineSmall Serif 26 (30) +4% tracking UPPERCASE show card name (Cinematic) · titleLarge Serif 28 (32) app name · titleMedium Atkinson 600 16 (22) setup step titles · titleSmall Atkinson 600 14 (20) section headers · bodyLarge Atkinson 16 (24) setup copy · bodyMedium 14 (20) status lines · bodySmall 12 (16) helper text · labelLarge Atkinson 600 14 (20) buttons, tabs · labelMedium Atkinson 500 12 (16) counts · timecode Plex Mono 500 14 (20) · timecodeLarge Plex Mono 500 18 (24) header live time · log Plex Mono 12 (18).

Windows ramp (px at 100%): Caption 12/16 Atkinson; Body 14/20; BodyStrong 14/20 Atkinson 600; Subtitle 20/28 Serif; Title 28/36 Serif; Timecode 13/20 Plex Mono.

130% font scale: sp everywhere, no fixed-height text containers, card names max 2 lines then ellipsis, status line wraps device/time to a second line rather than truncating the timecode. Test at 130% and 200%.

Outside title-card tiles, uppercase trailing two-letter country tokens in show names ("Us" -> "US").

## Spacing, elevation, motion

Spacing 4, 8, 12, 16, 24, 32, 48. Screen margins 16 (compact) / 24 (medium, expanded). Card padding 16, row vertical padding 12. Elevation: level 0 surface, 1 surfaceContainer, 2 surfaceContainerHigh, plus 1 dp outlineVariant hairlines; dialogs surfaceContainerHighest over #000 at 50%. Motion: `MotionScheme.standard()`; screen changes are 200 ms crossfades ("cuts"); show card to episode list is a 300 ms shared-element frame expand; "Remove animations" means instant cuts.

## Signature elements

- **Title-card show tiles:** frame cropped 2.39:1, bled to the card edges, 2 dp black letterbox hairlines top and bottom, name bottom-left over the scrim.
- **Edge-code progress:** below the frame, one 3 x 10 dp tick per episode (filled gold = watched, half height = in progress, outline = not started). Above 40 episodes, a 4 dp bar with a gold head.
- **Cue mark:** 10 dp gold ring (2 dp stroke, 12 dp inset), top-right of the frame, only on shows with an episode in progress. The film changeover cue: a direct metaphor for moving from phone to PC.
- **Timecode chip:** top-right, mono, e.g. `S01E10  18:33 / 23:49`, on #11100E at 70%, 4 dp radius.

## Calm (setting: Setup > Options > Look: Cinematic / Calm)

Defaults to Cinematic; defaults to Calm when the system "Remove animations" is on. One component with two variants.

| Element | Cinematic | Calm |
| --- | --- | --- |
| Frame on show card | full bleed 2.39:1, ~137 dp tall on a 360 dp phone | 96 x 54 dp 16:9 thumbnail at the left of an 88 dp row |
| Frame treatment | full colour + scrim | duotone between surfaceContainerHigh and onSurfaceVariant at 60% |
| Background | #11100E | surfaceContainerLow #1C1A16 |
| Show name | Serif UPPERCASE 26 sp | Serif sentence case 22 sp |
| Edge-code ticks | gold | onSurfaceVariant, only the in-progress tick gold |
| Cue mark | gold ring on frame | small gold dot before "Next:" |
| Motion | crossfades 200 ms | crossfades 150 ms, no parallax |

Spoiler guard (option): "Hide frames from episodes I haven't watched" blurs unwatched episode frames. On by default in Calm, off in Cinematic.

## Frames

- **Choosing (Android, on scan):** candidates at 18, 24, 30, 36% of length (skips cold opens, credits, late spoilers). Show-level frame from the first episode only. `MediaMetadataRetriever.getScaledFrameAtTime(t, OPTION_CLOSEST_SYNC, 480, 270)` on API 27+, else `getFrameAtTime` + scale. Score on a 64 x 36 downsample: reject mean luma < 0.08 or > 0.90, or std-dev < 0.06; score = 0.5 x Laplacian variance + 0.3 x std-dev + 0.2 x colourfulness; if all fail try 45% and 55%, then the typographic tile. At most 2 grabs in parallel, low priority; show "Making thumbnails, 40 of 334".
- **Caching:** WebP q80 in `cacheDir/frames/{sha1(path+size+mtime)}.webp`, 480 x 270 master + 160 x 90 thumb, 64 MB LRU. "Pick another frame" in the long-press menu steps to the next candidate.
- **Treatment:** 2.39:1 centre crop for show cards, 16:9 for episode rows and Continue watching, biased 10% upward. Scrim: transparent at 40% height to #11100E at 72% (88% at the very bottom). Tint: `androidx.palette` dominant/vibrant swatch at 18% into the scrim and card strip; as the progress tint only if 3:1 against the surface, else gold. Blur backdrop (tablet detail pane, Windows header band): RenderEffect 40 dp on API 31+, else the thumb scaled under a 60% overlay. Letterbox hairlines 2 dp #000000 in Cinematic.
- **Windows:** the PC doesn't scan libraries; frames only for files played there. Optional "Share thumbnails with my other devices": Android writes small WebP frames to a `frames/` subfolder of the synced folder.

## Screens (summary)

**Android layout:** compact (< 600 dp) header + PrimaryTabRow, 1-column cards; medium (600-839) NavigationRail 80 dp, 2-column grid, 16 dp gutter; expanded (>= 840) NavigationRail + ListDetailPaneScaffold, 360 dp show list left, episode list right with blurred frame backdrop.

**Header + status line:** min 88 dp, wraps at large font. App name (titleLarge) left, Rescan icon button right (Shows). Status line bodyMedium onSurfaceVariant with an 8 dp leading dot, live times in the timecode face, `liveRegion = Polite`. Dots: watching = secondary (red); waiting = outline hollow; not set up = primary hollow; no access / folder problem = error.

**Shows tab:** header row 48 dp ("13 shows" left, "Rescan folders" right; LoadingIndicator + "Scanning, 120 videos so far"). Continue watching (reserved) LazyRow of 200 x 112 dp tiles. Show card: frame, scrim, name bottom-left (2 lines), timecode chip, cue mark, edge-code ticks + "9 of 25 watched", next-up line "Next: S01E10 · 18:33 of 23:49 on pc, today 21:14", FilledTonalButton "Continue"/"Play" (48 dp, separate target). All watched: all ticks gold, "All watched" + check, no button, frame desaturated 20%. Other videos section with 16:9 rows. Empty state: displaySmall "No shows yet".

**Episode list:** back arrow "Back to shows", series name headlineMedium, subtitle "9 of 25 watched · Hold an episode to mark it", blurred frame backdrop behind the top 200 dp (Cinematic). Rows min 72 dp: 112 x 63 dp frame (Calm 80 x 45 duotone), label S02E09 in Plex Mono 16, status line, 3 dp progress line under the thumb, watched = trailing tertiary check + onSurfaceVariant text, next-up row = 4 dp gold leading rule. Long-press: bottom sheet with the file path (mono, selectable), Mark watched / not watched, Pick another frame, Cancel.

**Setup tab:** step cards (surfaceContainer, 6 dp radius, 16 dp padding), step number in mono, title, one-line state, done mark (tertiary check + "Done", or outlined circle + "Not done"), one button. Tracker log collapses to a card opening a full screen. Crash card in errorContainer with "Copy details" / "Dismiss".

**Resume notification:** channels `resume_notices` (HIGH, silent) and `resume_quiet` (LOW) for "Stays in tray"; title "Resumed at 18:00 (from tablet)", text "Faro Zero S01E10"; small icon `ic_stat_tempus`, setColor #E9B949; optional large icon from the episode frame; actions Start over / Undo.

**Windows:** tray menu via H.NotifyIcon.Wpf; toasts via Windows App SDK AppNotificationManager with Start over / Undo. Shows window 1100 x 720 (min 760 x 480), Mica: left pane 280 px (show rows with 72 x 40 thumb, BodyStrong name, "5 of 6 watched", 2 px gold progress line); right pane 160 px header band (blurred frame, series name Serif 32 UPPERCASE, edge-code ticks) then a list with columns Episode 96 · Status 140 (60 x 4 bar + text) · Position 120 · Last device 160 · Updated 140; bottom bar 48 px. Settings 640 x 720 with Sync / VLC (incl. "Set it up for me" and "Undo the VLC change") / Behaviour groups.

## First-run flow

One decision per screen, big primary button, visible step counter, every step ends with a proof line in teal with a tick, Back always works, nothing is lost if the app closes. The Setup tab later shows the same steps as a checklist. Windows: one window with a 180 px left step rail.

The research's Syncthing steps (get Syncthing, connect devices, share folder) are replaced by **Pair your devices** (see spec/FORMAT.md "Pairing"): one device shows a QR code, the other scans it, both show the same confirmation code, confirm, done. Proof: "Paired with pc. Your phone's progress has arrived."

Other steps keep the research copy: Welcome ("Pick up where you left off"), notification access with the restricted-settings detour (tap the greyed switch once, OK, Open app info, three dots, Allow restricted settings, confirm with PIN, come back; Android 15/16 may add one more confirmation), device name (errors include "Your pc already uses this name"), video folders, "Try it: play something in VLC" with live proof. Windows: one-click VLC setup with "Undo the VLC change", Finish with "Start with Windows" on.

## Icon: frame and ribbon

A landscape film frame outline (3:2) with a short bookmark ribbon hanging over its top-right edge, ending in a V-notch. Not a cone, not orange, not a play triangle. The ribbon breaks the frame's top edge, so it survives as a silhouette. Dimmed tray state hollows the ribbon (shape change, not only fade); problem state fills it red.

- Adaptive icon (108 dp canvas, 66 dp safe zone): frame outline 54 x 38, 6 dp stroke #EEE7DA, ribbon 12 dp wide from y=28 to y=58 with a 6 dp V-notch, fill #E9B949; background #171512. Monochrome layer = the same two paths.
- Notification icon 24 dp: `M13 7H4v11h16v-6` stroke 2.5 + ribbon `M15 3h5v10l-2.5-2-2.5 2z`, white on transparent.
- Tray 16 px: frame `M9 5H2v7h12V10` stroke 2, ribbon `M10 2h4v7l-2-1.5L10 9z`. Dark taskbar: frame #EEE7DA, ribbon #E9B949; light taskbar: frame #1C1915, ribbon #7A5600. Detect via `SystemUsesLightTheme`, swap on `WM_SETTINGCHANGE`. Ship 16/20/24/32 px hand-hinted PNGs; .ico at 16, 24, 32, 48, 256 (48/256 = full foreground on a #171512 square, 4 / 20 px radius).

## Accessibility

All pairs above meet AA. Targets >= 48 dp (Windows >= 32 px). Not colour alone: watched = check + text; in progress = cue mark + "Next:"; tray states change shape. TalkBack/Narrator labels: Continue button "Continue Faro Zero, season 1 episode 10, from 18 minutes 33 seconds"; card "Faro Zero. 9 of 25 watched. Next: season 1 episode 10, 18 minutes 33 of 23 minutes 49, on pc, today at 21:14"; ticks, cue mark and dots hidden from screen readers (covered by text). Timecodes read as "18 minutes 33 of 23 minutes 49". Honour "Remove animations" / "Animation effects" off.

## Open

- Public name (Stillmark / Halfmark / other) after USPTO/EUIPO and store searches.
- Windows packaging: self-contained (no .NET install needed, tens of MB) is the friendlier default for a public release.
- Verify Material 3 Expressive APIs' stability on the compose BOM in use before relying on them.
