# RescueCircle Test Plan

Version 1.1 · applies to branch `main1` at commit `f192e81`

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
| Rules | `firestore.rules`: who may create, read, update and delete each collection | Firebase Rules Playground, later the Firebase emulator (cases in section 6) | Before every rules publish |
| Build | The app compiles and packages | `./gradlew assembleDebug` | CI on every push and pull request |
| Static analysis | Android Lint | `./gradlew lintDebug` | CI (report only for now, see 7) |
| Manual functional | User and admin flows on a device | Test cases in section 5 | Before each release, and after changes to the area |
| Manual non-functional | Permissions, offline, battery, security | Test cases in section 6 | Before each release |

There are currently **no automated UI (Espresso) tests, no automated tests of `firestore.rules`, and no tests against the real Firestore code**. `FirestoreReportRepository`, `FirestoreAccountRepository` and `FirestoreLocationRepository` are only exercised manually (sections 5 and 6). Some unit tests act as a guard between the app and the rules: `RelayedSosTest` and `LocationUpdateTest` check that the fields the app writes are exactly the ones `firestore.rules` allow.

## 3. Automated test inventory

114 unit tests in 16 test classes under `app/src/test`.

| Area | Test class | Tests | Covers |
|---|---|---|---|
| Geo | `GeoUtilsTest` | 15 | Distance and bearing calculations |
| Routing | `RoutingTest` | 34 | Direct line, endpoint snapping, ORS parsing/requests, provider fallback, fastest-route choice, OSRM travel-time table |
| Routing | `RouteCacheTest` | 17 | Offline saved route: relevance rules, trimming, expiry, fallback in RoutingService |
| Routing | `ReroutePolicyTest` | 14 | When to reroute: off-route confirmation, accuracy-aware threshold, cooldown/backoff, destination drift |
| Routing | `RouteProgressTest` | 24 | Distance off route, remaining distance, direction hint, off-route detection end to end |
| Routing | `RoadGraphTest` | 23 | A* (optimal vs Dijkstra, one-ways, speeds), nearest node, .rcg format, local provider, real bundled graph |
| Routing | `LocalTravelTimesTest` | 16 | One-to-many road times (offline ETA ranking): matches A*, chain fallback, real map speed |
| Utils | `RelayGuardTest` | 9 | Relay limits: repeats, per-sender cap, overall cap, window expiry |
| Utils | `OfflineQueueTest` | 17 | Offline queue: order, persistence, flush removes only what was uploaded (even identical items), corrupt data, rule-compatible fields, threads |
| Utils | `MotionAlgorithmsTest` | 16 | Crash (free-fall then impact, cooldown) and shake (7 shakes, slop, reset) decision logic |
| Utils | `SosDispatcherTest` | 17 | SOS sequence: texts first, Firestore vs offline queue, no-fix and stale-fix wording, failures, record contents |
| Utils | `SmsParsingEdgeCasesTest` | 11 | Incoming SOS text parsing: hemispheres, lookalike numbers, names, several coordinates |
| Model | `SyncStatusTest` | 12 | Pending-sync state and wording: waiting for network, sending, retrying, counts |
| Utils | `RetryBackoffTest` | 4 | Upload retry delays: 5 s doubling to a 5 minute cap, reset on success |
| Map | `OfflineMapTest` | 21 | Offline map: tile maths, Metro Manila size, polite downloader (rate, resume, retries, refusal stop, cancel) |
| UI | `TrackingTest` | 43 | Tracking screen logic (split out of AdminTrackingActivity): incident list and loader, route selection buttons, route info line, following the reporter |
| UI | `DashboardTest` | 20 | Dashboard logic (split out of AdminDashboardActivity): row text, road-time refresh rules, age wording |
| UI | `NavigationEngineTest` | 37 | Navigation decisions (split out of AdminNavigationActivity): fix filtering, arrival, walking hysteresis, emergency line, off-route and destination-drift reroutes, rerouting, figures, position write throttle |
| UI | `MainScreenTest` | 24 | Home screen logic (split out of MainActivity): status card priority, reaction to server SOS status, SOS trail, marker style, permission plan |
| Service | `ServiceLogicTest` | 41 | Location service logic (split out of LocationService): offline-queue flusher and retries, throttled location uploads, device-alert rules, notification text, best-location order |
| Utils | `PlaceNameResolverTest` | 24 | Nominatim use: reuse within 50 m, cell cache, 1 request/s, one in flight, failure/refusal backoff, response parsing |
| Navigation | `ProximityModeTest` | 10 | Road route vs walking switch, including the hysteresis at the boundary |
| SMS | `SmsHelperTest` | 9 | SMS text format and coordinates formatting |
| SOS | `SosRateLimiterTest` | 3 | Limit on automatic SOS triggers |
| Model | `IncidentTypeTest` | 5 | Type parsing, display names, button labels |
| Model | `ReportStatusTest` | 5 | Status parsing, active and resolved rules |
| Model | `ReportTest` | 6 | Parsing a Firestore document into a `Report` |
| Model | `ReportFilterTest` | 6 | What each Reports-screen filter matches |
| Model | `DashboardSummaryTest` | 14 | Dashboard counters, top incident list, 95-minute expiry, nearest/road-ETA ordering |
| Model | `SosStatusTest` | 7 | The user's home-screen state: all clear, pending, responding |
| Model | `LiveLocationTest` | 4 | Live location parsing and defaults |
| Model | `AccountInfoTest` | 6 | Admin, approval and profile states; who is awaiting approval |
| Model | `RelayedSosTest` | 4 | A relayed SOS uses only the fields the rules allow, is pending, and names its source and relayer |
| Model | `LocationUpdateTest` | 3 | A location write uses only the fields the rules allow |
| Repository | `ReportRepositoryTest` | 17 | Repository contract through the fake: filters, sorting, complete, delete, live updates, responder position, relayed SOS and duplicate detection |

Not covered by unit tests: all Activities, `LocationService`, `SmsReceiver`, `BootReceiver`, `CrashDetector`, `ShakeDetector`, `OfflineQueueManager`, `FirebaseRepository` (auth, profile, circle), and the three `Firestore...Repository` classes themselves.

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
| ACC-04 | Unapproved admin blocked | Sign in as the unapproved admin on the normal Login screen, then also close and reopen the app while signed in | Both Login and the splash screen sign the account out and show "Your admin account is waiting for approval"; the dashboard does not open and Sign In is usable again |
| ACC-05 | Approved admin | Sign in as the approved admin | Admin dashboard opens |
| ACC-06 | Log out | Log out from settings | Returns to sign-in, protected screens are not reachable with Back |
| ACC-07 | Admin sign-in screen | Sign in as the unapproved admin on the separate admin sign-in screen | Record the behavior. It has its own sign-in path that was not reviewed for the approval rule, so a Fail here is a defect to raise |
| ACC-08 | New user without profile | Sign up, verify, then sign in before filling in profile details | The user is sent to the profile questions, not the home screen |
| ACC-09 | Profile save and edit | Complete the profile, then edit it | Changes are saved, shown afterwards, and a save failure shows an error and re-enables the button |

### 5.2 User: SOS

| ID | Test | Steps | Expected |
|---|---|---|---|
| SOS-01 | SOS button | Press the SOS button with internet on | SMS goes to each emergency contact, and a `sos_requests` document is created with status `pending` |
| SOS-02 | SOS without internet | Turn on airplane mode, then Wi-Fi off and SMS available, press SOS | SMS still sends; the SOS is queued |
| SOS-03 | Offline sync | Turn the network back on after SOS-02 | The queued SOS appears in Firestore |
| SOS-04 | No GPS fix | Trigger SOS with location off | SMS says "Location unavailable (no GPS fix)" and never sends 0,0 |
| SOS-05 | Stale fix | Trigger SOS with an old fix (over 5 minutes) | SMS text includes "last known" and the age |
| SOS-06 | Shake trigger | Shake the phone as designed | An automatic SOS fires |
| SOS-07 | Crash trigger | Simulate a crash detection event | An automatic SOS fires |
| SOS-08 | Rate limit | Fire automatic triggers more than 5 times in 10 minutes | The limit stops further automatic SOS; the SOS button is never limited |
| SOS-09 | Receive SOS text | Send a correctly formatted SOS SMS to a signed-in, online phone | The SOS appears on the admin dashboard, and the phone shows an SOS notification |
| SOS-10 | Responder status | While an SOS is pending, have an admin tap Respond | The user's home screen shows "Incoming Responder" with the responder name |
| SOS-11 | Completion | Admin marks the SOS done | User's home screen returns to All Clear |
| SOS-12 | SMS relay while signed in | Signed-in online phone receives a `RESCUE\|name\|lat\|lon` text | An SOS appears in `sos_requests` with `source` `sms_received` and `relayedBy` set to that account's uid |
| SOS-13 | SMS relay while signed out | Same text on a phone with nobody signed in | No SOS is written to Firestore; the notification may still show |
| SOS-14 | SMS with bad values | Send a `RESCUE` text with latitude 999 | It is not relayed to Firestore |
| SOS-15 | Deep link signed in | Open `rescuecircle://sos?name=Ben&lat=14.5&lon=121.0&ts=...` while signed in | "SOS Saved to Admin" is shown and one SOS is written |
| SOS-16 | Deep link twice | Open the same link a second time | No duplicate SOS is written |
| SOS-17 | Deep link signed out or invalid | Open it signed out, then with `lat=999` | "Sign in to send this SOS" and "Invalid SOS link"; nothing is written |
| SOS-18 | Sender cannot edit their own SOS | With a user account, try to change the status of their own SOS (Rules Playground, see SEC-06) | Denied |
| SOS-23 | Pending report | File a report offline | Card (All Clear state) reads "1 report waiting · saved on this phone…"; the service notification shows "· 1 unsent"; both clear after reconnecting |
| SOS-22 | Pending SOS is not cleared by the server | With an SOS waiting in the queue, let the Firestore listener return no open requests | The card does not go back to "All Clear" until the SOS has been uploaded |
| SOS-19 | Pending sync: reconnect | After SOS-21, turn airplane mode off | Card shows "Sending SOS…" then red "SOS Active"; a "Synced 1 offline SOS alert(s)" toast appears; the SOS is on the admin dashboard |
| SOS-20 | Pending sync: server problem | Online but with the write failing (e.g. rules denied, or Firestore unreachable), press SOS | Amber card "…couldn't reach the server, retrying in N s"; the delay grows (5, 10, 20 s…) on later failures and the card counts down |
| SOS-21 | Pending sync: no signal | Turn on airplane mode, press SOS | Status card turns amber: "SOS Not Sent Yet — 1 SOS waiting · saved on this phone, will send when you're online". Texts still go to the contacts |

### 5.3 User: reports, circle and other screens

| ID | Test | Steps | Expected |
|---|---|---|---|
| REP-01 | Submit a report | Report Incident, pick each type, add details, submit | A `reports` document is created with status `pending` and the chosen type |
| REP-02 | Offline report | Submit a report in airplane mode, then reconnect | The report is queued and then appears in Firestore |
| REP-04 | Long text | Enter a description over 1000 characters and submit | The report is saved with the description cut to 1000 characters, and does not fail |
| REP-03 | Type buttons | Open Report Incident | Six types are shown: Fire, Crime, Medical, Flood, Road Accident, Other, with icons |
| EMC-01 | Emergency contacts | Set up to 3 emergency contacts in the profile, then trigger an SOS | Each contact receives the SOS SMS |
| LOC-02 | Live location published | Use a user phone with sharing on and move | The `live_locations/{uid}` document updates and the admin pin follows |
| LOC-03 | Location history | Move more than about 25 m with a good GPS fix | A point is appended under `location_history/{uid}/points`, and the SOS trail on the admin map draws from it |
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
| MAP-01 | Offline map: screen | Settings → Offline map (user and admin) | Shows Standard and Detailed with tile count, size and time estimates; "Not saved yet." |
| MAP-02 | Offline map: download | Choose Standard, Wi-Fi only on, tap Download and confirm | Notification with progress; the screen shows "N of 1,570 tiles"; about 2 tiles a second; ends "Done" |
| MAP-03 | Offline map: Wi-Fi only | With mobile data only and Wi-Fi only on, tap Download | "Connect to Wi-Fi first…"; nothing starts |
| MAP-04 | Offline map: resume | Start a download, switch to airplane mode, then back; tap Resume | Pauses ("waiting for a connection"); Resume continues without re-downloading saved tiles |
| MAP-05 | Offline map: use | After Done, turn on airplane mode and open the user home map and admin Dashboard/Tracking, scroll and zoom around Manila at zoom 12 to 15 | Map tiles show everywhere in Metro Manila, on the user and admin sides |
| MAP-06 | Offline map: delete | Tap Delete saved map and confirm | Tile count returns to 0; the built-in Taguig pack still shows offline |
| MAP-07 | Offline map: stop | Tap Stop (or the notification's Stop) during a download | It stops; Resume is offered |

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
| SEC-04 | Config file | Review the committed `app/google-services.json`, and check the Firebase API key in Google Cloud Console | The key is restricted to package `com.rescuecircle` and the debug and release SHA-1 fingerprints, and to the APIs the app uses |
| SEC-05 | Rules: SOS create | Rules Playground, create `/sos_requests/x` authenticated as `userA` with `userId` `userA`, `status` `pending`, valid coordinates | Allowed |
| SEC-06 | Rules: SOS abuse | Same, but with `userId` of another user; then with `status` `completed`; then an extra field; then latitude 999; then update the status of an existing own SOS as the owner | All denied |
| SEC-07 | Rules: SOS relay | Create with `source` `sms_received` and `relayedBy` equal to the writer's uid; then with `relayedBy` of another uid, and with no `relayedBy` | The first is allowed, the other two denied |
| SEC-08 | Rules: reports | Create a report as the owner with a valid type; then with type `alien`, with `status` `completed`, with a 2000-character description, and with another user's `userId` | The first is allowed, the rest denied. Only an admin can update or delete a report |
| SEC-14 | SOS relay limits | Text the same `RESCUE` message twice to an online, signed-in phone; then four different positions from one number within 10 minutes | The repeat and the fourth are not saved to Firestore (the notification still shows) |
| SEC-15 | SOS link result | Open a `rescuecircle://sos` link signed out; signed in; and signed in with the network off | "Sign in to send"; "SOS Saved to Admin"; "Could not send this SOS" — never a success message that did not happen |
| SEC-09 | Rules: users and admins | As an approved admin, try to write another user's profile or circle, and to delete another admin | Denied. An admin can still read a user's profile |
| SEC-10 | Rules: locations | Write `live_locations/{uid}` as the owner with the app's fields; then as another user, and with an extra field | The first is allowed, the rest denied |
| SEC-11 | Rules: unused collection | Try any read or write on `shared_signals` | Denied (removed rule falls to the catch-all deny) |
| SEC-12 | Manifest | Check `allowBackup`, `usesCleartextTraffic` and the permission list of the built APK | Backup off, cleartext off, no `READ_SMS` |
| SEC-13 | Logs | Send an SMS SOS on a release build and read logcat | No phone numbers, SMS text or coordinates are logged |
| PERF-01 | Battery | Run location sharing for 1 hour | Battery drain is acceptable and the foreground notification is shown |
| PERF-02 | Screens | Open the dashboard with about 50 reports | Loads without freezing |
| BOOT-01 | Reboot | Restart the phone while location sharing is on | The service restarts as designed |

## 7. Continuous integration

`.github/workflows/android-ci.yml` runs on every push and pull request to `main1` and `master`:

1. Unit tests, which must pass
2. Debug build, which must pass
3. Lint, which is report only

CI is green at commit `f192e81` (confirmed on GitHub by the project owner). Lint currently reports 3 errors (for example a missing `uses-feature` tag for `SEND_SMS`) and 559 warnings. Fixing the errors and then making lint a required step is a planned improvement. Test and lint reports are uploaded as a `reports` artifact on each run.

## 8. Entry and exit criteria

**Entry (ready to test):** the branch builds in CI, all unit tests pass, and a debug APK is installed on the test devices.

**Exit (ready to release):**
- CI is green on the release commit
- All P1 manual cases pass: ACC-01, ACC-05, SOS-01 to SOS-04, SOS-10, SOS-11, REP-01, ADM-01, TRK-05, TRK-06, SEC-01, SEC-02, SEC-03, SEC-05 to SEC-08, ACC-04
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

1. ~~Add tests for `OfflineQueueManager`, `CrashDetector` and `ShakeDetector` logic.~~ Done: `OfflineQueue`, `CrashAlgorithm`/`ShakeAlgorithm` and `SosDispatcher` were split out of the Android classes and are covered by `OfflineQueueTest`, `MotionAlgorithmsTest` and `SosDispatcherTest`. Still untested: the Android glue itself (`LocationService`, the sensor listeners, `SmsReceiver.onReceive`), which needs an instrumented or Robolectric test.
2. Test `firestore.rules` and the three `Firestore...Repository` classes against the Firebase emulator, so the SEC-05 to SEC-11 cases run automatically.
3. Add a few Espresso tests for login, report submission and SOS.
4. Add JaCoCo coverage and set a target for `model` and `utils`.
5. ~~Fix the lint errors.~~ Done on 2026-10-31 (0 errors). Still open: make lint a required CI step.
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

## Screen tests (Robolectric)

`app/src/test/java/com/rescuecircle/ui/` holds tests that open real screens on the JVM
(`HotlinesActivityTest`, `RegisterActivityTest`, `TopMessageTest`). Screens that need Firebase at
start-up (sign-in, dashboards) are not covered yet: they would need a fake `FirebaseApp` first.

Robolectric downloads a ~150–200 MB Android jar the first time it runs. On a slow connection that
looks like a hang (the test stays "running" with no output for many minutes). To avoid it, fetch the
jars once into `~/.robolectric-deps`; `app/build.gradle` then runs Robolectric offline from there:

```
mkdir -p ~/.robolectric-deps && cd ~/.robolectric-deps
B=https://repo1.maven.org/maven2/org/robolectric/android-all-instrumented
curl -LO $B/15-robolectric-12650502-i7/android-all-instrumented-15-robolectric-12650502-i7.jar
curl -LO $B/14-robolectric-10818077-i7/android-all-instrumented-14-robolectric-10818077-i7.jar   # only for @Config(sdk = [34])
```

Without that folder the tests still work, they just download the jar on first use (CI does).
The unit-test JVM also needs `includeNoLocationClasses` for JaCoCo (set in `app/build.gradle`);
without it Robolectric stalls under the coverage agent.
