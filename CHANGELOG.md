# Changelog

What changed in each release. `scripts/release.sh --publish` adds a section here and puts the same notes in the GitHub release, which the app's Settings > Changelog shows.

## 1.0.14 (2026-12-26)

- Totals and weights no longer lose their zeros: 1,200 kg could show as "12"
- Moving to a new phone keeps your steps, sleep and heart-rate history, and backups now include it
- Editing a past workout can't duplicate its sets any more, and discarding the edit brings back sticky notes too
- An exercise you add during a workout starts with as many sets as last time
- After a rest-paused set, the next workout suggests the reps you did before the pause, so it can't log a false record
- "Do it again" starts fresh, without the old workout's goals and one-time notes
- Dragging an exercise within a superset keeps it together
- "Still training?" comes on time while the phone is locked
- Workouts that didn't reach Health Connect are sent the next time you open the app
- A run recorded by two apps counts once, and mixed cardio is no longer sent as strength training
- Cloud sync: sending everything again can't leave workouts out, and big histories sync faster
- Many small fixes: long lists in pop-ups scroll, half-filled forms survive turning the phone, and better screen reader support

## 1.0.13 (2026-12-24)

- Dark mode is properly dark again: the full-screen set timer no longer turns pale pink
- Cards, badges and buttons that came out too light in dark mode, depending on your wallpaper, are darker too
- On the full-screen timer in dark mode, the "last time" mark stays visible after you pass it

## 1.0.12 (2026-12-25)

- Set timer: open it full screen for a big clock inside a ring that fills towards your goal
- Finishing a workout spread evenly over six or more body parts no longer crashes
- Connecting to cloud sync warns you before replacing a cloud copy that has more workouts than this phone
- Weight and body fat from your scale are no longer lost after restoring a backup on a new phone
- Sleep recorded by two apps on the same night counts once
- Unsaved changes to a template or past workout come back if Android closes the app
- "Sync now" works straight away after a failed sync
- Replacing an exercise no longer keeps the old one's goals
- Templates added by Claude no longer show up empty
- Better exercise guesses, screen reader support, and many small fixes

## 1.0.11 (2026-12-24)

- Count plates on machines with no weights written on them. Choose "Count plates" in the exercise's menu, name the machine once, then log "7 plates × 10". Records, targets and progress are kept per machine, apart from your sets in kg.
- When you find out what a plate weighs, enter it: every set done on that machine, past ones too, shows its kg and counts towards your volume.
- Cloud sync: update your server too (`npm run deploy` in `cloud/`). Until then, sync stops at the first machine you add, and nothing is lost.

## 1.0.10 (2026-12-24)

- Pause and resume a workout. The time you're paused doesn't count towards its duration.
- Music comes back up after every timer sound.

## 1.0.9 (2026-12-24)

- While you reorder an exercise, only the names show, so the whole workout fits on the screen (#12)
- The app looks for a new version once a day and offers it with its changelog, never during a workout (#12)

## 1.0.8 (2026-12-22)

- Drag exercises to reorder them, across sections (#9)
- Trophies stay right when a cloud edit arrives and the next upload fails (#11)
- Swiping up or down from a line chart scrolls the page (#11)

## 1.0.7 (2026-12-13)

- Template sections (#7)
- README: link the product video (#6)

## 1.0.6 (2026-12-12)

- Settings: About Stronger slides up as a bottom sheet (#5)

## 1.0.5 (2026-12-12)

- Settings: About, changelog, update check and version label (#4)

## 1.0.4 (2026-12-12)

- Two-way cloud sync, so Claude can edit workout data (#3)

## 1.0.3 (2026-12-12)

- Auto-detect muscle balance, lift timing, workout names and exercise details (#2)

## 1.0.2 (2026-12-12)

- Add screenshot reporting note to CLAUDE.md
- Add progressions: easier-to-harder steps per exercise (#1)
- Make the emulator hook parse commands like a shell

## 1.0.1 (2026-12-08)

In-app toasts: a message slides up when a cloud sync finishes.

## 1.0.0 (2026-11-10)

First public release.
