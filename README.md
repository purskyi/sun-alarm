# Sun Alarm

An Android alarm clock that follows the sunrise. You choose how many minutes before or after sunrise it rings, and the time
moves with the sun every day. It also has a clock with other cities, a timer and a stopwatch, and it marks the longest and the
shortest day of the year. It works fully offline, without an account, ads, analytics or Google Play Services.

- Android 13 to 17 (`minSdk` 33, `compileSdk` and `targetSdk` 37)
- Kotlin, Jetpack Compose, Material 3, one APK for all phones
- No `INTERNET` permission. Your location is rounded to about 1 km and never leaves the phone

## Build with Android Studio

1. Install the current stable **Android Studio**. It must support Android Gradle Plugin 9.5. If it does not, it offers an update.
2. Choose **File, Open** and select this folder. Wait until the Gradle sync ends. The first sync downloads the libraries.
3. If Android Studio asks, install **Android SDK Platform 37** and accept its licence.
4. Gradle needs **JDK 17 or newer**: Settings, Build Tools, Gradle, Gradle JDK. The one that comes with Android Studio works.
5. Pick a phone or emulator with Android 13 or later and press **Run**.

On the command line (Windows: `.\gradlew.bat`, macOS and Linux: `./gradlew`):

| Command | What it does |
|---|---|
| `gradlew :app:assembleDebug` | Debug APK in `app/build/outputs/apk/debug` |
| `gradlew :app:testDebugUnitTest` | Unit tests, including the comparison with NOAA |
| `gradlew :app:lintRelease :app:verifyReleaseManifest` | Lint and the manifest check |
| `gradlew :app:connectedDebugAndroidTest` | Tests on the connected phone or emulator |
| `powershell -File scripts/device_tests.ps1 -Serial emulator-5554` | Reboot, lock screen, Doze, kills, updates and more. **Emulator only** |

## Make a signed release

The project holds no key and no password on purpose.

1. Create the key once, **outside** this folder, with a strong password. Keep a backup in another place. Without this key nobody can
   publish an update, and the app ID `io.github.purskyi.sunalarm` cannot change after the first release.
2. Android Studio: **Build, Generate Signed App Bundle or APK**, choose **APK**, then the key and the **release** variant.
   It is not debuggable, and R8 makes it smaller and harder to read.
3. On the command line, `gradlew :app:assembleRelease` makes the unsigned APK. Then use `zipalign` and `apksigner` from the Android
   SDK build tools: `zipalign -P 16 4 app-release-unsigned.apk sun-alarm.apk` and `apksigner sign --ks YOUR_KEY sun-alarm.apk`.

The texts and pictures for F-Droid are in `fastlane/metadata/android/en-US`.

## Before you rely on it

1. Open **Settings, Alarm health check** and make every line green.
2. Tap **Ring a test in 10 seconds**, lock the phone and wait.
3. For the first few days keep a second alarm clock. Then go through [the checklist for real phones](docs/MANUAL_TESTS.md).

### Samsung

1. **Settings, Battery, Background usage limits, Never sleeping apps**: add Sun Alarm.
2. **Settings, Apps, Sun Alarm, Battery**: choose **Unrestricted**.
3. In the same Background usage limits screen, make sure Sun Alarm is not in "Sleeping apps" or "Deep sleeping apps".

### Xiaomi, Redmi and POCO

1. **Settings, Apps, Manage apps, Sun Alarm**: turn on **Autostart**.
2. On the same screen, **Battery saver**: choose **No restrictions**.
3. On the same screen, **Other permissions**: allow **Show on Lock screen** and **Open new windows while running in the background**.
4. Do not use "Clear all" in the security app before you sleep. On some versions it force-stops apps, and Android then cancels their alarms.

Names differ a little between versions. The app has steps for these and other makers in **Settings, Alarm health check, Settings for
your phone**. They come from support pages and guides and were not tried on a real phone.

## How it keeps ringing

- Each alarm is a system alarm clock (`AlarmManager.setAlarmClock` with `USE_EXACT_ALARM`). Doze and battery saver do not delay it.
- The alarm starts a foreground service (`systemExempted` on Android 14 and later). Only then does the sound start, as an alarm.
- If the chosen sound fails, the music of the app plays, and then its chimes. If no sound can play, or the volume is zero, the phone vibrates.
- If Android refuses the service, a notification with the alarm sound takes over.
- The ringing screen has its own process, so a drawing problem cannot stop the sound.
- While it rings, a guard alarm is always one minute ahead. If the phone kills the app, the ringing goes on from there.
- A second system alarm follows one minute after each ring, in case Android lost the first one.
- If the phone was on and simply delivered the alarm late, it still rings up to 3 hours later and says how late it is. After a changed clock
  or with a phone that was off, the limit is 30 minutes.
- When the app is opened, it checks if the phone had thrown the system alarm away, sets it again and says so.
- The vibration starts again every 3 seconds, because Android ends it for good when the screen goes off or a call comes in.
- The settings have a second copy, and 64 KB are kept in reserve so that an alarm can be saved when the storage is full.
- The next seven ring times are kept where they can be read before the first unlock, so it also rings after a restart.
- After a restart, an update, or a change of time, time zone, location or alarm, everything is calculated again.

## Extra safety, on or off as you like

| Function | Where | What it does |
|---|---|---|
| Skip one ring | Home, Skip or pause | Leaves out the next ring only. The day after, it rings as usual |
| Holiday pause | Home, Skip or pause | No repeating alarm rings from the first to the last day you choose, up to 60 days. It ends by itself |
| Already up? | Settings, off at first | A silent notification one hour before the alarm. Its button skips only that ring |
| Ask if I am awake | Edit alarm, off at first | Asks 5 minutes after you turn the alarm off. Without an answer it rings once more 3 minutes later. The button on the notification needs an unlocked phone |
| Evening check | Settings, on at first | Looks at the phone 9 hours before the alarm and writes only if something could stop it |
| Raise a low volume | Settings, off at first | Turns the alarm volume up to 70% while it rings, and back down afterwards |

An alarm rings for 10 minutes. Without a reaction it stops and does not ring again that day. The app says so below Snooze.

## Widget

The home screen widget shows the next ring and the next sunrise. It runs in its own process, only reads, and gets its times from the
same place as Home, so the two cannot differ. After Snooze it says "Rings again".

## Clock, timer, stopwatch, and the longest and shortest day

- The two words at the top of the screen, **Alarm** and **Clock**, switch between the main screens.
- **Longest and shortest day:** the Clock screen always shows the next one. Home speaks of it from 7 days before, and on the day itself
  the sun is larger or smaller, also while the alarm rings. No alarm time depends on it. Closer to the equator than 4.5 degrees no
  day is marked, because all days are nearly the same length there.
- **The two equal days** in March and September are marked in the same way, on the date on which the sun crosses the equator.
- **Animations of these four days** (`DayMotion`, `DayScene`), 5 seconds each: once when the app is opened on the day, once behind the
  buttons while the alarm rings, and any time with a tap on the line about the next special day. With animations switched off a still
  picture is shown. With a screen reader nothing plays by itself when the app opens. There are no notifications about these days.
- **Timer:** one at a time. It rings with the screen off, after the app is closed and after a restart, for up to 10 minutes. Its system
  alarms, storage, notifications and service are apart from those of the alarms. While an alarm rings, the timer waits without a sound.
- **Cities:** up to 30, from the city list in the app. `CityZones` holds the time zone of each one.

## Where things are

| Folder | Content |
|---|---|
| `app/src/main/java/app/sunalarm/domain` | Sunrise and alarm times. Plain Kotlin without Android |
| `.../alarm` | System alarms, the ringing service, sound, notifications, the ringing screen |
| `.../clock` | The timer with its service and screen, and the storage of the clock and the stopwatch |
| `.../data` | The small storage files |
| `.../location`, `.../health` | Location and city list, health check |
| `.../ui` | Look, the sun scene, all other screens |
| `app/src/test`, `app/src/androidTest`, `scripts/device_tests.ps1` | The three kinds of automated tests |
| `docs` | [Test table](docs/TEST_MATRIX.md), [manual checklist](docs/MANUAL_TESTS.md), [threat model](docs/THREAT_MODEL.md), [MASVS checklist](docs/MASVS.md) |

## Licence

Copyright 2026 purskyi. Sun Alarm is free software under the GNU General Public License, version 3 or (at your option) any later
version (SPDX: GPL-3.0-or-later), see [LICENSE](LICENSE). The Inter Tight font is under the SIL Open Font License 1.1, see
[docs/INTER_TIGHT_OFL.txt](docs/INTER_TIGHT_OFL.txt).

The alarm music has its own licence, see [docs/MUSIC_LICENCE.md](docs/MUSIC_LICENCE.md):
"Ranz des Vaches" Kevin MacLeod (incompetech.com),
licensed under Creative Commons: By Attribution 4.0 License, <http://creativecommons.org/licenses/by/4.0/>.
Changes: shortened to a loop, soft notes raised.

## Libraries and checksums

Every version is fixed in `gradle/libs.versions.toml`. Gradle checks each downloaded file against
`gradle/verification-metadata.xml`. After you change a version, run

```
gradlew --write-verification-metadata sha256 :app:assembleDebug :app:assembleRelease :app:assembleDebugAndroidTest :app:testDebugUnitTest :app:lintRelease
```

and look at the difference before you keep it. `app/src/test/resources/noaa_sunrise.csv` comes from the NOAA Solar Calculator.
The font is Inter Tight under the [SIL Open Font License](docs/INTER_TIGHT_OFL.txt).
The chimes and the timer sound were made for this app with `scripts/make_sound.py` and `scripts/make_timer_sound.py`. The alarm music
was cut from a recording with `scripts/make_andante.py`.
