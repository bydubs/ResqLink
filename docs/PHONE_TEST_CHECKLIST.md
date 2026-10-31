# RescueCircle phone test checklist

Everything built recently (offline pathfinding, offline map, pending-sync state, ranking, the split screens) has only been checked by unit tests and the build. This is the order to check it on real devices. Tick as you go; write what you saw next to any failure.

## 0. Before you start

- [ ] Install the current `main1` build on **both** phones (`./gradlew installDebug`, or Run in Android Studio). An older build will have its SOS relays rejected once the new rules are published.
- [ ] **Phone A = user.** Create an account, fill the profile, add **two emergency contacts** (use numbers you control, e.g. Phone B's). Grant Location (**Allow all the time**), SMS, Notifications.
- [ ] **Phone B = admin.** Sign up as admin, then in the Firebase console set `admins/{uid}.approved = true`. Grant Location.
- [ ] `firestore.rules` is published (Firebase console → Firestore → Rules). Do the tests once with it published.
- [ ] Both phones are in Metro Manila (or use an emulator with its location set there: Extended controls → Location). Outside it the built-in road map, the offline map and the Taguig pack give nothing, and some checks below can't pass.
- [ ] Optional: an OpenRouteService key in `local.properties`. Without it you get one road route and no ★ recommendation.
- [ ] A Wi-Fi network you can switch off, and a SIM with credit on Phone A for the SMS checks. **The SMS and auto-trigger checks send real texts** to the contacts you added.

Handy log line while testing (replace `<serial>` if several devices are attached):

```
adb logcat -s LocationService QueueFlusher Routing ORS OSRM OSRMTable LocalGraphRoute PlaceNameResolver SmsHelper TileDownload OsmTileFetcher AdminTracking AdminNav AdminDashboard
```

## 1. Smoke test (5 min)

- [ ] User login → home screen shows the status card (**All Clear**), the map with your pin, and the SOS / Report / Hotlines buttons.
- [ ] Admin login → Dashboard shows counters, the map, and "requesting help" rows when there is something active.
- [ ] Admin bottom bar switches Live tracking | Home | Reports without crashing; Statistics, Settings and Paste SOS code open from the side menu (the menu button, top right).
- [ ] Command Center login → Monitor shows Urgent, Active, Assigned and Closed counters, the SOS / Incident tabs, and a three-tab bottom bar (Monitor | Live map | Reports); the side menu has Statistics, Admins and Settings.
- [ ] Scroll the user home page, then drag the map: the map pans (the page doesn't steal the gesture).

## 2. SOS and the pending-sync state (SOS-19 to SOS-23)

- [ ] **Online SOS.** Phone A: press SOS and confirm. Card goes red **SOS Active**; the contacts get a text with your name, reason and a place + coordinates; Phone B's dashboard shows it within a few seconds.
- [ ] **No signal.** Phone A: airplane mode on (Wi-Fi off too), press SOS. Card turns **amber, "SOS Not Sent Yet"**, "1 SOS waiting · saved on this phone, will send when you're online". The service notification says "· 1 unsent". Texts still send if the SIM has signal (airplane mode blocks them: also try with only mobile data and Wi-Fi off).
- [ ] **Reconnect.** Airplane mode off. Card shows **"Sending SOS…"** then red **SOS Active**; a "Synced 1 offline SOS alert(s)" toast appears; Phone B's dashboard shows the SOS.
- [ ] **Server problem.** Join a Wi-Fi network that has no internet (captive portal or a router with the WAN unplugged), mobile data off, press SOS. Card amber with "couldn't reach the server, retrying in N s"; the countdown ticks and the delay grows (about 5, 10, 20 s). Switch to working internet: it sends on the next retry.
- [ ] **No false All Clear.** With an SOS still waiting (previous step), reopen the app or wait: the card must not return to green All Clear until it has uploaded.
- [ ] **Pending report.** File an incident report offline: the All Clear card reads "1 report waiting · …"; it clears after reconnecting and the report appears for the admin.
- [ ] **Resolve.** Admin marks the SOS done. Phone A's card returns to **All Clear**, and the SOS pin and trail disappear from the map.
- [ ] **Responder card.** Admin taps Respond Now on an SOS: Phone A's card turns blue **Incoming Responder** with the responder's name (and position once navigation starts).

## 3. Admin dashboard

- [ ] **Nearest first.** With two or more active incidents at different distances, rows show "· 1.2 km · 4 min" and are ordered nearest/quickest first. The red SOS list is ordered the same way. Without location permission the order is newest-first and no distance shows.
- [ ] **Distance updates** after you move about 25 m (the order may change).
- [ ] **Offline times.** With mobile data and Wi-Fi off (location still on), the times still appear (from the built-in map); they are approximate.
- [ ] **95-minute expiry.** In the Firestore console, edit a *pending* SOS's `timestamp` (number, milliseconds) to more than 95 minutes ago. Within about a minute it disappears from the red list, the rows, the map and the Immediate counter. A **responding** request with an old timestamp stays.
- [ ] Tapping an SOS row zooms the map, opens Tracking for it. The ✓ button completes it.
- [ ] The SOS dot has a dashed orange trail once the sender has moved.

## 3b. Command Center (Phone C = a promoted admin in `command_center_accounts`)

- [ ] **A new SOS.** Press SOS on Phone A: the Monitor counters go up, the bell gets a red dot, and the SOS row shows under "unassigned requests".
- [ ] **Request page.** Tap the row: victim, status "Unverified", map, place name (not raw coordinates), and the barangay list by distance. Barangays with no admin are greyed out. "Assign and notify admin" stays dimmed until one is ticked; with several ticked it reads "Assign and notify N admins".
- [ ] **Verify.** "Verify now" opens the Verify page: the button is dimmed ("Pick a result and a label") until a call-back result and a label are both chosen, then reads **Done**. Done returns to the Request page with the new label and status (green dot for Confirmed real).
- [ ] **Live Monitor.** A verified, unsent request opens the Live Monitor from the Monitor and Reports lists; its card has "Assign to barangays ›", which opens the Request page. Tapping the card brings its pin into view.
- [ ] **Assign.** Tick the barangays and assign: "Assigned to N barangays", the card reads **Sent**, the Assigned counter counts it, and each assigned admin sees it on their Home (SOS tab for an SOS, Incident tab for a report).
- [ ] **Repeats.** Press SOS again from the same phone: still one row for that sender, and completing it completes the sender's other open requests too.
- [ ] **Admins.** Bell → a waiting admin shows Approve / Not approve; tapping an approved admin in Menu → Admins shows Assign barangay / Remove, and Back (not Close) returns to the list.
- [ ] **Reports.** The four tabs, "Nothing on the list" on an empty one, "Show more" after 25 cards.
- [ ] **Look.** Dark status and navigation bars on every screen; the header, bell and menu buttons are not clipped.

## 4. Tracking

- [ ] Opening Tracking selects nothing by itself; tapping a card selects it, puts the pin there and shows the detail card. Opening from a dashboard row selects that incident.
- [ ] **Routes.** Within a few seconds a route is drawn automatically. Info line like "🚗 3.2 km • 9 min | Alt: … | 🚨 Direct: …". The button flips Main ⇄ Alt route (needs an ORS key for the alternative); the direct-line button toggles the dashed orange line and warns.
- [ ] **★ recommendation.** When the alternative is clearly faster, it is selected first and the line says "★ Alt route is faster — saves N min"; otherwise "★ Main route is the fastest".
- [ ] **Messages** (e.g. "Select an incident first", direct-line warning) appear at the **top** of the screen and don't cover the route buttons or Respond Now.
- [ ] **Live reporter.** Move Phone A: the incident pin follows; after about 30 m the route is redrawn.
- [ ] **Walk mode.** Get within 15 m of the incident: the screen switches to the direct line with "🚶 Only N m away — walk mode suggested". Tap back to the road route: it does not jump back until you've moved more than 30 m away and returned.
- [ ] **Offline fallbacks.** Load a route online, then turn the internet off and reselect the incident: the info line says "📴 Offline — showing the saved route from N min ago". Clear the app's saved route (or pick a new destination) and try again offline inside Metro Manila: "🗺️ Offline — route from the built-in road map (no live traffic, ETA approximate)".

## 5. Navigation

- [ ] Respond Now opens Navigation with the route, distance and ETA; the incident turns "responding" for the user.
- [ ] **Following the route.** Distance and ETA fall smoothly as you move (no jumps); the direction hint ("Head North (85m)") updates.
- [ ] **Off route.** Leave the route and keep going: after about three GPS fixes (or at once if you're far away) "⟳ Recalculating route…" then "Route recalculated". A single jumpy fix does not trigger it.
- [ ] **Reroute failure.** Offline with no saved route covering you: "Re-route failed — continue manually (retrying in N s)", and the retry delay grows rather than firing every few seconds.
- [ ] **Walking mode.** At 15 m or less: the road route fades, a dashed green line appears, "🚶 Walking mode — follow the dashed line". It only leaves walking mode beyond 30 m. At 8 m or less: "✅ Arrived at incident!".
- [ ] **Moving destination.** Move Phone A about 50 m while Navigation is open: the route is recalculated to the new spot.
- [ ] **Emergency direct line.** In Tracking choose the direct line (not walk mode), then Respond Now: Navigation shows "🚨 EMERGENCY — Direct path" with a dashed orange line, no rerouting.
- [ ] **Mark done** completes the incident and closes the screen (a "marked as done" toast); the user's card goes back to All Clear.

## 6. Offline map (MAP-01 to MAP-07)

- [ ] Settings → Offline map exists on **both** the user and admin side and shows Standard (≈1,570 tiles, ~24 MB, ~13 min) and Detailed (≈5,990 tiles, ~90 MB).
- [ ] With Wi-Fi only on and only mobile data, Download says "Connect to Wi-Fi first…" and does nothing.
- [ ] On Wi-Fi: confirm the dialog, Download. A notification with progress and a Stop button appears; the screen shows "N of 1,570 tiles"; about 2 tiles a second.
- [ ] **Resume.** Airplane mode part-way: it pauses ("waiting for a connection"). Reconnect, tap Resume: it continues without starting over.
- [ ] **Stop** from the notification: it stops and offers Resume.
- [ ] **Use.** After "Done", airplane mode on, open the user home map and the admin Dashboard, Tracking and Navigation: map tiles show across Metro Manila at zoom 12–15 on both sides.
- [ ] **Delete saved map** returns the count to 0. The built-in Taguig area still draws offline.

## 7. SMS and relay

- [ ] **Emergency text.** The three contacts' texts use different wording and each starts with the contact's first name.
- [ ] **Incoming SOS text.** Send a text in the app's format (e.g. "Ana, Ben needs help. SOS. Somewhere (14.55000, 121.05000)") to an online, signed-in phone: a heads-up notification and a map pin appear, and the SOS is saved to Firestore.
- [ ] **Relay limits (SEC-14).** Send the exact same text twice → saved once. Send four different positions from one number within 10 minutes → the fourth is not saved (the notification still shows).
- [ ] **Out-of-range values** (latitude 999) are not saved.
- [ ] **Link (SEC-15).** Open a `rescuecircle://sos?...` link signed out ("Sign in to send this SOS"), signed in (saved), and signed in with the network off ("Could not send this SOS"): never a success message that didn't happen.

## 8. Automatic triggers (these send real texts)

- [ ] **Shake.** Seven hard shakes in rhythm triggers an SOS; gentle movement doesn't.
- [ ] **GPS off while online.** Turn GPS off: contacts get "GPS turned off" text and an SOS is raised.
- [ ] **Offline too long.** Turn off mobile data and Wi-Fi for more than 60 seconds: one "no internet" text goes out per outage, not repeated.
- [ ] **Crash.** Only if you're willing to drop a spare phone onto something soft, or skip it: the detector needs free-fall then a hard hit.
- [ ] Automatic triggers stop after 5 in 10 minutes; the manual SOS button is never limited.

## 9. After the screen split: quick regression

Run once, fresh install, nothing remembered:

- [ ] Permission flow on first launch: location → SMS/notifications → the background-location explanation → the service starts (persistent notification).
- [ ] Deny location: the "Location Permission Required" dialog with an Open Settings button.
- [ ] Rotate each of Home, Tracking, Navigation: no crash.
- [ ] Press Back out of Navigation and Tracking mid-use: no crash, no stuck notification.
- [ ] Leave Tracking open for a few minutes with an incident selected: no repeated toasts, GPS and battery behave.

## 9b. After the code cleanup (2026-10-31)

The cleanup moved layout text into `strings.xml` and deleted unused resources, so look for missing text, wrong line breaks or blank views. Compared against the previous build on a user, a Command Center and an admin phone, everything matched. Not yet checked:

- [ ] Select Department, and the admin Profile, Change Password and Offline Map pages.
- [ ] Live Monitor with a live incident, and assigning or responding to a request.
- [ ] A list with several real rows (the padding and alignment edits touched list layouts).

## 10. Security quick checks (after publishing the rules)

Use the Firebase **Rules Playground** (see `docs/SECURITY_REVIEW.md`):

- [ ] Own SOS create → allowed. SOS with another user's `userId` → denied. Owner updating their own SOS status → denied. Admin updating → allowed.
- [ ] Report with an invalid type, `status: completed`, or a 2,000-character description → denied.
- [ ] `live_locations` write with another user's uid → denied.
- [ ] Admin writing another user's profile → denied; admin reading it → allowed.

## When something fails

Write down: phone model and Android version, which phone (user/admin), the exact steps, what you expected and what happened, a screenshot, and the log lines from the `adb logcat` command above around that moment. Send them over and I'll fix it.
