# RescueCircle Security Review

Reviewed: branch `main1` at commit `cb7ea76` · static review only
Code fixes applied through commit `a458df8`

## Scope and method

Read: `firestore.rules`, `AndroidManifest.xml`, `SmsReceiver`, `SosLinkActivity`, `FirebaseRepository`, `PrefsManager`, `build.gradle`, `.gitignore`, and the Git history for committed secrets.

**Not done:** the rules were not run against the Firebase emulator, the release APK was not decompiled, and there was no penetration testing. Findings below are from reading the code and configuration. Each one should be confirmed before it is treated as proven.

## Summary

| Severity | Count |
|---|---|
| High | 2 |
| Medium | 6 |
| Low | 4 |

The main risk for an emergency app is **false alarms**: several paths let someone create or change an SOS they should not be able to, which can send responders to a fake emergency or hide a real one.

## What is already good

- Release keystore and `local.properties` are git-ignored, and neither was ever committed (checked the whole history).
- The OpenRouteService key is read from `local.properties` or an environment variable. It does not appear in any tracked file or in the history.
- The Firestore rules end with a catch-all deny, so unlisted collections are closed.
- Admin approval is enforced in the rules (`isAdmin()` requires `approved == true`), not only in the app. Admin sign-ups are forced to `approved: false`, and owners cannot approve themselves or change `role`.
- `reports` creation must carry the writer's own `userId`.
- `live_locations` and `location_history` can only be written by their owner.
- Almost every Activity and service is `exported="false"`. The SMS receiver requires the `BROADCAST_SMS` permission, and the local SOS broadcast is limited to the app's own package.
- No `http://` URLs in the app code, and no dependence on hardcoded credentials.

## Findings

### High

**H1. Anyone can create a fake SOS, and the app trusts the input**
- `firestore.rules`: `sos_requests` `allow create: if isSignedIn()` with no check on `userId`, `status` or other fields. Any signed-in account can create an SOS that appears to come from someone else, with any status.
- `SosLinkActivity` is exported with a browsable `rescuecircle://sos?...` link. A malicious web page or message can open it and auto-write an SOS using attacker-chosen `name`, `lat`, `lon`, `reason`, `uid` and `ts`. It then shows "SOS Saved to Admin" even if the write was denied.
- `SmsReceiver` accepts any SMS in the `RESCUE|name|lat|lon` format from any number. It does not check that the sender is in the user's circle. On an online device it writes an SOS to Firestore using the sender's phone number as `userId`, and it marks a matching circle member as in emergency.
- Impact: fake or spammed emergencies, responders dispatched to false locations, and alert fatigue.
- Fix: require the SOS `userId` to equal the writer's uid in the rules, except for a clearly separate, validated relay path. In `SosLinkActivity`, require a signed-in user and a confirmation before saving, and validate coordinates and text length. In `SmsReceiver`, accept messages only from numbers in the user's circle, and validate values.

**H2. Owners can edit their own SOS and report documents freely**
- `sos_requests` `allow update` is allowed for the owner (`resource.data.userId == request.auth.uid`) with no restriction on which fields change. A user can set `status` to `responding` or `completed`, change `userId`, or overwrite responder fields, which can hide an active SOS or fake a responder.
- `reports` `allow create` does not restrict `status` (it can be created as `completed`), `type` or field sizes.
- Fix: limit owner updates to a small set of fields, or make updates admin-only. Require `status == 'pending'` on create and validate `type` against the allowed list and text against a length limit.

### Medium

**M1. Unused rule is open to all signed-in users.** `shared_signals` allows any signed-in user to read and write. The rule's own comment says the app does not use it. Delete it.

**M2. Approved admins can write to every user's profile and circle.** `users/{userId}` and `circle/{memberId}` allow `read, write` for any approved admin. Admins need to read; write access is broader than needed. Split into `read` for admins and `write` for the owner only.

**M3. Any approved admin can delete other admin accounts.** `admins/{adminId}` `allow delete` includes `isAdmin()`. Consider limiting deletion to the owner or to the console.

**M4. App backup is on.** `android:allowBackup="true"` lets a device backup or `adb backup` copy the app's private data (profile, phone, home and work address, blood type, allergies, emergency contacts, queued SOS). Set it to `false`, or add backup rules that exclude these preferences.

**M5. Sensitive profile data is stored unencrypted on the device.** `PrefsManager` uses plain `SharedPreferences`. The app sandbox protects it, but not on a rooted device or through backup. Use `EncryptedSharedPreferences` for medical and contact data.

**M6. Cleartext traffic is allowed.** `android:usesCleartextTraffic="true"`, although the code contains no `http://` URLs. Set it to `false`, and add a network security config only if you self-host OSRM over HTTP.

### Low

**L1. Firebase API key is committed and appears in older commits.** The key in `app/google-services.json`, and generated resource files in earlier commits, is a Firebase client key. These are identifiers and not secrets, but they are only safe when restricted. In Google Cloud Console, restrict the key to the Android app (package `com.rescuecircle` and your signing SHA-1) and to the APIs the app uses, and consider Firebase App Check. My scan for this review printed the key value into the working session's output.

**L2. Personal data appears in debug logs.** `SmsReceiver` logs the sender's number and the full SMS body, and `SmsHelper` logs recipient numbers and message text. Remove or guard these with `BuildConfig.DEBUG`.

**L3. Release builds are not shrunk or obfuscated.** `minifyEnabled false`. Enabling R8 with keep rules makes reverse engineering harder.

**L4. No abuse limits on writes.** `location_history`, `live_locations` and `reports` have no size or rate validation, which allows cost or storage abuse by a signed-in account. Also confirm that `READ_SMS` is actually needed, because Google Play restricts SMS permissions.

## Recommended order

1. H1 and H2: tighten the `sos_requests` and `reports` rules, and harden the SMS and deep-link paths.
2. M1 to M3: small rule edits (remove `shared_signals`, admin write and delete limits).
3. M4 and M6: one-line manifest changes.
4. L1: restrict the Firebase API key and consider App Check.
5. M5, L2 and L3: encryption for stored data, log cleanup, and R8 for release.
6. Add rule tests with the Firebase emulator so these fixes can be verified and stay fixed.

## Fix status

| Finding | Status |
|---|---|
| H1 fake SOS creation | **Partly fixed in code, not deployed.** `sos_requests` creation now requires a valid, pending SOS. It must be your own (`userId` is the writer's uid) or a relayed one with `source` and `relayedBy` set to the writer's uid. `SmsReceiver` and `SosLinkActivity` send `relayedBy`, `SosLinkActivity` no longer claims success when the write can't happen, and both cap or validate values. **Reduced, not closed:** a `RelayGuard` now drops repeats and floods in `SmsReceiver` and `SosLinkActivity` (same position again, more than 3 per sender in 10 minutes, more than 20 overall), and the link screen reports what the save actually did instead of always saying "saved". **Still open:** `SmsReceiver` still relays a `RESCUE|...` text from any number, and a signed-in user can still relay a fake SOS under their own account. Closing it needs a decision: relay only from the user's own emergency contacts, only from approved admin phones (enforce in `isRelayedSos` with `isAdmin()`), or both. The deep-link flow is documented as being for emergency contacts as well as admins, and the link carries no phone number to check, so an allowlist would change that flow. **Decided 2026-10-20: admin phones only.** `isRelayedSos` now also requires `isAdmin()`; `SmsReceiver` skips the save on any other account, and `SosLinkActivity` says "Only responders can send this SOS". Needs the rules published. |
| H2 owner edits of SOS and reports | **Fixed in code, not deployed.** Only admins can update an SOS or a report (reports already were admin-only). Report creation must now be a pending report with a valid incident type, only the known fields, and size limits. |
| M4 `allowBackup` | Fixed (`false`) |
| M6 cleartext traffic | Fixed (`false`). Anything that needs plain HTTP, such as a self-hosted OSRM server over `http://`, will now be blocked. |
| M1 unused `shared_signals` rule | Fixed in code (rule removed), not deployed |
| M2 admin write to user profiles and circles | Fixed in code: admins can read, only the owner writes. Not deployed. |
| M3 admins deleting other admins | Fixed in code: only the owner deletes their admin profile. Not deployed. |
| M5 unencrypted profile data | **Open.** `EncryptedSharedPreferences` (androidx.security-crypto) needs minSdk 23 and the app supports API 21. `allowBackup=false` already removes the backup route. Needs a decision on the minimum Android version. |
| L1 Firebase API key | **Open, console action.** Restrict the key in Google Cloud Console (see below). |
| L2 personal data in logs | Fixed: SMS text, phone numbers, email and SOS coordinates are logged only in debug builds |
| L3 no R8 shrinking | **Open, deliberately.** Enabling it needs keep rules for the Gson-serialized offline queue and must be tested on a real release build first. |
| L4 write limits / `READ_SMS` | Partly fixed in code: `live_locations` and `location_history` writes are validated (own uid, known fields, coordinate ranges). `READ_SMS` removed because nothing reads the inbox. Relay rate limits added (see H1); rate limits on direct writes are still open. |

**Restricting the Firebase API key (L1):** in Google Cloud Console, open APIs & Services > Credentials for project `rescuecircle-2faa6`, edit the Android key, set **Application restrictions** to Android apps (package `com.rescuecircle` with your debug and release SHA-1 fingerprints), and set **API restrictions** to the APIs the app uses.

The rule changes only take effect once they are published to Firebase, either by pasting `firestore.rules` into the console (Firestore Database > Rules > Publish) or with `firebase deploy --only firestore:rules`. They have not been run against the Firebase emulator, only reviewed by reading. Publish the rules together with the app update: an older app version that relays an SOS without `relayedBy` would be rejected.

## Remaining actions (owner)

Tick these off as they are done. Nothing here has been verified as done.

- [ ] Run the new rules through the Firebase **Rules Playground** (own SOS allowed; SOS with another user's `userId` denied; report with an invalid type denied; `live_locations` write with another user's uid denied)
- [ ] **Publish** `firestore.rules` in the Firebase console
- [ ] Install the current `main1` build on the test phones (needed for the SOS relay `relayedBy` field)
- [ ] Restrict the Firebase API key in Google Cloud Console (L1). Fingerprints to add for package `com.rescuecircle`: the debug SHA-1 from `~/.android/debug.keystore` (`EF:B1:5B:32:59:F2:A2:E2:78:5B:1B:30:3F:14:E7:34:3D:D7:7A:82` on the development Mac) and the release keystore's SHA-1
- [ ] Device test after publishing: SOS, report, SMS relay, `rescuecircle://sos` link (signed in and signed out), live location, admin respond and complete
- [ ] Decide on M5 (raise minSdk to 23 for encrypted storage, or accept), L3 (R8 with keep rules and a release-build test), the unknown-SMS-sender check in H1, and write rate limits
- [ ] Add Firebase emulator rule tests so the rules can be verified automatically

## Notes for the test plan

Cases SEC-01 to SEC-04 in `TEST_PLAN.md` should be extended to cover: creating an SOS with another user's `userId`, tapping a crafted `rescuecircle://` link, and receiving a `RESCUE|...` SMS from a number that is not in the circle.
