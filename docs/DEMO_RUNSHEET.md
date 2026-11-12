# ResQLink demo run-sheet

Phones: **U** = user phone (CPH2083), **A** = admin phone (CPH1943), **CC** = Command Center (Infinix X6711).
APK: `~/Desktop/ResQLink.apk` (release-signed, installs over the existing app and keeps its data).

The demo has three parts: **1. Offline SOS**, **2. Making a report**, **3. Online SOS**. About 10 minutes in all.

## Before the demo (the day before, and again 10 minutes before)

1. **Phones.** Charge all three. Put the same newest build on all three, U included: the offline round and the reply text changed in the last commits. Open each app once so no login screen shows on stage.
2. **Sign-ins.** U as the user, A as a barangay admin, CC as the Command Center.
3. **Internet.** All three on the same Wi-Fi or good mobile data. Battery saver off. Location on.
4. **SIM, signal and SMS.** U needs load for the offline SOS text. A and CC need load for the "Help is on the way" text. SMS permission allowed on all three. Check that U and CC have bars at the venue.
5. **Offline text goes to CC.** U's barangay/Command Center number must be CC's SIM number. Send one offline SOS the day before to prove it arrives.
6. **Clean start.** Complete or dismiss old test requests so the Monitor opens with nothing open.
7. **Emergency contact.** Put a number you control on U, so you can show the text arriving.
8. **Run the whole demo once** on the exact APK you will use, and keep the previous working APK to reinstall if something fails.

## Part 1: Offline SOS (4 min), the strongest part

1. Turn U's Wi-Fi and data off, then press SOS. It still goes out by text. Show U's orange "SOS Not Sent Yet" card.
2. The text reaches CC. Open the bell on CC and save the SOS (or it saves by itself), then **Verify** it: Confirmed real. The sender's name shows. A confirmed request then goes to **Distribute**, which hands it to the barangay.
3. A or CC taps **Respond** and starts navigation. Within 50 m the screen switches to walk mode.
4. U gets "<Name>, help is on the way: <responder>, about N min away. ResQLink".
5. Turn U's internet back on. The Monitor and dashboard show **one** row for that SOS, and U's banner follows the responder, then returns to green "All Clear" when it is completed.

## Part 2: Making a report (2 min)

1. On U open Report, pick the type, fill it in and tap **Send report**. Online it says "Incident reported successfully".
2. It appears on A's dashboard and on CC's Reports. Open it and show the details.
3. If the server is slow, U says "Still sending your report". That is normal and it sends by itself.

## Part 3: Online SOS (3 min)

1. On U press SOS. It appears on CC's Monitor and A's dashboard. Point out U's banner and the Monitor counts.
2. On CC tap the request. Either CC verifies it (Confirmed real) or assigns a barangay admin to verify it; then **Distribute** it to the barangay.
3. On A open the request, tap **Respond**, and walk or drive a short way. Show the red arrow that points where you face, the route trimming behind you, and a reroute when you step off the route (10 m off for three fixes). U's banner turns blue "Incoming Responder".
4. Complete it on A. U's banner returns to green "All Clear".

## Extras if time allows

The user home panel (tap-to-call contacts, hotlines, place line, last SOS), Statistics, and the Command Center's Distribute screen.

## Not yet tried on phones (try once beforehand)

- The full offline round with the newest build (Part 1, steps 1 to 5).
- Walk mode at 50 m, and the 10 m reroute.
- A reroute far from the route (over 30 m), and the emergency-route reroute.
- Handing an overdue request to a barangay.
- Tapping a call row on U's home panel to open the dialer.

## If something fails

- **No text arrives.** Check the SIM load first, then signal, then the SMS permission, then that the number is CC's.
- **Route is slow to load.** The first live router gets 2 s alone, then the second joins; outside the built-in map you wait for them. Do the navigation part outside or at a window.
- **Pin is slow indoors.** GPS is weak inside.
- **Banner stuck on "Incoming Responder".** Complete the request again from the admin side.
- **Backup.** Keep screenshots or a short screen recording of the offline round on your laptop.
