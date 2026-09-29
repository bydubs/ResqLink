# RescueCircle Test Plan

Version 1.0 · applies to branch `main1`

## 1. Purpose and scope

RescueCircle is an emergency app with two sides: **users** (live location, SOS by button, crash, shake or gesture, incident reports, hotlines) and **admins/responders** (dashboard, reports, live tracking, routing and navigation to an incident).

This plan says what is tested, how, and when a build is considered good enough. It covers:

- Automated unit tests (run locally and in CI)
- Manual tests for behavior that unit tests cannot reach: GPS, permissions, SMS, sensors, offline mode, and the live Firestore flows
- Security and non-functional checks

Out of scope: load testing Firebase itself, and the third-party map and routing services.

## 2. Test levels

| Level | What it covers | How | When |
|---|---|---|---|
| Unit | Pure logic: models, parsing, geo maths, filters, rate limiting, SMS formatting | JUnit 4 on the JVM (`./gradlew testDebugUnitTest`) | Every commit, and in CI on every push and pull request |
| Contract (fake) | The `ReportRepository` interface behavior, through `FakeReportRepository` | JUnit 4 | Same as unit |
| Build | The app compiles and packages | `./gradlew assembleDebug` | CI on every push and pull request |
| Static analysis | Android Lint | `./gradlew lintDebug` | CI (report only for now, see 7) |
| Manual functional | User and admin flows on a device | Test cases in section 5 | Before each release, and after changes to the area |
| Manual non-functional | Permissions, offline, battery, security | Test cases in section 6 | Before each release |

There are currently **no automated UI (Espresso) tests and no tests against the real Firestore code**. `FirestoreReportRepository` is only exercised manually (section 5).

## 3. Automated test inventory

100 unit tests in 13 test classes under `app/src/test`.

| Area | Test class | Tests | Covers |
|---|---|---|---|
| Geo | `GeoUtilsTest` | 15 | Distance and bearing calculations |
| Routing | `OpenRouteServiceHelperTest` | 10 | Route response parsing and helpers |
| Navigation | `ProximityModeTest` | 10 | Road route vs walking switch, including the hysteresis at the boundary |
| SMS | `SmsHelperTest` | 9 | SMS text format and coordinates formatting |
| SOS | `SosRateLimiterTest` | 3 | Limit on automatic SOS triggers |
| Model | `IncidentTypeTest` | 5 | Type parsing, display names, button labels |
| Model | `ReportStatusTest` | 5 | Status parsing, active and resolved rules |
| Model | `ReportTest` | 6 | Parsing a Firestore document into a `Report` |
| Model | `ReportFilterTest` | 6 | What each Reports-screen filter matches |
| Model | `DashboardSummaryTest` | 4 | Dashboard counters and top incident list |
| Model | `SosStatusTest` | 7 | The user's home-screen state: all clear, pending, responding |
| Model | `LiveLocationTest` | 4 | Live location parsing and defaults |
| Repository | `ReportRepositoryTest` | 16 | Repository contract through the fake: filters, sorting, complete, delete, live updates, responder position |

Not covered by unit tests: all Activities, `LocationService`, `SmsReceiver`, `BootReceiver`, `CrashDetector`, `ShakeDetector`, `OfflineQueueManager`, `FirebaseRepository` (auth, profile, circle), and `FirestoreReportRepository` itself.

## 4. Test environment

- **Devices:** at least one physical Android phone with a SIM (SMS and GPS need real hardware) and one emulator. Minimum supported API is 21, target 35. Test at least API 21 or 23 (old permission model), one mid-range version, and API 34+ (foreground service and notification permission rules).
- **Backend:** a Firebase test project (not production data) with Email/Password auth and Firestore, using `firestore.rules`.
- **Accounts:** two user accounts (A and B) in each other's circle, one approved admin (`approved: true`), and one unapproved admin (`approved: false`).
- **Network conditions:** Wi-Fi, mobile data, and airplane mode.
- **Routing:** OpenRouteService key set for one run and unset for another (OSRM fallback).

## 5. Manual functional test cases

Result column: Pass / Fail / Blocked. Record the build (commit hash) and date with each run.

### 5.1 Accounts

| ID | Test | Steps | Expected |
|---|---|---|---|
| ACC-01 | User registers | Register with a new email, verify the email, sign in | Account is created and the home screen opens |
| ACC-02 | Bad credentials | Sign in with a wrong password | A clear error is shown, no crash |
| ACC-03 | Keep signed in | Sign in, close and reopen the app | The user goes straight to home |
| ACC-04 | Unapproved admin blocked | Sign in as the unapproved admin | The dashboard does not open |
| ACC-05 | Approved admin | Sign in as the approved admin | Admin dashboard opens |
| ACC-06 | Log out | Log out from settings | Returns to sign-in, protected screens are not reachable with Back |

### 5.2 User: SOS

| ID | Test | Steps | Expected |
|---|---|---|---|
| SOS-01 | SOS button | Press the SOS button with internet on | SMS goes to every circle member and the emergency contact, and a `sos_requests` document is created with status `pending` |
| SOS-02 | SOS without internet | Turn on airplane mode, then Wi-Fi off and SMS available, press SOS | SMS still sends; the SOS is queued |
| SOS-03 | Offline sync | Turn the network back on after SOS-02 | The queued SOS appears in Firestore |
| SOS-04 | No GPS fix | Trigger SOS with location off | SMS says "Location unavailable (no GPS fix)" and never sends 0,0 |
| SOS-05 | Stale fix | Trigger SOS with an old fix (over 5 minutes) | SMS text includes "last known" and the age |
| SOS-06 | Shake trigger | Shake the phone as designed | An automatic SOS fires |
| SOS-07 | Crash trigger | Simulate a crash detection event | An automatic SOS fires |
| SOS-08 | Rate limit | Fire automatic triggers more than 5 times in 10 minutes | The limit stops further automatic SOS; the SOS button is never limited |
| SOS-09 | Receive SOS text | Send a correctly formatted SOS SMS to a circle member's phone | The location appears on that member's map |
| SOS-10 | Responder status | While an SOS is pending, have an admin tap Respond | The user's home screen shows "Incoming Responder" with the responder name |
| SOS-11 | Completion | Admin marks the SOS done | User's home screen returns to All Clear |

### 5.3 User: reports, circle and other screens

| ID | Test | Steps | Expected |
|---|---|---|---|
| REP-01 | Submit a report | Report Incident, pick each type, add details, submit | A `reports` document is created with status `pending` and the chosen type |
| REP-02 | Offline report | Submit a report in airplane mode, then reconnect | The report is queued and then appears in Firestore |
| REP-03 | Type buttons | Open Report Incident | Six types are shown: Fire, Crime, Medical, Flood, Road Accident, Other, with icons |
| CIR-01 | Add circle member | Add a member | The member appears on the list and the map |
| CIR-02 | Member location | Member B moves | A sees B's marker update |
| CIR-03 | Remove member | Remove a member | They disappear from the list and map |
| HOT-01 | Hotlines | Open Hotlines and tap a number | The dialer opens with that number |
| PRO-01 | Edit profile | Change name and phone | Saved and shown after reopening the app |

### 5.4 Admin

| ID | Test | Steps | Expected |
|---|---|---|---|
| ADM-01 | Dashboard counters | Have known numbers of pending, responding and completed items | Immediate, Responding and Completed counters match; "active incidents" equals Immediate plus Responding |
| ADM-02 | Live SOS list | Create a new SOS from a user phone while the dashboard is open | It appears in the SOS list without reloading |
| ADM-03 | Dismiss SOS | Tap the check on an SOS | Its status becomes completed and it leaves the pending list |
| ADM-04 | Requesting-help rows | Have more than 4 active incidents | At most 4 rows, SOS first, then active reports; tapping a row opens Tracking on it |
| ADM-05 | Map markers | Open the dashboard with active incidents | Markers appear at the right places; fire reports are orange, SOS red, others grey |
| REP-A1 | Reports filters | Use All, Active, Completed, Fire, Crime and SOS | Each shows only what it should, newest first |
| REP-A2 | Report detail | Tap a report | Detail dialog shows type, location, responders, status, time, victim and description |
| REP-A3 | Mark complete | Tap Mark Complete in the detail dialog | Status becomes completed and the list refreshes |
| REP-A4 | Delete reports | Long-press, select several, delete, confirm | Selected items are removed; the count in the toast is right |
| TRK-01 | Incident list | Open Tracking | Up to 3 incidents (pending SOS first, then active reports) are offered, newest first |
| TRK-02 | Opened from dashboard | Tap a dashboard row | Tracking opens with that incident selected first |
| TRK-03 | Live location | Select an incident while the reporter is moving | The destination marker follows the reporter's live location |
| TRK-04 | Routes | Tap Get Route with location on | Main, alternate and emergency routes are drawn with distance and ETA |
| TRK-05 | Respond Now | Tap Respond Now with a route | Status becomes responding with the responder name and position; Navigation opens |
| TRK-06 | Mark done | Tap Mark Done and confirm | Status is completed, responder fields are cleared, and the list reloads |
| NAV-01 | Navigation start | Arrive from Respond Now | Route, destination and instructions are shown |
| NAV-02 | Reporter moves | Move the reporter more than 30 m during navigation | The route recalculates (not in emergency-direct mode) |
| NAV-03 | Walking mode | Get within the close-range threshold | Switches to the direct line; only switches back after the wider exit distance |
| NAV-04 | Responder position | Drive or walk during navigation | The user's app shows the responder position updating |
| NAV-05 | Mark done in navigation | Tap Mark Done | Incident completed, updates stop, screen closes |

## 6. Non-functional and security checks

| ID | Area | Test | Expected |
|---|---|---|---|
| PRM-01 | Permissions | Deny location permission | A clear explanation is shown; "Get Route" does not work; no crash |
| PRM-02 | Permissions | Deny SMS permission | The app explains it and does not crash when SOS is triggered |
| PRM-03 | Permissions | Grant location "only while using", then background | Location sharing behaves as documented |
| LOC-01 | Location off | Turn the device Location toggle off in admin Tracking or Navigation | A "Location Is Off" dialog is shown with a shortcut to settings, and re-checks on return |
| NET-01 | Network | Lose network mid-session | No crash; live data resumes when the network returns |
| SEC-01 | Firestore rules | As a normal user, try to read another user's data or admin data | Denied by `firestore.rules` |
| SEC-02 | Firestore rules | As an unapproved admin, try to read reports | Denied |
| SEC-03 | Secrets | Search the repository and the built APK for API keys | No keys committed; the OpenRouteService key comes from `local.properties` or an environment variable |
| SEC-04 | Config file | Review the committed `app/google-services.json` | Confirm the exposure is acceptable for the repository's visibility |
| PERF-01 | Battery | Run location sharing for 1 hour | Battery drain is acceptable and the foreground notification is shown |
| PERF-02 | Screens | Open the dashboard with about 50 reports | Loads without freezing |
| BOOT-01 | Reboot | Restart the phone while location sharing is on | The service restarts as designed |

## 7. Continuous integration

`.github/workflows/android-ci.yml` runs on every push and pull request to `main1` and `master`:

1. Unit tests, which must pass
2. Debug build, which must pass
3. Lint, which is report only

Lint currently reports 3 errors (for example a missing `uses-feature` tag for `SEND_SMS`) and 559 warnings. Fixing the errors and then making lint a required step is a planned improvement. Test and lint reports are uploaded as a `reports` artifact on each run.

## 8. Entry and exit criteria

**Entry (ready to test):** the branch builds in CI, all unit tests pass, and a debug APK is installed on the test devices.

**Exit (ready to release):**
- CI is green on the release commit
- All P1 manual cases pass: ACC-01, ACC-05, SOS-01 to SOS-04, SOS-10, SOS-11, REP-01, ADM-01, TRK-05, TRK-06, SEC-01, SEC-02, SEC-03
- No open defect of severity Critical or High
- Every failed case has a recorded defect and a decision

## 9. Defect handling

| Severity | Meaning | Example |
|---|---|---|
| Critical | Emergency function fails or data leaks | SOS does not send; a user reads another user's data |
| High | A core admin or user flow is broken | Respond Now does not update the user |
| Medium | Feature works with a workaround | Wrong label or colour; a filter shows extra items |
| Low | Cosmetic | Spacing, wording |

Log defects as GitHub issues with the commit hash, device and API level, steps, expected and actual result, and a screenshot or log.

## 10. Known gaps and next steps

1. Add tests for `OfflineQueueManager`, `CrashDetector` and `ShakeDetector` logic.
2. Test `FirestoreReportRepository` against the Firebase emulator.
3. Add a few Espresso tests for login, report submission and SOS.
4. Add JaCoCo coverage and set a target for `model` and `utils`.
5. Fix the lint errors and make lint a required CI step.
6. Move the refactored screens (`AdminTrackingActivity` at about 800 lines) toward ViewModels so more of their logic can be unit-tested.

## 11. Test run record

Copy this table for each test run.

| Field | Value |
|---|---|
| Commit | |
| Date | |
| Tester | |
| Device and API | |
| CI result | |
| Manual cases passed / failed / blocked | |
| Defects raised | |
| Sign-off | |
