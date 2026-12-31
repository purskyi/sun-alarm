<#
Tests that need a whole phone: lock screen, Doze, battery saver, kills, reboot, updates, clock and permission changes.
Use it only with an EMULATOR that may be changed. It sets a PIN, moves the clock and restarts the device.

  powershell -File scripts/device_tests.ps1 -Serial emulator-5554            about 12 minutes
  powershell -File scripts/device_tests.ps1 -Serial emulator-5554 -Long      also the real 5 min snooze and 10 min limit

Needs the debug build, because it plants alarms with run-as. The result is a table in -Report.
#>
param(
    [string]$Serial = 'emulator-5554',
    [string]$Apk = "$PSScriptRoot/../app/build/outputs/apk/debug/app-debug.apk",
    [string]$Report = "$PSScriptRoot/../app/build/reports/device-tests.md",
    [string]$Only = '',
    [switch]$Long
)
$ErrorActionPreference = 'Continue'
$App = 'io.github.purskyi.sunalarm'
$Code = 'app.sunalarm'  # The Kotlin package, which differs from the app ID
$Sdk = if ($env:ANDROID_HOME) { $env:ANDROID_HOME } else { "$env:LOCALAPPDATA/Android/Sdk" }
$Adb = "$Sdk/platform-tools/adb"
if ($Serial -notlike 'emulator-*') { throw 'This script changes the clock and the PIN. Use an emulator.' }

function Adb { & $Adb -s $Serial @args 2>&1 | ForEach-Object { "$_" } }
function Sh([string]$Command) { (Adb shell $Command) -join "`n" }
function Wait-For([int]$Seconds, [scriptblock]$Check) {
    $end = (Get-Date).AddSeconds($Seconds)
    while ((Get-Date) -lt $end) { if (& $Check) { return $true }; Start-Sleep -Milliseconds 700 }
    return [bool](& $Check)
}
function Device-Now { [long](Sh 'date +%s') }
function Set-Clock([long]$Epoch) { $null = Sh "cmd alarm set-time $($Epoch * 1000)" }
function Real-Clock { Set-Clock ([DateTimeOffset]::UtcNow.ToUnixTimeSeconds()) }
function Is-Ringing { (Sh "dumpsys activity services $App") -match 'isForeground=true' }
function Sound {
    # The player line looks different from version to version, but always names usage, state and, since Android 13, the mute.
    $line = (Sh "dumpsys audio | grep -E 'AudioPlaybackConfiguration.*USAGE_ALARM'") -split "`n" | Where-Object { $_ -match 'state:started' } | Select-Object -First 1
    if (-not $line) { return 'no player' }
    if ($line -match 'mutedState:(\S+)' -and $Matches[1] -notin 'none', 'none,') { return "muted by $($Matches[1])" }
    if ($line -match 'muteState:(\S+)' -and $Matches[1] -ne 'none') { return "muted by $($Matches[1])" }
    return 'playing'
}
function Wait-Sound([int]$Seconds = 10) { $null = Wait-For $Seconds { (Sound) -eq 'playing' }; Sound }
function Screen-Shown { (Sh 'dumpsys activity activities') -match 'topResumedActivity=.*RingingActivity' }
function Locked { (Sh 'dumpsys window') -match '(isKeyguardShowing|mShowingLockscreen|mDreamingLockscreen)=true' }
function Plan { Sh "run-as $App cat /data/user_de/0/$App/files/ring_plan.json" }
function First-Ring { if ((Plan) -match '"rings":\[\{"day":\d+,"at":(\d+)') { [long]$Matches[1] / 1000 } else { 0 } }
function Missed-Shown { (Sh 'dumpsys notification --noredact') -match "pkg=$App.*[\s\S]{0,400}channel=missed" }

function Evening-Shown { (Sh 'dumpsys notification --noredact') -match "pkg=$App.*[\s\S]{0,400}channel=evening" }

function Dismiss {
    $null = Sh "run-as $App am startservice --user 0 -n $App/$Code.alarm.RingService -a $Code.action.DISMISS"
    $null = Wait-For 6 { -not (Is-Ringing) }
}
function Unlock {
    $null = Sh 'input keyevent KEYCODE_WAKEUP; wm dismiss-keyguard'
    if (Locked) { Start-Sleep 1; $null = Sh 'input text 1234; input keyevent KEYCODE_ENTER'; Start-Sleep 2 }
}
function Bounds([string]$Label) {
    $null = Sh 'uiautomator dump /data/local/tmp/ui.xml'
    $xml = Sh 'cat /data/local/tmp/ui.xml'
    foreach ($node in ($xml -split '<node ')) {
        if ($node -match "(text|content-desc)=""$Label[^""]*""" -and $node -match 'bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"') {
            return [int]$Matches[1], [int]$Matches[2], [int]$Matches[3], [int]$Matches[4]
        }
    }
}
# On a slow computer Android's own System UI can hang after a restart. Its message then covers every app.
function Close-System-Error {
    if ((Sh 'dumpsys window') -notmatch 'mCurrentFocus=.*Application Not Responding: com.android.systemui') { return }
    $w = Bounds 'Wait'
    if ($w) { Write-Host '  System UI of the emulator hangs, its message was closed'; $null = Sh "input tap $([int](($w[0] + $w[2]) / 2)) $([int](($w[1] + $w[3]) / 2))" }
}
function Slide-Dismiss {
    Start-Sleep 2 # Right after a restart the buttons need a moment to appear
    $b = $null
    for ($try = 0; -not $b -and $try -lt 10; $try++) { $b = Bounds 'Dismiss'; if (-not $b) { Close-System-Error; Start-Sleep 1 } }
    if (-not $b) {
        Write-Host '  The slide control was not found on the screen, nothing was swiped. What the phone showed:'
        $null = Sh 'rm -f /data/local/tmp/ui.xml'
        Write-Host "  $(Sh 'uiautomator dump /data/local/tmp/ui.xml 2>&1')"
        $seen = [regex]::Matches((Sh 'cat /data/local/tmp/ui.xml'), '(?:text|content-desc|package)="([^"]+)"') | ForEach-Object { $_.Groups[1].Value } | Select-Object -Unique
        Write-Host "  Texts and apps: $($seen -join ' | ')"
        Write-Host "  $(Sh "dumpsys window | grep -E 'mCurrentFocus|mFocusedApp'")"
        return $false
    }
    $y = [int](($b[1] + $b[3]) / 2)
    $null = Sh "input swipe $($b[0] + 40) $y $($b[2] - 10) $y 600"
    $stopped = Wait-For 6 { -not (Is-Ringing) }
    if (-not $stopped) { Write-Host "  Swiped at $($b -join ','), and it still rings" }
    $stopped
}

<#
Turns the screen off and waits until the phone really sleeps. Awake and unlocked, Android shows a notification instead of
the full screen. Android 13 and 14 can light up once more for an alarm that was dismissed within the last two seconds, so
this may need a second press.
#>
function Lock-Screen {
    foreach ($press in 1..3) {
        $null = Sh 'input keyevent KEYCODE_SLEEP'; Start-Sleep 3
        if ((Sh 'dumpsys power | grep mWakefulness=') -notmatch 'Awake') { return }
    }
    Write-Host '  the phone stays awake'
}

<# Kills one process of the app. Android 13 does not let run-as do it, so there the process is crashed instead. #>
function Stop-App([string]$Name) {
    $old = Sh "pidof $Name"
    if (-not $old) { return $null }
    $null = Sh "run-as $App kill -9 $old"; Start-Sleep -Milliseconds 500
    if ((Sh "pidof $Name") -eq $old) { $null = Sh "am crash $old"; Start-Sleep 1 }
    if ((Sh "pidof $Name") -eq $old) { return $null }
    return $old
}

<# Plants one alarm at a whole minute and opens the app once, as a person would. Returns its time in seconds. #>
function Plant([int]$MinSeconds = 100, [int]$Fade = 5, [bool]$WakeCheck = $false) {
    Dismiss
    $null = Sh "run-as $App rm -f /data/user_de/0/$App/files/ring_plan.json /data/user_de/0/$App/files/active_ring.json"
    $at = [long]([math]::Ceiling(((Device-Now) + $MinSeconds) / 60) * 60)
    $clock = (Sh "date -d @$at +%H:%M").Split(':')
    $minute = [int]$clock[0] * 60 + [int]$clock[1]
    $json = '{"v":1,"setupDone":true,"fallback":' + $minute + ',"alarms":[{"id":1,"on":true,"offset":-30,"days":[1,2,3,4,5,6,7],"vibrate":true,"snooze":5,"fade":' + $Fade + ',"wakeCheck":' + "$WakeCheck".ToLower() + '}]}'
    $null = $json | & $Adb -s $Serial shell "run-as $App sh -c 'mkdir -p files; cat > files/settings.json'"
    $null = Sh "am start -W -n $App/$Code.MainActivity"
    if (-not (Wait-For 12 { (First-Ring) -eq $at })) { Write-Host "  planted $at but the plan says $(First-Ring)" }
    $null = Sh 'input keyevent KEYCODE_HOME'
    return $at
}
<# Moves the clock to shortly before the alarm and waits for the ring. #>
function Ring-Soon([long]$At, [int]$Before = 6) {
    Set-Clock ($At - $Before)
    if (Wait-For ($Before + 20) { Is-Ringing }) { return (Device-Now) - $At }
    return $null
}

$Rows = New-Object System.Collections.Generic.List[string]
$script:Failed = 0
$Api = [int](Sh 'getprop ro.build.version.sdk')
function Test([string]$Name, [string]$Expected, [scriptblock]$Body) {
    if ($Only -and $Name -notmatch $Only) { return }
    $observed = ''
    try { $ok, $observed = & $Body | Select-Object -Last 2 } catch { $ok = $false; $observed = "$_" }
    $state = if ('expected' -eq $ok) { 'EXPECTED LIMIT' } elseif ('skipped' -eq $ok) { 'NOT POSSIBLE HERE' } elseif ($ok) { 'PASS' } else { 'FAIL' }
    if ($state -eq 'FAIL') { $script:Failed++ }
    Write-Host ("{0,-14} API {1}  {2}: {3}" -f $state, $Api, $Name, $observed)
    $Rows.Add("| $Name | API $Api | $Expected | $observed | $state |")
}
function Rang($Late, [string]$Sound) { ($null -ne $Late) -and $Sound -eq 'playing' }
function Say($Late, [string]$Sound) { if ($null -eq $Late) { "did not ring, sound: $Sound" } else { "rang within $([math]::Max(0, $Late)) s, sound: $Sound" } }

# ---- Preparation -------------------------------------------------------------------------------------------------
$null = Adb install -r -g $Apk
$null = Sh 'settings put global auto_time 0; settings put global auto_time_zone 0; settings put system screen_off_timeout 1800000; cmd notification set_dnd off'
$null = Sh "appops set --uid $App USE_FULL_SCREEN_INTENT allow; cmd media_session volume --stream 4 --set 5"
Real-Clock
Unlock

try {
    Test 'Phone unlocked, app closed' 'Rings on time with sound' {
        $at = Plant; $late = Ring-Soon $at; $s = Wait-Sound; Dismiss
        (Rang $late $s); Say $late $s
    }

    $null = Sh 'locksettings set-pin 1234'
    Test 'Locked with a PIN, screen off' 'Screen wakes, ringing screen covers the lock, phone stays locked, slide stops it' {
        $at = Plant; Lock-Screen; Start-Sleep 2
        $late = Ring-Soon $at; $s = Wait-Sound; $shown = Wait-For 8 { Screen-Shown }; $locked = [bool](Locked)
        Start-Sleep 2; $null = Sh 'screencap -p /data/local/tmp/locked.png'
        $slid = Slide-Dismiss; $still = [bool](Locked); Unlock
        ((Rang $late $s) -and $shown -and $locked -and $slid -and $still); "$(Say $late $s), screen shown: $shown, stayed locked: $($locked -and $still), slide stopped it: $slid"
    }
    Test 'Snooze from the lock screen' 'Stops now and plans the next ring in 5 min without an unlock' {
        $at = Plant; Lock-Screen; $late = Ring-Soon $at; $null = Wait-For 8 { Screen-Shown }
        $b = Bounds 'Snooze'; if ($b) { $null = Sh "input tap $([int](($b[0] + $b[2]) / 2)) $([int](($b[1] + $b[3]) / 2))" }
        $quiet = Wait-For 8 { -not (Is-Ringing) }
        $wait = if ((Plan) -match '"snoozeAt":(\d+)') { [long]$Matches[1] / 1000 - (Device-Now) } else { -1 }
        Unlock; ($quiet -and $wait -gt 270 -and $wait -le 301); "stopped: $quiet, next ring in $([int]$wait) s"
    }
    $null = Sh 'locksettings clear --old 1234'

    Test 'Doze (deep idle)' 'Rings on time' {
        # Android does not enter deep idle when an alarm clock is less than an hour away, so this one is planted far ahead.
        $at = Plant 5400; $null = Sh 'dumpsys battery unplug; input keyevent KEYCODE_SLEEP; dumpsys deviceidle enable'; Start-Sleep 3
        $null = Sh 'dumpsys deviceidle force-idle deep'; $state = Sh 'dumpsys deviceidle get deep'
        $late = Ring-Soon $at; $s = Wait-Sound; Dismiss
        $null = Sh 'dumpsys deviceidle unforce; dumpsys battery reset'; Unlock
        ((Rang $late $s) -and $state -eq 'IDLE'); "$(Say $late $s), idle state was $state"
    }
    Test 'Battery saver' 'Rings on time' {
        $null = Sh 'dumpsys battery unplug'
        # Android refuses battery saver until it has noticed that the charger is gone.
        $null = Wait-For 15 { (Sh 'cmd power set-mode 1; sleep 1; settings get global low_power') -match '1$' }; $on = Sh 'settings get global low_power'
        $at = Plant; Lock-Screen; $late = Ring-Soon $at; $s = Wait-Sound; Dismiss
        $null = Sh 'cmd power set-mode 0; dumpsys battery reset'; Unlock
        ((Rang $late $s) -and $on -eq '1'); "$(Say $late $s), battery saver on: $($on -eq '1')"
    }
    Test 'App swiped away and process gone' 'Rings on time' {
        $at = Plant
        $tasks = Sh 'am stack list'; if ($tasks -match "taskId=(\d+): $App/") { $null = Sh "am stack remove $($Matches[1])" }
        # Android ends only a process that is already in the background, which can take a moment on a slow computer.
        $gone = Wait-For 15 { $null = Sh "am kill $App"; Start-Sleep 1; -not (Sh "pidof $App") }
        $null = Sh "am set-standby-bucket $App restricted"
        $late = Ring-Soon $at; $s = Wait-Sound; Dismiss; $null = Sh "am set-standby-bucket $App active"
        ((Rang $late $s) -and $gone); "$(Say $late $s), process was gone: $gone"
    }
    Test 'Process killed while ringing' 'Android starts the service again and it keeps ringing' {
        $at = Plant; $late = Ring-Soon $at; $null = Wait-Sound; $old = Stop-App $App
        $back = $old -and (Wait-For 40 { $new = Sh "pidof $App"; $new -and $new -ne $old -and (Is-Ringing) }); $s = Wait-Sound; Dismiss
        ($back -and $s -eq 'playing'); "killed: $([bool]$old), rang again: $([bool]$back), sound: $s"
    }
    Test 'Phone stops the alarm service while it rings' 'The guard alarm brings it back within about a minute' {
        $at = Plant; $late = Ring-Soon $at; $null = Wait-Sound
        # Unlike a kill, this does not make Android start the service again. Only the guard of the app can do that.
        $null = Sh "run-as $App am stopservice --user 0 -n $App/$Code.alarm.RingService"
        $quiet = Wait-For 10 { -not (Is-Ringing) }; $start = Get-Date; $back = Wait-For 90 { Is-Ringing }
        $took = [int]((Get-Date) - $start).TotalSeconds; $s = Wait-Sound; Dismiss; Start-Sleep 1
        $stays = -not (Wait-For 70 { Is-Ringing })
        ($quiet -and $back -and $s -eq 'playing' -and $stays); "service stopped: $quiet, rang again after $took s, sound: $s, stays off after Dismiss: $stays"
    }
    Test 'Evening check' '9 hours before the alarm it warns about zero volume, and says nothing when all is well' {
        $at = Plant (12 * 3600); $null = Sh 'dumpsys battery set ac 1'
        Set-Clock ($at - 9 * 3600 - 5); Start-Sleep 12; $calm = -not (Evening-Shown)
        $null = Sh 'cmd notification set_dnd none'; $at = Plant (12 * 3600); Set-Clock ($at - 9 * 3600 - 5)
        $warned = Wait-For 20 { Evening-Shown }; $null = Sh 'cmd notification set_dnd off; dumpsys battery reset'; Real-Clock
        ($calm -and $warned); "silent without a problem: $calm, warned about total silence: $warned"
    }
    Test 'Ringing screen crashes' 'The sound goes on' {
        $at = Plant; Lock-Screen; $awake = Sh 'dumpsys power | grep mWakefulness='
        $late = Ring-Soon $at; $shown = Wait-For 15 { Screen-Shown }
        $ui = Stop-App "${App}:ringui"; Start-Sleep 2; $s = Sound; $on = Is-Ringing; Dismiss; Unlock
        ($shown -and $ui -and $on -and $s -eq 'playing'); "screen shown: $shown (before: $(("$awake".Trim() -split '\s+')[0])), separate process: $([bool]$ui), sound after the crash: $s"
    }
    Test 'App update before the alarm' 'Alarm is set again and rings' {
        $at = Plant; $null = Adb install -r $Apk; Start-Sleep 3; $late = Ring-Soon $at; $s = Wait-Sound; Dismiss
        (Rang $late $s); Say $late $s
    }
    Test 'App update while ringing' 'Rings again after the update' {
        $at = Plant; $null = Ring-Soon $at; $null = Wait-Sound; $null = Adb install -r $Apk
        $back = Wait-For 25 { Is-Ringing }; $s = Wait-Sound; Dismiss
        ($back -and $s -eq 'playing'); "rang again: $back, sound: $s"
    }
    Test 'Time zone changes, alarm in 4 hours' 'The alarm moves to the same local time in the new zone' {
        $zone = Sh 'getprop persist.sys.timezone'; $at = Plant 14400; $local = Sh "date -d @$at +%H:%M"
        $null = Sh 'cmd alarm set-timezone Asia/Tokyo'; $null = Wait-For 10 { (First-Ring) -ne $at }
        $moved = First-Ring; $now = Sh "date -d @$([long]$moved) +%H:%M"; $null = Sh "cmd alarm set-timezone $zone"
        ($moved -ne $at -and $now -eq $local); "$local before, $now in Tokyo"
    }
    Test 'Time zone changes minutes before the alarm' 'That ring still comes at its moment, later ones follow the new zone' {
        $zone = Sh 'getprop persist.sys.timezone'; $at = Plant; $local = Sh "date -d @$at +%H:%M"
        $null = Sh 'cmd alarm set-timezone Asia/Tokyo'; Start-Sleep 3; $kept = (First-Ring) -eq $at
        $late = Ring-Soon $at; $s = Wait-Sound; Dismiss; Start-Sleep 2
        $next = Sh "date -d @$([long](First-Ring)) +%H:%M"; $null = Sh "cmd alarm set-timezone $zone"
        ($kept -and (Rang $late $s) -and $next -eq $local); "$(Say $late $s), next one at $next in Tokyo ($local before)"
    }
    Test 'Clock moved forward past the alarm by 5 min' 'Rings at once' {
        $at = Plant; Set-Clock ($at + 300); $on = Wait-For 15 { Is-Ringing }; $s = Wait-Sound; Dismiss
        ($on -and $s -eq 'playing'); "rang: $on, sound: $s"
    }
    Test 'Clock moved back after the alarm' 'Does not ring twice' {
        $at = Plant; $null = Ring-Soon $at; Dismiss; Set-Clock ($at - 5); $again = Wait-For 15 { Is-Ringing }; Dismiss
        (-not $again); "rang again: $again"
    }
    Test 'Clock moved forward by 2 hours' 'Missed-alarm notification, no late ring' {
        $at = Plant; Set-Clock ($at + 7200); $note = Wait-For 12 { Missed-Shown }; $on = [bool](Is-Ringing); Dismiss; Real-Clock
        ($note -and -not $on); "missed notification: $note, rang: $on"
    }
    Test 'Notifications revoked' 'Still rings with sound' {
        $at = Plant; $null = Sh "pm revoke $App android.permission.POST_NOTIFICATIONS"; $late = Ring-Soon $at; $s = Wait-Sound; Dismiss
        $null = Sh "pm grant $App android.permission.POST_NOTIFICATIONS"
        (Rang $late $s); Say $late $s
    }
    if ($Api -ge 34) {
        Test 'Full-screen permission off' 'Rings and shows a notification with Snooze and Dismiss' {
            $null = Sh "appops set --uid $App USE_FULL_SCREEN_INTENT deny"; $at = Plant; Lock-Screen
            $late = Ring-Soon $at; $s = Wait-Sound; Start-Sleep 2; $shown = [bool](Screen-Shown)
            $two = (Sh "dumpsys activity services $App") -match 'actions=2'; Dismiss
            $null = Sh "appops set --uid $App USE_FULL_SCREEN_INTENT allow"; Unlock
            ((Rang $late $s) -and $two -and -not $shown); "$(Say $late $s), full screen: $shown, notification with 2 buttons: $([bool]$two)"
        }
    }
    Test 'Location permission revoked' 'Still rings' {
        $at = Plant; $null = Sh "pm revoke $App android.permission.ACCESS_COARSE_LOCATION"; $late = Ring-Soon $at; $s = Wait-Sound; Dismiss
        (Rang $late $s); Say $late $s
    }
    Test 'Do Not Disturb, alarms allowed' 'Rings with sound' {
        $null = Sh 'cmd notification set_dnd alarms'; $at = Plant; $late = Ring-Soon $at; $s = Wait-Sound; Dismiss
        $null = Sh 'cmd notification set_dnd off'
        (Rang $late $s); Say $late $s
    }
    Test 'Do Not Disturb, total silence' 'Android mutes every alarm. The ringing screen still opens. The health check warns.' {
        $null = Sh 'cmd notification set_dnd none'; $at = Plant; $late = Ring-Soon $at; Start-Sleep 3; $s = Sound; $on = $null -ne $late; Dismiss
        $null = Sh 'cmd notification set_dnd off'
        $(if ($on) { 'expected' } else { $false }); "service rang: $on, sound: $s"
    }
    Test 'Ringer on silent' 'Rings with sound' {
        $null = Sh 'cmd audio set-ringer-mode SILENT'; $at = Plant; $late = Ring-Soon $at; $s = Wait-Sound; Dismiss
        $mode = if ((Sh 'dumpsys audio') -match 'mode \(internal\)\s*=\s*(\w+)') { $Matches[1] } else { 'unknown' }
        $null = Sh 'cmd audio set-ringer-mode NORMAL; cmd notification set_dnd off'
        # Older versions have no shell command for this. RingFlowTest covers vibrate mode there.
        $(if ($mode -notmatch 'SILENT') { 'skipped' } else { Rang $late $s }); "$(Say $late $s), ringer mode: $mode"
    }
    Test 'Airplane mode' 'Rings on time' {
        $null = Sh 'cmd connectivity airplane-mode enable'; $at = Plant; $late = Ring-Soon $at; $s = Wait-Sound; Dismiss
        $null = Sh 'cmd connectivity airplane-mode disable'
        (Rang $late $s); Say $late $s
    }
    if ($Api -ge 37) {
        $on = 'cmd audio set-enable-hardening enable; cmd audio set-hardening enable'
        $off = 'cmd audio set-enable-hardening disable; cmd audio set-hardening disable; cmd audio clear-hardening'
        Test 'Strict audio mode, phone locked' 'Heard once the ringing screen is visible. Until then Android may mute it and the phone vibrates.' {
            $null = Sh $on; $at = Plant; Lock-Screen; $late = Ring-Soon $at; $s = Wait-Sound 12
            $vib = Wait-For 5 { (Sh 'dumpsys vibrator_manager') -match 'CurrentVibration:\s+Vibration:' }; Dismiss; $null = Sh $off; Unlock
            $(if ($null -eq $late) { $false } elseif ($s -eq 'playing') { $true } else { 'expected' }); "$(Say $late $s), vibrates: $([bool]$vib)"
        }
        Test 'Strict audio mode, phone in use' 'Android may mute the sound, because the alarm starts in the background. The phone vibrates and shows the notification.' {
            $null = Sh $on; $at = Plant; $late = Ring-Soon $at; $s = Wait-Sound 8
            $vib = Wait-For 5 { (Sh 'dumpsys vibrator_manager') -match 'CurrentVibration:\s+Vibration:' }; Dismiss; $null = Sh $off
            $(if ($null -eq $late) { $false } elseif ($s -eq 'playing') { $true } elseif ($vib) { 'expected' } else { $false }); "$(Say $late $s), vibrates: $([bool]$vib)"
        }
        Test 'Strict audio mode off again' 'Rings with sound' {
            $null = Sh $off; $at = Plant; $late = Ring-Soon $at; $s = Wait-Sound; Dismiss
            (Rang $late $s); Say $late $s
        }
    }
    Test 'Backup' 'Android refuses to back up the app' {
        $null = Sh 'bmgr enable true'; $out = Sh "bmgr backupnow $App"
        ($out -match 'not allowed|not eligible|Backup is not allowed'); (($out -split "`n" | Where-Object { $_ -match $App }) -join ' ')
    }
    if ($Long) {
        Test 'Real 5 min snooze' 'Rings again after 5 min' {
            $at = Plant; Lock-Screen; $null = Ring-Soon $at; $null = Wait-For 8 { Screen-Shown }
            $b = Bounds 'Snooze'; if (-not $b) { Start-Sleep 2; $b = Bounds 'Snooze' }
            if (-not $b) { throw 'the Snooze button was not found on the screen' }
            $null = Sh "input tap $([int](($b[0] + $b[2]) / 2)) $([int](($b[1] + $b[3]) / 2))"
            if (-not (Wait-For 8 { -not (Is-Ringing) })) { throw 'still ringing 8 s after the tap on Snooze' }
            $start = Get-Date; $back = Wait-For 330 { Is-Ringing }
            $s = Wait-Sound; $took = [int]((Get-Date) - $start).TotalSeconds; Dismiss; Unlock
            ($back -and $s -eq 'playing' -and $took -ge 280); "rang again after about $took s, sound: $s"
        }
        Test 'Are you awake? without an answer' 'Asks 5 min after Dismiss and rings once more 3 min later' {
            $at = Plant 100 5 $true; $null = Ring-Soon $at; $null = Wait-Sound; Dismiss; $start = Get-Date
            $asked = Wait-For 330 { (Sh 'dumpsys notification --noredact') -match "pkg=$App.*[\s\S]{0,400}channel=question" }
            $askedAfter = [int]((Get-Date) - $start).TotalSeconds; $back = Wait-For 210 { Is-Ringing }
            $took = [int]((Get-Date) - $start).TotalSeconds; $s = Wait-Sound; Dismiss; Start-Sleep 2
            $end = (Plan) -notmatch 'snoozeAt'
            ($asked -and $back -and $s -eq 'playing' -and $askedAfter -ge 280 -and $took -ge 460 -and $end); "asked after $askedAfter s, rang after $took s, sound: $s, no third ring planned: $end"
        }
        Test 'Nobody answers for 10 min' 'Stops and shows a missed-alarm notification' {
            $at = Plant; $null = Ring-Soon $at; $start = Get-Date; $quiet = Wait-For 660 { -not (Is-Ringing) }
            $took = [int]((Get-Date) - $start).TotalSeconds; $note = Wait-For 5 { Missed-Shown }
            ($quiet -and $note -and $took -ge 560); "stopped after about $took s, missed notification: $note"
        }
    }

    # ---- Reboots, last because they take longest --------------------------------------------------------------------
    function Restart {
        # Android writes the state of apps to disk with a delay of about 10 s. A person never restarts that fast.
        Start-Sleep 12; $null = Adb reboot; Start-Sleep 8; $null = Adb wait-for-device
        $null = Wait-For 240 { (Sh 'getprop sys.boot_completed') -eq '1' }
    }
    Test 'Restart, phone without a PIN' 'Rings after the restart, before the app is opened' {
        Real-Clock; $at = Plant 170; Restart
        $on = Wait-For 200 { Is-Ringing }; $late = (Device-Now) - $at; $s = Wait-Sound; Dismiss; Unlock
        ($on -and $s -eq 'playing'); "rang: $on, $late s after the set time, sound: $s"
    }
    Test 'Restart, PIN not entered yet (Direct Boot)' 'Rings before the first unlock' {
        Real-Clock; $null = Sh 'locksettings set-pin 1234'; $at = Plant 170; Restart
        $on = Wait-For 200 { Is-Ringing }; $late = (Device-Now) - $at; $state = Sh 'getprop sys.user.0.ce_available'
        $s = Wait-Sound; $shown = Wait-For 8 { Screen-Shown }; $slid = Slide-Dismiss; $still = Sh 'getprop sys.user.0.ce_available'
        Unlock; $null = Sh 'locksettings clear --old 1234'
        ($on -and $s -eq 'playing' -and $state -ne 'true' -and $slid); "rang: $on, $late s after the set time, sound: $s, private storage locked: $($state -ne 'true' -and $still -ne 'true'), screen shown: $shown, slide stopped it: $slid"
    }
    Test 'After the first unlock' 'The full schedule is set again' {
        Unlock; $ok = Wait-For 30 { (First-Ring) -gt (Device-Now) }
        $ok; "next ring planned: $ok"
    }
    # Last, because Android remembers a force stop for some seconds even after the app was opened again.
    Test 'Force stop' 'Android 14 and newer cancel all alarms of the app until it is opened again. No app can avoid this. On Android 13 the alarm still rang.' {
        $at = Plant; $null = Sh "am force-stop $App"; $late = Ring-Soon $at; Real-Clock
        $null = Sh "am start -W -n $App/$Code.MainActivity"; Start-Sleep 2; $armed = (Sh 'dumpsys alarm') -match "$App"; $null = Sh 'input keyevent KEYCODE_HOME'
        $(if ($armed) { 'expected' } else { $false }); "rang: $($null -ne $late), set again after opening: $([bool]$armed)"
    }
} finally {
    Dismiss
    $null = Sh 'locksettings clear --old 1234; cmd notification set_dnd off; dumpsys battery reset; settings put global auto_time 1; settings put global auto_time_zone 1'
    Real-Clock
}

$folder = Split-Path $Report
if (-not (Test-Path $folder)) { $null = New-Item -ItemType Directory -Force $folder }
$head = '| Scenario | Android | Expected | Seen | Result |', '|---|---|---|---|---|'
[IO.File]::WriteAllText([IO.Path]::GetFullPath($Report), (($head + $Rows) -join "`n") + "`n")
Write-Host "$($Rows.Count) scenarios, $script:Failed failed. Report: $Report"
exit $script:Failed
