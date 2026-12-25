# Sun Alarm

An Android alarm clock that follows the sunrise. You choose how many minutes before or after sunrise it rings, and the time
moves with the sun every day. It works fully offline, without an account, ads, analytics or Google Play Services.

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

Names differ a little between versions. For other brands see <https://dontkillmyapp.com>.

## How it keeps ringing

- Each alarm is a system alarm clock (`AlarmManager.setAlarmClock` with `USE_EXACT_ALARM`). Doze and battery saver do not delay it.
- The alarm starts a foreground service (`systemExempted` on Android 14 and later). Only then does the sound start, as an alarm.
- If the chosen sound fails, the bundled one plays. If no sound can play, or the volume is zero, the phone vibrates.
- If Android refuses the service, a notification with the alarm sound takes over.
- The ringing screen has its own process, so a drawing problem cannot stop the sound.
- While it rings, a guard alarm is always one minute ahead. If the phone kills the app, the ringing goes on from there.
- A second system alarm follows one minute after each ring, in case Android lost the first one.
- The vibration starts again every 3 seconds, because Android ends it for good when the screen goes off or a call comes in.
- The settings have a second copy, and 64 KB are kept in reserve so that an alarm can be saved when the storage is full.
- The next seven ring times are kept where they can be read before the first unlock, so it also rings after a restart.
- After a restart, an update, or a change of time, time zone, location or alarm, everything is calculated again.

## Extra safety, on or off as you like

| Function | Where | What it does |
|---|---|---|
| Skip one ring | Edit alarm | Leaves out the next ring only. The day after, it rings as usual |
| Check that I am awake | Edit alarm, off at first | Asks 5 minutes after Dismiss. Without an answer it rings once more 3 minutes later. The button on the notification needs an unlocked phone |
| Evening check | Settings, on at first | Looks at the phone 9 hours before the alarm and writes only if something could stop it |
| Raise a low volume | Settings, off at first | Turns the alarm volume up to 70% while it rings, and back down afterwards |

## Where things are

| Folder | Content |
|---|---|
| `app/src/main/java/app/sunalarm/domain` | Sunrise and alarm times. Plain Kotlin without Android |
| `.../alarm` | System alarms, the ringing service, sound, notifications, the ringing screen |
| `.../data` | The small storage files |
| `.../location`, `.../health` | Location and city list, health check |
| `.../ui` | Look, the sun scene, all other screens |
| `app/src/test`, `app/src/androidTest`, `scripts/device_tests.ps1` | The three kinds of automated tests |
| `docs` | [Test table](docs/TEST_MATRIX.md), [manual checklist](docs/MANUAL_TESTS.md), [threat model](docs/THREAT_MODEL.md), [MASVS checklist](docs/MASVS.md) |

## Licence

Copyright 2026 purskyi. Sun Alarm is free software under the GNU General Public License, version 3 or (at your option) any later
version (SPDX: GPL-3.0-or-later), see [LICENSE](LICENSE). The Inter Tight font is under the SIL Open Font License 1.1, see
[docs/INTER_TIGHT_OFL.txt](docs/INTER_TIGHT_OFL.txt).

## Libraries and checksums

Every version is fixed in `gradle/libs.versions.toml`. Gradle checks each downloaded file against
`gradle/verification-metadata.xml`. After you change a version, run

```
gradlew --write-verification-metadata sha256 :app:assembleDebug :app:assembleRelease :app:assembleDebugAndroidTest :app:testDebugUnitTest :app:lintRelease
```

and look at the difference before you keep it. `app/src/test/resources/noaa_sunrise.csv` comes from the NOAA Solar Calculator.
The font is Inter Tight under the [SIL Open Font License](docs/INTER_TIGHT_OFL.txt).
The sound was made for this app with `scripts/make_sound.py`.
