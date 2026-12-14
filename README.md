# FastCal

An Android home screen widget that shows your Fastmail calendars as a month grid, styled after
Google Calendar's month widget, with an app to browse, add, edit and delete events. Needs Android 12 or newer.

## Set up

1. In Fastmail, go to Settings → Privacy & Security → Manage app passwords and access → New app password,
   and give it access to calendars (CalDAV). Fastmail's Basic plan doesn't include this.
2. On your phone, download `FastCal.apk` from the [latest release](https://github.com/mmongeo/fastcal/releases/latest)
   and install it. For update notices, add this repository to [Obtainium](https://github.com/ImranR98/Obtainium).
   Then open FastCal, and sign in with your full Fastmail address and that app password.
3. Long-press the home screen → Widgets → FastCal → Month.

Tap + to add an event, a day to open it in the app, the arrows to change month, and the month name to come back to today.
Choose which calendars appear under ⋮ → Calendars.

## How it works

- `data/CalDav.kt`: CalDAV client: reads and writes calendar entries. The password is only sent to the Fastmail host.
- `data/IcsExpander.kt`: expands recurring events into occurrences.
- `data/Draft.kt`, `data/IcsEditor.kt`: what the event form edits, and how changes are written back without
  disturbing anything else in the entry.
- `reminders/Reminders.kt`: optional notifications for event reminders.
- `ui/DayTimeline.kt`: the selected day, hour by hour.
- `data/Repo.kt`: on-device cache (12 months back, 24 ahead) and the encrypted app password.
- `data/SyncWorker.kt`: syncs about every 30 minutes; unchanged calendars are skipped.
- `widget/WeekLayout.kt`: stacks events into lanes and works out "+N".
- `widget/MonthRenderer.kt`: draws the widget.

## Build and test

    . ~/android-toolchain/env.sh          # JDK and SDK on this machine
    ./gradlew assembleRelease             # app/build/outputs/apk/release/app-release.apk
    ./gradlew testDebugUnitTest           # also draws the widget into app/build/shots

Builds are signed with `~/.android/debug.keystore`. Keep that file: Android only installs an update
over the existing app if it's signed with the same key.

Debug builds can use another CalDAV server: `-PcaldavUrl=http://127.0.0.1:5232/`, after `adb reverse tcp:5232 tcp:5232`.
`DeviceTest` signs in to such a server on an emulator (user `me`, a calendar named "Work" with a weekly
Monday "Standup") and clicks through the real widget: `./gradlew connectedDebugAndroidTest -PcaldavUrl=...`

The app looks for new releases once a day (`update/Updater.kt`) and can download and install them.

If Fastmail's app is installed, tapping a day on the widget opens it there (`ui/Fastmail.kt`). Turn that off in the menu.

## Release

Commit your changes, then run `./release.sh 1.1 "What changed"`. It runs the tests, raises the version,
builds the APK and publishes it as a GitHub release.
