# Threat model

Short and practical. Sun Alarm is an offline alarm clock without accounts or a server, so most risk is local.

## What is worth protecting

| Asset | Where it is | Why it matters |
|---|---|---|
| Approximate location (rounded to 2 decimals, about 1 km) | Credential-protected `settings.json` | Shows roughly where the person lives |
| Alarm settings, with any label typed for an alarm | Credential-protected `settings.json` | Shows daily habits. A label can say anything |
| Second copy of both | Credential-protected `settings_copy.json` | Same content, used when the first file is damaged |
| Next ring times, the first and last day of a pause, and sound settings | Device-protected `ring_plan.json` | Needed to ring before the first unlock. The pause can hint at a holiday |
| The ring that is going on, and the volume to put back | Device-protected `active_ring.json` | Lets a ring continue after a restart |
| The last day on which the animation of a special day played | Device-protected `special_day.xml`, `special_day_ringing.xml` | Plays it only once. A date that is nearly the same everywhere |
| The running timer and the last time typed | Device-protected `timer.xml` | Needed to ring before the first unlock. Says nothing about the place |
| Chosen cities, stopwatch and laps | Credential-protected `clock.xml` | The cities can hint at family, friends or work |
| How late the last 7 alarms came, in seconds and without times, and the system version | Device-protected `phone_log.json` | Shows if the phone delays alarms. Ring times are left out, because they can hint at the location |
| The choice between light and dark | Device-protected `look.txt` | The ringing screen needs it before the first unlock. Says nothing about the person |
| Reserved space, no data | Device-protected `reserve` (64 KB) | Lets the app save an alarm when the storage is full |
| The alarm itself | System alarm, `RingService` | A silent alarm is the worst failure of this app |

## Who could attack

1. Another app on the same phone, without special rights.
2. Someone who holds the locked phone.
3. Someone with a backup or a copy of the storage.
4. A harmful or changed library.

Out of scope: a rooted phone, a hacked Android system, and a person who knows the PIN.

## Threats and answers

| Threat | Answer | Checked by |
|---|---|---|
| Another app starts, snoozes or stops the alarm | Every component except the launcher activity has `exported=false`. All commands use explicit intents | `SecurityTest.anotherAppCannotStartTheAlarmParts`, `PrivacyTest.anotherAppCannotAnswerContinueOrRepeatAnAlarm`, `verifyReleaseManifest` |
| Another app changes a PendingIntent | All are explicit and `FLAG_IMMUTABLE` | `RingFlowTest.notificationOffersOnlySnoozeAndDismiss`, `ProjectRulesTest` |
| Bad data in an intent | Action and alarm id are checked against a fixed list and range. The ring time and day in an alarm intent are used only when both make sense together, and only for an alarm that is switched on. The time since boot in it can only extend the limit for a late ring from 30 minutes to 3 hours. The launcher activity reads no extras | `SecurityTest.malformedIntentsAreIgnored`, `launcherActivityIgnoresUnknownExtras` |
| A harmful sound address from the ringtone picker | Only `content://` addresses with a limited length that can really be opened. A broken one falls back to the bundled sound | `RingFlowTest.missingSoundFilePlaysTheBundledSound`, `CodecsTest` |
| Someone uses the lock screen to get into the app | The ringing screen offers only Snooze and Turn off and opens nothing. The phone stays locked. The answer to "Are you awake?" needs an unlock | Device scenario "Locked with a PIN", `PrivacyTest.theAwakeAnswerNeedsAnUnlock` |
| Location leaks over the network | No `INTERNET` permission. The build fails if a library adds it | `verifyReleaseManifest`, `SecurityTest.hasNoInternetAndOnlyTheNeededPermissions` |
| Location leaks through a backup or a phone transfer | `allowBackup=false`, and both rule files exclude everything | Device scenario "Backup", `ProjectRulesTest` |
| Location or alarm data leaks through logs | The app writes no logs. R8 also removes `android.util.Log` calls from release builds. A missing sound is found before Android's player would log its address | `SecurityTest.logsHoldNoLocationOrAlarmData`, `PrivacyTest.theAddressOfAMissingSoundIsNotLogged` |
| A position arrives after "Delete all my data" and is saved again | Deleting stops the search for a position | `PrivacyTest.aPositionThatArrivesAfterDeletingIsNotSaved` |
| Location is readable before the first unlock | It is stored only in credential-protected storage | `SecurityTest.locationStaysOutOfDeviceProtectedStorage` |
| A damaged or changed file creates an impossible alarm | Every value is checked while reading. A damaged ring plan still rings with safe defaults | `CodecsTest`, `RingFlowTest.damagedPlanStillRings` |
| A library is replaced by a harmful copy | Few libraries, exact versions, SHA-256 of every file in `gradle/verification-metadata.xml`, checksum of the Gradle download | Every build |
| A library has a known vulnerability | `scripts/check_libraries.py` looks up every library in osv.dev. One inside the app fails the CI run | CI step "Known vulnerabilities" |
| The volume change is misused | It happens only while an alarm rings, only when switched on, and never above 70%. The old level comes back unless the person changed it | Code review |
| The signing key leaks | No key or password is in the project. Signing happens on the owner's computer | `ProjectRulesTest`, `.gitignore` |
| The timer delays, covers or silences an alarm | It has its own system alarms, files, notifications and service. It is silent while an alarm rings, and its screen closes | `ClockTest.anAlarmSilencesTheTimerAndNotTheOtherWayRound`, `aTimerThatEndsDuringAnAlarmStaysQuiet` (written, not run yet) |
| Another app starts or stops the timer | Its service, receiver and screen have `exported=false` | `verifyReleaseManifest`, `ClockTest.anotherAppCannotControlTheTimer` (written, not run yet) |
| The label of an alarm is read by others | It stays out of `ring_plan.json`, so before the first unlock the alarm rings without it. While the alarm rings the label is shown on the lock screen on purpose, as the privacy policy says | `FixedTimeTest` for the plan file, code review for the rest |
| The lock screen tells where the phone lives | On the longest and shortest day the ringing screen names the day, but not its length, because the length gives away the latitude | Code review |
| A screen problem silences the alarm | The ringing screen runs in its own process. The service keeps ringing without it | Device scenario "Ringing screen crashes" |

## Risks that remain

- **Other apps can read the time of the next alarm.** Android shows it to every app, without a permission, for all alarms set with
  `setAlarmClock()`, which this app needs to ring reliably. For an alarm that follows the sunrise this can give away a location.
  In a calculation for one city, an app that noted the time every day for 30 days could narrow the latitude to 0.1 to 0.6 degrees
  and the longitude to thin strips 1.25 degrees apart, one for each possible offset. The privacy text in Settings says that the
  time is visible. An earliest or latest time that takes effect hides the sunrise on those days.
- **The widget and the ringing screen show the sunrise.** Its time together with the date hints at an area. Anyone who sees the home
  screen, and the home screen app itself, can read it from the widget. It is there only if the person adds it. The ringing screen
  says "Sunrise in 30 min" only after the first unlock and within two hours of the sunrise. Neither shows the place.
- **Known problems in build tools.** On 25 December 2026 none of the 100 libraries in the app had a known vulnerability. Seven
  libraries that the Android Gradle plugin uses while building did (Guava, Commons Lang, HttpClient, jose4j, two of Bouncy Castle, JDOM). They are
  not in the APK. A newer Android Gradle plugin is the way to replace them.
- **The second copy can be older.** If the storage is full, only the first settings file may be saved. The copy then keeps the
  previous place and alarms until the next save. "Delete all my data" removes both.
- **The debug build is only for testing.** Someone with the unlocked phone, a USB cable and USB debugging can read its data. Use a signed release
  every day.
- **Ring times can hint at a location.** Up to seven future ring times are readable before the first unlock by someone who can
  already read the phone's device-protected storage. If the alarm follows the sunrise, a series of times narrows down the area.
  Seven days alone leave a band of 3 to 20 degrees of latitude in the same calculation. Offsets, limits, sunrise times and coordinates are not stored there. Without ring times the app could not ring after a restart.
- **Settings screens and the ringtone picker use implicit intents.** They belong to Android or the phone maker, so an explicit
  intent is not possible. The intents carry only this app's package name or the current sound address.
- **Phone makers can stop apps.** Samsung, Xiaomi and others have their own battery rules that no app can read. The health check
  has steps for each maker, and it shows how late the last alarm came. The test button cannot show what happens after a whole night.
- **Force stop.** After "Force stop" Android 14 and newer cancel all alarms of an app until it is opened again. No app can avoid this. On the Android 13 emulator the alarm still rang. When it is opened, Home says that the alarm was removed and set again.
- **A volume of zero or total silence.** The app cannot be louder than the person allowed. It warns and vibrates where Android lets it.
