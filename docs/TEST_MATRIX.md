# Test table

Everything in the first table was run on **26 December 2026** with version 1.0.0 on Android emulators (AOSP images, no Google Play Services) on one Windows PC.
**No real phone was used.** What was not tested is listed at the end.

The first part is about **version 1.0.0**. The results of the next version, with everything that was added to it, are in section 13.

## Summary

| Kind of test | 13 (API 33) | 14 (API 34) | 15 (API 35) | 16 (API 36) | 17 (API 37) |
|---|---|---|---|---|---|
| On-device tests, 103 in `app/src/androidTest` | 102 passed, 1 skipped | 102 passed, 1 skipped | 102 passed, 1 skipped | 102 passed, 1 skipped | 102 passed, 1 skipped |
| Whole-phone scenarios, `scripts/device_tests.ps1` | 28 passed, 2 expected limits, 1 not possible | 29 passed, 2 expected limits, 1 not possible | 30 passed, 2 expected limits | 30 passed, 2 expected limits | 32 passed, 3 expected limits |

The skipped test does not apply to that version: the full-screen permission exists only from Android 14.
"Not possible" is the ringer on silent: Android 13 and 14 have no shell command for it.

After this round only the row of five days on Home changed (large text gets one day per line, so that AM and PM are never cut off), and one test was added.
`ScreensTest` and `AccessibilityTest`, 29 tests, ran again with that change on Android 13, 14, 15, 16 and 17: all passed. There are now 104 on-device tests.

Also run on the PC: **67 of 67 unit tests** (they also pass on Linux), lint for release and the manifest check.

Tests that failed on the way to this version, and why:

- *Android 16, ringing screen*: while another notification of the app was shown, the alarm sounded but the full screen did not open. This was a fault in the app. It is fixed
  and covered by `TroubleTest.theRingingScreenOpensWhileOtherNotificationsAreShown`.
- *Android 15, volume turned to zero*: the test played a sound without the alarm service, and Android 15 gives such an app no audio focus. The test now uses a real ring.
- *Android 13, `TroubleTest`*: one failure caused by a file that an interrupted run had left behind. From a clean state it passed 2 of 2.

### Real-life situations

Run on 25 December 2026 with an **earlier build of version 1.0.0**. They were not repeated with the final build.

| Situation | Android | What was seen |
|---|---|---|
| Phone call while it rings | 14, 17 | Rings, the call goes on |
| Sound system of the phone restarts while it rings | 14, 17 | The sound comes back by itself after 2 to 17 seconds (Android 17) |
| Storage completely full | 14, 17 | Rings, snoozes for the right time, stays off after Dismiss |
| Low memory, Android stops other programs | 14, 17 | Rings and keeps ringing |
| Many mornings in a row, with New Year and both daylight saving changes | 17 | Every ring within 2 minutes of the expected time, no double ring |
| Real TalkBack on a ringing phone | 15 | One touch only selects a button, a double tap turns the alarm off or snoozes it |

## Scenarios

"All" means Android 13, 14, 15, 16 and 17. Names with a dot are test classes and methods. Names in *italics* are scenarios of `scripts/device_tests.ps1`.

### 1. Sunrise

| Scenario | Android | Expected result | Test name |
|---|---|---|---|
| Cities in both hemispheres, every season | PC | Within 2 minutes of the NOAA Solar Calculator | `SolarCalculatorTest.everyDayIsWithinTwoMinutesOfNoaa` |
| Polar day and polar night | PC | No sunrise, and the two are told apart | `SolarCalculatorTest.daysWithoutSunriseMatchNoaa`, `polarDayAndNightAreToldApart` |
| No sunrise that day | PC | Rings at the time for days without a sunrise | `AlarmCalculatorTest.fallbackIsUsedWithoutSunrise` |
| Leap day | PC | Fits between 28 February and 1 March | `SolarCalculatorTest.leapDayFitsBetweenItsNeighbours` |
| Second, separate calculation; random places and dates | PC | The sun is at the horizon at every calculated moment | `SunriseSecondSourceTest` (3 tests) |

### 2. Time

| Scenario | Android | Expected result | Test name |
|---|---|---|---|
| Every offset from -120 to +120 | PC | Kept exactly, others refused | `AlarmCalculatorTest.everyOffsetIsKeptExactly`, `offsetsOutsideTheRangeAreInvalid` |
| Never earlier, never later | PC | Limits hold | `AlarmCalculatorTest.limitsHoldInBothDirections` |
| Weekdays, crossing midnight | PC | Belongs to the day of the sunrise | `AlarmCalculatorTest.onlyChosenWeekdaysRing`, `alarmBeforeMidnightBelongsToTheSunriseDay` |
| Both daylight saving changes | PC | Follows the real sunrise | `AlarmCalculatorTest.daylightSavingStartsAndEnds`, `limitInsideTheSkippedHourMovesForward` |
| Time zone travel | PC, all | Moves to the new local time | `AlarmCalculatorTest.travelKeepsTheRealSunriseMoment`, *Time zone changes, alarm in 4 hours* |
| Clock 5 min past the alarm | All | Rings at once | *Clock moved forward past the alarm by 5 min* |
| Clock 2 hours past the alarm | All | Missed-alarm notification, no late ring | *Clock moved forward by 2 hours* |
| Clock moved back after ringing | PC, all | Does not ring twice | *Clock moved back after the alarm*, `AlarmCalculatorTest.aDayThatAlreadyRangIsSkippedEvenAfterTheClockGoesBack` |
| A year of travel, date line, wrong clock, clock that starts in 1970 | PC | No morning lost, no double ring | `ClockAndTravelTest` (8 tests) |
| Random alarms for a whole year | PC | Every chosen day rings exactly once | `RandomDataTest` (4 tests) |
| New zone or place shortly before the alarm | PC, all | That ring still comes | `PlanRulesTest.aNewTimeZoneShortlyBeforeTheAlarmDoesNotSwallowIt`, *Time zone changes minutes before the alarm* |
| Skip the next ring | PC, all | Only that day is left out | `AlarmCalculatorTest.skippingLeavesOutOneDayOnly`, `FeaturesTest.aSkippedDayIsNotPlannedAndTheNextOneIs` |

### 3. Phone state

| Scenario | Android | Expected result | Test name |
|---|---|---|---|
| Unlocked, app closed | All | Rings, notification with Snooze and Turn off | *Phone unlocked, app closed* |
| Locked with a PIN | All | Ringing screen over the lock, phone stays locked | *Locked with a PIN, screen off*, *Snooze from the lock screen* |
| Doze, battery saver | All | Rings on time | *Doze (deep idle)*, *Battery saver* |
| App swiped away | All | Rings on time | *App swiped away and process gone* |
| Killed while ringing, as with low memory | All | Android starts it again and it keeps ringing | *Process killed while ringing* |
| Ringing screen crashes | All | The sound goes on | *Ringing screen crashes* |
| Restart, no PIN | All | Rings | *Restart, phone without a PIN* |
| Restart, before the first unlock | All | Rings, can be turned off | *Restart, PIN not entered yet (Direct Boot)* |
| After the first unlock | All | Full schedule is set again | *After the first unlock* |
| App update before and while ringing | All | Rings, rings again | *App update before the alarm*, *App update while ringing* |
| Force stop | 14 to 17 | **Does not ring.** Android cancels every alarm until the app is opened | *Force stop* |
| Force stop | 13 | The alarm still rang on the emulator | *Force stop* |
| Alarm service stopped by the phone | All | Rings again within about a minute | *Phone stops the alarm service while it rings*, `TroubleTest.theGuardContinuesARingThatThePhoneKilled` |
| First system alarm got lost | All | A second one rings | `TroubleTest.theSecondSystemAlarmRingsWhenTheFirstOneGotLost` |
| No storage left | All | Rings, stays off after Dismiss | `TroubleTest.withoutStorageADismissedAlarmStaysOff`, `theReserveMakesRoomForOneMoreSave` |
| Damaged files | PC, all | The copy is used, the alarm rings | `TroubleTest.aDamagedSettingsFileIsReplacedByItsCopy`, `RingFlowTest.damagedPlanStillRings` |
| Other notifications of the app are shown | All | The full screen opens, and they come back afterwards | `TroubleTest.theRingingScreenOpensWhileOtherNotificationsAreShown`, `missedAlarmsAndAnOpenQuestionComeBackAfterTheRing` |
| Evening check, 9 hours before | All | Warns only when something is wrong | *Evening check*, `FeaturesTest.theEveningCheckSpeaksOnlyWhenSomethingIsWrong` |

### 4. Permissions

| Scenario | Android | Expected result | Test name |
|---|---|---|---|
| Notifications revoked | All | Still rings with sound | *Notifications revoked* |
| Full-screen permission off | 14 to 17 | Rings, notification with two buttons, health check red | *Full-screen permission off*, `PhoneStateTest.healthFollowsTheFullScreenPermission` |
| Location revoked | All | Still rings | *Location permission revoked* |
| Location granted in setup | 14 | Approximate position, rounded to 2 decimals | By hand with a simulated position, release build |
| Exact alarm | All | Granted at install, the user cannot revoke `USE_EXACT_ALARM` | `RingFlowTest.systemAlarmRingsAtTheExactTime` |

### 5. Location

| Scenario | Android | Expected result | Test name |
|---|---|---|---|
| Off, denied | All | Reported, the last place stays | `PhoneStateTest.switchedOffLocationIsReported`, `deniedLocationIsReported` |
| No signal | All | Gives up in time | `PhoneStateTest.locationAnswersInTimeEvenWithoutASignal` |
| Older than 7 days | PC | Counts as old | `AlarmCalculatorTest.placeIsOldAfterSevenDays` |
| No saved place | All | Setup asks for a city | `ScreensTest.setupWithACityShowsTheFirstAlarm` |
| Manual coordinates | All | Wrong ones refused, good ones rounded | `ScreensTest.wrongCoordinatesAreRefusedAndGoodOnesAreRounded` |
| Airplane mode | All | Rings on time | *Airplane mode* |

### 6. Sound

| Scenario | Android | Expected result | Test name |
|---|---|---|---|
| Ringer on vibrate | All | Rings with sound | `RingFlowTest.ringerOnVibrateDoesNotSilenceTheAlarm` |
| Ringer on silent | 15 to 17 | Rings with sound | *Ringer on silent* (13 and 14 have no shell command for it) |
| Do Not Disturb, alarms allowed | All | Rings with sound | *Do Not Disturb, alarms allowed* |
| Do Not Disturb, total silence | All | **Android mutes every alarm.** The alarm still starts, health check warns. On 13 the system report does not show the mute | *Do Not Disturb, total silence*, `PhoneStateTest.healthShowsDoNotDisturbOnlyWhenItBlocksAlarms` |
| Alarm volume zero | All | Vibrates, health check warns | `RingFlowTest.aSilentAlarmAsksForVibrationEvenWhenItIsSwitchedOff`, `PhoneStateTest.healthShowsZeroVolume` |
| Sound file missing | All | The music of the app plays, then the chimes | `RingFlowTest.missingSoundFilePlaysTheBundledSound` |
| The music is shorter than the ring | All | Repeats until the alarm is turned off | `RingFlowTest.theMusicRepeatsUntilTheAlarmIsTurnedOff` |
| No sound can play | All | Vibrates | `RingFlowTest.vibratesWhenNoSoundCanBePlayed` |
| Fade in | PC | Never gets quieter | `ProjectRulesTest.soundFadesInAndNeverGoesDown` |
| Strict audio mode, phone locked | 17 | Sound plays | *Strict audio mode, phone locked* |
| Strict audio mode, phone in use | 17 | **Sound is muted**, phone vibrates and shows the notification | *Strict audio mode, phone in use* |
| Bluetooth, headphones, during a call | none | See the manual checklist, steps 15 to 18 | **Not tested** |
| Low alarm volume | All | Goes up while ringing, comes back afterwards | `FeaturesTest.aLowVolumeGoesUpWhileRingingAndBackAfterwards`, `theOldVolumeComesBackEvenAfterTheAppWasKilled` |
| Volume turned to zero while ringing | All | Vibrates | `TroubleTest.turningTheVolumeToZeroWhileRingingVibrates` |
| Power key while ringing | All | The vibration comes back | `TroubleTest.theVibrationComesBackAfterThePowerKey` |

### 7. Alarms

| Scenario | Android | Expected result | Test name |
|---|---|---|---|
| Two at the same time | All | One ring | `RingFlowTest.twoAlarmsAtOnceMakeOneRing` |
| Repeated snooze | All | Works again and again | `RingFlowTest.snoozeWorksAgainAndAgain`, *Real 5 min snooze* |
| Edit or delete while ringing | All | Edit keeps ringing, delete stops | `RingFlowTest.editingWhileItRingsKeepsItRingingAndSetsTheNewTime`, `deletingTheAlarmWhileItRingsStopsIt`, `deletingOneOfTwoKeepsTheOtherRinging` |
| No duplicates | All | Rings once, one system alarm | `RingFlowTest.theSameAlarmNeverRingsTwice`, `reschedulingManyTimesKeepsOneSystemAlarm`, `savingIsNotLostWhileAnotherThreadReads` |
| Nobody answers | All | Stops after 10 min, missed-alarm notification | *Nobody answers for 10 min* |
| "Are you awake?" | All | Rings once more without an answer, not with one | *Are you awake? without an answer*, `FeaturesTest.withoutAnAnswerTheAlarmRingsOnceMore`, `theAnswerCancelsTheSecondRingAndKeepsTomorrow` |
| Saving an alarm during its snooze | All | The snooze stays | `RingFlowTest.savingAnAlarmKeepsItsSnooze` |
| Another alarm starts in the moment of Dismiss | All | It rings | `RingFlowTest.anAlarmThatStartsDuringDismissStillRings` |

### 8. Security

| Scenario | Android | Expected result | Test name |
|---|---|---|---|
| Malformed intents | All | Ignored | `SecurityTest.malformedIntentsAreIgnored`, `launcherActivityIgnoresUnknownExtras` |
| Exported components | All | Only the launcher activity | `SecurityTest.onlyTheLauncherActivityIsExported`, `anotherAppCannotStartTheAlarmParts` |
| No `INTERNET` | PC, all | Not in the merged manifest | `SecurityTest.hasNoInternetAndOnlyTheNeededPermissions`, Gradle task `verifyReleaseManifest` |
| Logs | All | No location or alarm data | `SecurityTest.logsHoldNoLocationOrAlarmData`, `ProjectRulesTest.nothingIsLogged` |
| Backups | PC, all | Refused, everything excluded | *Backup*, `SecurityTest.backupIsOff`, `ProjectRulesTest.backupAndTransferRulesLeaveEverythingOut` |
| Storage before the first unlock | All | Holds no location | `SecurityTest.locationStaysOutOfDeviceProtectedStorage` |
| Delete all my data | All | Nothing is left | `SecurityTest.deleteAllDataLeavesNothingBehind` |
| Answer "I am awake" | All | Needs an unlock, no other app can send it | `PrivacyTest.theAwakeAnswerNeedsAnUnlock`, `anotherAppCannotAnswerContinueOrRepeatAnAlarm` |

### 9. Screens

| Scenario | Android | Expected result | Test name |
|---|---|---|---|
| Every screen on 9 displays: small phone, tablet, unfolded, sideways, 200% text | All | Nothing important cut off | `ScreensTest.everyScreenFitsEveryDisplay`. The pictures were looked at for Android 17 |
| Rotation | All | Input stays | `ScreensTest.rotationKeepsTheAlarmBeingEdited` |
| 12 and 24 hours | All | Follows the phone | `ScreensTest.timesFollowThe12And24HourSetting` |
| Slide and accessible button | All | Both turn the alarm off | `ScreensTest.ringingScreenDismissesBySlideAndByButton` |
| Reduced motion | 14 | Final picture at once | Looked at by hand |
| TalkBack itself | none | See the manual checklist, step 20 | **Not tested** |
| Words and size of every control | All | Every control can be read out and is large enough | `AccessibilityTest` (5 tests) |
| Largest text on a narrow phone, AM and PM | All | Each of the five days gets the full width | `ScreensTest.largeTextGivesEachOfTheFiveDaysTheFullWidth` |
| Right-to-left phone | All | Both slides work | `ScreensTest.theSlideWorksOnARightToLeftPhone`, `slidingTheSunWorksOnARightToLeftPhone` |

### 10. Clock, timer, stopwatch, longest and shortest day

Added on 26 December 2026. On the PC, together with fixed-time alarms and section 11: **130 of 130 unit tests** passed, lint without errors, the manifest check
without a new permission, and an unsigned release build. `ClockTest` ran later on an
emulator with Android 16, see section 13. The results in the summary above are from before this change.

| Scenario | Android | Expected result | Test name |
|---|---|---|---|
| Moments of the solstices 2024 to 2026 | PC | Within 20 minutes of the published ones | `SolsticeTest.solsticesMatchThePublishedMoments` |
| Both halves of the earth, equator, polar circles | PC | Right day, no day, or no sunset and sunrise | `SolsticeTest` |
| Moments of the equal days 2024 to 2026 | PC | Within 20 minutes of the published ones | `SolsticeTest.equalDaysMatchThePublishedMoments` |
| Animations of the four days: nothing jumps, right last picture, words readable | PC | As designed | `DayMotionTest` |
| Snooze and Turn off during the animation, a tap closes it, once a day | 16 | Buttons work from the first moment | `ClockTest.theSpecialDayNeverCoversSnoozeAndDismiss`, `theSpecialDayGoesAwayWithATap`, `aSpecialDayPlaysByItselfOnlyOnce` |
| Timer and stopwatch: pause, restart, clock change, laps | PC | Time stays right | `TimerAndStopwatchTest` |
| Time zone of every city | PC | Exists and has the right difference | `CityZonesTest` |
| Timer rings, stops, one more minute | 16 | Sound starts and ends | `ClockTest.theTimerRingsAtItsEndAndStops`, `oneMoreMinuteStopsTheSoundAndRunsOn` |
| Timer and alarm together | 16 | The alarm rings, the timer waits | `ClockTest.anAlarmSilencesTheTimerAndNotTheOtherWayRound`, `aTimerThatEndsDuringAnAlarmRingsAfterIt` |
| New screens on 7 displays | 16 | Nothing important cut off | `ClockTest.theNewScreensFitEveryDisplay` |
| Timer in Doze, after a restart, after a kill | none | See the manual checklist, steps 33 to 37 | **Not tested** |

### 11. Phone makers (added on 26 December 2026)

The tests in `PhoneMakersTest` ran on an emulator with Android 16, not on phones of these makers.

| Scenario | Android | Expected result | Test name |
|---|---|---|---|
| Delivered 29, 31, 180 and 181 minutes late | PC | Rings up to 3 hours | `LatePhoneTest.aRingThatThePhoneDeliversLateStillRingsForThreeHours` |
| The same with a changed clock or a restart | PC | Rings up to 30 minutes, then missed | `LatePhoneTest.aChangedClockKeepsTheShortLimit`, `aRestartKeepsTheShortLimit` |
| Another alarm fires on time | PC | An old ring does not come back | `LatePhoneTest.calculatingAgainNeverBringsBackARingFromHoursAgo` |
| Both system alarms of one ring come late | PC | Counted once | `LatePhoneTest.oneRingCountsOnce` |
| System alarm gone: none, earlier, same, later | PC | Noticed only when none or a later one is left | `LatePhoneTest.aLostSystemAlarmIsNoticed` |
| Late alarms during travel, 40,000 random cases | PC | No ring comes twice | `LateTravelTest.noMorningRingsTwiceOnALatePhoneThatTravels` |
| Maker names, also unknown ones | PC | The right steps | `LatePhoneTest.theMakerIsFoundByItsFirstWord` |
| Rings, notifications, buttons and screens of all this | 16 | See the names in the class | `PhoneMakersTest` |

### 12. Dark mode (added on 26 December 2026)

`DarkModeTest` ran on an emulator with Android 16.

| Scenario | Android | Expected result | Test name |
|---|---|---|---|
| Text, buttons and messages in light and dark | PC | Contrast of at least 4.5 (4.4 on the light sky 16 minutes before sunrise, as before) | `LookTest`, `DayMotionTest`, `WidgetLayoutTest.wordsCanBeReadOnEverySky` |
| Light mode | PC | Keeps the approved colors | `LookTest.lightModeKeepsTheApprovedColors` |
| No choice, or a damaged file | PC | Follows the phone | `LookTest.aMissingOrDamagedFileFollowsThePhone` |
| Choice in Settings, app closed and opened again | 16 | Used at once and kept | `DarkModeTest.theChoiceIsUsedAtOnceAndKept` |
| Widget: phone changes between light and dark | 16 | The launcher shows the other picture | `DarkModeTest.theWidgetFollowsThePhoneOrTheChoice` |
| Ringing screen in the dark | 16 | Snooze and the slider are easy to see | `DarkModeTest.bothButtonsOfTheRingingScreenStandOutInTheDark` |
| Phone turns light or dark while an alarm rings | none | The picture stays as it was | **Not tested** |

### 13. The whole next version on Android 13, 16 and 17 (26 December 2026)

One emulator at a time, without sound output.

**Android 13 and Android 17:** all 161 device tests were started in one run on each. On both, 160 passed, none failed, and 1 was skipped because
it is only for the other version.

**Android 16:** all 161 device tests were started in one run on the final app code.

- 158 passed and 1 was skipped, because it is only for Android 13.
- 2 failed because of mistakes in the tests: `FixedTimeFlowTest.aOneTimeAlarmRingsSnoozesAndThenStaysOff` pressed Snooze before the ring had
  fully started, and `TroubleTest.missedAlarmsAndAnOpenQuestionComeBackAfterTheRing` counted a header that Android itself adds to notifications.
  Both tests were corrected, and then both classes passed in full (6 and 14 tests). The app was not changed for this.
- An earlier run found one fault in the app: when an alarm started while the screen of a ringing timer was open on a locked phone, it rang, but its
  own screen did not open. This is fixed.
- The music repeats: checked for 110 seconds through the playback state of Android, not by ear. It stops with the alarm.
- Pictures of the screens were looked at in light and dark, and in 6 languages with normal and double text size.

After these runs `ScreensTest.largeTextGivesEachOfTheFiveDaysTheFullWidth` was added from version 1.0.0, one test was made steadier, and the smallest
text size of the sunrise times under the five days went from 7 to 6. `ScreensTest`, `AccessibilityTest` and the steadier test then ran on Android 17:
34 passed. The other tests were not repeated. There are now 162 device tests.

The next version has not run on Android 14 and 15. The pictures of the screens are from Android 16 only.

## Expected limits

- **Strict audio mode on Android 17** (`adb shell cmd audio set-enable-hardening enable`; on the emulator image used here only
  `cmd audio set-hardening enable` had an effect). Android mutes sound that starts while the app is not visible. With the phone locked, the ringing screen is
  visible and the sound plays. With the phone in use only a notification is visible, so the sound is muted and the phone vibrates. In the normal
  mode of Android 17 the sound plays in both cases.
- **Total silence** in Do Not Disturb mutes every alarm app. The health check shows it in red.
- **Force stop** on Android 14 and newer cancels all alarms of an app until it is opened again.
- **Phone awake and unlocked**: Android shows a notification with Snooze and Turn off instead of the full screen.
- **Android 13 and 14**: if the power key is pressed within about two seconds after an alarm was dismissed, the screen may light up once more.

## Not tested

- Any real phone: Pixel, Samsung, Xiaomi or another brand, and their battery managers
- A whole night of real standby
- Bluetooth, wired or USB headphones, a real speaker
- TalkBack used by a person who depends on it
- A real position from satellites or mobile networks (a simulated one was used)
- The real-life situations above with the final build
- The CI workflow in `.github/workflows/ci.yml` on GitHub
- Building in Android Studio itself. The same Gradle build was run on the command line
