# User phone test results: 2026-10-31

What was checked on the user phone, what was not, and what was found. The checklist to follow for a full pass is `PHONE_TEST_CHECKLIST.md`; the unit tests are in `app/src/test`.

- **Phone:** CPH2083, Android 9, a SMART SIM in service, signed in as the user "byron".
- **Build:** a debug build of `user-ui-figma` installed over the existing debug build (data kept), with the changes made on 2026-10-30/31 (several not committed at the time).
- **Unit tests before the run:** 742 passed, 0 failed (the splash and top-bar fixes were made after that run).
- **How it was tested:** installed over `adb`, screens opened by tapping, screenshots and the phone log read. Colours were measured from the screenshots, not judged by eye.

## Checked and working

| Area | What was seen |
|---|---|
| Launch | No white frame (top about `#1A202B`, bottom maroon, sampled at 0.4, 0.8 and 1.5 s), then the ResQLink logo screen, then the home. |
| Home | Map with the user's position, "Hi, byron" card, status card, SOS and Report buttons. Dark top bar with light clock and battery. |
| Manual SOS | "Send SOS?" confirmation, then a location fix (about 20 m), one SMS to the emergency contact with the Ref code, the request uploaded as `pending`, and the card turned red "SOS Active". |
| Responder | Within about 1 s of the Command Center sending a responder, the card turned blue "Incoming Responder". |
| Completion | When the request was completed, the card returned to green "All Clear". |
| Report Incident | The form opens: GPS place and time, victim name, incident types, description. |
| Settings, Contact, About, Offline map, Profile | Each opens, shows its content, and Back returns to the previous screen. |
| Top bar | Dark, and the same colour as the header or page on Home, Settings, Report Incident, Contact, About (measured: the bar and the page are both `(33, 37, 46)` on Contact and About), Offline map and Profile. |
| Crashes | None in the phone log across the whole run. |

## Looked at, not exercised

- Report Incident: nothing was filled in or submitted; no photo; "Pin the incident on the map" (Pick location) not opened.
- Offline map: Download not pressed.
- Contact: no number tapped to call.
- Settings: Notifications and Alert sound toggles not switched.

## Not tested

- Sign up, email verification, sign in and sign out, "Keep me signed in", Forgot password, Edit Profile.
- Shake SOS and the other automatic triggers; an SOS with no internet (queue and SMS fallback).
- A report sent with no internet ("Waiting for internet").
- The Terms screen, and opening an SOS link from a text.
- The app staying alive and sharing location while closed.
- Seeing the responder move on the user's map (the trip took 26 s).

## Admin phone (CPH1943, Android 10), same day

An admin account (Fire, assigned to Brgy. Martires del 96), the same debug build installed over the existing debug build (data kept). Only screens that do not change data were used. The phone has no open requests, so every list was empty.

**Checked and working**
- Home: dark top bar blending into the rounded header; the greeting on two lines ("Good morning," then "Byron Macaburas"); the bell and the red-tinted menu button whole (not clipped); compact Urgent, Active and Closed tiles; the SOS report and Incident report tabs ("0 SOS requests", "0 incident reports"); the Live Map card with a black border, opened on Pateros; the bottom bar with Home highlighted.
- Bell: "Notifications, You're all caught up".
- Side menu (Home): slides in from the right with Statistics, Settings and Paste SOS code; Back closes it.
- Live Tracking: no back button; the Respond button directly under the incident card; "No active incidents"; the map opening on Pateros; no route drawn with nothing selected; Live tracking highlighted in the bottom bar.
- Reports: the list of completed reports, the filter chips and agency dropdown shown (not used), the bottom bar fixed at the bottom, the dark top bar.
- Statistics, Settings and the expanded Live map: open, dark top bar, Back returns to Home.
- Bottom bar: Home to Live tracking, Live tracking to Reports, and Reports to Home all switched correctly (Home to Reports and the reverse directions were not tried).
- Crashes: none in the log.

**A real SOS, end to end on the admin phone** (an SOS pressed on the user phone; the admin phone was 7 m from it)
- It reached the admin Home: the SOS tab went from "0" to "1 SOS request" (byron mac, "SOS has been pressed", the place and distance), the bell got its red dot, Urgent and Active read 01.
- With the SOS active, the Incident report tab still read "0 incident reports": an SOS no longer shows there.
- A Road Accident report from the same user showed up a moment later under Incident report (353 m, Urgent and Active 02, two dots on the map).
- Tapping the SOS opened Live Tracking with it selected: the card, the pin on the map, and "Only 4 m away, walk mode suggested. Follow the direct line." with the Emergency route selected and no long road route drawn.
- Respond opened Navigation: "Arrived at incident!", 0 m, "Walking mode, on scene", the pin and the admin dot together, and no old route lines left on the map.
- Close returned to Live Tracking with the SOS still selected.
- Mark as Done completed it: "0 SOS requests", Closed went from 53 to 54. The Road Accident report was not touched and is still open.
- The phone's navigation bar is dark navy on Statistics, Settings and the expanded Live map (measured).

**An incident report, end to end** (the Road Accident report, 353 m away)
- Tapping it opened Live Tracking with it selected and "Responder ETA 4 min".
- Respond opened Navigation: a road route of 1.1 km, 4 min, starting "Head North (158m)" and ending at the pin on General Gregorio del Pilar Street, the spot the report was filed from (not at the reporter's phone). The route detours north first, which looks like one-way streets, not checked against the map.
- Mark as Done completed it: Urgent 00, Active 00, Closed 55 (up from 54), "0 incident reports".

**Not tested yet on the admin side** (needs a real incident or a second account)
- The Emergency route over a distance and the Emergency button greyed out outside the built-in road map; the route following a moving responder (the report was 353 m away but the responder did not move).
- An SOS assigned by the Command Center, shown in the admin lists.
- Reports: using the filters and the dropdown, selecting and deleting, the "Nothing on the list" text on an empty filter.
- Paste SOS code; Change Password; Logout; the Settings toggles.
- Opening the Command Center from the menu: this account is a plain admin, so the Command Center entry is not shown.

## Command Center phone (Infinix X6711, Android 14), same day

A Command Center account, the same debug build installed over the existing debug build. Only screens that do not change data were used; no request was open, so every list was empty.

**Checked and working**
- Monitor: dark top bar, the rounded header with the bell and the red-tinted menu button whole, the four counters in two rows (Urgent 00, Active 00, Assigned 00, Closed 06) with the label beside the dot, "0 unassigned requests", the three-tab bottom bar.
- Side menu: Statistics, Admins, Settings.
- Admins list (opens in place): Amie Dayaca (San Pedro) and Byron Macaburas (Martires del 96), "All approved".
- Admin pop-up (tap an admin): the name, "Approved admin", the email, a green Assign barangay and a grey Remove, and Back in place of Close.
- Barangay picker (Assign barangay): "No barangay" and all ten barangays with San Pedro marked Current, Back at the bottom.
- Back chain: picker to admin pop-up to Admins list, and Close to the Monitor.
- Live Monitor: opens on Pateros, "Updated just now" under the title, All 0 / SOS 0 / Incident 0, the barangay-hall markers, "No active cases", the menu button.
- Reports: the four tabs, "Nothing on the list" on an empty tab, the menu button; the Completed tab lists cards.
- Admins opening in place from the Reports menu.
- Crashes: none in the log.

**A real SOS on the Command Center phone** (pressed on the user phone)
- Monitor: Urgent and Active went to 01, the bell got a red dot, "1 unassigned request", and the SOS row showed ("SOS has been pressed", Sampaloc Street, Taguig, "just now").
- Request page: victim, status Unverified, map pin, GPS, and the barangay list. The ten barangays are listed by distance; the eight with no admin are greyed out ("No admin yet"). The Assign button is dimmed until one is ticked; with two ticked it reads "Assign and notify 2 admins". Assign was not pressed (it would notify a second admin account).
- Verify page: "Pick a result and a label" (dimmed) until Confirmed real and Fire were chosen, then "Done". Done saved it and returned to the Request page: the title became "Fire", the status "Confirmed real", and the ticked barangays were kept. Closing took about 5 s with no sign of progress.

- Live Monitor and assign: a verified SOS opens the Live Monitor; its card shows "Assign to barangays ›", which opens the Request page. Assigning to Brgy. Martires del 96 only (Amie Dayaca's San Pedro was left unticked) showed "Assigned to 1 barangay" and returned to the Live Monitor; the card then read "Sent" and the SOS pin showed with the map zoomed out to take in both the pin and the barangay halls. Not yet seen on the admin phone.

**Not tested yet on the Command Center side** (needs a real request or a waiting sign-up)
- The bell's waiting-admin pop-up with Approve and Not approve (no admin was waiting); the Not approve and Remove confirmations; Assign barangay choosing a barangay.
- A request in the Monitor list ("Sent" / "Assigned", repeats as one row, the bell dot, the Assigned counter counting).
- The Request page: the barangay list with several selectable and greyed-out ones, Assign and notify; the reporter shown as a place when there is no name.
- The Verify page: the Done button only once a result and a label are chosen, then back to the Request page.
- Completing a request closing the sender's other open requests.
- Live Monitor with open cases; the Reports "Show more" past 25 cards.

## Found

- **White first frame** (fixed): the splash theme's background was white. It is now the dark sign-in gradient.
- **Top bar a different shade on Contact and About** (fixed): the bar was `#191F27` and the page `#21252E`. Both screens now paint the bar the page colour.
- **White navigation bar under Statistics, Settings and the expanded Live map** (fixed): only screens with a bottom bar had painted the phone's navigation bar. The theme now makes it dark everywhere (measured `(25, 31, 39)` on the admin phone).
- **Command Center visual notes** (fixed on 2026-10-31, checked on the phone): the Verify page stays hidden until it is filled in; the Request page status dot follows the result (green for Confirmed real); the Live Monitor legend is raised and the map credit text is smaller on every map; the Verify "Done" saves both fields at once (not timed). The "Nearest Barangays" screen was removed; a verified request opens the Request page (with the barangay list) again. Still open: the SOS in Taguig is outside the Pateros-centred Live Monitor, so it has no pin until the map is moved; once the Request page showed the raw coordinates instead of "Sampaloc Street, Taguig" under Location.
- **Blank responder name** (open, not investigated): the "Incoming Responder" card's second line began with a bare "·", as if the responder's name was empty.
- **Slow start** (open, not measured): the logo screen stays up for several seconds before the home appears, while the role is looked up over the network.

## Notes from the SOS run

- The SOS shown on the admin phone said "3m ago" when it first appeared on Home, and the admin Home counted 0 SOS until 02:00:59. It is not known whether that was upload time or the SOS having been pressed shortly before the admin watch started.
- The incident report did not appear on the admin Home until the screen was reopened a minute later. Not investigated: it may be timing, or the Home screen not refreshing on a new report.

## Left open by the test

- The SOS pressed during the run was completed from another phone (the user phone's status listener showed it go `pending`, `responding`, then completed), so the account has no open requests. It is still one of the test SOS in the database.
- The admin and Command Center phones were tested for the screens above, using only screens and requests that do not change other data.

## Release build on the three phones, 2026-10-31

The signed release APK (`ResQLink.apk`, built from commit `d248926` on `user-ui-figma`) was installed on all three phones after uninstalling each phone's debug build (the two use different signing keys, so Android refuses to update one with the other). No SOS or report was sent on the release build yet.

**All three phones**
- The release APK installs and opens with no crash in any phone log; its signature verifies.
- The welcome button reads "GET STARTED" and changes to "NEW USER" after a moment.

**Command Center phone (Infinix X6711)**
- Monitor, Live map, Reports and the side menu (Statistics, Admins, Settings) work.
- The role is switched in Settings, under department.
- Open: the Monitor tiles count an overdue SOS ("7 hr ago, overdue, Sent") that the Live map drops, so the tiles read Urgent 01 and Active 01 while the Live map reads 0.
- The "1 open requests" wording was fixed in the code.

**Admin phone (CPH1943)**
- Home, the side menu, Reports (slow to load on a weak signal), Statistics, Settings and the expanded Live map work.
- The department badge no longer shows a lone dash; Settings reads "Department: Not chosen yet", so the badge is hidden.
- The first-run location permission was granted by stray taps during the test.
- The welcome screen content jumps down when the status bar appears.
- The white zoom buttons on the expanded map and the "71/" in Statistics were this phone's font, not bugs.

**User phone (CPH2083)**
- Sign-in works and the Home loads: the map shows the user's position, the card reads "All Clear", and the SOS and Report buttons are active.
- Bug: the sign-in success screen says "Your account has been created successfully." (`desc_login_success` in `strings.xml`).

**Still untested on the release build**
- Pressing SOS or Report on the user phone and following it to the Command Center and admin phones.
- The Reports filters and dropdown.
- The bell's approve and remove pop-ups, repeats from one sender, and completing a request closing the sender's other open ones.
- Whether the user's emergency contacts survived the reinstall.
