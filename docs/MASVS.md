# OWASP MASVS checklist

A self-check against the control groups of MASVS 2.1. It is not a certification or an outside audit.

| Control | Status | How |
|---|---|---|
| **STORAGE-1** Sensitive data is stored securely | Done | Location and settings are in private, credential-protected storage. Android encrypts it until the first unlock |
| **STORAGE-2** No leaks of sensitive data | Done | No logs, no backups, no device transfer, no clipboard, no location in notifications. The open plan file has no location. Android itself shows the next alarm time to other apps, see THREAT_MODEL.md |
| **CRYPTO-1 / CRYPTO-2** Strong cryptography and key handling | Not needed | The app has no keys and no own cryptography. It relies on Android's file-based encryption |
| **AUTH-1 / AUTH-2 / AUTH-3** Authentication | Not needed | No account and no server. The lock screen allows only Snooze and Turn off, everything else needs an unlock, also the answer to "Are you awake?" |
| **NETWORK-1 / NETWORK-2** Network traffic | Done by design | No `INTERNET` permission, so the app cannot open a connection |
| **PLATFORM-1** Secure use of IPC | Done | One exported component (the launcher). Explicit intents, immutable PendingIntents, checked extras |
| **PLATFORM-2** Secure use of WebViews | Not needed | No WebView |
| **PLATFORM-3** Secure user interface | Done | Lock screen shows the time and two buttons. No text fields with secrets |
| **CODE-1** Up-to-date platform version | Done | `targetSdk` 37, `minSdk` 33 |
| **CODE-2** A way to enforce updates | Not done | An offline app cannot check for a new version. The app store does this |
| **CODE-3** No known vulnerable components | Done for the app | Few libraries with exact versions and checksums. `scripts/check_libraries.py` looks them all up in osv.dev, and CI runs it. None in the app had a known problem on 25 December 2026. Seven build tools did, see THREAT_MODEL.md |
| **CODE-4** Validates all untrusted input | Done | Intents, files, coordinates and sound addresses are checked. See `CodecsTest` and `SecurityTest` |
| **RESILIENCE-1 to 4** Tamper and reverse-engineering protection | Partly, by choice | Release is not debuggable and uses R8. No root or tamper checks, because they protect nothing here and could stop an alarm |
| **PRIVACY-1** Uses as little personal data as possible | Done | Approximate location only, rounded, at setup or when older than 7 days, only while the app is open |
| **PRIVACY-2** Prevents identification of the user | Done | No identifiers, analytics, advertising or accounts |
| **PRIVACY-3** Is open about data use | Done | Every permission is explained in plain words before Android asks. Settings says that other apps can see the next alarm time |
| **PRIVACY-4** Gives control over the data | Done | "Delete all my data" removes the place, alarms and settings with their second copy, and the notes on how late alarms arrived, cancels the system alarms and stops a search for a position. A city or coordinates can replace the location permission |

Before a store release, someone other than the author should repeat this check with the signed APK.
